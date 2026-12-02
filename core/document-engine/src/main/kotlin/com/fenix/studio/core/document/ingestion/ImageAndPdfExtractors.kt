/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-11-14 22:55:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/ImageAndPdfExtractors.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.fenix.studio.core.document.guardian.LowRamPageBitmapRenderer
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** Imagen suelta (foto de apunte, pizarra): requiere OCR local. */
class ImageDocumentExtractor(
    private val ocrEngine: LocalOcrEngine?,
    internal val maxBytes: Int = 16 * 1024 * 1024,
) : AcademicDocumentExtractor {

    override val formats: Set<AcademicDocumentFormat> = setOf(AcademicDocumentFormat.IMAGE)

    override suspend fun extract(source: DocumentSource, maxPages: Int): ExtractedContent {
        // Valida el tamaño antes que nada: una imagen > maxBytes debe dar TooLarge,
        // incluso cuando no hay motor OCR (no debe reportarse como "necesita OCR").
        val bytes = readBoundedImageBytes(source)

        if (ocrEngine == null) {
            return ExtractedContent(
                pages = emptyList(),
                totalPages = 1,
                mode = ExtractionMode.OCR_REQUIRED,
                isScannedOnly = true,
                warnings = listOf(
                    "La imagen necesita OCR local y esta instalación no tiene motor OCR activo.",
                ),
            )
        }

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return ExtractedContent(
                pages = emptyList(),
                totalPages = 1,
                mode = ExtractionMode.UNSUPPORTED,
                isScannedOnly = true,
                warnings = listOf("No se pudo decodificar la imagen; puede estar dañada."),
            )

        var working = correctSkewIfNeeded(bitmap)
        return try {
            val text = ocrEngine.recognizeText(working)
            ExtractedContent(
                pages = if (text.isBlank()) emptyList() else listOf(RawDocumentPage(1, text)),
                totalPages = 1,
                mode = if (text.isBlank()) ExtractionMode.OCR_REQUIRED else ExtractionMode.NATIVE_TEXT,
                isScannedOnly = true,
                warnings = if (text.isBlank()) {
                    listOf("El OCR no encontró texto legible en la imagen.")
                } else {
                    emptyList()
                },
            )
        } finally {
            if (!working.isRecycled) working.recycle()
        }
    }

    /**
     * Lee la imagen completa hasta [maxBytes]. Si la supera lanza [DocumentTooLargeException]:
     * nunca devuelve bytes truncados como si fueran la imagen completa.
     */
    internal fun readBoundedImageBytes(source: DocumentSource): ByteArray =
        source.openStream().use { stream ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(chunk)
                if (read <= 0) break
                if (total + read > maxBytes) {
                    throw DocumentTooLargeException(
                        "La imagen '${source.fileName}' supera los ${maxBytes / (1024 * 1024)} MiB " +
                            "y no se puede procesar en este dispositivo.",
                    )
                }
                buffer.write(chunk, 0, read)
                total += read
            }
            buffer.toByteArray()
        }
}

/**
 * PDF: primero intenta la capa de texto nativa (PDFBox). Si el documento está escaneado,
 * rasteriza solo las primeras páginas a RGB_565 y las pasa por OCR local.
 *
 * El archivo se copia a un temporal en disco: nunca se carga un PDF completo en RAM.
 */
