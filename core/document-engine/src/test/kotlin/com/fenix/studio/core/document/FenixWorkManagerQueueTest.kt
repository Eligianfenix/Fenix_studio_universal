/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/FenixWorkManagerQueueTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document

import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import com.fenix.studio.core.database.dao.ProtocolBlockAndCheckpointDao
import com.fenix.studio.core.database.entity.FsrsCardStateEntity
import com.fenix.studio.core.database.entity.ProcessingCheckpointEntity
import com.fenix.studio.core.database.entity.ProtocolBlockEntity
import com.fenix.studio.core.database.model.EpistemicStateDb
import com.fenix.studio.core.database.model.OntologicalCategoryDb
import com.fenix.studio.core.database.model.ProcessingStatus
import com.fenix.studio.core.database.model.ProtocolSectionType
import com.fenix.studio.core.document.queue.AtomicCheckpointSink
import com.fenix.studio.core.document.queue.FenixProcessingQueueManager
import com.fenix.studio.core.document.queue.FifoWorkEnqueuer
import com.fenix.studio.core.document.queue.PointExecutionStage
import com.fenix.studio.core.document.queue.PointProcessingWorkerLogic
import com.fenix.studio.core.document.queue.RoomAtomicCheckpointSink
import com.fenix.studio.core.document.queue.StageSynthesizer
import com.fenix.studio.core.document.queue.SynthesizedStage
import com.fenix.studio.domain.protocolv3.validation.EpistemicStateTag
import com.fenix.studio.domain.protocolv3.validation.OntologicalPropositionTag
import com.fenix.studio.core.document.queue.stageFromStoredValue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FenixWorkManagerQueueTest {

    private val noOpEnqueuer = FifoWorkEnqueuer { _, _, _ -> }

    /** Etapa sintetizada de prueba: el contenido no importa, la etiqueta declarada sí. */
    private fun synthesizedStage(
        text: String,
        ontologicalTag: OntologicalPropositionTag = OntologicalPropositionTag.THEORETICAL_HYPOTHESIS,
        epistemicState: EpistemicStateTag = EpistemicStateTag.INFERENCIA,
    ) = SynthesizedStage(text = text, epistemicState = epistemicState, ontologicalTag = ontologicalTag)

    private fun fakeSinkWith(
        completedStagesByPoint: MutableMap<String, MutableSet<PointExecutionStage>>,
        committedBlocks: MutableList<ProtocolBlockEntity>,
    ): AtomicCheckpointSink = object : AtomicCheckpointSink {
        override suspend fun commitBlockAndCheckpoint(
            block: ProtocolBlockEntity,
            checkpoint: ProcessingCheckpointEntity,
        ) {
            committedBlocks += block
            val stage = PointExecutionStage.entries.first { it.correspondingSection == block.sectionType }
            completedStagesByPoint.getOrPut(block.pointCode) { mutableSetOf() }.add(stage)
        }

        override suspend fun getCompletedStagesForPoint(
            unitId: String,
            pointCode: String,
        ): Set<PointExecutionStage> = completedStagesByPoint[pointCode]?.toSet() ?: emptySet()

        override suspend fun getBlocksForCompletedPoint(
            unitId: String,
            pointCode: String,
        ): List<ProtocolBlockEntity> = committedBlocks.filter { it.pointCode == pointCode }
    }

    private fun inputData(catedraId: String, unitId: String, pointCodes: List<String>): Data =
        Data.Builder()
            .putString(FenixProcessingQueueManager.KEY_CATEDRA_ID, catedraId)
            .putString(FenixProcessingQueueManager.KEY_UNIT_ID, unitId)
            .putStringArray(FenixProcessingQueueManager.KEY_POINT_CODES, pointCodes.toTypedArray())
            .build()

    @Test
    fun `enqueueSyllabusPointSequential builds FIFO request with APPEND_OR_REPLACE and full InputData`() {
        val captured = mutableListOf<Triple<String, ExistingWorkPolicy, OneTimeWorkRequest>>()
        val enqueuer = FifoWorkEnqueuer { name, policy, request ->
            captured += Triple(name, policy, request)
        }
        val manager = FenixProcessingQueueManager(
            fakeSinkWith(mutableMapOf(), mutableListOf()),
            enqueuer,
        )

        manager.enqueueSyllabusPointSequential("cat-01", "unit-01", listOf("1.1", "1.2"))

        assertEquals(1, captured.size)
        val (uniqueName, policy, request) = captured.single()
        assertEquals(FenixProcessingQueueManager.MASTER_FIFO_QUEUE_NAME, uniqueName)
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, policy)
        assertEquals(
            "cat-01",
            request.workSpec.input.getString(FenixProcessingQueueManager.KEY_CATEDRA_ID),
        )
        assertEquals(
            "unit-01",
            request.workSpec.input.getString(FenixProcessingQueueManager.KEY_UNIT_ID),
        )
        assertArrayEquals(
            arrayOf("1.1", "1.2"),
            request.workSpec.input.getStringArray(FenixProcessingQueueManager.KEY_POINT_CODES)!!,
        )
    }

    @Test
    fun `worker resumes without repeating completed stages and returns success`() = runTest {
        val completed = mutableMapOf<String, MutableSet<PointExecutionStage>>()
        val blocks = mutableListOf<ProtocolBlockEntity>()
        // "1.2" quedó interrumpida con las 2 primeras etapas persistidas.
        completed["1.2"] = mutableSetOf(
            PointExecutionStage.PARTE_0_MAPA,
            PointExecutionStage.PARTE_A_DESARROLLO,
        )
        val manager = FenixProcessingQueueManager(fakeSinkWith(completed, blocks), noOpEnqueuer)

        val synthesized = mutableListOf<Pair<String, PointExecutionStage>>()
        val synthesizer = StageSynthesizer { _, _, code, stage ->
            synthesized += code to stage
            synthesizedStage("síntesis $code ${stage.name}")
        }

        val result = PointProcessingWorkerLogic.run(
            inputData = inputData("cat-01", "unit-01", listOf("1.2", "1.3")),
            queueManager = manager,
            stageSynthesizer = synthesizer,
        )

        assertTrue(result is ListenableWorker.Result.Success)
        // "1.2" solo ejecuta las 4 etapas faltantes; "1.3" las 6 = 10 totales.
        assertEquals(10, synthesized.size)
        assertTrue(synthesized.none { it.first == "1.2" && it.second == PointExecutionStage.PARTE_0_MAPA })
        assertTrue(synthesized.none { it.first == "1.2" && it.second == PointExecutionStage.PARTE_A_DESARROLLO })
        assertEquals(6, synthesized.count { it.first == "1.3" })
    }

    @Test
    fun `worker fails with explicit message when no StageSynthesizer is injected`() = runTest {
        val manager = FenixProcessingQueueManager(
            fakeSinkWith(mutableMapOf(), mutableListOf()),
            noOpEnqueuer,
        )

        val result = PointProcessingWorkerLogic.run(
            inputData = inputData("cat-01", "unit-01", listOf("1.1")),
            queueManager = manager,
            stageSynthesizer = null,
        )

        assertTrue(result is ListenableWorker.Result.Failure)
        val message = (result as ListenableWorker.Result.Failure)
            .outputData.getString(FenixProcessingQueueManager.KEY_ERROR_MESSAGE)
        assertNotNull(message)
        assertTrue(message!!.contains("StageSynthesizer"))
    }

    @Test
    fun `worker fails when InputData is incomplete`() = runTest {
        val manager = FenixProcessingQueueManager(
            fakeSinkWith(mutableMapOf(), mutableListOf()),
            noOpEnqueuer,
        )

        val result = PointProcessingWorkerLogic.run(
            inputData = Data.Builder().build(),
            queueManager = manager,
            stageSynthesizer = StageSynthesizer { _, _, _, _ -> synthesizedStage("x") },
        )

        assertTrue(result is ListenableWorker.Result.Failure)
        val message = (result as ListenableWorker.Result.Failure)
            .outputData.getString(FenixProcessingQueueManager.KEY_ERROR_MESSAGE)
        assertNotNull(message)
        assertTrue(message!!.contains("InputData"))
    }

    @Test
    fun `blank synthesis fails the worker and persists no block`() = runTest {
        val completed = mutableMapOf<String, MutableSet<PointExecutionStage>>()
        val blocks = mutableListOf<ProtocolBlockEntity>()
        val manager = FenixProcessingQueueManager(fakeSinkWith(completed, blocks), noOpEnqueuer)

        val synthesizer = StageSynthesizer { _, _, code, stage ->
            if (stage == PointExecutionStage.PARTE_0_MAPA) {
                synthesizedStage("")
            } else {
                synthesizedStage("texto $code ${stage.name}")
            }
        }

        val result = PointProcessingWorkerLogic.run(
            inputData = inputData("cat-01", "unit-01", listOf("1.1")),
            queueManager = manager,
            stageSynthesizer = synthesizer,
        )

        assertTrue(result is ListenableWorker.Result.Failure)
        val message = (result as ListenableWorker.Result.Failure)
            .outputData.getString(FenixProcessingQueueManager.KEY_ERROR_MESSAGE)
        assertNotNull(message)
        assertTrue(message!!.contains("Síntesis vacía"))
        assertTrue(blocks.isEmpty())
    }

    @Test
    fun `oversized synthesis fails instead of being truncated and persisted`() = runTest {
        val completed = mutableMapOf<String, MutableSet<PointExecutionStage>>()
        val blocks = mutableListOf<ProtocolBlockEntity>()
        val manager = FenixProcessingQueueManager(fakeSinkWith(completed, blocks), noOpEnqueuer)

        val oversized = "X".repeat(ProtocolBlockEntity.MAX_BLOCK_CHARS + 1)
        val synthesizer = StageSynthesizer { _, _, code, stage ->
            if (stage == PointExecutionStage.PARTE_0_MAPA) {
                synthesizedStage(oversized)
            } else {
                synthesizedStage("texto $code ${stage.name}")
            }
        }

        val result = PointProcessingWorkerLogic.run(
            inputData = inputData("cat-01", "unit-01", listOf("1.1")),
            queueManager = manager,
            stageSynthesizer = synthesizer,
        )

        assertTrue(result is ListenableWorker.Result.Failure)
        val message = (result as ListenableWorker.Result.Failure)
            .outputData.getString(FenixProcessingQueueManager.KEY_ERROR_MESSAGE)
        assertNotNull(message)
        assertTrue(message!!.contains("supera"))
        assertTrue(blocks.isEmpty(), "no debe persistirse un bloque recortado")
    }

    @Test
    fun `RoomAtomicCheckpointSink commits and maps persisted stage names to PointExecutionStage`() = runTest {
        val dao = RecordingDao()
        val sink = RoomAtomicCheckpointSink(dao)

        val block = ProtocolBlockEntity(
            blockId = "unit-01_1.1_PARTE_A_DESARROLLO",
            catedraId = "cat-01",
            unitId = "unit-01",
            pointCode = "1.1",
            sectionType = ProtocolSectionType.PART_A_EXPOSITORY_SYNTHESIS,
            blockOrder = 1,
            epistemicState = EpistemicStateDb.FUENTE,
            ontologicalCategory = OntologicalCategoryDb.EMPIRICAL_FACT,
            rawText = "Síntesis verificada para 1.1.",
            createdAtEpochMs = 50_000L,
        )
        val checkpoint = ProcessingCheckpointEntity(
            checkpointId = "chk_unit-01_1.1_PARTE_A_DESARROLLO",
            catedraId = "cat-01",
            unitId = "unit-01",
            pointCode = "1.1",
            stage = PointExecutionStage.PARTE_A_DESARROLLO.name,
            sectionType = ProtocolSectionType.PART_A_EXPOSITORY_SYNTHESIS,
            status = ProcessingStatus.COMPLETED,
            lastCompletedPage = 1,
            lastCompletedBlockOrder = 1,
            partialPayloadHash = "1.1",
            updatedAtEpochMs = 50_000L,
        )

        sink.commitBlockAndCheckpoint(block, checkpoint)

        assertEquals(listOf(block), dao.recordedBlocks)
        assertEquals(listOf(checkpoint), dao.recordedCheckpoints)
        assertEquals(
            setOf(PointExecutionStage.PARTE_A_DESARROLLO),
            sink.getCompletedStagesForPoint("unit-01", "1.1"),
        )
        assertEquals(listOf(block), sink.getBlocksForCompletedPoint("unit-01", "1.1"))
    }

    @Test
    fun `stageFromStoredValue resolves native and legacy names and rejects unmapped sections`() {
        assertEquals(PointExecutionStage.PARTE_A_DESARROLLO, stageFromStoredValue("PARTE_A_DESARROLLO"))
        assertEquals(PointExecutionStage.PARTE_A_DESARROLLO, stageFromStoredValue("PART_A_EXPOSITORY_SYNTHESIS"))
        assertEquals(PointExecutionStage.PARTE_E_GLOSARIO, stageFromStoredValue("PART_F_TECHNICAL_GLOSSARY"))
        assertEquals(PointExecutionStage.PARTE_0_MAPA, stageFromStoredValue("PART_0_INVENTORY"))
        assertNull(stageFromStoredValue("PART_E_COMPARATIVE_TABLES"))
        assertNull(stageFromStoredValue("GARBAGE"))
    }

    @Test
    fun `legacy and native stored stages are recognized and not re-synthesized by the manager`() = runTest {
        val dao = RecordingDao()
        dao.recordedCheckpoints += completedCheckpoint(
            stage = "PART_A_EXPOSITORY_SYNTHESIS", // legado (nombre de sectionType)
            sectionType = ProtocolSectionType.PART_A_EXPOSITORY_SYNTHESIS,
        )
        dao.recordedCheckpoints += completedCheckpoint(
            stage = "PARTE_B_CUADRO", // nativo (PointExecutionStage.name)
            sectionType = ProtocolSectionType.PART_B_LITERAL_QUOTES,
        )

        val manager = FenixProcessingQueueManager(RoomAtomicCheckpointSink(dao), noOpEnqueuer)
        val synthesized = mutableListOf<PointExecutionStage>()
        manager.processOrResumePointsSequentially(
            catedraId = "cat-01",
            unitId = "unit-01",
            pointCodesInOrder = listOf("1.1"),
        ) { _, _, _, stage ->
            synthesized += stage
            synthesizedStage("texto para ${stage.name}")
        }

        assertTrue(PointExecutionStage.PARTE_A_DESARROLLO !in synthesized)
        assertTrue(PointExecutionStage.PARTE_B_CUADRO !in synthesized)
        assertEquals(4, synthesized.size) // 6 etapas - 2 ya completadas
    }

    @Test
    fun `declared epistemic state and ontological tag reach Room without defaults`() = runTest {
        val blocks = mutableListOf<ProtocolBlockEntity>()
        val manager = FenixProcessingQueueManager(
            fakeSinkWith(mutableMapOf(), blocks),
            noOpEnqueuer,
        )

        val result = PointProcessingWorkerLogic.run(
            inputData = inputData("cat-01", "unit-01", listOf("1.1")),
            queueManager = manager,
            stageSynthesizer = StageSynthesizer { _, _, _, _ ->
                synthesizedStage(
                    text = "Es obligatorio presentar el trabajo final en el plazo indicado.",
                    ontologicalTag = OntologicalPropositionTag.DEONTIC_NORM_RULE,
                    epistemicState = EpistemicStateTag.EXTERNO,
                )
            },
        )

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(6, blocks.size)
        assertTrue(blocks.all { it.ontologicalCategory == OntologicalCategoryDb.DEONTIC_NORM_RULE })
        assertTrue(blocks.all { it.epistemicState == EpistemicStateDb.EXTERNO })
    }

    @Test
    fun `linter rejects a correlation tag with a causal verb and persists no block`() = runTest {
        val blocks = mutableListOf<ProtocolBlockEntity>()
        val manager = FenixProcessingQueueManager(
            fakeSinkWith(mutableMapOf(), blocks),
            noOpEnqueuer,
        )

        val result = PointProcessingWorkerLogic.run(
            inputData = inputData("cat-01", "unit-01", listOf("1.1")),
            queueManager = manager,
            stageSynthesizer = StageSynthesizer { _, _, _, _ ->
                synthesizedStage(
                    text = "El estrés produce insomnio.",
                    ontologicalTag = OntologicalPropositionTag.CORRELATION_ASSOCIATION,
                )
            },
        )

        assertTrue(result is ListenableWorker.Result.Failure)
        val message = (result as ListenableWorker.Result.Failure)
            .outputData.getString(FenixProcessingQueueManager.KEY_ERROR_MESSAGE)
        assertNotNull(message)
        assertTrue(message!!.contains("Etiquetado ontológico inválido"))
        assertTrue(blocks.isEmpty())
    }

    private fun completedCheckpoint(
        stage: String,
        sectionType: ProtocolSectionType,
    ) = ProcessingCheckpointEntity(
        checkpointId = "chk_${stage}",
        catedraId = "cat-01",
        unitId = "unit-01",
        pointCode = "1.1",
        stage = stage,
        sectionType = sectionType,
        status = ProcessingStatus.COMPLETED,
        updatedAtEpochMs = 1L,
    )

    /**
     * DAO falso en memoria. Los métodos `@Transaction` con cuerpo (default) del DAO real
     * delegan en `upsertProtocolBlocks`/`upsertCheckpoint`, que aquí registran el estado.
     */
    private class RecordingDao : ProtocolBlockAndCheckpointDao {
        val recordedBlocks = mutableListOf<ProtocolBlockEntity>()
        val recordedCheckpoints = mutableListOf<ProcessingCheckpointEntity>()

        override suspend fun upsertProtocolBlocks(blocks: List<ProtocolBlockEntity>) {
            recordedBlocks += blocks
        }

        override suspend fun getBlocksPaged(
            unitId: String,
            sectionType: ProtocolSectionType,
            limit: Int,
            offset: Int,
        ): List<ProtocolBlockEntity> = recordedBlocks.filter {
            it.unitId == unitId && it.sectionType == sectionType
        }

        override suspend fun countBlocksForSection(
            unitId: String,
            sectionType: ProtocolSectionType,
        ): Int = recordedBlocks.count { it.unitId == unitId && it.sectionType == sectionType }

        override suspend fun upsertCheckpoint(checkpoint: ProcessingCheckpointEntity) {
            recordedCheckpoints += checkpoint
        }

        override suspend fun getCheckpoint(
            unitId: String,
            sectionType: ProtocolSectionType,
        ): ProcessingCheckpointEntity? = null

        override suspend fun getCheckpointsForClassroom(
            catedraId: String,
        ): List<ProcessingCheckpointEntity> = recordedCheckpoints.filter { it.catedraId == catedraId }

        override suspend fun upsertFsrsCards(cards: List<FsrsCardStateEntity>) = Unit

        override suspend fun getDueFsrsCards(
            catedraId: String,
            nowEpochMs: Long,
            limit: Int,
        ): List<FsrsCardStateEntity> = emptyList()

        override suspend fun getCompletedStagesForPoint(
            unitId: String,
            pointCode: String,
        ): List<String> = recordedCheckpoints
            .filter { it.unitId == unitId && it.pointCode == pointCode && it.status == ProcessingStatus.COMPLETED }
            .map { it.stage }

        override suspend fun getBlocksForCompletedPoint(
            unitId: String,
            pointCode: String,
        ): List<ProtocolBlockEntity> = recordedBlocks.filter {
            it.unitId == unitId && it.pointCode == pointCode
        }
    }
}
