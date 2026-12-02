/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: feature/processor/src/test/kotlin/com/fenix/studio/feature/processor/PreIngestionViewModelPersistTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.database.model.ClassroomModality
import com.fenix.studio.core.document.ingestion.CatedraProposalBuilder
import com.fenix.studio.core.document.ingestion.DocumentExtractionEngine
import com.fenix.studio.core.document.ingestion.DocumentSource
import com.fenix.studio.core.document.ingestion.PreIngestionEngine
import com.fenix.studio.core.document.persistence.CatedraPersistenceRequest
import com.fenix.studio.core.document.persistence.CatedraPersistenceSummary
import com.fenix.studio.core.document.syllabus.ParsedSyllabusResult
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusPoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class PreIngestionViewModelPersistTest {

    @Test
    fun `confirmProposal builds the request from the bundle and emits Saved`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var captured: CatedraPersistenceRequest? = null
            val vm = persistVm(dispatcher = StandardTestDispatcher(testScheduler)) { request ->
                captured = request
                Result.success(
                    CatedraPersistenceSummary(
                        catedraId = request.catedraId,
                        units = 1,
                        points = 1,
                        syntheticSubpoints = 0,
                        materials = request.materials.size,
                        pointCrossRefs = 0,
                    ),
                )
            }
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))
            vm.buildProposal("Materia", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            advanceUntilIdle()

            assertTrue(vm.pendingProposal != null, "debe haber propuesta para confirmar")
            vm.confirmProposal()
            advanceUntilIdle()

            val state = vm.persistState.value
            assertTrue(state is PersistState.Saved, "estado real: $state")
            val request = checkNotNull(captured)
            assertEquals("Materia", request.subjectTitle)
            assertEquals(ClassroomModality.CATEDRA_PROGRAMA, request.modality)
            assertEquals(2026, request.programaYear)
            assertNull(request.instruccionesPrompt)
            assertEquals(1, request.materials.size)
            assertEquals("file:///programa.txt", request.materials.single().localUri)
            assertNull(request.materials.single().assignment, "el caso de uso resuelve por hash")
            assertEquals(
                vm.pendingProposal!!.materials.single().document.sha256Hex,
                request.materials.single().document.sha256Hex,
            )
            assertEquals(vm.pendingProposal!!.graph, request.graph)
            assertEquals(vm.pendingProposal!!.proposal, request.proposal)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `confirmProposal emits Error when persistence fails`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = persistVm(dispatcher = StandardTestDispatcher(testScheduler)) { Result.failure(IllegalStateException("disco lleno")) }
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))
            vm.buildProposal("Materia", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            advanceUntilIdle()

            vm.confirmProposal()
            advanceUntilIdle()

            val state = vm.persistState.value
            assertTrue(state is PersistState.Error, "estado real: $state")
            assertTrue((state as PersistState.Error).message.contains("disco lleno"))
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `confirmProposal without a pending proposal emits Error`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = persistVm(dispatcher = StandardTestDispatcher(testScheduler)) { Result.success(summaryOf(it)) }
            vm.confirmProposal()
            advanceUntilIdle()

            val state = vm.persistState.value
            assertTrue(state is PersistState.Error, "estado real: $state")
            assertTrue((state as PersistState.Error).message.contains("propuesta"))
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `guided project carries instruccionesPrompt into the request`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var captured: CatedraPersistenceRequest? = null
            val vm = persistVm(dispatcher = StandardTestDispatcher(testScheduler)) { request ->
                captured = request
                Result.success(summaryOf(request))
            }
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))
            vm.buildProposal(
                subjectTitle = "Tesina",
                modality = ClassroomModality.PROYECTO_GUIADO,
                programaYear = null,
                instruccionesPrompt = "Desarrollá una investigación sobre acceso a la justicia.",
            )
            advanceUntilIdle()
            vm.confirmProposal()
            advanceUntilIdle()

            val request = checkNotNull(captured)
            assertEquals(ClassroomModality.PROYECTO_GUIADO, request.modality)
            assertNull(request.programaYear)
            assertEquals(
                "Desarrollá una investigación sobre acceso a la justicia.",
                request.instruccionesPrompt,
            )
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun summaryOf(request: CatedraPersistenceRequest): CatedraPersistenceSummary =
        CatedraPersistenceSummary(
            catedraId = request.catedraId,
            units = request.graph.units.size,
            points = 0,
            syntheticSubpoints = 0,
            materials = request.materials.size,
            pointCrossRefs = 0,
        )

    private fun persistVm(
        dispatcher: CoroutineDispatcher,
        persist: suspend (CatedraPersistenceRequest) -> Result<CatedraPersistenceSummary>,
    ): PreIngestionViewModel = PreIngestionViewModel(
        engine = PreIngestionEngine(extractionEngine = DocumentExtractionEngine()),
        opener = FakeDocumentOpener(mapOf("file:///programa.txt" to programText().toByteArray())),
        proposalBuilder = CatedraProposalBuilder(
            parseSyllabus = { _, classroomId ->
                ParsedSyllabusResult(
                    syllabusGraph = SyllabusGraph(
                        classroomId = classroomId,
                        units = listOf(
                            SyllabusUnit(
                                unitNumber = 1,
                                unitTitle = "Unidad 1",
                                points = listOf(
                                    SyllabusPoint(
                                        pointCode = "1.1",
                                        officialTitle = "Contenido",
                                        primaryConcepts = emptyList(),
                                        totalPropositions = 1,
                                        lexicalEntropy = 0.5,
                                    ),
                                ),
                            ),
                        ),
                    ),
                    citationsInventory = emptyList(),
                )
            },
        ),
        persistCatedra = persist,
        buildDispatcher = dispatcher,
    )

    private fun programText(): String = buildString {
        repeat(30) { index ->
            append("Unidad ")
            append(index + 1)
            append(": contenido académico de prueba con densidad suficiente para la pre-ingesta.\n")
        }
    }

    private class FakeDocumentOpener(
        private val files: Map<String, ByteArray?>,
    ) : DocumentOpener {

        override fun describe(uri: String): PickedDocument = PickedDocument(
            uri = uri,
            fileName = uri.substringAfterLast('/'),
            sizeBytes = files[uri]?.size?.toLong(),
            mimeType = "text/plain",
        )

        override fun open(picked: PickedDocument): DocumentSource? {
            val bytes = files[picked.uri] ?: return null
            return DocumentSource(
                fileName = picked.fileName,
                mimeType = picked.mimeType,
                sizeBytes = bytes.size.toLong(),
                streamProvider = { ByteArrayInputStream(bytes) },
            )
        }
    }
}
