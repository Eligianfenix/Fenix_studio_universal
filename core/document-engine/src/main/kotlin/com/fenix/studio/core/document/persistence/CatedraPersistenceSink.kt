/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/persistence/CatedraPersistenceSink.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.persistence

import com.fenix.studio.core.database.entity.ClassroomEntity
import com.fenix.studio.core.database.entity.MaterialDocumentEntity
import com.fenix.studio.core.database.entity.PointMaterialCrossRef
import com.fenix.studio.core.database.entity.SyllabusPointEntity
import com.fenix.studio.core.database.entity.SyllabusUnitEntity

/**
 * Vuelco completo y ya mapeado de una cátedra, listo para persistir en una sola transacción.
 *
 * Lo construye `CatedraPersistenceUseCase` a partir del grafo curricular + la propuesta de
 * mapeo; el `CatedraPersistenceSink` solo recibe entidades Room y las vuelca. Esta separación
 * permite probar el mapeo en JVM con un sink falso y delegar la atomicidad ACID a la capa de
 * datos (`ClassroomAndSyllabusDao.upsertCatedraAtomically`).
 */
data class CatedraPersistenceCommand(
    val classroom: ClassroomEntity,
    val units: List<SyllabusUnitEntity>,
    val points: List<SyllabusPointEntity>,
    val materials: List<MaterialDocumentEntity>,
    val pointCrossRefs: List<PointMaterialCrossRef>,
)

/**
 * Contrato abstracto de persistencia transaccional de una cátedra.
 *
 * La implementación productiva (`RoomCatedraPersistenceSink`) escribe todo dentro de una
 * transacción de Room; los tests usan un fake en memoria para verificar el mapeo sin Room.
 */
interface CatedraPersistenceSink {
    suspend fun persist(command: CatedraPersistenceCommand)
}
