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
import com.fenix.studio.core.database.FenixDatabase
import com.fenix.studio.core.database.FenixDatabaseProvider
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
 * Delega la construcción en [FenixDatabaseProvider]: misma instancia única por proceso que
 * la que usa `PreIngestionViewModel.persistent` (fuera de Hilt), de modo que **no se duplique
 * la base**. La apertura sigue siendo `Room.databaseBuilder` **sin**
 * `fallbackToDestructiveMigration`: ante un cambio de esquema la única vía es una migración
 * explícita (`FenixDatabase.MIGRATION_1_2`, `FenixDatabase.MIGRATION_2_3`).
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
        FenixDatabaseProvider.get(context)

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
