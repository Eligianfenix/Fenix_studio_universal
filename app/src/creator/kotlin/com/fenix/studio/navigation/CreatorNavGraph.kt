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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.fenix.studio.edition.CreatorSessionHandle
import com.fenix.studio.edition.CreatorSessionImpl
import com.fenix.studio.feature.processor.CatedraPreorderedMapScreen
import com.fenix.studio.feature.processor.PreIngestionScreen
import com.fenix.studio.core.database.FenixDatabaseProvider
import com.fenix.studio.feature.processor.PersistState
import com.fenix.studio.feature.processor.ProcessingMonitorScreen
import com.fenix.studio.feature.processor.ProcessorConfigScreen
import com.fenix.studio.feature.processor.ProposalBuildState
import com.fenix.studio.feature.processor.QueueMonitorViewModel
import com.fenix.studio.feature.processor.RoomQueuePlanProvider
import com.fenix.studio.queue.FenixQueueRuntime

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

        // Al guardar, la propuesta ya está en Room: P-06 carga el plan desde ahí y la
        // cola trabaja sobre IDs estables. Se sale de P-05b para no re-guardar.
        LaunchedEffect(persistState) {
            val saved = persistState as? PersistState.Saved ?: return@LaunchedEffect
            navController.navigate(FenixDestinations.p06(saved.summary.catedraId)) {
                popUpTo(FenixDestinations.P05B_CURRICULAR_MATRIX) { inclusive = true }
            }
        }

        CatedraPreorderedMapScreen(
            bundle = bundle,
            persistState = persistState,
            onConfirmSave = preIngestionViewModel::confirmProposal,
            onBack = { navController.popBackStack() },
            onMoveDocument = preIngestionViewModel::moveDocument,
            onUnassignDocument = preIngestionViewModel::unassignDocument,
        )
    }

    // P-06 Monitor de procesamiento real (P1)
    composable(
        route = FenixDestinations.P06_ROUTE,
        arguments = listOf(navArgument("catedraId") { type = NavType.StringType }),
    ) { entry ->
        val catedraId = entry.arguments?.getString("catedraId").orEmpty()
        val context = LocalContext.current
        val monitorViewModel: QueueMonitorViewModel = viewModel(key = "queue_$catedraId") {
            QueueMonitorViewModel(
                queueManager = FenixQueueRuntime.queueManager(context),
                planProvider = RoomQueuePlanProvider(
                    FenixDatabaseProvider.get(context).classroomAndSyllabusDao(),
                ),
                catedraId = catedraId,
            )
        }
        val monitorState by monitorViewModel.uiState.collectAsState()

        ProcessingMonitorScreen(
            state = monitorState,
            onStartProcessing = monitorViewModel::startProcessing,
            onOpenEarlyReading = { _ ->
                navController.navigate(FenixDestinations.P07_CLASSROOMS)
            },
        )
    }
}
