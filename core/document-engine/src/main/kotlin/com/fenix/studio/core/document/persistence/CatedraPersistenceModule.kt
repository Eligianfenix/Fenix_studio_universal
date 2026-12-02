/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/persistence/CatedraPersistenceModule.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.persistence

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Vincula la abstracción `CatedraPersistenceSink` a su implementación Room.
 *
 * `CatedraPersistenceUseCase` depende de la interfaz para poder probarse con un fake en JVM;
 * en producción Hilt resuelve `RoomCatedraPersistenceSink`, que a su vez recibe el
 * `ClassroomAndSyllabusDao` provisto por `FenixDatabaseModule`.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CatedraPersistenceModule {

    @Binds
    abstract fun bindCatedraPersistenceSink(
        impl: RoomCatedraPersistenceSink,
    ): CatedraPersistenceSink
}