class PdfDocumentExtractor(
    private val ocrEngine: LocalOcrEngine?,
    internal val maxFileBytes: Long = 160L * 1024 * 1024,
) : AcademicDocumentExtractor {

    override val formats: Set<AcademicDocumentFormat> = setOf(AcademicDocumentFormat.PDF)

    override suspend fun extract(source: DocumentSource, maxPages: Int): ExtractedContent {
        val tempFile = copyToTempFile(source, maxFileBytes)
            ?: return ExtractedContent(
                pages = emptyList(),
                totalPages = 0,
                mode = ExtractionMode.UNSUPPORTED,
                warnings = listOf("No se pudo preparar el PDF para lectura (archivo vacío)."),
            )

        return try {
            val native = extractNativeText(tempFile, maxPages)
            if (native.mode == ExtractionMode.NATIVE_TEXT) {
                native
            } else if (ocrEngine != null) {
                extractWithOcr(tempFile, maxPages, native)
            } else {
                native.copy(
                    warnings = native.warnings + "El PDF no tiene capa de texto y no hay motor OCR activo.",
                )
            }
        } finally {
            tempFile.delete()
        }
    }

    private fun extractNativeText(file: File, maxPages: Int): ExtractedContent {
        return try {
            PDDocument.load(file).use { document ->
                if (document.isEncrypted) {
                    return ExtractedContent(
                        pages = emptyList(),
                        totalPages = 0,
                        mode = ExtractionMode.UNSUPPORTED,
                        warnings = listOf("El PDF está protegido con contraseña."),
                    )
                }

                val totalPages = document.numberOfPages.coerceAtLeast(1)
                val pagesToRead = if (maxPages <= 0) totalPages else minOf(totalPages, maxPages)
                val pages = (1..pagesToRead).mapNotNull { pageNumber ->
                    runCatching {
                        // Se recolectan las cajas de texto y se reordena la página: PDFBox
                        // entrega el texto en orden interno, que en dos columnas o tablas
                        // queda intercalado (P0-2).
                        val collector = FragmentCollectingStripper()
                        collector.startPage = pageNumber
                        collector.endPage = pageNumber
                        collector.getText(document)
                        val pageWidth = document.getPage(pageNumber - 1).cropBox.width
                        val ordered = PdfReadingOrder.reconstruct(collector.fragments, pageWidth)
                        RawDocumentPage(pageNumber, normalize(ordered.text))
                    }.getOrNull()
                }

                val density = if (pages.isEmpty()) {
                    0.0
                } else {
                    pages.sumOf { it.text.trim().length }.toDouble() / pages.size
                }
                val hasTextLayer = density >= MIN_NATIVE_TEXT_CHARS_PER_PAGE

                ExtractedContent(
                    pages = pages,
                    totalPages = totalPages,
                    mode = if (hasTextLayer) ExtractionMode.NATIVE_TEXT else ExtractionMode.OCR_REQUIRED,
                    isScannedOnly = !hasTextLayer,
                    warnings = if (hasTextLayer) {
                        emptyList()
                    } else {
                        listOf(
                            "El PDF no tiene capa de texto suficiente (${"%.1f".format(density)} chars/pág).",
                        )
                    },
                )
            }
        } catch (error: Exception) {
            ExtractedContent(
                pages = emptyList(),
                totalPages = 0,
                mode = ExtractionMode.UNSUPPORTED,
                warnings = listOf("No se pudo leer el PDF: ${error.message ?: "formato inválido"}."),
            )
        }
    }

    private suspend fun extractWithOcr(
        file: File,
        maxPages: Int,
        nativeAttempt: ExtractedContent,
    ): ExtractedContent {
        val descriptor = runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return nativeAttempt

        return try {
            PdfRenderer(descriptor).use { renderer ->
                val totalPages = renderer.pageCount.coerceAtLeast(1)
                val pagesToRead = if (maxPages <= 0) totalPages else minOf(totalPages, maxPages)
                val pages = mutableListOf<RawDocumentPage>()
                val warnings = mutableListOf<String>()

                for (pageIndex in 0 until pagesToRead) {
                    renderer.openPage(pageIndex).use { page ->
                        // 150 DPI: 72 pt/pulgada × (150/72). El plan de bajo RAM recorta
                        // el lado mayor a 2048 px para no romper el techo de memoria.
                        val plan = LowRamPageBitmapRenderer.calculateSafeRgb565Allocation(
                            sourceWidthPx = (page.width * OCR_DPI / 72f).roundToInt().coerceAtLeast(1),
                            sourceHeightPx = (page.height * OCR_DPI / 72f).roundToInt().coerceAtLeast(1),
                        )
                        val rendered = Bitmap.createBitmap(
                            plan.targetWidthPx,
                            plan.targetHeightPx,
                            Bitmap.Config.RGB_565,
                        )
                        var working = rendered
                        try {
                            Canvas(rendered).drawColor(Color.WHITE)
                            page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            working = correctSkewIfNeeded(rendered)
                            val text = ocrEngine?.recognizeText(working).orEmpty()
                            if (text.isNotBlank()) {
                                pages += RawDocumentPage(pageIndex + 1, normalize(text))
                            }
                        } catch (error: Exception) {
                            warnings += "La página ${pageIndex + 1} no se pudo reconocer: ${error.message}."
                        } finally {
                            if (!working.isRecycled) working.recycle()
                            if (!rendered.isRecycled) rendered.recycle()
                        }
                    }
                }

                ExtractedContent(
                    pages = pages,
                    totalPages = totalPages,
                    mode = if (pages.isEmpty()) ExtractionMode.OCR_REQUIRED else ExtractionMode.NATIVE_TEXT,
                    isScannedOnly = true,
                    warnings = warnings + if (pages.isEmpty()) {
                        listOf("El OCR no encontró texto legible en las páginas revisadas.")
                    } else {
                        emptyList()
                    },
                )
            }
        } finally {
            runCatching { descriptor.close() }
        }
    }

    private fun copyToTempFile(source: DocumentSource, maxBytes: Long): File? {
        val tempFile = runCatching { File.createTempFile("fenix_pdf_", ".pdf") }.getOrNull() ?: return null
        return try {
            var total = 0L
            source.openStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (total + read > maxBytes) {
                            throw DocumentTooLargeException(
                                "El PDF '${source.fileName}' supera los ${maxBytes / (1024 * 1024)} MiB " +
                                    "y no se puede procesar en este dispositivo.",
                            )
                        }
                        output.write(buffer, 0, read)
                        total += read
                    }
                }
            }
            if (total == 0L) {
                tempFile.delete()
                return null
            }
            tempFile
        } catch (error: DocumentTooLargeException) {
            tempFile.delete()
            throw error
        } catch (error: Exception) {
            tempFile.delete()
            null
        }
    }

    private fun normalize(raw: String): String = raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .joinToString("\n") { it.trimEnd() }
        .trim()

    private companion object {
        const val MIN_NATIVE_TEXT_CHARS_PER_PAGE = 45.0
    }
}

