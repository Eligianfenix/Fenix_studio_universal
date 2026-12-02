/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 13:20:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/SkewEstimator.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Estimador determinista de inclinación (skew) de una página rasterizada.
 *
 * Una foto de apunte o un PDF escaneado torcido hace que el OCR mezcle renglones. El
 * estimador proyecta los píxeles oscuros sobre el eje horizontal para cada ángulo
 * candidato: cuando el ángulo coincide con la inclinación real del texto, el histograma
 * de filas se vuelve más "picudo" (mayor suma de cuadrados). No usa OpenCV ni redes.
 *
 * El ángulo devuelto es la **inclinación del texto**: positivo significa que el renglón
 * baja hacia la derecha. Para corregir hay que rotar la imagen `-angle` grados.
 */
object SkewEstimator {

    /** Rango máximo de búsqueda; más que esto ya no es un escaneo torcido sino otra cosa. */
    const val DEFAULT_MAX_DEGREES: Double = 3.0

    /** Por debajo de este valor no vale la pena rotar (evita interpolar de más). */
    const val MIN_CORRECTION_DEGREES: Double = 0.5

    private const val DARK_LUMINANCE_THRESHOLD = 160
    private const val TARGET_SAMPLES = 200_000
    private const val MIN_DARK_SAMPLES = 200
    private const val COARSE_STEP_DEGREES = 0.25
    private const val FINE_STEP_DEGREES = 0.05

    /**
     * @param pixels píxeles ARGB empaquetados (`Bitmap.getPixels`).
     * @return inclinación estimada en grados, redondeada a 0,1°.
     */
    fun estimateDegrees(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxDegrees: Double = DEFAULT_MAX_DEGREES,
    ): Double {
        require(width > 0 && height > 0) { "La imagen debe tener dimensiones positivas." }
        require(pixels.size >= width * height) { "El buffer de píxeles no cubre la imagen." }

        val stride = maxOf(1, sqrt((width.toLong() * height.toLong()).toDouble() / TARGET_SAMPLES).roundToInt())
        val xs = ArrayList<Int>(4096)
        val ys = ArrayList<Int>(4096)
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val pixel = pixels[y * width + x]
                val red = (pixel shr 16) and 0xFF
                val green = (pixel shr 8) and 0xFF
                val blue = pixel and 0xFF
                val luminance = (red * 299 + green * 587 + blue * 114) / 1000
                if (luminance < DARK_LUMINANCE_THRESHOLD) {
                    xs += x
                    ys += y
                }
                x += stride
            }
            y += stride
        }
        if (xs.size < MIN_DARK_SAMPLES) return 0.0

        val coarse = searchBestAngle(xs, ys, height, -maxDegrees, maxDegrees, COARSE_STEP_DEGREES)
        val fine = searchBestAngle(
            xs,
            ys,
            height,
            coarse - COARSE_STEP_DEGREES,
            coarse + COARSE_STEP_DEGREES,
            FINE_STEP_DEGREES,
        )
        return (fine * 10.0).roundToInt() / 10.0
    }

    private fun searchBestAngle(
        xs: List<Int>,
        ys: List<Int>,
        height: Int,
        fromDegrees: Double,
        toDegrees: Double,
        stepDegrees: Double,
    ): Double {
        var bestAngle = 0.0
        var bestScore = -1.0
        val padding = (height * tan(Math.toRadians(maxOf(abs(fromDegrees), abs(toDegrees))))).roundToInt() + 2
        val histogram = IntArray(height + padding * 2)

        var angle = fromDegrees
        while (angle <= toDegrees + 1e-9) {
            java.util.Arrays.fill(histogram, 0)
            val slope = tan(Math.toRadians(angle))
            for (index in xs.indices) {
                val shifted = (ys[index] - xs[index] * slope).roundToInt() + padding
                if (shifted in histogram.indices) histogram[shifted]++
            }
            var sumSquares = 0.0
            for (count in histogram) sumSquares += count.toDouble() * count
            if (sumSquares > bestScore) {
                bestScore = sumSquares
                bestAngle = angle
            }
            angle += stepDegrees
        }
        return bestAngle
    }
}
