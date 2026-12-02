/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 17:45:00 -03:00
 * ARCHIVO: app/src/creator/kotlin/com/fenix/studio/queue/FenixQueueRuntime.kt
 * ================================================================================
 */

package com.fenix.studio.queue

import android.content.Context
import androidx.work.Configuration
import androidx.work.WorkManager
import com.fenix.studio.core.database.FenixDatabaseProvider
import com.fenix.studio.core.document.queue.FenixProcessingQueueManager
import com.fenix.studio.core.document.queue.FenixWorkerFactory
import com.fenix.studio.core.document.queue.RoomAtomicCheckpointSink
import com.fenix.studio.core.document.queue.StageSynthesizer
import com.fenix.studio.core.document.queue.WorkManagerFifoEnqueuer
import com.fenix.studio.core.network.router.ByokTeacherChatEngine
import com.fenix.studio.core.security.keystore.AndroidHardwareKeyProvider
import com.fenix.studio.core.security.keystore.FenixKeystoreVault
import com.fenix.studio.core.security.keystore.SharedPreferencesEncryptedSlotStore
import com.fenix.studio.feature.processor.ByokStageSynthesizer
import com.fenix.studio.feature.processor.RoomPointSynthesisContextProvider
import com.fenix.studio.feature.processor.UriMaterialTextLoader

/**
 * Instancia única de proceso de la cola de procesamiento (`P1`).
 *
 * `P-06` y el `PointProcessingWorker` **deben** compartir el mismo
 * [FenixProcessingQueueManager]; si no, la pantalla nunca vería el progreso que escribe el
 * worker. Por eso la cola se construye acá y se entrega a la fábrica de workers y a los
 * ViewModels de la edición creadora.
 *
 * La síntesis usa exclusivamente claves BYOK de la persona usuaria
 * (`keylessFallback = null`): no se gasta la red comunitaria en procesar una cátedra.
 */
object FenixQueueRuntime {

    @Volatile
    private var queueManager: FenixProcessingQueueManager? = null

    @Volatile
    private var synthesizer: StageSynthesizer? = null

    @Volatile
    private var workManagerReady: Boolean = false

    /** Construye la cola y configura `WorkManager` con la fábrica explícita. */
    fun initialize(context: Context) {
        val appContext = context.applicationContext
        val manager = queueManager(appContext)
        val stageSynthesizer = synthesizer(appContext)

        if (!workManagerReady) {
            val configuration = Configuration.Builder()
                .setWorkerFactory(FenixWorkerFactory(manager, stageSynthesizer))
                .build()
            // `initialize` solo se puede llamar una vez por proceso. Si WorkManager ya
            // arrancó por otra vía, se conserva esa configuración y se informa al caller
            // con el estado del flag, sin romper el arranque de la app.
            workManagerReady = runCatching {
                WorkManager.initialize(appContext, configuration)
            }.isSuccess
        }
    }

    /** Cola compartida por la UI y el worker. */
    fun queueManager(context: Context): FenixProcessingQueueManager =
        queueManager ?: synchronized(this) {
            queueManager ?: buildQueueManager(context.applicationContext).also { queueManager = it }
        }

    /** Sintetizador BYOK, o `null` si la bóveda no se pudo abrir. */
    fun synthesizer(context: Context): StageSynthesizer? =
        synthesizer ?: synchronized(this) {
            synthesizer ?: buildSynthesizer(context.applicationContext).also { synthesizer = it }
        }

    private fun buildQueueManager(context: Context): FenixProcessingQueueManager {
        val database = FenixDatabaseProvider.get(context)
        return FenixProcessingQueueManager(
            checkpointSink = RoomAtomicCheckpointSink(database.protocolBlockAndCheckpointDao()),
            workEnqueuer = WorkManagerFifoEnqueuer(context),
        )
    }

    private fun buildSynthesizer(context: Context): StageSynthesizer? = runCatching {
        val database = FenixDatabaseProvider.get(context)
        val contextProvider = RoomPointSynthesisContextProvider(
            dao = database.classroomAndSyllabusDao(),
            textLoader = UriMaterialTextLoader(context),
        )
        // La bóveda se reconstruye en cada etapa: si la persona carga su clave BYOK en
        // Ajustes con la app abierta, la cola la ve sin reiniciar. `loadAll` solo lee los
        // slots cifrados; el descifrado ocurre recién al pedir la clave.
        StageSynthesizer { catedraId, unitId, pointCode, stage ->
            val vault = FenixKeystoreVault(
                masterKeyProvider = AndroidHardwareKeyProvider(),
                slotStore = SharedPreferencesEncryptedSlotStore(context),
            )
            val chat = ByokTeacherChatEngine(vault = vault, keylessFallback = null)
            ByokStageSynthesizer(chatEngine = chat, contextProvider = contextProvider)
                .synthesize(catedraId, unitId, pointCode, stage)
        }
    }.getOrNull()
}
