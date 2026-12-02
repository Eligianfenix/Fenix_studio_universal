/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 18:30:00 -03:00
 * ARCHIVO: feature/processor/src/test/kotlin/com/fenix/studio/feature/processor/QueueMonitorModelsTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.document.queue.PointExecutionStage
import com.fenix.studio.core.document.queue.PointQueueStatus
import com.fenix.studio.core.document.queue.QueueProgressState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QueueMonitorModelsTest {

    private val plan = QueuePlan(
        catedraId = "cat-1",
        classroomTitle = "Materia",
        units = listOf(
            QueuePlanUnit(
                unitId = "cat-1_u1",
                unitNumber = 1,
                unitTitle = "Unidad uno",
                points = listOf(
                    QueuePlanPoint("1.1", "Punto uno"),
                    QueuePlanPoint("1.2", "Punto dos"),
                ),
            ),
            QueuePlanUnit(
                unitId = "cat-1_u2",
                unitNumber = 2,
                unitTitle = "Unidad dos",
                points = listOf(QueuePlanPoint("2.1", "Punto tres")),
            ),
        ),
    )

    @Test
    fun `no plan produces an empty state that the screen reports as missing`() {
        val state = buildQueueMonitorUiState(null, QueueProgressState())

        assertFalse(state.hasPlan)
        assertEquals(0, state.totalPoints)
        assertEquals(0f, state.progressRatio)
        assertTrue(state.units.isEmpty())
    }

    @Test
    fun `a plan without points is not presented as a runnable queue`() {
        val empty = QueuePlan(catedraId = "cat-1", classroomTitle = "Materia", units = emptyList())

        val state = buildQueueMonitorUiState(empty, QueueProgressState())

        assertFalse(state.hasPlan)
        assertEquals(0, state.totalPoints)
    }

    @Test
    fun `points without progress stay queued and are not marked current`() {
        val state = buildQueueMonitorUiState(plan, QueueProgressState(catedraId = "cat-1"))

        assertTrue(state.hasPlan)
        assertEquals(3, state.totalPoints)
        assertEquals(0, state.completedPoints)
        val points = state.units.flatMap { it.points }
        assertTrue(points.all { it.status == PointQueueStatus.QUEUED })
        assertTrue(points.none { it.isCurrent })
        assertTrue(points.all { it.stageLabel == null })
    }

    @Test
    fun `completed points count per unit and overall`() {
        val progress = QueueProgressState(
            catedraId = "cat-1",
            statusByPointCode = mapOf(
                "1.1" to PointQueueStatus.COMPLETED,
                "1.2" to PointQueueStatus.COMPLETED,
                "2.1" to PointQueueStatus.PROCESSING,
            ),
        )

        val state = buildQueueMonitorUiState(plan, progress)

        assertEquals(2, state.completedPoints)
        assertEquals(2f / 3f, state.progressRatio)
        assertTrue(state.units[0].isCompleted)
        assertEquals(2, state.units[0].completedPoints)
        assertFalse(state.units[1].isCompleted)
        assertEquals(0, state.units[1].completedPoints)
    }

    @Test
    fun `only the point matching currentPointCode is marked in progress with its stage`() {
        val progress = QueueProgressState(
            catedraId = "cat-1",
            isQueueActive = true,
            statusByPointCode = mapOf("1.2" to PointQueueStatus.PROCESSING),
            currentPointCode = "1.2",
            currentStage = PointExecutionStage.PARTE_C_DEBATE,
        )

        val state = buildQueueMonitorUiState(plan, progress)

        assertTrue(state.isQueueActive)
        assertEquals("1.2", state.currentPointCode)
        assertEquals("Casos y debate", state.currentStageLabel)

        val current = state.units.flatMap { it.points }.single { it.isCurrent }
        assertEquals("1.2", current.pointCode)
        assertEquals(PointQueueStatus.PROCESSING, current.status)
        assertEquals("Casos y debate", current.stageLabel)

        val others = state.units.flatMap { it.points }.filterNot { it.isCurrent }
        assertTrue(others.all { it.stageLabel == null })
    }

    @Test
    fun `early readable points come only from the queue state`() {
        val progress = QueueProgressState(
            catedraId = "cat-1",
            earlyReadablePointCodes = setOf("1.1"),
        )

        val state = buildQueueMonitorUiState(plan, progress)

        val readable = state.units.flatMap { it.points }.filter { it.isEarlyReadable }
        assertEquals(listOf("1.1"), readable.map { it.pointCode })
    }

    @Test
    fun `every execution stage has a readable label`() {
        val labels = PointExecutionStage.entries.map { it.displayLabel() }

        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test
    fun `current stage label is null when the queue reports no stage`() {
        val state = buildQueueMonitorUiState(
            plan,
            QueueProgressState(catedraId = "cat-1", currentPointCode = "1.1", currentStage = null),
        )

        assertNull(state.currentStageLabel)
        val current = state.units.flatMap { it.points }.single { it.isCurrent }
        assertNull(current.stageLabel)
    }
}