/**
 * Rotación de corrección si la página está torcida más de `MIN_CORRECTION_DEGREES`.
 * Devuelve el mismo bitmap cuando no hace falta rotar; si rota, recicla el original.
 */
internal fun correctSkewIfNeeded(bitmap: Bitmap): Bitmap {
    if (bitmap.width < 40 || bitmap.height < 40) return bitmap

    val sampleWidth = minOf(bitmap.width, 800)
    val sampleHeight = (bitmap.height.toLong() * sampleWidth / bitmap.width).toInt().coerceAtLeast(1)
    val sample = Bitmap.createScaledBitmap(bitmap, sampleWidth, sampleHeight, false)
    val degrees = try {
        val pixels = IntArray(sampleWidth * sampleHeight)
        sample.getPixels(pixels, 0, sampleWidth, 0, 0, sampleWidth, sampleHeight)
        SkewEstimator.estimateDegrees(pixels, sampleWidth, sampleHeight)
    } finally {
        if (sample !== bitmap) sample.recycle()
    }
    if (abs(degrees) < SkewEstimator.MIN_CORRECTION_DEGREES) return bitmap

    val matrix = Matrix().apply { postRotate(-degrees.toFloat()) }
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
}

/** DPI de rasterizado para OCR: el informe fija 150 DPI. */
internal const val OCR_DPI = 150f

/**
 * `PDFTextStripper` que, en vez de devolver texto plano, acumula fragmentos con su caja.
 * Corta un fragmento cuando el hueco horizontal supera 1,2 alturas de línea, de modo que
 * las celdas de una tabla lleguen separadas al reconstructor.
 */
internal class FragmentCollectingStripper : PDFTextStripper() {

    val fragments = mutableListOf<PdfTextFragment>()

    override fun writeString(text: String, textPositions: List<TextPosition>) {
        if (textPositions.isEmpty()) return
        val height = textPositions.maxOf { it.heightDir }.coerceAtLeast(1f)
        val splitGap = height * 1.2f

        var start = 0
        for (index in 1..textPositions.size) {
            val boundary = index == textPositions.size || run {
                val previous = textPositions[index - 1]
                val next = textPositions[index]
                next.xDirAdj - (previous.xDirAdj + previous.widthDirAdj) > splitGap
            }
            if (boundary) {
                emitFragment(textPositions, start, index, height)
                start = index
            }
        }
    }

    private fun emitFragment(positions: List<TextPosition>, from: Int, to: Int, height: Float) {
        if (to <= from) return
        val slice = positions.subList(from, to)
        val content = slice.joinToString("") { it.unicode ?: "" }
        if (content.isBlank()) return
        val left = slice.minOf { it.xDirAdj }
        val right = slice.maxOf { it.xDirAdj + it.widthDirAdj }
        val top = slice.minOf { it.yDirAdj - it.heightDir }
        fragments += PdfTextFragment(
            text = content,
            x = left,
            y = top,
            width = (right - left).coerceAtLeast(0.1f),
            height = height,
        )
    }
}
