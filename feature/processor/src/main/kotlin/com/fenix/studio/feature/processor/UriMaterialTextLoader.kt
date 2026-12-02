/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 16:45:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/UriMaterialTextLoader.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import android.content.Context
import android.net.Uri
import com.fenix.studio.core.document.ingestion.DocumentExtractionEngine
import com.fenix.studio.core.document.ingestion.DocumentExtractionOutcome
import com.fenix.studio.core.document.ingestion.DocumentSource
import com.fenix.studio.core.document.ingestion.MlKitLocalOcrEngine
import com.fenix.studio.core.document.ingestion.RawDocumentPage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Carga el texto completo de un material persistido (`P1`).
 *
 * Reutiliza el mismo `DocumentExtractionEngine` de la pre-ingesta: sin OCR nuevo, sin
 * atajos y sin truncar. El caché es deliberadamente chico (dos documentos) porque la cola
 * procesa punto por punto y los materiales se repiten; así no se retiene una cátedra
 * entera en RAM.
 */
class UriMaterialTextLoader(
    context: Context,
    // El mismo motor que la pre-ingesta, con OCR local: un PDF escaneado no puede
    // devolver cero páginas y hacer fallar la síntesis como si no hubiera material.
    private val extractionEngine: DocumentExtractionEngine =
        DocumentExtractionEngine.withLocalOcr(MlKitLocalOcrEngine()),
    private val cacheSize: Int = 2,
) : MaterialTextLoader {

    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val cache = object : LinkedHashMap<String, List<RawDocumentPage>>(cacheSize, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<RawDocumentPage>>?,
        ): Boolean = size > cacheSize
    }

    override suspend fun load(localUri: String, fileName: String): List<RawDocumentPage> {
        mutex.withLock {
            cache[localUri]?.let { return it }
        }

        val uri = Uri.parse(localUri)
        val source = DocumentSource(fileName = fileName) {
            appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("No se pudo abrir '$fileName' ($localUri).")
        }

        val pages = when (val outcome = extractionEngine.extract(source)) {
            is DocumentExtractionOutcome.Success -> outcome.document.pages
            else -> emptyList()
        }

        if (pages.isNotEmpty()) {
            mutex.withLock { cache[localUri] = pages }
        }
        return pages
    }
}
