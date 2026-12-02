/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/queue/RoomAtomicCheckpointSink.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.queue

import com.fenix.studio.core.database.dao.ProtocolBlockAndCheckpointDao
import com.fenix.studio.core.database.entity.ProcessingCheckpointEntity
import com.fenix.studio.core.database.entity.ProtocolBlockEntity

/**
 * Implementación productiva de `AtomicCheckpointSink` respaldada por Room
 * (`ProtocolBlockAndCheckpointDao`), con transacciones ACID de SQLite (`DT-ALTA-02`).
 *
 * Reanuda el pipeline punto por punto sin repetir etapas ya persistidas: lee los
 * `stage` completados directamente desde `processing_checkpoints` y los mapea a
 * `PointExecutionStage`.
 */
class RoomAtomicCheckpointSink(
    private val dao: ProtocolBlockAndCheckpointDao,
) : AtomicCheckpointSink {

    override suspend fun commitBlockAndCheckpoint(
        block: ProtocolBlockEntity,
        checkpoint: ProcessingCheckpointEntity,
    ) {
        dao.commitBlockAndCheckpoint(block, checkpoint)
    }

    override suspend fun getCompletedStagesForPoint(
        unitId: String,
        pointCode: String,
    ): Set<PointExecutionStage> = dao.getCompletedStagesForPoint(unitId, pointCode)
        .mapNotNull(::stageFromStoredValue)
        .toSet()

    override suspend fun getBlocksForCompletedPoint(
        unitId: String,
        pointCode: String,
    ): List<ProtocolBlockEntity> = dao.getBlocksForCompletedPoint(unitId, pointCode)
}

/**
 * Resuelve una etapa a partir del valor persistido en `processing_checkpoints.stage`.
 *
 * Acepta tanto el nombre canónico de `PointExecutionStage` (`PARTE_A_DESARROLLO`) como el
 * nombre legado de `ProtocolSectionType` (`PART_A_EXPOSITORY_SYNTHESIS`), mapeándolo por
 * `correspondingSection`. Devuelve `null` si el valor no corresponde a ninguna etapa
 * (p. ej. `PART_E_COMPARATIVE_TABLES`), para no inventar una etapa.
 */
fun stageFromStoredValue(value: String): PointExecutionStage? =
    PointExecutionStage.entries.firstOrNull { it.name == value }
        ?: PointExecutionStage.entries.firstOrNull { it.correspondingSection.name == value }
