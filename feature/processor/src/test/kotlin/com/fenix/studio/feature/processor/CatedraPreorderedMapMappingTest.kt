/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: feature/processor/src/test/kotlin/com/fenix/studio/feature/processor/CatedraPreorderedMapMappingTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.ingestion.CatedraMaterialDocument
import com.fenix.studio.core.document.ingestion.CatedraPreorderedMappingProposal
import com.fenix.studio.core.document.ingestion.CatedraProposalBundle
import com.fenix.studio.core.document.ingestion.MatchedDocumentAssignment
import com.fenix.studio.core.document.matching.SyllabusCitationEntry
import com.fenix.studio.domain.protocolv3.curriculum.ConceptDescriptor
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusPoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CatedraPreorderedMapMappingTest {

    @Test
    fun `groups assigned documents by unit and point and separates strong from suggestions`() {
        val bundle = bundle(
            graph = graph(
                SyllabusUnit(
                    unitNumber = 1,
                    unitTitle = "Unidad 1",
                    points = listOf(
                        point("1.1", "Punto 1.1"),
                        point("1.2", "Punto 1.2"),
                    ),
                ),
            ),
            proposal = CatedraPreorderedMappingProposal(
                catedraId = "cat-1",
                subjectTitle = "Materia",
                assignmentsByPointCode = mapOf(
                    "1.1" to listOf(assignment("hash-a", "a.pdf", MaterialRoleType.PRIMARY_DOCTRINE, isSuggestion = false)),
                    "1.2" to listOf(assignment("hash-b", "b.pdf", MaterialRoleType.PRIMARY_DOCTRINE, isSuggestion = true)),
                ),
                globalOrUnassignedDocuments = listOf(
                    assignment("hash-program", "programa.pdf", MaterialRoleType.SYLLABUS_RECTOR, isSuggestion = false),
                ),
            ),
            programSha256 = "hash-program",
        )

        val ui = buildCatedraPreorderedMapUi(bundle)

        assertEquals("Materia", ui.subjectTitle)
        assertEquals(1, ui.assignedCount)
        assertEquals(1, ui.suggestionCount)
        assertEquals(1, ui.globalCount)
        assertEquals("Programa rector", ui.programDocument?.roleLabel)
        assertEquals("hash-program", ui.programDocument?.sha256Hash)
        assertTrue(ui.globalDocuments.isEmpty(), "solo el programa está en globales")

        val unit = ui.units.single()
        assertEquals(1, unit.unitNumber)
        assertEquals(2, unit.points.size)
        assertEquals("1.1 contenido completo", unit.points[0].declaredContent)
        assertEquals("a.pdf", unit.points[0].documents.single().fileName)
        assertEquals(false, unit.points[0].documents.single().isSuggestion)
        assertEquals("b.pdf", unit.points[1].documents.single().fileName)
        assertEquals(true, unit.points[1].documents.single().isSuggestion)
    }

    @Test
    fun `unit-level assignments without point code are attached to their unit`() {
        val bundle = bundle(
            graph = graph(
                SyllabusUnit(
                    unitNumber = 2,
                    unitTitle = "Unidad 2",
                    points = listOf(point("2.1", "Punto 2.1")),
                ),
            ),
            proposal = CatedraPreorderedMappingProposal(
                catedraId = "cat-1",
                subjectTitle = "Materia",
                assignmentsByPointCode = mapOf(
                    "UNIDAD_2" to listOf(assignment("hash-c", "c.pdf", MaterialRoleType.PRIMARY_DOCTRINE, isSuggestion = true)),
                ),
                globalOrUnassignedDocuments = listOf(
                    assignment("hash-program", "programa.pdf", MaterialRoleType.SYLLABUS_RECTOR, isSuggestion = false),
                ),
            ),
            programSha256 = "hash-program",
        )

        val ui = buildCatedraPreorderedMapUi(bundle)

        val unit = ui.units.single()
        assertEquals(2, unit.unitNumber)
        assertTrue(unit.points.single().documents.isEmpty())
        assertEquals("c.pdf", unit.unitLevelDocuments.single().fileName)
        assertEquals(1, ui.suggestionCount)
        assertEquals(0, ui.assignedCount)
    }

    @Test
    fun `bundle without global documents yields null program and empty global card`() {
        val bundle = bundle(
            graph = graph(
                SyllabusUnit(
                    unitNumber = 1,
                    unitTitle = "Unidad 1",
                    points = listOf(point("1.1", "Punto 1.1")),
                ),
            ),
            proposal = CatedraPreorderedMappingProposal(
                catedraId = "cat-1",
                subjectTitle = "Materia",
                assignmentsByPointCode = mapOf(
                    "1.1" to listOf(assignment("hash-a", "a.pdf", MaterialRoleType.PRIMARY_DOCTRINE, isSuggestion = false)),
                ),
                globalOrUnassignedDocuments = emptyList(),
            ),
            programSha256 = "hash-a",
        )

        val ui = buildCatedraPreorderedMapUi(bundle)

        assertNull(ui.programDocument)
        assertEquals(0, ui.globalCount)
        assertTrue(ui.globalDocuments.isEmpty())
        assertEquals(1, ui.assignedCount)
    }

    @Test
    fun `document fields map title author pages and score`() {
        val bundle = bundle(
            graph = graph(
                SyllabusUnit(
                    unitNumber = 1,
                    unitTitle = "Unidad 1",
                    points = listOf(point("1.1", "Punto 1.1")),
                ),
            ),
            proposal = CatedraPreorderedMappingProposal(
                catedraId = "cat-1",
                subjectTitle = "Materia",
                assignmentsByPointCode = mapOf(
                    "1.1" to listOf(
                        assignment(
                            sha = "hash-a",
                            fileName = "aquin.pdf",
                            role = MaterialRoleType.PRIMARY_DOCTRINE,
                            isSuggestion = false,
                            score = 0.87,
                            totalPages = 30,
                        ),
                    ),
                ),
                globalOrUnassignedDocuments = listOf(
                    assignment("hash-program", "programa.pdf", MaterialRoleType.SYLLABUS_RECTOR, isSuggestion = false),
                ),
            ),
            programSha256 = "hash-program",
        )

        val document = buildCatedraPreorderedMapUi(bundle).units.single().points.single().documents.single()

        assertEquals("aquin.pdf", document.fileName)
        assertEquals("Título detectado", document.title)
        assertEquals(30, document.totalPages)
        assertEquals(87, document.scorePercent)
        assertEquals("Doctrina principal", document.roleLabel)
    }

    private fun bundle(
        graph: SyllabusGraph,
        proposal: CatedraPreorderedMappingProposal,
        programSha256: String,
    ): CatedraProposalBundle = CatedraProposalBundle(
        catedraId = "cat-1",
        subjectTitle = proposal.subjectTitle,
        graph = graph,
        citations = emptyList<SyllabusCitationEntry>(),
        proposal = proposal,
        programSha256 = programSha256,
        materials = emptyList<CatedraMaterialDocument>(),
    )

    private fun graph(vararg units: SyllabusUnit) = SyllabusGraph("cat-1", units.toList())

    private fun point(code: String, title: String) = SyllabusPoint(
        pointCode = code,
        officialTitle = title,
        primaryConcepts = listOf(ConceptDescriptor("c", "concepto")),
        totalPropositions = 1,
        lexicalEntropy = 0.5,
        declaredContent = "$code contenido completo",
    )

    private fun assignment(
        sha: String,
        fileName: String,
        role: MaterialRoleType,
        isSuggestion: Boolean,
        score: Double = 0.9,
        totalPages: Int = 10,
    ): MatchedDocumentAssignment = MatchedDocumentAssignment(
        documentId = sha,
        originalFileName = fileName,
        sha256Hash = sha,
        totalPages = totalPages,
        isScannedOnly = false,
        detectedAuthorCanonical = null,
        detectedTitle = "Título detectado",
        assignedUnitNumber = null,
        assignedPointOfficialCode = null,
        assignedMaterialType = role,
        matchedCitationId = null,
        targetPhysicalPageStart = 1,
        targetPhysicalPageEnd = totalPages,
        pageOffsetDelta = 0,
        combinedConfidenceScore = score,
        matchJustification = "test",
        isSuggestion = isSuggestion,
    )
}
