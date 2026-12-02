/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 13:10:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/PdfReadingOrder.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import kotlin.math.abs
import kotlin.math.max

/**
 * Fragmento de texto de una página PDF con su caja en coordenadas de página
 * (origen arriba a la izquierda, como las devuelve PDFBox en modo `yDirAdj`).
 */
data class PdfTextFragment(
    val text: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = x + width
    val bottom: Float get() = y + height
    val centerY: Float get() = y + height / 2f
}

/** Resultado de reordenar una página. */
data class PdfReadingOrderResult(
    val text: String,
    val columnCount: Int,
    val tableRowCount: Int,
)

/**
 * Reconstruye el orden de lectura de una página PDF a partir de las cajas de texto.
 *
 * El extractor plano de PDFBox entrega el texto en el orden interno del archivo, que en
 * documentos de dos columnas o con tablas queda intercalado y produce frases sin sentido.
 * Este reconstructor es determinista y no depende de la disciplina:
 *
 * 1. Agrupa fragmentos en renglones por solapamiento vertical.
 * 2. Detecta tablas: renglones consecutivos con celdas alineadas en las mismas columnas
 *    se emiten como filas `celda | celda | celda`.
 * 3. Detecta zanjas (espacios verticales libres en la mayoría de los renglones) y arma
 *    columnas; lee bloque por bloque, de izquierda a derecha y de arriba a abajo.
 * 4. Los renglones que cruzan una zanja (títulos, fórmulas) se emiten en su posición.
 *
 * Limitación conocida: no interpreta tablas anidadas ni notas al pie ancladas por número;
 * esos casos quedan en el orden de sus coordenadas, nunca truncados.
 */
object PdfReadingOrder {

    private const val MIN_GUTTER_FRACTION = 0.03f
    private const val GUTTER_FREE_LINE_FRACTION = 0.70f
    private const val MIN_COLUMN_FRACTION = 0.08f
    private const val TABLE_ALIGN_TOLERANCE_FRACTION = 0.02f
    private const val MAX_TABLE_CELL_AVG_CHARS = 30
    private const val MAX_TABLE_CELL_CHARS = 45
    private const val MAX_TABLE_CELL_WORDS = 7

    fun reconstruct(fragments: List<PdfTextFragment>, pageWidth: Float): PdfReadingOrderResult {
        val usable = fragments.filter { it.text.isNotBlank() && it.height > 0f && pageWidth > 0f }
        if (usable.isEmpty()) return PdfReadingOrderResult("", 0, 0)

        val medianHeight = median(usable.map { it.height })
        val lines = buildLines(usable, medianHeight)
        val cellGap = max(medianHeight * 1.2f, pageWidth * 0.015f)
        val tableRows = detectTableRows(lines, cellGap, pageWidth)
        val bodyLines = lines.filterIndexed { index, _ -> index !in tableRows.keys }

        val gutters = detectGutters(bodyLines, pageWidth)
        val columnCount = if (gutters.isEmpty()) 1 else gutters.size + 1

        val blocks = mutableListOf<String>()
        var tableRowCount = 0
        var cursor = 0
        while (cursor < lines.size) {
            if (cursor in tableRows) {
                // Las filas de tabla se emiten consecutivas, en su posición original.
                val band = mutableListOf<String>()
                while (cursor < lines.size && cursor in tableRows) {
                    band += tableRows.getValue(cursor).joinToString(" | ")
                    tableRowCount++
                    cursor++
                }
                blocks += band.joinToString("\n")
            } else {
                // Bloque de texto corrido: se lee columna por columna.
                val block = mutableListOf<IndexedValue<Line>>()
                while (cursor < lines.size && cursor !in tableRows) {
                    block += IndexedValue(cursor, lines[cursor])
                    cursor++
                }
                val rendered = readBlock(block, gutters)
                if (rendered.isNotEmpty()) blocks += rendered.joinToString("\n")
            }
        }

        return PdfReadingOrderResult(
            text = blocks.joinToString("\n\n").trim(),
            columnCount = columnCount,
            tableRowCount = tableRowCount,
        )
    }

