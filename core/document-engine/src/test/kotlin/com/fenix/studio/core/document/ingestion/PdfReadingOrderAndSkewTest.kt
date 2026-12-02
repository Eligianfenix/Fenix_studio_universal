/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 13:35:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/ingestion/PdfReadingOrderAndSkewTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tan

class PdfReadingOrderAndSkewTest {

    private fun fragment(text: String, x: Float, y: Float, width: Float = 60f, height: Float = 10f) =
        PdfTextFragment(text = text, x = x, y = y, width = width, height = height)

    @Test
    fun `two columns are read left column first then right column`() {
        val pageWidth = 600f
        val fragments = listOf(
            fragment("La primera línea de la columna izquierda", 50f, 100f, width = 250f),
            fragment("La primera línea de la columna derecha", 330f, 100f, width = 240f),
            fragment("La segunda línea de la columna izquierda", 50f, 120f, width = 250f),
            fragment("La segunda línea de la columna derecha", 330f, 120f, width = 240f),
            fragment("La tercera línea de la columna izquierda", 50f, 140f, width = 250f),
            fragment("La tercera línea de la columna derecha", 330f, 140f, width = 240f),
        )

        val result = PdfReadingOrder.reconstruct(fragments, pageWidth)

        assertEquals(2, result.columnCount)
        assertEquals(
            "La primera línea de la columna izquierda\n" +
                "La segunda línea de la columna izquierda\n" +
                "La tercera línea de la columna izquierda\n" +
                "La primera línea de la columna derecha\n" +
                "La segunda línea de la columna derecha\n" +
                "La tercera línea de la columna derecha",
            result.text,
        )
    }

    @Test
    fun `full width title stays before both columns`() {
        val pageWidth = 600f
        val fragments = listOf(
            fragment("Texto de la primera columna en el primer renglón", 50f, 120f, width = 250f),
            fragment("Texto de la segunda columna en el primer renglón", 330f, 120f, width = 240f),
            fragment("Texto de la primera columna en el segundo renglón", 50f, 140f, width = 250f),
            fragment("Texto de la segunda columna en el segundo renglón", 330f, 140f, width = 240f),
            fragment("Texto de la primera columna en el tercer renglón", 50f, 160f, width = 250f),
            fragment("Texto de la segunda columna en el tercer renglón", 330f, 160f, width = 240f),
            fragment("TÍTULO GENERAL DEL DOCUMENTO", 50f, 80f, width = 500f),
        )

        val result = PdfReadingOrder.reconstruct(fragments, pageWidth)

        assertEquals(
            "TÍTULO GENERAL DEL DOCUMENTO\n" +
                "Texto de la primera columna en el primer renglón\n" +
                "Texto de la primera columna en el segundo renglón\n" +
                "Texto de la primera columna en el tercer renglón\n" +
                "Texto de la segunda columna en el primer renglón\n" +
                "Texto de la segunda columna en el segundo renglón\n" +
                "Texto de la segunda columna en el tercer renglón",
            result.text,
        )
    }

    @Test
    fun `aligned cells become table rows joined with pipes`() {
        val pageWidth = 600f
        val fragments = buildList {
            listOf(100f, 120f, 140f).forEachIndexed { row, y ->
                add(fragment("A${row + 1}", 50f, y))
                add(fragment("B${row + 1}", 250f, y))
                add(fragment("C${row + 1}", 450f, y))
            }
        }

        val result = PdfReadingOrder.reconstruct(fragments, pageWidth)

        assertEquals(3, result.tableRowCount)
        assertEquals("A1 | B1 | C1\nA2 | B2 | C2\nA3 | B3 | C3", result.text)
    }

    @Test
    fun `single column keeps vertical order`() {
        val pageWidth = 600f
        val fragments = listOf(
            fragment("tercera", 60f, 160f),
            fragment("primera", 60f, 100f),
            fragment("segunda", 60f, 130f),
        )

        val result = PdfReadingOrder.reconstruct(fragments, pageWidth)

        assertEquals(1, result.columnCount)
        assertEquals("primera\nsegunda\ntercera", result.text)
    }

    @Test
    fun `words in the same line are joined with a single space`() {
        val pageWidth = 600f
        val fragments = listOf(
            fragment("El", 50f, 100f, width = 12f),
            fragment("concepto", 66f, 100f, width = 50f),
            fragment("central", 120f, 100f, width = 45f),
        )

        val result = PdfReadingOrder.reconstruct(fragments, pageWidth)

        assertEquals("El concepto central", result.text)
    }

    @Test
    fun `empty page returns empty text`() {
        val result = PdfReadingOrder.reconstruct(emptyList(), 600f)

        assertEquals("", result.text)
        assertEquals(0, result.columnCount)
        assertEquals(0, result.tableRowCount)
    }

    @Test
    fun `skew estimator detects zero degrees on straight text`() {
        val (pixels, width, height) = syntheticTextLines(slopeDegrees = 0.0)

        val degrees = SkewEstimator.estimateDegrees(pixels, width, height)

        assertTrue(abs(degrees) < 0.5, "Se esperaba ~0° y dio $degrees")
    }

    @Test
    fun `skew estimator detects text descending to the right`() {
        val (pixels, width, height) = syntheticTextLines(slopeDegrees = 4.0)

        val degrees = SkewEstimator.estimateDegrees(pixels, width, height)

        assertTrue(abs(degrees - 4.0) <= 0.8, "Se esperaba ~4° y dio $degrees")
    }

    @Test
    fun `skew estimator detects text ascending to the right`() {
        val (pixels, width, height) = syntheticTextLines(slopeDegrees = -3.0)

        val degrees = SkewEstimator.estimateDegrees(pixels, width, height)

        assertTrue(abs(degrees + 3.0) <= 0.8, "Se esperaba ~-3° y dio $degrees")
    }

    /**
     * Imagen blanca con renglones negros inclinados [slopeDegrees] (positivo = baja a la
     * derecha). Sirve para verificar el estimador sin depender de Android.
     */
    private fun syntheticTextLines(slopeDegrees: Double): Triple<IntArray, Int, Int> {
        val width = 400
        val height = 320
        val pixels = IntArray(width * height) { WHITE }
        val slope = tan(Math.toRadians(slopeDegrees))
        for (baseline in listOf(40, 80, 120, 160, 200, 240)) {
            for (x in 0 until width) {
                val y = (baseline + x * slope).roundToInt()
                if (y in 1 until height - 1) {
                    pixels[y * width + x] = BLACK
                    pixels[(y + 1) * width + x] = BLACK
                }
            }
        }
        return Triple(pixels, width, height)
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
    }
}
