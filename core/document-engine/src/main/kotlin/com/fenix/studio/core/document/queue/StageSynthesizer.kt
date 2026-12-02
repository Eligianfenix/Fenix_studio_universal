/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/queue/StageSynthesizer.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.queue

import com.fenix.studio.domain.protocolv3.validation.EpistemicStateTag
import com.fenix.studio.domain.protocolv3.validation.OntologicalPropositionTag

/**
 * Bloque sintetizado para una etapa curricular, con su procedencia declarada.
 *
 * La etiqueta ontológica y el estado epistémico **no se deducen en la cola**: los declara
 * quien produce el texto. La cola los valida con `OntologicalLinter` antes de persistir y
 * falla si no se sostienen (`P0-6`).
 */
data class SynthesizedStage(
    val text: String,
    val epistemicState: EpistemicStateTag,
    val ontologicalTag: OntologicalPropositionTag,
)

/**
 * Contrato de síntesis de una etapa curricular (`DT-ALTA-02`).
 *
 * La implementación real (OCR + inferencia local/LLM opcional) corresponde a **P1**.
 * Mientras no exista una implementación inyectada, `PointProcessingWorker` rechaza el
 * trabajo con `Result.failure` y un mensaje explícito — nunca un texto sintético "canned".
 */
fun interface StageSynthesizer {
    /**
     * @param catedraId cátedra a la que pertenece el punto.
     * @param unitId id estable de la unidad (`<catedraId>_u<n>`).
     * @param pointCode código oficial del punto (`1.1`, `2.3`, …).
     * @param stage etapa a sintetizar.
     */
    suspend fun synthesize(
        catedraId: String,
        unitId: String,
        pointCode: String,
        stage: PointExecutionStage,
    ): SynthesizedStage
}

/**
 * Fallo de síntesis que **no se arregla reintentando**: contrato de salida incumplido,
 * procedencia no sostenida o material insuficiente. El worker lo traduce a
 * `Result.failure` en lugar de `Result.retry`.
 */
open class NonTransientSynthesisException(message: String) : IllegalStateException(message)