    private data class Line(
        val fragments: List<PdfTextFragment>,
        val centerY: Float,
    ) {
        val left: Float get() = fragments.minOf { it.x }
        val right: Float get() = fragments.maxOf { it.right }
    }

    private fun buildLines(fragments: List<PdfTextFragment>, medianHeight: Float): List<Line> {
        val tolerance = max(medianHeight * 0.5f, 1f)
        val sorted = fragments.sortedBy { it.centerY }
        val lines = mutableListOf<MutableList<PdfTextFragment>>()
        var currentCenter = Float.NaN
        for (fragment in sorted) {
            if (lines.isEmpty() || abs(fragment.centerY - currentCenter) > tolerance) {
                lines += mutableListOf(fragment)
                currentCenter = fragment.centerY
            } else {
                lines.last() += fragment
            }
        }
        return lines
            .map { group ->
                val ordered = group.sortedBy { it.x }
                Line(
                    fragments = ordered,
                    centerY = group.sumOf { it.centerY.toDouble() }.toFloat() / group.size,
                )
            }
            .sortedBy { it.centerY }
    }

    /** Celdas de un renglón: se corta donde el hueco supera [cellGap]. */
    private fun cellsOf(line: Line, cellGap: Float): List<Pair<Float, String>> {
        val cells = mutableListOf<Pair<Float, String>>()
        var startX = Float.NaN
        val buffer = StringBuilder()
        var previousRight = Float.NaN
        for (fragment in line.fragments) {
            val gap = if (previousRight.isNaN()) 0f else fragment.x - previousRight
            if (!previousRight.isNaN() && gap > cellGap) {
                cells += startX to buffer.toString().trim()
                buffer.clear()
                startX = fragment.x
            } else {
                if (buffer.isNotEmpty()) buffer.append(' ')
                if (startX.isNaN()) startX = fragment.x
            }
            buffer.append(fragment.text.trim())
            previousRight = fragment.right
        }
        if (buffer.isNotBlank()) cells += (if (startX.isNaN()) line.left else startX) to buffer.toString().trim()
        return cells.filter { it.second.isNotEmpty() }
    }

    /**
     * Detecta bandas de tabla: al menos dos renglones consecutivos con la misma cantidad de
     * celdas (≥ 2) y comienzos de celda alineados dentro de la tolerancia.
     */
    private fun detectTableRows(
        lines: List<Line>,
        cellGap: Float,
        pageWidth: Float,
    ): Map<Int, List<String>> {
        val tolerance = pageWidth * TABLE_ALIGN_TOLERANCE_FRACTION
        val cellsByLine = lines.map { cellsOf(it, cellGap) }
        val tableRows = mutableMapOf<Int, List<String>>()

        var index = 0
        while (index < lines.size) {
            val cells = cellsByLine[index]
            if (!looksLikeTable(cells)) {
                index++
                continue
            }
            var end = index
            while (
                end + 1 < lines.size &&
                looksLikeTable(cellsByLine[end + 1]) &&
                cellsByLine[end + 1].size == cells.size &&
                aligned(cells, cellsByLine[end + 1], tolerance)
            ) {
                end++
            }
            if (end > index) {
                for (row in index..end) {
                    tableRows[row] = cellsByLine[row].map { it.second }
                }
                index = end + 1
            } else {
                index++
            }
        }
        return tableRows
    }

    /**
     * Una fila es "de tabla" cuando sus celdas son cortas.
     *
     * Sin este filtro, una página a dos columnas de texto corrido se confunde con una tabla
     * de dos columnas: los renglones largos tienen huecos alineados y celdas de muchas
     * palabras. Las celdas de una tabla real son breves (rótulos, cifras, frases cortas).
     */
    private fun looksLikeTable(cells: List<Pair<Float, String>>): Boolean {
        if (cells.size < 2) return false
        val averageChars = cells.sumOf { it.second.length }.toDouble() / cells.size
        val anyTooLong = cells.any { cell ->
            cell.second.length > MAX_TABLE_CELL_CHARS || cell.second.count { it == ' ' } >= MAX_TABLE_CELL_WORDS
        }
        return averageChars <= MAX_TABLE_CELL_AVG_CHARS && !anyTooLong
    }

