/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 17:20:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/QueueMonitorViewModel.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fenix.studio.core.document.queue.FenixProcessingQueueManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel real de `P-06` (`P1`).
 *
 * Observa `QueueProgressState` del **mismo** `FenixProcessingQueueManager` que usa el
 * `PointProcessingWorker` (instancia única de proceso) y lo cruza con el plan persistido.
 * Al iniciar, encola cada unidad en la cola FIFO de `WorkManager`; el worker reanuda por
 * checkpoint y actualiza el progreso en vivo.
 */
class QueueMonitorViewModel(
    private val queueManager: FenixProcessingQueueManager,
    private val planProvider: QueuePlanProvider,
    private val catedraId: String,
) : ViewModel() {

    private val plan = MutableStateFlow<QueuePlan?>(null)

    val uiState: StateFlow<QueueMonitorUiState> =
        combine(queueManager.progressState, plan) { progress, currentPlan ->
            buildQueueMonitorUiState(currentPlan, progress)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = QueueMonitorUiState(catedraId = catedraId),
        )

    init {
        viewModelScope.launch { plan.value = planProvider.planFor(catedraId) }
    }

    /**
     * Encola todas las unidades en orden curricular. Es idempotente a nivel de
     * `WorkManager` (`APPEND_OR_REPLACE` sobre la cola maestra) y no re-sintetiza etapas
     * ya persistidas: de eso se encarga el checkpoint.
     */
    fun startProcessing() {
        val currentPlan = plan.value ?: return
        currentPlan.units.forEach { unit ->
            queueManager.enqueueSyllabusPointSequential(
                catedraId = currentPlan.catedraId,
                unitId = unit.unitId,
                pointCodes = unit.points.map { it.pointCode },
            )
        }
    }

    /** Recarga el plan (por ejemplo, si la persona volvió de `P-05b` con más material). */
    fun reloadPlan() {
        viewModelScope.launch { plan.value = planProvider.planFor(catedraId) }
    }
}
