/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: feature/processor/src/test/kotlin/com/fenix/studio/feature/processor/PreIngestionViewModelProposalTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.database.model.ClassroomModality
import com.fenix.studio.core.document.ingestion.CatedraProposalBuilder
import com.fenix.studio.core.document.ingestion.DocumentExtractionEngine
import com.fenix.studio.core.document.ingestion.DocumentSource
import com.fenix.studio.core.document.ingestion.PreIngestionEngine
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class PreIngestionViewModelProposalTest {

    @Test
    fun `buildProposal emits Ready with a bundle when the builder succeeds`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = proposalVm(
                files = mapOf("file:///programa.txt" to programText().toByteArray()),
                builder = CatedraProposalBuilder(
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
                dispatcher = StandardTestDispatcher(testScheduler),
            )
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))

            vm.buildProposal("Materia", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            advanceUntilIdle()

            val state = vm.proposalBuild.value
            assertTrue(state is ProposalBuildState.Ready, "estado real: $state")
            val bundle = (state as ProposalBuildState.Ready).bundle
            assertEquals("Materia", bundle.subjectTitle)
            assertEquals(1, bundle.materials.size)
            assertNotNull(vm.pendingProposal)
            assertNull(vm.proposalError)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `buildProposal emits Error when the builder fails`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = proposalVm(
                files = mapOf("file:///programa.txt" to programText().toByteArray()),
                builder = CatedraProposalBuilder(
                    parseSyllabus = { _, classroomId ->
                        ParsedSyllabusResult(
                            syllabusGraph = SyllabusGraph(classroomId = classroomId, units = emptyList()),
                            citationsInventory = emptyList(),
                        )
                    },
                ),
                dispatcher = StandardTestDispatcher(testScheduler),
            )
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))

            vm.buildProposal("Materia", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            advanceUntilIdle()

            val state = vm.proposalBuild.value
            assertTrue(state is ProposalBuildState.Error, "estado real: $state")
            assertTrue((state as ProposalBuildState.Error).message.contains("programa analítico"))
            assertNull(vm.pendingProposal)
            assertNotNull(vm.proposalError)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun proposalVm(
        files: Map<String, ByteArray?>,
        builder: CatedraProposalBuilder,
        dispatcher: CoroutineDispatcher,
    ): PreIngestionViewModel = PreIngestionViewModel(
        engine = PreIngestionEngine(extractionEngine = DocumentExtractionEngine()),
        opener = FakeDocumentOpener(files),
        proposalBuilder = builder,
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
