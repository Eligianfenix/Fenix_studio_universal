/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/database/src/main/kotlin/com/fenix/studio/core/database/di/FenixDatabaseModule.kt
 * ================================================================================
 */

package com.fenix.studio.core.database.di

import android.content.Context
import androidx.room.Room
import com.fenix.studio.core.database.FenixDatabase
import com.fenix.studio.core.database.dao.ClassroomAndSyllabusDao
import com.fenix.studio.core.database.dao.ProtocolBlockAndCheckpointDao
import com.fenix.studio.core.database.dao.ProviderModelDao
import com.fenix.studio.core.database.rag.RagChunkDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Proveedor Hilt de la base relacional de Fenix Studio (P0-7a, ADR-0017).
 *
 * Abre `fenix_studio.db` de verdad con `Room.databaseBuilder` y **sin**
 * `fallbackToDestructiveMigration`: ante un cambio de esquema la única vía es una migración
 * explícita (`FenixDatabase.MIGRATION_1_2`). La base se crea una única vez por proceso
 * (`@Singleton`) y los DAOs se derivan de la misma instancia.
 *
 * Tanto la edición `student` como `creator` reciben este módulo: la primera lo usará para
 * paquetes, la segunda para el motor de procesamiento.
 */
@Module
@InstallIn(SingletonComponent::class)
object FenixDatabaseModule {

    @Provides
    @Singleton
    fun provideFenixDatabase(@ApplicationContext context: Context): FenixDatabase =
        Room.databaseBuilder(context, FenixDatabase::class.java, "fenix_studio.db")
            .addMigrations(FenixDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun provideClassroomAndSyllabusDao(db: FenixDatabase): ClassroomAndSyllabusDao =
        db.classroomAndSyllabusDao()

    @Provides
    fun provideProtocolBlockAndCheckpointDao(db: FenixDatabase): ProtocolBlockAndCheckpointDao =
        db.protocolBlockAndCheckpointDao()

    @Provides
    fun provideProviderModelDao(db: FenixDatabase): ProviderModelDao =
        db.providerModelDao()

    @Provides
    fun provideRagChunkDao(db: FenixDatabase): RagChunkDao =
        db.ragChunkDao()
}
