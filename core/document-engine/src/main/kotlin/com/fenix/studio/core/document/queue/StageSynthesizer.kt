/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/queue/StageSynthesizer.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.queue

/**
 * Contrato de síntesis de una etapa curricular (`DT-ALTA-02`).
 *
 * La implementación real (OCR + inferencia local/LLM opcional) corresponde a **P1**.
 * Mientras no exista una implementación inyectada, `PointProcessingWorker` rechaza el
 * trabajo con `Result.failure` y un mensaje explícito — nunca un texto sintético "canned".
 */
fun interface StageSynthesizer {
    suspend fun synthesize(pointCode: String, stage: PointExecutionStage): String
}
