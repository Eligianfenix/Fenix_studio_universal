/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/CatedraPreorderedMapScreen.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fenix.studio.core.designsystem.modifiers.fenixMinTouchTarget
import com.fenix.studio.core.designsystem.theme.FenixTheme
import com.fenix.studio.core.document.ingestion.CatedraProposalBundle

/**
 * Pantalla `P-05b` real (HITL): revisión táctil de la propuesta de mapeo pre-ordenada
 * antes de persistir. Reemplaza a la maqueta `CurricularMatrixScreen`.
 *
 * Muestra datos reales del [bundle] (nunca inventa): título, conteos, programa rector,
 * unidades con sus puntos y documentos asignados (con badge textual "Sugerencia"), y la
 * tarjeta de globales/huérfanos. Sin bundle, muestra un estado vacío explícito.
 */
@Composable
fun CatedraPreorderedMapScreen(
    bundle: CatedraProposalBundle?,
    persistState: PersistState,
    onConfirmSave: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FenixTheme.colors
    val typography = MaterialTheme.typography

    if (bundle == null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(colors.background)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Revisión de la Cátedra (P-05b)",
                style = typography.titleMedium,
                color = colors.onBackground,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "No hay una propuesta para revisar todavía. Volvé a la carga de material y construí la propuesta.",
                style = typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            MapActionRow(label = "Volver", filled = false, enabled = true, onClick = onBack)
        }
        return
    }

    val ui = buildCatedraPreorderedMapUi(bundle)
    val isSaving = persistState is PersistState.Saving

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(vertical = 20.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Revisión de la Cátedra (P-05b)",
                    style = typography.titleMedium,
                    color = colors.onBackground,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = ui.subjectTitle,
                    style = typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.onSurface,
                )
                Text(
                    text = "${ui.assignedCount} asignado(s) · ${ui.suggestionCount} sugerencia(s) · " +
                        "${ui.globalCount} global(es)",
                    style = typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        ui.programDocument?.let { program ->
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surface)
                        .border(colors.borderStrokeWidth, colors.primary, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Programa rector (SYLLABUS_RECTOR)",
                        style = typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.primary,
                    )
                    DocumentRow(program, colors.primary)
                }
            }
        }

        items(items = ui.units, key = { it.unitNumber }) { unit ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Unidad ${unit.unitNumber}: ${unit.unitTitle}",
                    style = typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.onSurface,
                )
                unit.points.forEach { point ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surface)
                            .border(colors.borderStrokeWidth, colors.outline, RoundedCornerShape(12.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "${point.pointCode} · ${point.pointTitle}",
                            style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onSurface,
                        )
                        if (point.documents.isEmpty()) {
                            Text(
                                text = "Sin documentos asignados.",
                                style = typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        point.documents.forEach { document ->
                            DocumentRow(document, if (document.isSuggestion) colors.cooldownAccent else colors.primary)
                        }
                    }
                }
                if (unit.unitLevelDocuments.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surface)
                            .border(colors.borderStrokeWidth, colors.outline, RoundedCornerShape(12.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Asignaciones a nivel de unidad",
                            style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onSurface,
                        )
                        unit.unitLevelDocuments.forEach { document ->
                            DocumentRow(document, if (document.isSuggestion) colors.cooldownAccent else colors.primary)
                        }
                    }
                }
            }
        }

        if (ui.globalDocuments.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surface)
                        .border(colors.borderStrokeWidth, colors.cooldownAccent, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Documentos globales / huérfanos",
                        style = typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.onSurface,
                    )
                    ui.globalDocuments.forEach { document ->
                        DocumentRow(document, if (document.isSuggestion) colors.cooldownAccent else colors.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            when (persistState) {
                is PersistState.Saving -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = colors.primary,
                        trackColor = colors.outline.copy(alpha = 0.3f),
                    )
                    Text(
                        text = "Guardando la cátedra…",
                        style = typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }

                is PersistState.Saved -> Text(
                    text = "Cátedra guardada correctamente (${persistState.summary.units} unidades, " +
                        "${persistState.summary.materials} materiales). La cola de procesamiento (P-06) se " +
                        "habilita en P0-7b3.",
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.primary,
                )

                is PersistState.Error -> Text(
                    text = persistState.message,
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.error,
                )

                PersistState.Idle -> Unit
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MapActionRow(
                    label = "Confirmar y guardar",
                    filled = true,
                    enabled = !isSaving,
                    onClick = onConfirmSave,
                )
                MapActionRow(
                    label = "Volver",
                    filled = false,
                    enabled = !isSaving,
                    onClick = onBack,
                )
            }
        }
    }
}

@Composable
private fun DocumentRow(document: CatedraDocumentUi, accentColor: Color) {
    val colors = FenixTheme.colors
    val typography = MaterialTheme.typography

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = document.title,
                style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (document.isSuggestion) {
                Text(
                    text = "Sugerencia",
                    style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = accentColor,
                )
            }
        }
        Text(
            text = buildString {
                append(document.roleLabel)
                document.author?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                append(" · ${document.totalPages} pág.")
                append(" · ${document.scorePercent}%")
            },
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun MapActionRow(
    label: String,
    enabled: Boolean,
    filled: Boolean,
    onClick: () -> Unit,
) {
    val colors = FenixTheme.colors
    val typography = MaterialTheme.typography
    val background = when {
        !enabled -> colors.surface
        filled -> colors.primary
        else -> colors.background
    }
    val contentColor = when {
        !enabled -> colors.onSurfaceVariant
        filled -> colors.onPrimary
        else -> colors.onBackground
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .border(
                width = colors.borderStrokeWidth,
                color = if (enabled) colors.primary else colors.outline,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .fenixMinTouchTarget()
            .padding(16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            color = contentColor,
        )
    }
}
