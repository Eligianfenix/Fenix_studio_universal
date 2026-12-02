/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 14:15:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/ingestion/CatedraMappingOverridesTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusPoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CatedraMappingOverridesTest {

    private fun assignment(
        hash: String,
        unit: Int?,
        point: String?,
        role: MaterialRoleType = MaterialRoleType.PRIMARY_DOCTRINE,
        suggestion: Boolean = false,
        pages: Int = 120,
    ) = MatchedDocumentAssignment(
        documentId = hash,
        originalFileName = "$hash.pdf",
        sha256Hash = hash,
        totalPages = pages,
        isScannedOnly = false,
        detectedAuthorCanonical = null,
        detectedTitle = "Documento $hash",
        assignedUnitNumber = unit,
        assignedPointOfficialCode = point,
        assignedMaterialType = role,
        matchedCitationId = "cita-$hash",
        targetPhysicalPageStart = 10,
        targetPhysicalPageEnd = 25,
        pageOffsetDelta = 3,
        combinedConfidenceScore = 0.81,
        matchJustification = "Coincidencia con cita",
        isSuggestion = suggestion,
    )

    private fun bundleWith(
        assignments: Map<String, List<MatchedDocumentAssignment>>,
        global: List<MatchedDocumentAssignment>,
    ): CatedraProposalBundle {
        val graph = SyllabusGraph(
            classroomId = "catedra-1",
            units = listOf(
                SyllabusUnit(
                    unitNumber = 1,
                    unitTitle = "Primera unidad",
                    points = listOf(
                        SyllabusPoint(
                            pointCode = "1.1",
                            officialTitle = "Punto uno",
                            primaryConcepts = emptyList(),
                            totalPropositions = 1,
                            lexicalEntropy = 0.0,
                        ),
                        SyllabusPoint(
                            pointCode = "1.2",
                            officialTitle = "Punto dos",
                            primaryConcepts = emptyList(),
                            totalPropositions = 1,
                            lexicalEntropy = 0.0,
                        ),
                    ),
                ),
                SyllabusUnit(
                    unitNumber = 2,
                    unitTitle = "Segunda unidad",
                    points = listOf(
                        SyllabusPoint(
                            pointCode = "2.1",
                            officialTitle = "Punto tres",
                            primaryConcepts = emptyList(),
                            totalPropositions = 1,
                            lexicalEntropy = 0.0,
                        ),
                    ),
                ),
            ),
        )
        val proposal = CatedraPreorderedMappingProposal(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            syllabusGraph = graph,
            assignmentsByPointCode = assignments,
            globalOrUnassignedDocuments = global,
        )
        return CatedraProposalBundle(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            graph = graph,
            citations = emptyList(),
            proposal = proposal,
            programSha256 = "rector",
            materials = emptyList(),
        )
    }

    @Test
    fun `moving a document between points removes it from the old point and marks it manual`() {
        val bundle = bundleWith(
            assignments = mapOf("1.1" to listOf(assignment("doc-a", 1, "1.1"))),
            global = emptyList(),
        )

        val moved = CatedraMappingOverrides.apply(
            bundle,
            mapOf("doc-a" to ManualPlacement("doc-a", unitNumber = 1, pointCode = "1.2")),
        )

        assertTrue(moved.proposal.assignmentsByPointCode["1.1"].isNullOrEmpty())
        val atTarget = moved.proposal.assignmentsByPointCode.getValue("1.2").single()
        assertEquals("doc-a", atTarget.sha256Hash)
        assertEquals(1, atTarget.assignedUnitNumber)
        assertEquals("1.2", atTarget.assignedPointOfficialCode)
        assertFalse(atTarget.isSuggestion)
        assertEquals(1.0, atTarget.combinedConfidenceScore)
        assertEquals(CatedraMappingOverrides.MANUAL_JUSTIFICATION, atTarget.matchJustification)
        assertEquals(1, atTarget.targetPhysicalPageStart)
        assertEquals(120, atTarget.targetPhysicalPageEnd)
    }

    @Test
    fun `unassigning moves the document to global without point or pages`() {
        val bundle = bundleWith(
            assignments = mapOf("1.1" to listOf(assignment("doc-a", 1, "1.1"))),
            global = emptyList(),
        )

        val moved = CatedraMappingOverrides.apply(
            bundle,
            mapOf("doc-a" to ManualPlacement("doc-a", unitNumber = null, pointCode = null)),
        )

        assertTrue(moved.proposal.assignmentsByPointCode.isEmpty())
        val global = moved.proposal.globalOrUnassignedDocuments.single()
        assertNull(global.assignedUnitNumber)
        assertNull(global.assignedPointOfficialCode)
        assertNull(global.targetPhysicalPageStart)
        assertNull(global.targetPhysicalPageEnd)
        assertEquals(1.0, global.combinedConfidenceScore)
    }

    @Test
    fun `moving to unit level uses the UNIDAD bucket`() {
        val bundle = bundleWith(
            assignments = mapOf("1.1" to listOf(assignment("doc-a", 1, "1.1"))),
            global = emptyList(),
        )

        val moved = CatedraMappingOverrides.apply(
            bundle,
            mapOf("doc-a" to ManualPlacement("doc-a", unitNumber = 2, pointCode = null)),
        )

        val atUnit = moved.proposal.assignmentsByPointCode.getValue("UNIDAD_2").single()
        assertEquals(2, atUnit.assignedUnitNumber)
        assertNull(atUnit.assignedPointOfficialCode)
    }

    @Test
    fun `the rector program cannot be moved`() {
        val rector = assignment("rector", null, null, role = MaterialRoleType.SYLLABUS_RECTOR)
        val bundle = bundleWith(assignments = emptyMap(), global = listOf(rector))

        val moved = CatedraMappingOverrides.apply(
            bundle,
            mapOf("rector" to ManualPlacement("rector", unitNumber = 1, pointCode = "1.1")),
        )

        assertTrue(moved.proposal.assignmentsByPointCode.isEmpty())
        assertEquals(
            MaterialRoleType.SYLLABUS_RECTOR,
            moved.proposal.globalOrUnassignedDocuments.single().assignedMaterialType,
        )
    }

    @Test
    fun `a global document can be assigned to a point`() {
        val bundle = bundleWith(
            assignments = emptyMap(),
            global = listOf(assignment("doc-b", null, null, suggestion = true)),
        )

        val moved = CatedraMappingOverrides.apply(
            bundle,
            mapOf("doc-b" to ManualPlacement("doc-b", unitNumber = 2, pointCode = "2.1")),
        )

        assertTrue(moved.proposal.globalOrUnassignedDocuments.isEmpty())
        val atPoint = moved.proposal.assignmentsByPointCode.getValue("2.1").single()
        assertFalse(atPoint.isSuggestion)
        assertEquals(CatedraMappingOverrides.MANUAL_JUSTIFICATION, atPoint.matchJustification)
    }

    @Test
    fun `empty placements return the same bundle instance`() {
        val bundle = bundleWith(assignments = emptyMap(), global = emptyList())

        assertSame(bundle, CatedraMappingOverrides.apply(bundle, emptyMap()))
    }

    @Test
    fun `unknown hashes are ignored instead of inventing documents`() {
        val bundle = bundleWith(
            assignments = mapOf("1.1" to listOf(assignment("doc-a", 1, "1.1"))),
            global = emptyList(),
        )

        val moved = CatedraMappingOverrides.apply(
            bundle,
            mapOf("fantasma" to ManualPlacement("fantasma", 1, "1.2")),
        )

        assertEquals(1, moved.proposal.totalDocuments)
        assertEquals("doc-a", moved.proposal.assignmentsByPointCode.getValue("1.1").single().sha256Hash)
    }
}
