/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/persistence/RoomCatedraPersistenceSink.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.persistence

import com.fenix.studio.core.database.dao.ClassroomAndSyllabusDao
import javax.inject.Inject

/**
 * Implementación productiva de `CatedraPersistenceSink` respaldada por Room.
 *
 * Delega en `ClassroomAndSyllabusDao.upsertCatedraAtomically`, un método `@Transaction` que
 * vuelca aula + unidades + puntos + materiales + referencias cruzadas dentro de una única
 * transacción SQLite (DT-CRIT-01). La idempotencia la aporta el `INSERT OR REPLACE` sobre
 * claves primarias estables.
 */
class RoomCatedraPersistenceSink @Inject constructor(
    private val dao: ClassroomAndSyllabusDao,
) : CatedraPersistenceSink {

    override suspend fun persist(command: CatedraPersistenceCommand) {
        dao.upsertCatedraAtomically(
            classroom = command.classroom,
            units = command.units,
            points = command.points,
            materials = command.materials,
            pointCrossRefs = command.pointCrossRefs,
        )
    }
}