    private fun aligned(
        first: List<Pair<Float, String>>,
        second: List<Pair<Float, String>>,
        tolerance: Float,
    ): Boolean = first.indices.all { i -> abs(first[i].first - second[i].first) <= tolerance }

    /**
     * Zanjas: posiciones x libres en al menos el 70 % de los renglones del cuerpo.
     * Se agrupan posiciones contiguas y se descartan las que dejarían columnas muy angostas.
     */
    private fun detectGutters(lines: List<Line>, pageWidth: Float): List<Float> {
        if (lines.size < 3) return emptyList()
        val minGutter = pageWidth * MIN_GUTTER_FRACTION
        val step = max(pageWidth / 400f, 1f)
        val required = (lines.size * GUTTER_FREE_LINE_FRACTION).toInt()

        val freeXs = mutableListOf<Float>()
        var x = 0f
        while (x <= pageWidth) {
            val freeLines = lines.count { line ->
                line.fragments.none { x >= it.x && x <= it.right }
            }
            if (freeLines >= required) freeXs += x
            x += step
        }
        if (freeXs.isEmpty()) return emptyList()

        // Agrupar posiciones contiguas en zanjas y quedarse con su centro.
        val gutters = mutableListOf<Float>()
        var runStart = freeXs.first()
        var previous = freeXs.first()
        for (position in freeXs.drop(1)) {
            if (position - previous > step * 1.5f) {
                if (previous - runStart >= minGutter) gutters += (runStart + previous) / 2f
                runStart = position
            }
            previous = position
        }
        if (previous - runStart >= minGutter) gutters += (runStart + previous) / 2f

        val minColumn = pageWidth * MIN_COLUMN_FRACTION
        val boundaries = listOf(0f) + gutters + listOf(pageWidth)
        return gutters.filterIndexed { index, gutter ->
            val left = boundaries[index]
            val right = boundaries[index + 2]
            val wideEnough = (gutter - left) >= minColumn && (right - gutter) >= minColumn
            // Una zanja solo sirve si hay texto a ambos lados: así se descartan los márgenes.
            // Se mira por fragmento, no por renglón: un renglón a dos columnas abarca ambos lados.
            val hasContentOnBothSides =
                lines.any { line -> line.fragments.any { it.right <= gutter } } &&
                    lines.any { line -> line.fragments.any { it.x >= gutter } }
            wideEnough && hasContentOnBothSides
        }
    }

    /**
     * Lee un bloque sin tablas.
     *
     * Un renglón puede contener fragmentos de dos columnas a la misma altura: se parte por
     * zanja y cada parte se acumula en su columna. Un renglón es "que cruza" solo cuando un
     * **mismo fragmento** atraviesa la zanja (título, fórmula, regla); en ese caso se emite
     * en su posición y se cierra el bloque de columnas anterior.
     */
    private fun readBlock(
        block: List<IndexedValue<Line>>,
        gutters: List<Float>,
    ): List<String> {
        if (gutters.isEmpty() || block.isEmpty()) {
            return block.map { renderLine(it.value) }
        }
        val output = mutableListOf<String>()
        val columns = mutableMapOf<Int, MutableList<String>>()

        fun flushColumns() {
            columns.keys.sorted().forEach { column -> output += columns.getValue(column) }
            columns.clear()
        }

        for (entry in block) {
            val line = entry.value
            val crosses = line.fragments.any { fragment ->
                gutters.any { gutter -> fragment.x < gutter && fragment.right > gutter }
            }
            if (crosses) {
                flushColumns()
                output += renderLine(line)
            } else {
                line.fragments
                    .groupBy { fragment -> gutters.count { fragment.x >= it } }
                    .forEach { (column, fragments) ->
                        columns.getOrPut(column) { mutableListOf() } += fragments
                            .sortedBy { it.x }
                            .joinToString(" ") { it.text.trim() }
                            .trim()
                    }
            }
        }
        flushColumns()
        return output
    }

    private fun renderLine(line: Line): String =
        line.fragments.joinToString(" ") { it.text.trim() }.trim()

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2f
        } else {
            sorted[middle]
        }
    }
}
