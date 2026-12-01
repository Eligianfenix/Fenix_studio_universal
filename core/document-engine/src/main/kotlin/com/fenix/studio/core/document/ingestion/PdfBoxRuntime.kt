/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-11-15 13:45:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/PdfBoxRuntime.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

/**
 * Inicialización de PDFBox-Android.
 *
 * `PDFTextStripper` carga glifos y CMaps desde los assets del APK. Si
 * `PDFBoxResourceLoader.init` no se llamó antes, la clase falla al inicializarse y
 * **todos** los PDF aparecen como "formato dañado": la primera vez con
 * `ExceptionInInitializerError` y las siguientes con `NoClassDefFoundError`.
 *
 * Debe llamarse una sola vez, al arrancar la app (`FenixApplication`).
 */
object PdfBoxRuntime {

    @Volatile
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            PDFBoxResourceLoader.init(context.applicationContext)
            initialized = true
        }
    }
}
