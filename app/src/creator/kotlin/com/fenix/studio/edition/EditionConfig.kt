/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:30:00 -03:00
 * ARCHIVO: app/src/creator/kotlin/com/fenix/studio/edition/EditionConfig.kt
 * ================================================================================
 */

package com.fenix.studio.edition

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fenix.studio.core.accessibility.tts.HybridTtsEngine
import com.fenix.studio.core.accessibility.tts.NativePiperTtsEngine
import com.fenix.studio.core.document.ingestion.PdfBoxRuntime
import com.fenix.studio.core.network.catalog.CustomProviderRegistry
import com.fenix.studio.feature.processor.PreIngestionViewModel
import com.fenix.studio.feature.processor.ProcessorViewModel
import com.fenix.studio.queue.FenixQueueRuntime

/**
 * Edición de la creadora (`creator`).
 *
 * Incluye el motor completo y el procesador. Este APK no se distribuye.
 */
object EditionConfig {
    const val IS_CREATOR: Boolean = true
}

/** Inicializa PDFBox-Android antes de que cualquier extractor lo use. */
object EditionBootstrap {
    fun initialize(context: Context) {
        PdfBoxRuntime.initialize(context)
        // Proveedores personalizados importados: deben estar publicados antes de
        // construir el router del chat y de la cola.
        CustomProviderRegistry.initialize(context)
        // Cola única de proceso + WorkManager con la fábrica explícita. Debe correr antes
        // de que P-06 encolar trabajo.
        FenixQueueRuntime.initialize(context)
    }
}

/**
 * ViewModels de la sesión de procesamiento, compartidos por P-05, P-05a, P-05b y P-06.
 *
 * Se crean en el ámbito del `NavHost` para que el lote de pre-ingesta sobreviva a la
 * navegación entre pantallas, igual que antes del split.
 */
internal class CreatorSessionImpl(
    val processor: ProcessorViewModel,
    val preIngestion: PreIngestionViewModel,
) : CreatorSessionHandle

@Composable
fun rememberCreatorSessionHandle(): CreatorSessionHandle? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val processor: ProcessorViewModel = viewModel()
    val preIngestion: PreIngestionViewModel = viewModel {
        PreIngestionViewModel.persistent(context)
    }
    return remember(processor, preIngestion) {
        CreatorSessionImpl(processor, preIngestion)
    }
}

/**
 * Edición creadora: TTS neuronal local (Piper VITS/sherpa-onnx), con el modelo
 * empaquetado en el APK del taller.
 */
@Composable
fun rememberTtsEngine(context: Context): HybridTtsEngine = remember {
    HybridTtsEngine(context, neuralTts = NativePiperTtsEngine(context))
}
