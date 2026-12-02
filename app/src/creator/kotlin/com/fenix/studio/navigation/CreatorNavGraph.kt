/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:35:00 -03:00
 * ARCHIVO: app/src/creator/kotlin/com/fenix/studio/navigation/CreatorNavGraph.kt
 * ================================================================================
 */

package com.fenix.studio.navigation

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.fenix.studio.edition.CreatorSessionHandle
import com.fenix.studio.edition.CreatorSessionImpl
import com.fenix.studio.feature.processor.CatedraPreorderedMapScreen
import com.fenix.studio.feature.processor.PreIngestionScreen
import com.fenix.studio.feature.processor.ProcessingMonitorScreen
import com.fenix.studio.feature.processor.ProcessorConfigScreen
import com.fenix.studio.feature.processor.ProposalBuildState

/**
 * Rutas exclusivas de la edición `creator` (`P-05`, `P-05a`, `P-05b`, `P-06`).
 *
 * El `NavHost` compartido solo conoce la firma. En la edición `student` esta
 * función es un no-op y el motor no existe en el APK.
 */
fun NavGraphBuilder.creatorRoutes(
    navController: NavHostController,
    session: CreatorSessionHandle?,
) {
    val creator = session as? CreatorSessionImpl ?: return
    val processorViewModel = creator.processor
    val preIngestionViewModel = creator.preIngestion

    // P-05 Configuración del procesador
    composable(FenixDestinations.P05_PROCESSOR_CONFIG) {
        val state by processorViewModel.uiState.collectAsState()
        ProcessorConfigScreen(
            state = state,
            onSelectModality = processorViewModel::onSelectModality,
            onTitleChanged = processorViewModel::onSubjectOrProjectTitleChanged,
            onProgramaYearChanged = processorViewModel::onProgramaYearChanged,
            onInstruccionesPromptChanged = processorViewModel::onInstruccionesPromptChanged,
            onConfirmConfiguration = {
                if (processorViewModel.onConfirmConfiguration()) {
                    navController.navigate(FenixDestinations.P05A_PRE_INGESTION)
                }
            },
        )
    }

    // P-05a Pre-ingesta multiformato
    composable(FenixDestinations.P05A_PRE_INGESTION) {
        val state by preIngestionViewModel.uiState.collectAsState()
        val proposalBuild by preIngestionViewModel.proposalBuild.collectAsState()
        val wizardState by processorViewModel.uiState.collectAsState()

        // Ready → navegar a P-05b (consumiéndolo para que "Volver" no re-navegue en bucle).
        // Building/Error se muestran dentro de la pantalla.
        LaunchedEffect(proposalBuild) {
            if (proposalBuild is ProposalBuildState.Ready) {
                preIngestionViewModel.onProposalReviewed()
                navController.navigate(FenixDestinations.P05B_CURRICULAR_MATRIX)
            }
        }

        PreIngestionScreen(
            state = state,
            onDocumentsPicked = { uris -> preIngestionViewModel.onDocumentsPicked(uris) },
            onRemove = preIngestionViewModel::onRemove,
            onClearAll = preIngestionViewModel::onClearAll,
            onContinue = {
                preIngestionViewModel.buildProposal(
                    subjectTitle = wizardState.subjectOrProjectTitle,
                    modality = wizardState.modality,
                    programaYear = wizardState.programaYearInput.toIntOrNull(),
                    instruccionesPrompt = wizardState.instruccionesPrompt,
                )
            },
            isBuildingProposal = proposalBuild is ProposalBuildState.Building,
            proposalError = (proposalBuild as? ProposalBuildState.Error)?.message,
        )
    }

    // P-05b Revisión de la cátedra (HITL) y confirmación de persistencia
    composable(FenixDestinations.P05B_CURRICULAR_MATRIX) {
        val persistState by preIngestionViewModel.persistState.collectAsState()
        // `proposalView` incluye las reasignaciones manuales: es lo que se muestra y se guarda.
        val bundle by preIngestionViewModel.proposalView.collectAsState()

        // P-06 sigue siendo una maqueta (`ProcessingMonitorScreen` opera sobre `matrixItems`).
        // Por eso NO navegamos tras `Saved`: mostramos el banner de confirmación en esta
        // pantalla y dejamos la cola de procesamiento para P-06 real.
        CatedraPreorderedMapScreen(
            bundle = bundle,
            persistState = persistState,
            onConfirmSave = preIngestionViewModel::confirmProposal,
            onBack = { navController.popBackStack() },
            onMoveDocument = preIngestionViewModel::moveDocument,
            onUnassignDocument = preIngestionViewModel::unassignDocument,
        )
    }

    // P-06 Monitor de procesamiento
    composable(FenixDestinations.P06_PROCESSING_MONITOR) {
        val state by processorViewModel.uiState.collectAsState()
        ProcessingMonitorScreen(
            state = state,
            onOpenEarlyReading = { _ ->
                navController.navigate(FenixDestinations.P07_CLASSROOMS)
            },
            onExportFormatClick = { _ ->
                // Exportación del taller: se implementa en la Etapa 1.
            },
        )
    }
}
