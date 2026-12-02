/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 17:00:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/QueueMonitorModels.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import androidx.compose.runtime.Immutable
import com.fenix.studio.core.document.queue.PointExecutionStage
import com.fenix.studio.core.document.queue.PointQueueStatus
import com.fenix.studio.core.document.queue.QueueProgressState

/** Plan de cola cargado desde la persistencia: unidades y puntos reales de la cátedra. */
data class QueuePlan(
    val catedraId: String,
    val classroomTitle: String,
    val units: List<QueuePlanUnit>,
) {
    val totalPoints: Int get() = units.sumOf { it.points.size }
}

data class QueuePlanUnit(
    val unitId: String,
    val unitNumber: Int,
    val unitTitle: String,
    val points: List<QueuePlanPoint>,
)

data class QueuePlanPoint(
    val pointCode: String,
    val title: String,
)

/** Resuelve el plan de procesamiento de una cátedra ya persistida. */
fun interface QueuePlanProvider {
    suspend fun planFor(catedraId: String): QueuePlan?
}

/** Estado visual de `P-06`, derivado del plan real y de `QueueProgressState`. */
@Immutable
data class QueueMonitorUiState(
    val catedraId: String = "",
    val classroomTitle: String = "",
    val isQueueActive: Boolean = false,
    val currentPointCode: String? = null,
    val currentStageLabel: String? = null,
    val units: List<QueueMonitorUnitUi> = emptyList(),
    val totalPoints: Int = 0,
    val completedPoints: Int = 0,
    val hasPlan: Boolean = false,
) {
    val progressRatio: Float
        get() = if (totalPoints == 0) 0f else completedPoints.toFloat() / totalPoints
}

@Immutable
data class QueueMonitorUnitUi(
    val unitId: String,
    val unitNumber: Int,
    val unitTitle: String,
    val points: List<QueueMonitorPointUi>,
) {
    val completedPoints: Int get() = points.count { it.status == PointQueueStatus.COMPLETED }
    val isCompleted: Boolean get() = points.isNotEmpty() && completedPoints == points.size
}

@Immutable
data class QueueMonitorPointUi(
    val pointCode: String,
    val title: String,
    val status: PointQueueStatus,
    val isEarlyReadable: Boolean,
    val isCurrent: Boolean,
    val stageLabel: String?,
)

/** Etiqueta legible de la etapa en curso. */
fun PointExecutionStage.displayLabel(): String = when (this) {
    PointExecutionStage.PARTE_0_MAPA -> "Mapa de conceptos"
    PointExecutionStage.PARTE_A_DESARROLLO -> "Desarrollo expositivo"
    PointExecutionStage.PARTE_B_CUADRO -> "Cuadro de citas"
    PointExecutionStage.PARTE_C_DEBATE -> "Casos y debate"
    PointExecutionStage.PARTE_D_AUTOEVALUACION -> "Autoevaluación"
    PointExecutionStage.PARTE_E_GLOSARIO -> "Glosario técnico"
}

/**
 * Cruza el plan persistido con el progreso real de la cola.
 *
 * No inventa estados: un punto sin entrada en [progress] queda `QUEUED`; el punto en curso
 * se marca solo si `currentPointCode` coincide. La lectura anticipada sale exclusivamente
 * de `earlyReadablePointCodes` (RN-06).
 */
fun buildQueueMonitorUiState(
    plan: QueuePlan?,
    progress: QueueProgressState,
): QueueMonitorUiState {
    if (plan == null) return QueueMonitorUiState()
    val units = plan.units.map { unit ->
        QueueMonitorUnitUi(
            unitId = unit.unitId,
            unitNumber = unit.unitNumber,
            unitTitle = unit.unitTitle,
            points = unit.points.map { point ->
                val status = progress.statusByPointCode[point.pointCode] ?: PointQueueStatus.QUEUED
                val isCurrent = progress.currentPointCode == point.pointCode
                QueueMonitorPointUi(
                    pointCode = point.pointCode,
                    title = point.title,
                    status = status,
                    isEarlyReadable = point.pointCode in progress.earlyReadablePointCodes,
                    isCurrent = isCurrent,
                    stageLabel = if (isCurrent) progress.currentStage?.displayLabel() else null,
                )
            },
        )
    }
    return QueueMonitorUiState(
        catedraId = plan.catedraId,
        classroomTitle = plan.classroomTitle,
        isQueueActive = progress.isQueueActive,
        currentPointCode = progress.currentPointCode,
        currentStageLabel = progress.currentStage?.displayLabel(),
        units = units,
        totalPoints = plan.totalPoints,
        completedPoints = progress.statusByPointCode.values.count { it == PointQueueStatus.COMPLETED },
        hasPlan = plan.totalPoints > 0,
    )
}
