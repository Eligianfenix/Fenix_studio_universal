/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-03 00:00:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/ingestion/DocumentCandidateTitleTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * La portada de un programa suele empezar con universidad/facultad/departamento.
 * El título visible debe ser la asignatura, nunca la universidad.
 */
class DocumentCandidateTitleTest {

    private val extractor = DocumentCandidateExtractor()

    @Test
    fun `prioriza el nombre de la asignatura declarado en la portada`() {
        val document = documentWithCover(
            """
            UNIVERSIDAD NACIONAL DE SAN JUAN
            FACULTAD DE CIENCIAS SOCIALES
            DEPARTAMENTO DE TRABAJO SOCIAL
            PLANEAMIENTO DE LA ASIGNATURA
            ECONOMIA POLÍTICA
            AÑO 2026
            NOMBRE DE LA ASIGNATURA: “ECONOMIA POLÍTICA”
            """.trimIndent(),
        )

        assertEquals("ECONOMIA POLÍTICA", extractor.extract(document).candidateTitle)
    }

    @Test
    fun `sin rotulo explicito descarta las lineas institucionales`() {
        val document = documentWithCover(
            """
            UNIVERSIDAD NACIONAL DE SAN JUAN
            FACULTAD DE CIENCIAS SOCIALES
            DEPARTAMENTO DE TRABAJO SOCIAL
            ECONOMIA POLÍTICA
            AÑO 2026
            """.trimIndent(),
        )

        assertEquals("ECONOMIA POLÍTICA", extractor.extract(document).candidateTitle)
    }

    private fun documentWithCover(cover: String): RawAcademicDocument = RawAcademicDocument(
        fileName = "planificacion.docx",
        format = AcademicDocumentFormat.DOCX,
        pages = listOf(RawDocumentPage(pageNumber = 1, text = cover)),
        totalPages = 1,
        sha256Hex = "0".repeat(64),
        extractionMode = ExtractionMode.NATIVE_TEXT,
    )
}
