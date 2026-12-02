/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/queue/PointProcessingWorker.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.queue

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/**
 * Worker Transaccional Idempotente (`DT-ALTA-02`).
 *
 * Lee `InputData` (catedraId, unitId, pointCodes) y delega en
 * `FenixProcessingQueueManager.processOrResumePointsSequentially`, que reanuda en < 5 ms
 * desde la última etapa persistida sin repetir etapas ya completadas.
 *
 * La síntesis de etapas la provee `StageSynthesizer` (interfaz de P1). Si no hay
 * implementación inyectada, el worker **rechaza** el trabajo con `Result.failure` y un
 * mensaje explícito — nunca emite un texto sintético "canned".
 */
class PointProcessingWorker(
    appContext: Context,
    workerParams: WorkerParameters,
    private val queueManager: FenixProcessingQueueManager,
    private val stageSynthesizer: StageSynthesizer?,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result =
        PointProcessingWorkerLogic.run(inputData, queueManager, stageSynthesizer)
}

/**
 * Núcleo puro del worker, separado de `CoroutineWorker`/`WorkerParameters` para poder
 * probarlo en JVM sin el runtime real de `WorkManager`.
 */
object PointProcessingWorkerLogic {

    suspend fun run(
        inputData: Data,
        queueManager: FenixProcessingQueueManager,
        stageSynthesizer: StageSynthesizer?,
    ): ListenableWorker.Result {
        val catedraId = inputData.getString(FenixProcessingQueueManager.KEY_CATEDRA_ID)
        val unitId = inputData.getString(FenixProcessingQueueManager.KEY_UNIT_ID)
        val pointCodes = inputData.getStringArray(FenixProcessingQueueManager.KEY_POINT_CODES)
            ?.toList()
            .orEmpty()

        if (catedraId.isNullOrBlank() || unitId.isNullOrBlank() || pointCodes.isEmpty()) {
            return ListenableWorker.Result.failure(
                failureData(
                    "InputData incompleto: se requieren catedraId, unitId y pointCodes no vacíos.",
                ),
            )
        }

        val synthesizer = stageSynthesizer
            ?: return ListenableWorker.Result.failure(
                failureData(
                    "No hay StageSynthesizer inyectado (P1 pendiente): " +
                        "la síntesis de etapas no está disponible para " +
                        "catedraId=$catedraId, unitId=$unitId.",
                ),
            )

        return try {
            queueManager.processOrResumePointsSequentially(
                catedraId = catedraId,
                unitId = unitId,
                pointCodesInOrder = pointCodes,
            ) { _, _, pointCode, stage -> synthesizer.synthesize(catedraId, unitId, pointCode, stage) }
            ListenableWorker.Result.success()
        } catch (cancelEx: CancellationException) {
            throw cancelEx
        } catch (blankEx: BlankStageSynthesisException) {
            ListenableWorker.Result.failure(
                failureData(
                    "Síntesis vacía para punto ${blankEx.pointCode} en etapa " +
                        "${blankEx.stage.name}: no se persistió ningún bloque.",
                ),
            )
        } catch (nonTransient: NonTransientSynthesisException) {
            ListenableWorker.Result.failure(
                failureData(nonTransient.message ?: "La síntesis no respetó el contrato del protocolo."),
            )
        } catch (lintEx: OntologicalLintViolationException) {
            ListenableWorker.Result.failure(
                failureData(
                    "Etiquetado ontológico inválido para punto ${lintEx.pointCode} en etapa " +
                        "${lintEx.stage.name}: ${lintEx.violations.joinToString(" ")} " +
                        "No se persistió ningún bloque.",
                ),
            )
        } catch (transientEx: Exception) {
            ListenableWorker.Result.retry()
        }
    }

    private fun failureData(message: String): Data = Data.Builder()
        .putString(FenixProcessingQueueManager.KEY_ERROR_MESSAGE, message)
        .build()
}

/**
 * `WorkerFactory` explícito para `PointProcessingWorker` (`DT-ALTA-01`).
 *
 * Se elige una fábrica manual en lugar de `@HiltWorker` porque, en esta etapa (P0-5a):
 *  - la implementación de `StageSynthesizer` la aporta la edición creadora, que la
 *    construye con las claves BYOK del usuario (nunca con texto canned).
 * La fábrica conserva las dependencias y devuelve `null` para cualquier otro worker.
 */
class FenixWorkerFactory(
    private val queueManager: FenixProcessingQueueManager,
    private val stageSynthesizer: StageSynthesizer?,
) : WorkerFactory() {

    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        PointProcessingWorker::class.java.name ->
            PointProcessingWorker(appContext, workerParameters, queueManager, stageSynthesizer)
        else -> null
    }
}
