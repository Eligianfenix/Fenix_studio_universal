/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/ingestion/CatedraProposalBuilderTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import com.fenix.studio.core.database.model.MaterialRoleType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CatedraProposalBuilderTest {

    @Test
    fun `rejects an unrelated text with uppercase subtitles and no citations as the program`() {
        // Un texto ajeno con subtítulos en MAYÚSCULAS genera una única unidad implícita
        // (sin contenedores explícitos) y cero citas: no es evidencia curricular.
        val unrelated = material(
            uri = "file:///apunte.pdf",
            fileName = "apunte de la catedra.pdf",
            pages = listOf(
                "CONCEPTOS FUNDAMENTALES\nDefiniciones básicas y propiedades estructurales",
                "APLICACIONES PRÁCTICAS\nCasos de estudio y ejemplos resueltos",
                "MÉTODOS DE ANÁLISIS\nTécnicas cuantitativas y cualitativas",
            ),
        )

        val result = CatedraProposalBuilder().build("catedra-1", "Materia", listOf(unrelated))

        assertTrue(result.isFailure)
        assertFalse(result.exceptionOrNull()?.message.isNullOrBlank())
        assertTrue(result.exceptionOrNull()!!.message!!.contains("programa analítico"))
    }

    @Test
    fun `chooses a 10-page explicit program and forces it to SYLLABUS_RECTOR in global`() {
        val program = material(
            uri = "file:///programa10.pdf",
            fileName = "Programa Analítico 2026.pdf",
            pages = buildList {
                add("PROGRAMA ANALÍTICO\nTrabajo Social I\nUNIDAD 1: Intervención Social\n1.1 La intervención profesional")
                add("UNIDAD 2: Políticas Públicas\n2.1 Marco normativo")
                add("UNIDAD 3: Cierre\n3.1 Integración")
                repeat(7) { add("Contenido de cierre $it.") }
            },
        )

        val bundle = CatedraProposalBuilder()
            .build("catedra-1", "Trabajo Social I", listOf(program))
            .getOrThrow()

        assertEquals(program.document.sha256Hex, bundle.programSha256)
        assertEquals(3, bundle.graph.units.size)

        val rector = bundle.proposal.globalOrUnassignedDocuments
            .first { it.sha256Hash == program.document.sha256Hex }
        assertEquals(MaterialRoleType.SYLLABUS_RECTOR, rector.assignedMaterialType)
        assertEquals(1.0, rector.combinedConfidenceScore, 0.0001)
        assertEquals("Programa oficial seleccionado", rector.matchJustification)
        assertTrue(
            bundle.proposal.assignmentsByPointCode.values.flatten()
                .none { it.sha256Hash == program.document.sha256Hex },
        )
    }

    @Test
    fun `a 26-page program still becomes SYLLABUS_RECTOR alongside the other materials`() {
        val program = material(
            uri = "file:///programa.pdf",
            fileName = "programa.pdf",
            pages = buildList {
                add(
                    "PROGRAMA ANALÍTICO\nTrabajo Social I\n" +
                        "UNIDAD 1: Intervención Social\n" +
                        "1.1 La intervención profesional\n" +
                        "Bibliografía de la unidad:\n" +
                        "- Carballeda, A. (2010). La intervención en lo social.",
                )
                add("UNIDAD 2: Políticas Públicas\n2.1 Marco normativo")
                add("UNIDAD 3: Cierre\n3.1 Integración")
                repeat(23) { add("Contenido de cierre $it.") }
            },
        )
        val apunte = material(
            uri = "file:///apunte.pdf",
            fileName = "apunte intervencion social.pdf",
            pages = listOf("La intervención en lo social y sus desafíos profesionales"),
        )
        val clase = material(
            uri = "file:///clase.pptx",
            fileName = "clase 4.pptx",
            pages = listOf("Clase 4: políticas sociales"),
        )

        val bundle = CatedraProposalBuilder()
            .build("catedra-1", "Trabajo Social I", listOf(apunte, clase, program))
            .getOrThrow()

        assertEquals(3, bundle.graph.units.size)
        assertEquals("catedra-1", bundle.graph.classroomId)
        assertEquals(program.document.sha256Hex, bundle.programSha256)
        assertEquals(1, bundle.citations.size)
        assertEquals(3, bundle.proposal.totalDocuments)

        val rector = bundle.proposal.globalOrUnassignedDocuments
            .first { it.sha256Hash == program.document.sha256Hex }
        assertEquals(MaterialRoleType.SYLLABUS_RECTOR, rector.assignedMaterialType)
        assertEquals("Programa oficial seleccionado", rector.matchJustification)
    }

    @Test
    fun `chooses the program with more units when several documents look like programs`() {
        val twoUnits = material(
            uri = "file:///p2.pdf",
            fileName = "programa corto.pdf",
            pages = listOf("UNIDAD 1: A\n1.1 x", "UNIDAD 2: B\n2.1 y"),
        )
        val threeUnits = material(
            uri = "file:///p3.pdf",
            fileName = "programa largo.pdf",
            pages = listOf("UNIDAD 1: A\n1.1 x", "UNIDAD 2: B\n2.1 y", "UNIDAD 3: C\n3.1 z"),
        )

        val bundle = CatedraProposalBuilder()
            .build("catedra-1", "Materia", listOf(twoUnits, threeUnits))
            .getOrThrow()

        assertEquals(threeUnits.document.sha256Hex, bundle.programSha256)
        assertEquals(3, bundle.graph.units.size)
    }

    @Test
    fun `breaks the tie by citation count when unit counts match`() {
        // Desempate documentado: a igual número de unidades, gana el de más citas.
        val withoutCitations = material(
            uri = "file:///p-nocite.pdf",
            fileName = "programa sin citas.pdf",
            pages = listOf("UNIDAD 1: A\n1.1 x", "UNIDAD 2: B\n2.1 y"),
        )
        val withCitations = material(
            uri = "file:///p-cite.pdf",
            fileName = "programa con citas.pdf",
            pages = listOf(
                "UNIDAD 1: A\n1.1 x\nBibliografía:\n- Carballeda, A. (2010). La intervención.",
                "UNIDAD 2: B\n2.1 y",
            ),
        )

        val bundle = CatedraProposalBuilder()
            .build("catedra-1", "Materia", listOf(withoutCitations, withCitations))
            .getOrThrow()

        assertEquals(withCitations.document.sha256Hex, bundle.programSha256)
        assertEquals(2, bundle.graph.units.size)
        assertTrue(bundle.citations.isNotEmpty())
    }

    private fun material(uri: String, fileName: String, pages: List<String>): CatedraMaterialDocument =
        CatedraMaterialDocument(
            localUri = uri,
            document = RawAcademicDocument(
                fileName = fileName,
                format = AcademicDocumentFormat.PDF,
                pages = pages.mapIndexed { index, text -> RawDocumentPage(index + 1, text) },
                totalPages = pages.size,
                sha256Hex = fileName.hashCode().toString().padStart(64, '0').takeLast(64),
                extractionMode = ExtractionMode.NATIVE_TEXT,
                isScannedOnly = false,
            ),
        )
}
