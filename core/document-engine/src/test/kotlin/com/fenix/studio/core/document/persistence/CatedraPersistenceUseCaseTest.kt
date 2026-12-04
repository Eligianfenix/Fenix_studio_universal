/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/persistence/CatedraPersistenceUseCaseTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.persistence

import com.fenix.studio.core.database.model.ClassroomModality
import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.ingestion.AcademicDocumentFormat
import com.fenix.studio.core.document.ingestion.CatedraPreorderedMappingProposal
import com.fenix.studio.core.document.ingestion.ExtractionMode
import com.fenix.studio.core.document.ingestion.MatchedDocumentAssignment
import com.fenix.studio.core.document.ingestion.RawAcademicDocument
import com.fenix.studio.core.document.ingestion.RawDocumentPage
import com.fenix.studio.domain.protocolv3.curriculum.ConceptDescriptor
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusPoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusSubpoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusUnit
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CatedraPersistenceUseCaseTest {

    private val sink = RecordingSink()
    private val useCase = CatedraPersistenceUseCase(sink, clock = { CLOCK })

    @Test
    fun `maps classroom with normalized title and stable sim hash`() {
        val command = useCase.buildCommand(request(emptyList()))

        val classroom = command.classroom
        assertEquals("cat-1", classroom.catedraId)
        assertEquals("Trabajo Social I", classroom.displayTitle)
        assertEquals("trabajo social i", classroom.normalizedTitle)
        assertEquals(ClassroomModality.CATEDRA_PROGRAMA, classroom.modality)
        assertEquals(2026, classroom.programaYear)
        assertEquals(CLOCK, classroom.createdAtEpochMs)
        assertEquals(CLOCK, classroom.updatedAtEpochMs)
    }

    @Test
    fun `maps units points and synthetic subpoints with stable ids`() {
        val command = useCase.buildCommand(request(emptyList()))

        assertEquals(listOf("cat-1_u1", "cat-1_u2"), command.units.map { it.unitId })

        val parents = command.points.filter { !it.isSyntheticDensitySubpoint }
        val subpoints = command.points.filter { it.isSyntheticDensitySubpoint }

        assertEquals(listOf("cat-1_u1_p1.1", "cat-1_u1_p1.2", "cat-1_u2_p2.1"), parents.map { it.pointId })
        assertEquals(1, subpoints.size)
        val sub = subpoints.single()
        assertEquals("cat-1_u1_p1.1_s1.1.a", sub.pointId)
        assertEquals("cat-1_u1_p1.1", sub.parentPointId)
        assertEquals("1.1.a", sub.pointCode)
        assertEquals("Subpunto 1.1.a", sub.pointTitle)
        assertTrue(sub.isSyntheticDensitySubpoint)

        // El contenido oficial completo se persiste; si falta, cae al título corto.
        assertEquals("Punto 1.1: contenido completo declarado.", parents[0].pointContent)
        assertEquals("Punto 1.2", parents[1].pointContent)
    }

    @Test
    fun `global and unassigned materials persist without point cross refs`() {
        val materials = listOf(
            MaterialPersistenceInput(
                localUri = "file:///global.pdf",
                document = documentOf("global.pdf", "hash-global", 5),
                assignment = assignment(
                    sha256 = "hash-global",
                    fileName = "global.pdf",
                    unitNumber = null,
                    pointCode = null,
                    role = MaterialRoleType.COMPLEMENTARY_SUPPORT,
                    score = 0.72,
                    totalPages = 5,
                ),
            ),
        )

        val command = useCase.buildCommand(request(materials))

        assertEquals(1, command.materials.size)
        assertEquals("hash-global", command.materials.single().materialId)
        assertEquals(MaterialRoleType.COMPLEMENTARY_SUPPORT, command.materials.single().roleType)
        assertEquals("file:///global.pdf", command.materials.single().localUri)
        assertTrue(command.pointCrossRefs.isEmpty())
    }

    @Test
    fun `assigned materials produce cross refs with pages and score`() {
        val materials = listOf(
            MaterialPersistenceInput(
                localUri = "file:///aquin.pdf",
                document = documentOf("aquin.pdf", "hash-aquin", 30),
                assignment = assignment(
                    sha256 = "hash-aquin",
                    fileName = "aquin.pdf",
                    unitNumber = 1,
                    pointCode = "1.1",
                    role = MaterialRoleType.PRIMARY_DOCTRINE,
                    pageStart = 7,
                    pageEnd = 24,
                    score = 0.88,
                    totalPages = 30,
                ),
            ),
        )

        val command = useCase.buildCommand(request(materials))

        val crossRef = command.pointCrossRefs.single()
        assertEquals("cat-1_u1_p1.1", crossRef.pointId)
        assertEquals("hash-aquin", crossRef.materialId)
        assertEquals(7, crossRef.startPage)
        assertEquals(24, crossRef.endPage)
        assertEquals(0.88f, crossRef.matchScore, 0.0001f)
    }

    @Test
    fun `assignment is resolved from the proposal when not passed explicitly`() {
        val proposal = CatedraPreorderedMappingProposal(
            catedraId = "cat-1",
            subjectTitle = "Trabajo Social I",
            assignmentsByPointCode = mapOf(
                "1.2" to listOf(
                    assignment("hash-b", "b.pdf", 1, "1.2", pageStart = 3, pageEnd = 5, score = 0.66),
                ),
            ),
        )

        val request = request(
            materials = listOf(
                MaterialPersistenceInput("file:///b.pdf", documentOf("b.pdf", "hash-b", 10)),
            ),
        ).copy(proposal = proposal)

        val command = useCase.buildCommand(request)

        assertEquals("cat-1_u1_p1.2", command.pointCrossRefs.single().pointId)
        assertEquals(MaterialRoleType.PRIMARY_DOCTRINE, command.materials.single().roleType)
    }

    @Test
    fun `ids are stable and the command is idempotent across repeated builds`() {
        val materials = listOf(
            MaterialPersistenceInput(
                "file:///a.pdf",
                documentOf("a.pdf", "hash-a", 3),
                assignment("hash-a", "a.pdf", 1, "1.1", pageStart = 7, pageEnd = 24, score = 0.88),
            ),
        )

        val first = useCase.buildCommand(request(materials))
        val second = useCase.buildCommand(request(materials))

        assertEquals(first, second)
    }

    @Test
    fun `duplicate sha256 documents are persisted once`() {
        val materials = listOf(
            MaterialPersistenceInput("file:///a.pdf", documentOf("a.pdf", "hash-dup", 3)),
            MaterialPersistenceInput("file:///a-copia.pdf", documentOf("a (copia).pdf", "hash-dup", 3)),
        )

        val command = useCase.buildCommand(request(materials))

        assertEquals(1, command.materials.size)
        assertEquals("hash-dup", command.materials.single().materialId)
    }

    @Test
    fun `invoke persists once and returns summary counts`() = runTest {
        val materials = listOf(
            MaterialPersistenceInput(
                "file:///a.pdf",
                documentOf("a.pdf", "hash-a", 30),
                assignment("hash-a", "a.pdf", 1, "1.1", pageStart = 7, pageEnd = 24, score = 0.88, totalPages = 30),
            ),
            MaterialPersistenceInput(
                "file:///global.pdf",
                documentOf("global.pdf", "hash-global", 5),
                assignment("hash-global", "global.pdf", null, null, role = MaterialRoleType.COMPLEMENTARY_SUPPORT, totalPages = 5),
            ),
        )

        val summary = useCase(request(materials)).getOrThrow()

        assertEquals(2, summary.units)
        assertEquals(3, summary.points)
        assertEquals(1, summary.syntheticSubpoints)
        assertEquals(2, summary.materials)
        assertEquals(1, summary.pointCrossRefs)
        assertEquals(1, sink.commands.size)
    }

    @Test
    fun `guided projects persist their instructions prompt`() {
        val guided = request(emptyList()).copy(
            modality = ClassroomModality.PROYECTO_GUIADO,
            programaYear = null,
            instruccionesPrompt = "Desarrollá un proyecto de intervención social",
        )

        val command = useCase.buildCommand(guided)

        assertEquals(ClassroomModality.PROYECTO_GUIADO, command.classroom.modality)
        assertEquals("Desarrollá un proyecto de intervención social", command.classroom.instruccionesPrompt)
    }

    @Test
    fun `blank local uri fails with a typed error and persists nothing`() = runTest {
        val materials = listOf(
            MaterialPersistenceInput(
                localUri = "   ",
                document = documentOf("a.pdf", "hash-a", 3),
                assignment = assignment("hash-a", "a.pdf", 1, "1.1"),
            ),
        )

        val result = useCase(request(materials))

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is BlankMaterialUriException)
        assertTrue(error!!.message!!.contains("a.pdf"))
        assertTrue(sink.commands.isEmpty())
    }

    private fun request(materials: List<MaterialPersistenceInput>) = CatedraPersistenceRequest(
        catedraId = "cat-1",
        subjectTitle = "Trabajo Social I",
        modality = ClassroomModality.CATEDRA_PROGRAMA,
        programaYear = 2026,
        graph = graph(),
        proposal = CatedraPreorderedMappingProposal(catedraId = "cat-1", subjectTitle = "Trabajo Social I"),
        materials = materials,
    )

    private fun graph() = SyllabusGraph(
        classroomId = "cat-1",
        units = listOf(
            SyllabusUnit(
                unitNumber = 1,
                unitTitle = "Unidad 1",
                points = listOf(
                    SyllabusPoint(
                        pointCode = "1.1",
                        officialTitle = "Punto 1.1",
                        primaryConcepts = listOf(ConceptDescriptor("c1", "concepto uno")),
                        totalPropositions = 2,
                        lexicalEntropy = 0.5,
                        declaredContent = "Punto 1.1: contenido completo declarado.",
                        syntheticSubpoints = listOf(
                            SyllabusSubpoint(
                                subpointCode = "1.1.a",
                                displayCodeWithStar = "1.1.a ✦",
                                parentPointCode = "1.1",
                                title = "Subpunto 1.1.a",
                                assignedConcepts = emptyList(),
                                computedDensityScore = 0.65,
                            ),
                        ),
                    ),
                    SyllabusPoint(
                        pointCode = "1.2",
                        officialTitle = "Punto 1.2",
                        primaryConcepts = emptyList(),
                        totalPropositions = 1,
                        lexicalEntropy = 0.5,
                    ),
                ),
            ),
            SyllabusUnit(
                unitNumber = 2,
                unitTitle = "Unidad 2",
                points = listOf(
                    SyllabusPoint(
                        pointCode = "2.1",
                        officialTitle = "Punto 2.1",
                        primaryConcepts = emptyList(),
                        totalPropositions = 1,
                        lexicalEntropy = 0.5,
                    ),
                ),
            ),
        ),
    )

    private fun documentOf(
        fileName: String,
        sha256: String,
        pages: Int,
    ): RawAcademicDocument = RawAcademicDocument(
        fileName = fileName,
        format = AcademicDocumentFormat.PDF,
        pages = (1..pages).map { RawDocumentPage(it, "Contenido $it") },
        totalPages = pages,
        sha256Hex = sha256,
        extractionMode = ExtractionMode.NATIVE_TEXT,
        isScannedOnly = false,
    )

    private fun assignment(
        sha256: String,
        fileName: String,
        unitNumber: Int?,
        pointCode: String?,
        role: MaterialRoleType = MaterialRoleType.PRIMARY_DOCTRINE,
        pageStart: Int? = null,
        pageEnd: Int? = null,
        score: Double = 1.0,
        totalPages: Int = 3,
    ): MatchedDocumentAssignment = MatchedDocumentAssignment(
        documentId = sha256,
        originalFileName = fileName,
        sha256Hash = sha256,
        totalPages = totalPages,
        isScannedOnly = false,
        detectedAuthorCanonical = null,
        detectedTitle = "Título detectado",
        assignedUnitNumber = unitNumber,
        assignedPointOfficialCode = pointCode,
        assignedMaterialType = role,
        matchedCitationId = null,
        targetPhysicalPageStart = pageStart,
        targetPhysicalPageEnd = pageEnd,
        pageOffsetDelta = 0,
        combinedConfidenceScore = score,
        matchJustification = "test",
    )

    private class RecordingSink : CatedraPersistenceSink {
        val commands = mutableListOf<CatedraPersistenceCommand>()

        override suspend fun persist(command: CatedraPersistenceCommand) {
            commands += command
        }
    }

    private companion object {
        const val CLOCK = 1_700_000_000_000L
    }
}
