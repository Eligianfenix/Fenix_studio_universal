/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 17:30:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/ProcessingMonitorScreen.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fenix.studio.core.designsystem.modifiers.fenixMinTouchTarget
import com.fenix.studio.core.designsystem.theme.FenixTheme
import com.fenix.studio.core.document.queue.PointQueueStatus

/**
 * Pantalla `P-06` real: progreso por punto sobre `QueueProgressState` (`P1`).
 *
 * Muestra unidades y puntos persistidos, la etapa en curso y la Lectura Anticipada
 * (`RN-06`) apenas un punto termina. Si no hay plan, lo dice; no simula tareas.
 */
@Composable
fun ProcessingMonitorScreen(
    state: QueueMonitorUiState,
    onStartProcessing: () -> Unit,
    onOpenEarlyReading: (pointCode: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FenixTheme.colors
    val typography = MaterialTheme.typography

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Monitor de procesamiento (P-06)",
            style = typography.titleMedium,
            color = colors.onBackground,
        )

        if (!state.hasPlan) {
            Text(
                text = "Todavía no hay un plan guardado para esta cátedra. " +
                    "Volvé a P-05b y confirmá la propuesta.",
                style = typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            return@Column
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = state.classroomTitle,
                style = typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onBackground,
            )
            Text(
                text = "${state.completedPoints} de ${state.totalPoints} puntos listos",
                style = typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            LinearProgressIndicator(
                progress = { state.progressRatio },
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription =
                            "Progreso: ${state.completedPoints} de ${state.totalPoints} puntos"
                    },
                color = colors.primary,
                trackColor = colors.outline,
            )
        }

        state.currentPointCode?.let { pointCode ->
            Text(
                text = "Procesando punto $pointCode" +
                    (state.currentStageLabel?.let { " · $it" } ?: ""),
                style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.primary,
            )
        }

        if (!state.isQueueActive && state.completedPoints < state.totalPoints) {
            Button(
                onClick = onStartProcessing,
                modifier = Modifier
                    .fillMaxWidth()
                    .fenixMinTouchTarget(),
            ) {
                Text(text = "Iniciar procesamiento")
            }
        }

        state.units.forEach { unit ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(
                        width = colors.borderStrokeWidth,
                        color = if (unit.isCompleted) colors.primary else colors.outline,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Unidad ${unit.unitNumber}: ${unit.unitTitle}",
                        style = typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurface,
                    )
                    Text(
                        text = "${unit.completedPoints}/${unit.points.size}",
                        style = typography.labelLarge,
                        color = if (unit.isCompleted) colors.primary else colors.onSurfaceVariant,
                    )
                }

                unit.points.forEach { point ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${point.pointCode} · ${point.title}",
                                style = typography.bodyMedium,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = point.status.displayLabel(),
                                style = typography.labelMedium,
                                color = when (point.status) {
                                    PointQueueStatus.COMPLETED -> colors.primary
                                    PointQueueStatus.PROCESSING -> colors.cooldownAccent
                                    PointQueueStatus.PAUSED_COOLDOWN -> colors.cooldownAccent
                                    PointQueueStatus.QUEUED -> colors.onSurfaceVariant
                                },
                            )
                        }

                        if (point.isCurrent && point.stageLabel != null) {
                            Text(
                                text = "Etapa: ${point.stageLabel}",
                                style = typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }

                        if (point.isEarlyReadable) {
                            TextButton(
                                onClick = { onOpenEarlyReading(point.pointCode) },
                                modifier = Modifier.fenixMinTouchTarget(),
                            ) {
                                Text(
                                    text = "Lectura anticipada de ${point.pointCode}",
                                    style = typography.labelLarge,
                                    color = colors.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun PointQueueStatus.displayLabel(): String = when (this) {
    PointQueueStatus.QUEUED -> "En cola"
    PointQueueStatus.PROCESSING -> "Procesando"
    PointQueueStatus.PAUSED_COOLDOWN -> "En pausa"
    PointQueueStatus.COMPLETED -> "Listo"
}
