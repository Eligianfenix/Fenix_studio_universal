/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 12:00:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/DocumentTooLargeException.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

/**
 * Se lanza cuando un documento supera un límite de seguridad explícito (caracteres o
 * bytes) y no puede procesarse completo en este dispositivo.
 *
 * A diferencia de un truncamiento silencioso, esta excepción interrumpe la extracción:
 * el documento **nunca** se devuelve como éxito parcial. Quien llama (el motor de
 * extracción) la convierte en un fallo con mensaje claro.
 */
class DocumentTooLargeException(
    message: String,
) : RuntimeException(message)
