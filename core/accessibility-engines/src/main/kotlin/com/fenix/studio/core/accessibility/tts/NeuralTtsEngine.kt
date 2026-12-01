/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 03:10:00 -03:00
 * ARCHIVO: core/accessibility-engines/src/main/kotlin/com/fenix/studio/core/accessibility/tts/NeuralTtsEngine.kt
 * ================================================================================
 */

package com.fenix.studio.core.accessibility.tts

/**
 * Contrato de un motor TTS neuronal opcional.
 *
 * La edición `creator` inyecta `NativePiperTtsEngine`; la edición `student` no
 * provee ninguno y `HybridTtsEngine` usa el TTS del sistema. Así el APK del cliente
 * no arrastra el motor ni los modelos.
 */
interface NeuralTtsEngine {

    suspend fun speak(
        text: String,
        speed: Float,
        onPlaybackStart: () -> Unit,
        onComplete: (Boolean) -> Unit,
    )

    fun stop()

    fun release()
}
