/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: feature/processor/src/test/kotlin/com/fenix/studio/feature/processor/PreIngestionViewModelConcurrencyTest.kt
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class PreIngestionViewModelConcurrencyTest {

    @Test
    fun `build cancelled by onClearAll never publishes Ready`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = vm(buildDispatcher = StandardTestDispatcher(testScheduler))
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))

            vm.buildProposal("Materia", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            assertEquals(ProposalBuildState.Building, vm.proposalBuild.value)

            vm.onClearAll()
            advanceUntilIdle()

            assertEquals(ProposalBuildState.Idle, vm.proposalBuild.value)
            assertNull(vm.pendingProposal)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `builder throwing an exception emits Error and never hangs in Building`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = PreIngestionViewModel(
                engine = PreIngestionEngine(extractionEngine = DocumentExtractionEngine()),
                opener = FakeDocumentOpener(mapOf("file:///programa.txt" to programText().toByteArray())),
                proposalBuilder = CatedraProposalBuilder(
                    parseSyllabus = { _, _ -> throw IllegalStateException("boom del builder") },
                ),
                buildDispatcher = StandardTestDispatcher(testScheduler),
            )
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))

            vm.buildProposal("Materia", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            advanceUntilIdle()

            val state = vm.proposalBuild.value
            assertTrue(state is ProposalBuildState.Error, "estado real: $state")
            assertTrue((state as ProposalBuildState.Error).message.contains("boom del builder"))
            assertNull(vm.pendingProposal)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `double buildProposal publishes a single Ready for the latest generation`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = vm(buildDispatcher = StandardTestDispatcher(testScheduler))
            vm.scan(listOf(PickedDocument(uri = "file:///programa.txt", fileName = "programa.txt")))

            vm.buildProposal("Materia A", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            vm.buildProposal("Materia B", ClassroomModality.CATEDRA_PROGRAMA, 2026, null)
            advanceUntilIdle()

            val state = vm.proposalBuild.value
            assertTrue(state is ProposalBuildState.Ready, "estado real: $state")
            assertEquals("Materia B", (state as ProposalBuildState.Ready).bundle.subjectTitle)
            assertEquals("Materia B", vm.pendingProposal?.subjectTitle)
            assertEquals(2, vm.currentProposalGeneration)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun vm(buildDispatcher: CoroutineDispatcher): PreIngestionViewModel = PreIngestionViewModel(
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
        buildDispatcher = buildDispatcher,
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
