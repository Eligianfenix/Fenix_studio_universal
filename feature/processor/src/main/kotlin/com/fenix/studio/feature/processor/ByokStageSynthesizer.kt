/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 16:25:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/ByokStageSynthesizer.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.document.queue.PointExecutionStage
import com.fenix.studio.core.document.queue.StageSynthesizer
import com.fenix.studio.core.document.queue.SynthesizedStage
import com.fenix.studio.core.network.router.TeacherChatEngine
import com.fenix.studio.core.network.teacher.TeacherChatOutcome

/**
 * Sintetizador real de etapas con la clave BYOK de la persona usuaria (`P1`).
 *
 * No usa el motor keyless comunitario: la síntesis de una cátedra completa consume cuota
 * y debe correr con la clave que la persona cargó. Si no hay ruta BYOK disponible, el
 * motor de chat devuelve un fallo explícito y la cola falla con mensaje, nunca con texto
 * canned.
 *
 * Cada respuesta pasa por [StageSynthesisContract]: procedencia declarada, etiqueta
 * canónica y verificación de anclaje cuando se declara `FUENTE`.
 */
class ByokStageSynthesizer(
    private val chatEngine: TeacherChatEngine,
    private val contextProvider: PointSynthesisContextProvider,
) : StageSynthesizer {

    override suspend fun synthesize(
        catedraId: String,
        unitId: String,
        pointCode: String,
        stage: PointExecutionStage,
    ): SynthesizedStage {
        val context = contextProvider.contextFor(catedraId, unitId, pointCode)
            ?: throw MissingPointSynthesisContextException(catedraId, unitId, pointCode)

        if (context.excerpts.isEmpty()) {
            throw MissingPointSynthesisContextException(catedraId, unitId, pointCode)
        }

        val outcome = chatEngine.sendChatToFenixTeacherResult(
            userPrompt = StageSynthesisContract.userPrompt(context),
            systemInstruction = StageSynthesisContract.systemPrompt(stage),
        )

        val response = when (outcome) {
            is TeacherChatOutcome.Success -> outcome.text
            is TeacherChatOutcome.Failure -> throw SynthesisProviderFailureException(
                stage = stage,
                detail = outcome.detail,
            )
        }

        val parsed = StageSynthesisContract.parse(response)
        return StageSynthesisContract.toSynthesizedStage(parsed, context, stage)
    }
}

/**
 * El proveedor BYOK no respondió. Es transitorio (red, cuota, timeout), así que el worker
 * reintenta en lugar de descartar el punto.
 */
class SynthesisProviderFailureException(
    stage: PointExecutionStage,
    detail: String,
) : IllegalStateException(
    "El proveedor BYOK no pudo sintetizar la etapa ${stage.name}: $detail",
)
