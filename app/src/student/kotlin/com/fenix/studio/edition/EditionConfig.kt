/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:30:00 -03:00
 * ARCHIVO: app/src/student/kotlin/com/fenix/studio/edition/EditionConfig.kt
 * ================================================================================
 */

package com.fenix.studio.edition

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.fenix.studio.core.accessibility.tts.HybridTtsEngine

/**
 * Edición del cliente (`student`).
 *
 * Esta variante **no compila** `:core:document-engine` ni `:feature:processor`:
 * el motor de procesamiento no está empaquetado y no puede extraerse del APK.
 */
object EditionConfig {
    const val IS_CREATOR: Boolean = false
}

/** Sin motor que inicializar en la edición de estudiante. */
object EditionBootstrap {
    fun initialize(context: Context) = Unit
}

/**
 * La edición de estudiante no tiene sesión de procesamiento.
 * Se mantiene la firma para que el `NavHost` compartido compile igual.
 */
@Composable
fun rememberCreatorSessionHandle(): CreatorSessionHandle? = null

/**
 * Edición de estudiante: solo TTS del sistema. No hay motor neuronal ni modelos
 * de voz en el APK.
 */
@Composable
fun rememberTtsEngine(context: Context): HybridTtsEngine =
    remember { HybridTtsEngine(context) }
