/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-11-15 00:20:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/ingestion/DocumentExtractionEngineTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentExtractionEngineTest {

    private val engine = DocumentExtractionEngine()

    @Test
    fun `plain text is chunked into readable pages with a stable sha256`() = runBlocking {
        val text = "Unidad 1\n\n" + "La intervención profesional se organiza en tres momentos. ".repeat(120)
        val source = sourceOf("apunte.txt", text.toByteArray())

        val outcome = engine.extract(source)

        assertTrue(outcome is DocumentExtractionOutcome.Success)
        val document = (outcome as DocumentExtractionOutcome.Success).document
        assertEquals(AcademicDocumentFormat.PLAIN_TEXT, document.format)
        assertEquals(ExtractionMode.NATIVE_TEXT, document.extractionMode)
        assertTrue(document.pages.size >= 2)
        assertEquals(64, document.sha256Hex.length)
        assertEquals(document.sha256Hex, engine.computeSha256Hex(source))
    }

    @Test
    fun `a 40 page plain text is extracted whole with no triage cap`() = runBlocking {
        val source = sourceOf("programa-completo.txt", fortyPagePlainText().toByteArray())

        val document = (engine.extract(source) as DocumentExtractionOutcome.Success).document

        // El motor de extracción no tiene tope de páginas: las 40 páginas deben llegar.
        assertEquals(40, document.pages.size)
        assertEquals(40, document.totalPages)
        assertTrue(document.fullText.contains(LAST_PAGE_MARKER))
        assertTrue(document.pages.last().text.startsWith(LAST_PAGE_MARKER))
    }

    @Test
    fun `a plain text above 2M characters is extracted whole instead of truncated`() = runBlocking {
        val totalChars = 2_500_000
        val text = "x".repeat(totalChars - 3) + "FIN"
        val source = sourceOf("grande.txt", text.toByteArray())

        val document = (engine.extract(source) as DocumentExtractionOutcome.Success).document

        // Ningún carácter se pierde por el tope: 2.5M chars llegan completos (el tope es 64 Mi).
        assertEquals(totalChars, document.pages.sumOf { it.text.length })
        assertTrue(document.fullText.endsWith("FIN"))
        assertTrue(document.warnings.isEmpty())
    }

    @Test
    fun `a plain text above the safety cap throws instead of returning partial content`() = runBlocking {
        val extractor = PlainTextDocumentExtractor(maxCharacters = 64)
        val source = sourceOf("grande.txt", "x".repeat(65).toByteArray())

        val error = runCatching { extractor.extract(source, Int.MAX_VALUE) }.exceptionOrNull()

        assertTrue(error is DocumentTooLargeException, "se esperaba DocumentTooLargeException, fue $error")
        assertTrue(error!!.message!!.contains("64"))
    }

    @Test
    fun `a zip entry above the per-entry cap throws a typed error naming the entry`() {
        val zip = zipOf("word/document.xml" to "x".repeat(200))
        val source = sourceOf("grande.docx", zip)

        val error = runCatching {
            BoundedZipReader.readSelectedEntries(
                source = source,
                shouldRead = { it == "word/document.xml" },
                maxEntryBytes = 64L,
                maxTotalBytes = 1_000_000L,
            )
        }.exceptionOrNull()

        assertTrue(error is DocumentTooLargeException, "se esperaba DocumentTooLargeException, fue $error")
        assertTrue(error!!.message!!.contains("word/document.xml"))
    }

    @Test
    fun `a zip exceeding the total cap throws a typed error`() {
        val zip = zipOf("a" to "x".repeat(100), "b" to "x".repeat(100))
        val source = sourceOf("grande.docx", zip)

        val error = runCatching {
            BoundedZipReader.readSelectedEntries(
                source = source,
                shouldRead = { true },
                maxEntryBytes = 1_000_000L,
                maxTotalBytes = 150L,
            )
        }.exceptionOrNull()

        assertTrue(error is DocumentTooLargeException, "se esperaba DocumentTooLargeException, fue $error")
        assertTrue(error!!.message!!.contains("150"))
    }

    @Test
    fun `a pdf above the size safety cap throws a typed too-large error`() = runBlocking {
        val extractor = PdfDocumentExtractor(ocrEngine = null, maxFileBytes = 1L * 1024 * 1024)
        val source = sourceOf("enorme.pdf", ByteArray(1_048_577))

        val error = runCatching { extractor.extract(source, Int.MAX_VALUE) }.exceptionOrNull()

        assertTrue(error is DocumentTooLargeException, "se esperaba DocumentTooLargeException, fue $error")
        assertTrue(error!!.message!!.contains("1 MiB"))
    }

    @Test
    fun `an image above the size cap throws a typed too-large error`() {
        val extractor = ImageDocumentExtractor(ocrEngine = null, maxBytes = 1_048_576)
        val source = sourceOf("enorme.jpg", ByteArray(1_048_577))

        val error = runCatching { extractor.readBoundedImageBytes(source) }.exceptionOrNull()

        assertTrue(error is DocumentTooLargeException, "se esperaba DocumentTooLargeException, fue $error")
        assertTrue(error!!.message!!.contains("1 MiB"))
    }

    @Test
    fun `an oversized image becomes a TooLarge outcome even without ocr`() = runBlocking {
        val engine = DocumentExtractionEngine(
            extractors = listOf(ImageDocumentExtractor(ocrEngine = null, maxBytes = 1_048_576)),
        )
        val source = sourceOf("grande.jpg", ByteArray(1_048_577))

        val outcome = engine.extract(source)

        assertTrue(outcome is DocumentExtractionOutcome.TooLarge, "outcome=$outcome")
        assertEquals(64, (outcome as DocumentExtractionOutcome.TooLarge).sha256Hex.length)
        assertTrue(outcome.message.contains("1 MiB"))
    }

    @Test
    fun `a zip with more entries than allowed throws a typed error`() {
        val entries = (1..5).map { "entry$it" to "contenido" }.toTypedArray()
        val zip = zipOf(*entries)
        val source = sourceOf("muchas-entradas.docx", zip)

        val error = runCatching {
            BoundedZipReader.readSelectedEntries(
                source = source,
                shouldRead = { true },
                maxEntryBytes = 1_000_000L,
                maxTotalBytes = 10_000_000L,
                maxEntries = 3,
            )
        }.exceptionOrNull()

        assertTrue(error is DocumentTooLargeException, "se esperaba DocumentTooLargeException, fue $error")
        assertTrue(error!!.message!!.contains("3"))
    }

    @Test
    fun `html is stripped to reading text`() = runBlocking {
        val html = """
            <html><head><style>p{color:red}</style></head>
            <body><h1>Unidad 3</h1><p>Modelos de Estado.</p><script>alert('x')</script></body>
        """.trimIndent()

        val document = (engine.extract(sourceOf("clase.html", html.toByteArray()))
            as DocumentExtractionOutcome.Success).document

        assertTrue(document.fullText.contains("Unidad 3"))
        assertTrue(document.fullText.contains("Modelos de Estado."))
        assertFalse(document.fullText.contains("alert"))
        assertFalse(document.fullText.contains("color:red"))
    }

    @Test
    fun `docx reads word document xml`() = runBlocking {
        val docx = zipOf(
            "word/document.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>Unidad 1: Introducción</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Bibliografía obligatoria</w:t></w:r></w:p>
                  </w:body>
                </w:document>
            """.trimIndent(),
        )

        val document = (engine.extract(sourceOf("programa.docx", docx))
            as DocumentExtractionOutcome.Success).document

        assertEquals(AcademicDocumentFormat.DOCX, document.format)
        assertTrue(document.fullText.contains("Unidad 1: Introducción"))
        assertTrue(document.fullText.contains("Bibliografía obligatoria"))
    }

    @Test
    fun `odt reads content xml`() = runBlocking {
        val odt = zipOf(
            "content.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                    xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
                  <office:body><office:text>
                    <text:h text:outline-level="1">Eje temático 2</text:h>
                    <text:p>Ciudadanía y derechos.</text:p>
                  </office:text></office:body>
                </office:document-content>
            """.trimIndent(),
        )

        val document = (engine.extract(sourceOf("apunte.odt", odt))
            as DocumentExtractionOutcome.Success).document

        assertEquals(AcademicDocumentFormat.ODT, document.format)
        assertTrue(document.fullText.contains("Eje temático 2"))
        assertTrue(document.fullText.contains("Ciudadanía y derechos."))
    }

    @Test
    fun `pptx orders slides numerically and not lexicographically`() = runBlocking {
        val pptx = zipOf(
            "ppt/slides/slide10.xml" to slideXml("Diapositiva diez"),
            "ppt/slides/slide2.xml" to slideXml("Diapositiva dos"),
            "ppt/slides/slide1.xml" to slideXml("Diapositiva uno"),
            "ppt/slides/_rels/slide1.xml.rels" to "<Relationships/>",
        )

        val document = (engine.extract(sourceOf("clase.pptx", pptx))
            as DocumentExtractionOutcome.Success).document

        assertEquals(3, document.pages.size)
        assertTrue(document.pages[0].text.contains("Diapositiva uno"))
        assertTrue(document.pages[1].text.contains("Diapositiva dos"))
        assertTrue(document.pages[2].text.contains("Diapositiva diez"))
    }

    @Test
    fun `epub follows the spine order of the opf`() = runBlocking {
        val epub = zipOf(
            "META-INF/container.xml" to """
                <?xml version="1.0"?>
                <container version="1.0"><rootfiles>
                  <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                </rootfiles></container>
            """.trimIndent(),
            "OEBPS/content.opf" to """
                <?xml version="1.0"?>
                <package><manifest>
                  <item id="c1" href="cap1.xhtml" media-type="application/xhtml+xml"/>
                  <item id="c2" href="cap2.xhtml" media-type="application/xhtml+xml"/>
                </manifest>
                <spine><itemref idref="c2"/><itemref idref="c1"/></spine></package>
            """.trimIndent(),
            "OEBPS/cap1.xhtml" to "<html><body><p>Capítulo uno</p></body></html>",
            "OEBPS/cap2.xhtml" to "<html><body><p>Capítulo dos</p></body></html>",
        )

        val document = (engine.extract(sourceOf("libro.epub", epub))
            as DocumentExtractionOutcome.Success).document

        assertEquals(2, document.pages.size)
        assertTrue(document.pages[0].text.contains("Capítulo dos"))
        assertTrue(document.pages[1].text.contains("Capítulo uno"))
    }

    @Test
    fun `unsupported extension returns a typed unsupported outcome`() = runBlocking {
        val outcome = engine.extract(sourceOf("planilla.xlsx", byteArrayOf(1, 2, 3)))

        assertTrue(outcome is DocumentExtractionOutcome.Unsupported)
        assertEquals(AcademicDocumentFormat.UNKNOWN, (outcome as DocumentExtractionOutcome.Unsupported).format)
    }

    @Test
    fun `a broken docx does not throw and reports unsupported content`() = runBlocking {
        val broken = zipOf("word/styles.xml" to "<styles/>")

        val document = (engine.extract(sourceOf("roto.docx", broken))
            as DocumentExtractionOutcome.Success).document

        assertEquals(ExtractionMode.UNSUPPORTED, document.extractionMode)
        assertTrue(document.warnings.any { it.contains("word/document.xml") })
    }

    @Test
    fun `engine lists every format it can read without ocr`() {
        val formats = engine.supportedFormats()
        assertTrue(AcademicDocumentFormat.DOCX in formats)
        assertTrue(AcademicDocumentFormat.ODT in formats)
        assertTrue(AcademicDocumentFormat.PPTX in formats)
        assertTrue(AcademicDocumentFormat.EPUB in formats)
        assertTrue(AcademicDocumentFormat.MARKDOWN in formats)
        assertTrue(AcademicDocumentFormat.SOURCE_CODE in formats)
        assertTrue(AcademicDocumentFormat.PDF in formats)
    }

    private fun sourceOf(name: String, bytes: ByteArray): DocumentSource =
        DocumentSource(fileName = name, sizeBytes = bytes.size.toLong()) {
            ByteArrayInputStream(bytes)
        }

    /**
     * TXT sintético de exactamente 40 páginas lógicas. Para texto plano una "página" es
     * un bloque de [MarkupText.chunkIntoPages] de 3_000 caracteres: se construyen 39
     * páginas de relleno + una última página marcada, sin saltos de línea intermedios.
     */
    private fun fortyPagePlainText(): String {
        val lastPage = LAST_PAGE_MARKER + "x".repeat(PAGE_CHARACTER_LIMIT - LAST_PAGE_MARKER.length)
        val firstPages = "a".repeat(PAGE_CHARACTER_LIMIT * 39)
        return firstPages + lastPage
    }

    private companion object {
        const val PAGE_CHARACTER_LIMIT = 3_000
        const val LAST_PAGE_MARKER = "ULTIMA-PAGINA-40-CONTENIDO-FINAL"
    }

    private fun slideXml(text: String): String = """
        <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
               xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
          <p:cSld><p:spTree><p:sp><p:txBody>
            <a:p><a:r><a:t>$text</a:t></a:r></a:p>
          </p:txBody></p:sp></p:spTree></p:cSld>
        </p:sld>
    """.trimIndent()

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
