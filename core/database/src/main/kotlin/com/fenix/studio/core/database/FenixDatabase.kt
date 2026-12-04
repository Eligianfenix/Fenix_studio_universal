/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/database/src/main/kotlin/com/fenix/studio/core/database/FenixDatabase.kt
 * ================================================================================
 */

package com.fenix.studio.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.fenix.studio.core.database.converter.FenixRoomConverters
import com.fenix.studio.core.database.dao.ClassroomAndSyllabusDao
import com.fenix.studio.core.database.dao.ProtocolBlockAndCheckpointDao
import com.fenix.studio.core.database.dao.ProviderModelDao
import com.fenix.studio.core.database.entity.ClassroomEntity
import com.fenix.studio.core.database.entity.FsrsCardStateEntity
import com.fenix.studio.core.database.entity.MaterialDocumentEntity
import com.fenix.studio.core.database.entity.PointMaterialCrossRef
import com.fenix.studio.core.database.entity.ProcessingCheckpointEntity
import com.fenix.studio.core.database.entity.ProtocolBlockEntity
import com.fenix.studio.core.database.entity.ProviderModelEntity
import com.fenix.studio.core.database.entity.SyllabusPointEntity
import com.fenix.studio.core.database.entity.SyllabusUnitEntity
import com.fenix.studio.core.database.entity.UnitMaterialCrossRef
import com.fenix.studio.core.database.rag.ChunkEntity
import com.fenix.studio.core.database.rag.ChunkFtsEntity
import com.fenix.studio.core.database.rag.RagChunkDao

/**
 * Base de datos relacional normalizada y motor de búsqueda híbrida local de Fenix Studio (`FenixDatabase`).
 */
@Database(
    entities = [
        ClassroomEntity::class,
        SyllabusUnitEntity::class,
        SyllabusPointEntity::class,
        MaterialDocumentEntity::class,
        PointMaterialCrossRef::class,
        UnitMaterialCrossRef::class,
        ProtocolBlockEntity::class,
        ProcessingCheckpointEntity::class,
        ProviderModelEntity::class,
        FsrsCardStateEntity::class,
        ChunkEntity::class,
        ChunkFtsEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
@TypeConverters(FenixRoomConverters::class)
abstract class FenixDatabase : RoomDatabase() {
    abstract fun classroomAndSyllabusDao(): ClassroomAndSyllabusDao
    abstract fun protocolBlockAndCheckpointDao(): ProtocolBlockAndCheckpointDao
    abstract fun providerModelDao(): ProviderModelDao
    abstract fun ragChunkDao(): RagChunkDao

    companion object {
        /**
         * Migración explícita 1→2 (DT-ALTA-02): añade granularidad por punto y etapa a
         * `processing_checkpoints` y reemplaza el índice único `(unit_id, section_type)`
         * por `(unit_id, point_code, stage)` para permitir múltiples puntos por unidad.
         *
         * La base todavía no se abre (el `Room.databaseBuilder` lo aporta P-06), por lo que
         * no existe data a preservar; aún así la migración es explícita y **no** recurre a
         * `fallbackToDestructiveMigration`.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE processing_checkpoints ADD COLUMN point_code TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "ALTER TABLE processing_checkpoints ADD COLUMN stage TEXT NOT NULL DEFAULT ''",
                )
                // Backfill: el manager v1 guardaba el pointCode en `partial_payload_hash`.
                db.execSQL(
                    "UPDATE processing_checkpoints SET point_code = partial_payload_hash " +
                        "WHERE point_code = ''",
                )
                // `stage` se deriva del `section_type` legado mapeándolo al nombre canónico de
                // `PointExecutionStage`; las secciones sin etapa (p. ej. PART_E_COMPARATIVE_TABLES)
                // quedan '' para no inventar una etapa.
                db.execSQL(
                    "UPDATE processing_checkpoints SET stage = " +
                        "CASE section_type " +
                        "WHEN 'PART_0_INVENTORY' THEN 'PARTE_0_MAPA' " +
                        "WHEN 'PART_A_EXPOSITORY_SYNTHESIS' THEN 'PARTE_A_DESARROLLO' " +
                        "WHEN 'PART_B_LITERAL_QUOTES' THEN 'PARTE_B_CUADRO' " +
                        "WHEN 'PART_C_APPLIED_CASES' THEN 'PARTE_C_DEBATE' " +
                        "WHEN 'PART_D_ACTIVE_RECALL_15Q' THEN 'PARTE_D_AUTOEVALUACION' " +
                        "WHEN 'PART_F_TECHNICAL_GLOSSARY' THEN 'PARTE_E_GLOSARIO' " +
                        "ELSE '' END " +
                        "WHERE stage = ''",
                )
                db.execSQL("DROP INDEX IF EXISTS index_processing_checkpoints_unit_id_section_type")
                // Índice NO único: la idempotencia descansa en `checkpoint_id` (PK) + INSERT OR REPLACE.
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "index_processing_checkpoints_unit_id_point_code_stage " +
                        "ON processing_checkpoints (unit_id, point_code, stage)",
                )
            }
        }

        /**
         * Migración explícita 2→3: conserva en `puntos_programa` el contenido oficial
         * completo del punto, además del título corto. Sin esta columna la síntesis solo
         * conocía la primera oración y podía dejar temas sin cubrir.
         *
         * Los puntos ya persistidos quedan con `point_content = ''`; la síntesis cae al
         * `point_title`, que es el único dato que existía antes de esta migración.
         * No se usa `fallbackToDestructiveMigration`.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE puntos_programa ADD COLUMN point_content TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "UPDATE puntos_programa SET point_content = point_title " +
                        "WHERE point_content = ''",
                )
            }
        }
    }
}
