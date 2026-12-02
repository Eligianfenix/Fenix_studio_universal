/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 17:10:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/RoomQueuePlanProvider.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.database.dao.ClassroomAndSyllabusDao

/**
 * Carga el plan de cola desde la cátedra ya persistida (`P1`).
 *
 * Se lee de Room y no de la propuesta en memoria para que `P-06` funcione también después
 * de cerrar y reabrir la app. Los puntos conservan el orden curricular persistido.
 */
class RoomQueuePlanProvider(
    private val dao: ClassroomAndSyllabusDao,
) : QueuePlanProvider {

    override suspend fun planFor(catedraId: String): QueuePlan? {
        val classroom = dao.getClassroomById(catedraId) ?: return null
        val units = dao.getUnitsForClassroom(catedraId).map { unit ->
            QueuePlanUnit(
                unitId = unit.unitId,
                unitNumber = unit.unitNumber,
                unitTitle = unit.unitTitle,
                points = dao.getPointsForUnit(unit.unitId)
                    .sortedBy { it.sequenceOrder }
                    .map { point -> QueuePlanPoint(pointCode = point.pointCode, title = point.pointTitle) },
            )
        }.filter { it.points.isNotEmpty() }

        return QueuePlan(
            catedraId = catedraId,
            classroomTitle = classroom.displayTitle,
            units = units,
        )
    }
}
