/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:00:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/syllabus/CurricularSyllabusParser.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.syllabus

import com.fenix.studio.core.document.matching.AcademicTextNormalizer
import com.fenix.studio.core.document.matching.BibliographyScopeOrigin
import com.fenix.studio.core.document.matching.SyllabusCitationEntry
import com.fenix.studio.domain.protocolv3.curriculum.ConceptDescriptor
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusPoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusSubpoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusUnit
import java.util.Locale
import java.util.UUID

/**
 * Resultado integral del análisis determinista de un programa universitario heterogéneo
 * (ADR-0017, P0-3). Une el grafo curricular y el inventario bibliográfico reconciliado.
 */
data class ParsedSyllabusResult(
    val syllabusGraph: SyllabusGraph,
    val citationsInventory: List<SyllabusCitationEntry>,
    val detectedHierarchyStyle: String = "UNIDADES_ESTANDAR",
    val hasGeneralUnlinkedBibliography: Boolean = false,
)

/**
 * Analizador Curricular Determinista Resiliente a Formatos Libres (Fase 0).
 *
 * Máquina de estados finitos (FSM) de 5 estados que extrae la jerarquía completa de
 * cualquier programa universitario (Unidades, Bolillas, Módulos, Ejes, Bloques, Guías,
 * Partes o Capítulos) y reconcilia la bibliografía inline, por unidad o general al
 * final del documento a Costo Cero absoluto (0 llamadas a LLM).
 *
 * - Independiente de cualquier universidad o disciplina (Regla Inviolable 2 y 3).
 * - Preserva intacto el `pointCode` oficial del documento rector (`RN-03`).
 * - Reusa `AcademicTextNormalizer` (normalización + SimHash) para no duplicar huellas.
 */
class CurricularSyllabusParser {

    private enum class ParserState {
        HEADER_PREAMBLE,
        INSIDE_UNIT_HEADER,
        INSIDE_UNIT_CONTENTS,
        INSIDE_POINT_BODY,
        INSIDE_UNIT_BIBLIOGRAPHY,
        INSIDE_GENERAL_BIBLIOGRAPHY,
    }

    /**
     * Punto de entrada principal: transforma el texto crudo (o resultado OCR) del
     * programa analítico en un grafo curricular estructurado y un inventario
     * bibliográfico reconciliado. [classroomId] identifica el aula dueña del grafo.
     */
    fun parseSyllabusText(rawSyllabusText: String, classroomId: String = ""): ParsedSyllabusResult {
        val sanitizedLines = sanitizeAndSplitLines(rawSyllabusText)
        // Presencia de al menos un contenedor macro (Unidad/Bolilla/Módulo/Eje/…). Si el
        // documento ES estructurado, las MAYÚSCULAS del preámbulo son metadatos de portada
        // (departamento, carrera, plan, régimen, equipo, año), nunca puntos curriculares.
        // El modo "subtítulos temáticos libres" queda reservado a programas que organizan
        // sus contenidos ÚNICAMENTE con MAYÚSCULAS, sin contenedores (ADR-0011/0017).
        val hasStructuredContainers = sanitizedLines.any { line ->
            MACRO_CONTAINER_REGEX.matchEntire(line.trim()) != null
        }
        var detectedHierarchyStyle = "UNIDADES_ESTANDAR"
        val unitsAccumulator = ArrayList<UnitBuilder>()
        val citationsAccumulator = ArrayList<SyllabusCitationEntry>()
        var currentState = ParserState.HEADER_PREAMBLE
        var currentUnit: UnitBuilder? = null
        var currentPoint: PointBuilder? = null
        // Dentro de CONTENIDOS, un párrafo sin letra abre punto nuevo solo si el
        // anterior cerró oración. Evita cortar párrafos que el extractor parte en
        // varias líneas (típico en PDF), sin depender del contenido de la materia.
        var contentsLineEndedSentence = true

        for (rawLine in sanitizedLines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            // 1. ¿Encabezado de la Bibliografía General al final del documento?
            if (GENERAL_BIBLIOGRAPHY_HEADER_REGEX.matches(line)) {
                currentState = ParserState.INSIDE_GENERAL_BIBLIOGRAPHY
                currentPoint = null
                continue
            }

            // 2. ¿Macro-Contenedor (Unidad, Bolilla, Módulo, Eje, Bloque, Guía, Parte, Capítulo)?
            val macroMatch = MACRO_CONTAINER_REGEX.matchEntire(line)
            if (macroMatch != null) {
                val containerType = macroMatch.groupValues[1].uppercase(Locale.ROOT)
                val rawNumberToken = macroMatch.groupValues[2]
                val trailingTitle = macroMatch.groupValues[3].trim()
                detectedHierarchyStyle = containerType
                val unitIndex = parseOrdinalOrRomanToInt(rawNumberToken, unitsAccumulator.size + 1)
                val officialLabel = "$containerType ${rawNumberToken.uppercase(Locale.ROOT)}"
                val newUnit = UnitBuilder(
                    unitNumber = unitIndex,
                    officialLabel = officialLabel,
                    title = collapseWhitespace(trailingTitle).ifEmpty { officialLabel },
                )
                unitsAccumulator.add(newUnit)
                currentUnit = newUnit
                currentPoint = null
                currentState = ParserState.INSIDE_UNIT_HEADER
                continue
            }

            // 3. ¿Encabezado de Bibliografía de la unidad actual?
            val unitBibMatch = UNIT_BIBLIOGRAPHY_HEADER_REGEX.matchEntire(line)
            if (unitBibMatch != null && currentState != ParserState.INSIDE_GENERAL_BIBLIOGRAPHY) {
                currentState = ParserState.INSIDE_UNIT_BIBLIOGRAPHY
                continue
            }

            // 3.5 ¿Bloque "CONTENIDOS" de la unidad? Es una etiqueta estructural del
            // programa (no una disciplina): sus ítems "a.-", "b)" o párrafos son los
            // puntos curriculares reales de la unidad, no metadatos de portada.
            if (currentUnit != null && CONTENTS_HEADER_REGEX.matches(line)) {
                currentState = ParserState.INSIDE_UNIT_CONTENTS
                currentPoint = null
                contentsLineEndedSentence = true
                continue
            }

            // 4. ¿Sub-encabezado (Obligatoria / Complementaria) que se ignora como cita?
            if (currentState == ParserState.INSIDE_UNIT_BIBLIOGRAPHY ||
                currentState == ParserState.INSIDE_GENERAL_BIBLIOGRAPHY
            ) {
                if (line.length < 65 && !CITATION_LINE_DETECTOR_REGEX.containsMatchIn(line)) {
                    if (COMPLEMENTARY_BIB_SUBHEADER_REGEX.containsMatchIn(line) ||
                        MANDATORY_BIB_SUBHEADER_REGEX.containsMatchIn(line)
                    ) {
                        continue
                    }
                }
            }

            // 5. Evaluación dentro de secciones de Bibliografía (de Unidad o General).
            if (currentState == ParserState.INSIDE_UNIT_BIBLIOGRAPHY ||
                currentState == ParserState.INSIDE_GENERAL_BIBLIOGRAPHY
            ) {
                val scope = if (currentState == ParserState.INSIDE_GENERAL_BIBLIOGRAPHY) {
                    BibliographyScopeOrigin.GENERAL
                } else {
                    BibliographyScopeOrigin.UNIT
                }
                val unitNumber = if (scope == BibliographyScopeOrigin.UNIT) currentUnit?.unitNumber ?: 0 else 0
                parseCitationLine(line, scope, unitNumber, null)?.let { citationsAccumulator.add(it) }
                continue
            }

            // 6. Dentro del bloque CONTENIDOS: cada ítem "a.-", "b)" o párrafo con
            // código decimal es un punto curricular real. Un párrafo sin letra abre
            // punto nuevo si el anterior cerró oración; si no, es continuación del
            // punto activo (el extractor de PDF suele cortar a mitad de frase).
            if (currentState == ParserState.INSIDE_UNIT_CONTENTS && currentUnit != null) {
                val letteredItem = LETTERED_CONTENT_ITEM_REGEX.matchEntire(line)
                val decimalItem = DECIMAL_POINT_REGEX.matchEntire(line)
                val decimalCode = decimalItem?.groupValues?.get(1)?.trim()
                val decimalUnit = decimalCode?.substringBefore('.')?.toIntOrNull()
                if (letteredItem != null) {
                    val letter = letteredItem.groupValues[1].lowercase(Locale.ROOT)
                    val body = letteredItem.groupValues[2].trim()
                    val pointBuilder = createPointBuilderFromText(
                        "${currentUnit.unitNumber}.$letter",
                        body,
                    )
                    currentUnit.points.add(pointBuilder)
                    currentPoint = pointBuilder
                } else if (decimalItem != null && decimalCode != null && decimalUnit == currentUnit.unitNumber) {
                    val pointBuilder = createPointBuilderFromText(
                        decimalCode,
                        decimalItem.groupValues[2].trim(),
                    )
                    currentUnit.points.add(pointBuilder)
                    currentPoint = pointBuilder
                } else {
                    val activePoint = currentPoint
                    val opensNewPoint = activePoint == null ||
                        (contentsLineEndedSentence && startsWithSentenceCase(line))
                    if (opensNewPoint) {
                        val pointIndex = currentUnit.points.size + 1
                        val pointBuilder = createPointBuilderFromText(
                            "${currentUnit.unitNumber}.$pointIndex",
                            line,
                        )
                        currentUnit.points.add(pointBuilder)
                        currentPoint = pointBuilder
                    } else if (activePoint != null) {
                        appendAdditionalTopicsToPoint(activePoint, line)
                    }
                }
                contentsLineEndedSentence = endsSentence(line)
                continue
            }

            // 7. ¿Cita bibliográfica inline debajo de un Punto Temático?
            if (CITATION_LINE_DETECTOR_REGEX.containsMatchIn(line) && currentUnit != null) {
                parseCitationLine(
                    line = line,
                    scope = BibliographyScopeOrigin.INLINE,
                    unitNumber = currentUnit.unitNumber,
                    pointCode = currentPoint?.officialCode,
                )?.let { inlineCitation ->
                    citationsAccumulator.add(inlineCitation)
                    continue
                }
            }

            // 7. ¿Punto con numeración decimal explícita ("1.1", "2.3.1")?
            // En un programa estructurado, antes de la primera unidad los decimales son
            // numeración de secciones de la portada (p. ej. "1.4 . OBJETIVOS…"): no crean
            // unidad implícita. Dentro de una unidad, el código debe pertenecer a esa unidad
            // ("1.1" bajo Unidad 1). En programas sin contenedores se conserva el modo libre.
            val decimalPointMatch = DECIMAL_POINT_REGEX.matchEntire(line)
            if (decimalPointMatch != null) {
                val rawCode = decimalPointMatch.groupValues[1].trim()
                val codeUnit = rawCode.substringBefore('.').toIntOrNull()
                if (hasStructuredContainers &&
                    (currentUnit == null || codeUnit != currentUnit.unitNumber)
                ) {
                    continue
                }
                val activeUnit = currentUnit ?: createImplicitUnit(unitsAccumulator).also { currentUnit = it }
                val pointBody = decimalPointMatch.groupValues[2].trim()
                val segments = rawCode.split(".")
                if (segments.size >= 3 && currentPoint != null && rawCode.startsWith(currentPoint.officialCode + ".")) {
                    currentPoint.subpoints.add(
                        SubpointBuilder(
                            parentPointCode = currentPoint.officialCode,
                            displayCode = rawCode,
                            title = pointBody,
                        ),
                    )
                } else {
                    val pointBuilder = createPointBuilderFromText(rawCode, pointBody)
                    activeUnit.points.add(pointBuilder)
                    currentPoint = pointBuilder
                }
                currentState = ParserState.INSIDE_POINT_BODY
                continue
            }

            // 8. ¿Punto con numeración ordinal simple ("Tema 1:", "2) ...")?
            // En un programa estructurado solo se acepta la forma con palabra clave
            // ("TEMA/PUNTO/SUBTEMA/CONTENIDO 1:"). Un "4." suelto después de las unidades
            // es una sección del documento, no un punto curricular. "CONTENIDOS:" ya no
            // matchea porque la palabra clave exige límite de palabra.
            val ordinalPointMatch = ORDINAL_POINT_REGEX.matchEntire(line)
            if (ordinalPointMatch != null && currentUnit != null) {
                val tokenA = ordinalPointMatch.groupValues[1]
                val tokenB = ordinalPointMatch.groupValues[2]
                if (hasStructuredContainers && tokenA.isEmpty()) {
                    continue
                }
                val activeUnit = currentUnit
                val pointBody = ordinalPointMatch.groupValues[3].trim()
                val rawOrdinal = tokenA.ifEmpty { tokenB }
                val pointIndex = parseOrdinalOrRomanToInt(rawOrdinal, activeUnit.points.size + 1)
                val synthesizedCode = "${activeUnit.unitNumber}.$pointIndex"
                val pointBuilder = createPointBuilderFromText(synthesizedCode, pointBody)
                activeUnit.points.add(pointBuilder)
                currentPoint = pointBuilder
                currentState = ParserState.INSIDE_POINT_BODY
                continue
            }

            // 9. ¿Subpunto alfabético ("a) ...", "b) ...") dentro de un punto activo?
            val letterSubMatch = LETTER_SUBPOINT_REGEX.matchEntire(line)
            if (letterSubMatch != null && currentPoint != null) {
                val letter = letterSubMatch.groupValues[1].lowercase(Locale.ROOT)
                val subBody = letterSubMatch.groupValues[2].trim()
                currentPoint.subpoints.add(
                    SubpointBuilder(
                        parentPointCode = currentPoint.officialCode,
                        displayCode = "${currentPoint.officialCode}.$letter",
                        title = subBody,
                    ),
                )
                continue
            }

            // 9.5 ¿Subtítulo temático en MAYÚSCULAS (programa desestructurado sin contenedores)?
            // Se activa cuando no existen contenedores explícitos (Unidad/Bolilla/Módulo/…); las
            // líneas en MAYÚSCULAS se convierten en puntos sintéticos numerados 1.1, 1.2, 1.3…
            // Bajo una unidad estructurada ya creada (INSIDE_UNIT_HEADER) las MAYÚSCULAS son
            // metadatos del programa rector, no puntos curriculares: no se hardcodean palabras
            // académicas, se valida el estado del autómata.
            if (isUnstructuredSubtitle(line)) {
                if (currentState == ParserState.INSIDE_UNIT_HEADER) continue
                if (hasStructuredContainers && currentState == ParserState.HEADER_PREAMBLE) continue
                val isPendingUnitTitle = currentState == ParserState.INSIDE_UNIT_HEADER &&
                    currentUnit != null &&
                    currentUnit.title == currentUnit.officialLabel
                if (!isPendingUnitTitle) {
                    val activeUnit = currentUnit ?: createImplicitUnit(unitsAccumulator).also { currentUnit = it }
                    val pointIndex = activeUnit.points.size + 1
                    val code = "${activeUnit.unitNumber}.$pointIndex"
                    val pointBuilder = createPointBuilderFromText(code, line)
                    activeUnit.points.add(pointBuilder)
                    currentPoint = pointBuilder
                    currentState = ParserState.INSIDE_POINT_BODY
                    detectedHierarchyStyle = "SUBTITULOS_TEMATICOS_LIBRES"
                    continue
                }
            }

            // 10. Continuación de párrafo dentro de un encabezado de unidad o de un punto.
            if (currentState == ParserState.INSIDE_UNIT_HEADER && currentUnit != null) {
                if (currentUnit.title == currentUnit.officialLabel && line.length < 110) {
                    currentUnit.title = collapseWhitespace(line)
                }
                // Líneas sin numeración explícita bajo una unidad estructurada: se ignoran como
                // metadatos/descripción del programa rector (departamento, carrera, plan, régimen,
                // equipo, introducción, objetivos), no se convierten en puntos curriculares
                // sintéticos. Los puntos reales ya fueron capturados por los pasos 7 y 8.
                // No se hardcodean palabras académicas: se valida la forma numérica del punto.
            } else if (currentState == ParserState.INSIDE_POINT_BODY && currentPoint != null) {
                appendAdditionalTopicsToPoint(currentPoint, line)
            }
        }

        if (unitsAccumulator.isEmpty()) {
            val fallbackUnit = createImplicitUnit(unitsAccumulator)
            val fallbackPoint = createPointBuilderFromText(
                "1.1",
                sanitizedLines.take(15).joinToString(" ").ifBlank { "Contenidos Analíticos" },
            )
            fallbackUnit.points.add(fallbackPoint)
        }
        for (unit in unitsAccumulator) {
            if (unit.points.isEmpty()) {
                unit.points.add(createPointBuilderFromText("${unit.unitNumber}.1", unit.title))
            }
        }

        val builtUnits = unitsAccumulator.map { uBuilder ->
            SyllabusUnit(
                unitNumber = uBuilder.unitNumber,
                unitTitle = uBuilder.title,
                isImplicit = uBuilder.isImplicit,
                points = uBuilder.points.map { pBuilder ->
                    val allPointText = pBuilder.title + " " +
                        pBuilder.concepts.joinToString(" ") { it.canonicalName }
                    SyllabusPoint(
                        pointCode = pBuilder.officialCode,
                        officialTitle = pBuilder.title,
                        primaryConcepts = pBuilder.concepts.toList(),
                        totalPropositions = pBuilder.concepts.sumOf { it.propositionCount }.coerceAtLeast(1),
                        lexicalEntropy = computeLexicalEntropy(allPointText),
                        declaredContent = pBuilder.declaredContent,
                        syntheticSubpoints = pBuilder.subpoints.map { sBuilder ->
                            SyllabusSubpoint(
                                subpointCode = sBuilder.displayCode,
                                displayCodeWithStar = "${sBuilder.displayCode} ✦",
                                parentPointCode = sBuilder.parentPointCode,
                                title = sBuilder.title,
                                assignedConcepts = extractConceptsFromSegment(sBuilder.displayCode, sBuilder.title),
                                computedDensityScore = 0.65,
                            )
                        },
                    )
                },
            )
        }

        val initialGraph = SyllabusGraph(classroomId = classroomId, units = builtUnits)
        val reconciledCitations = reconcileCitationsWithSyllabusGraph(initialGraph, citationsAccumulator)
        val hasGeneralUnlinkedBibliography = reconciledCitations.any { it.isGlobalReference }
        return ParsedSyllabusResult(
            syllabusGraph = initialGraph,
            citationsInventory = reconciledCitations,
            detectedHierarchyStyle = detectedHierarchyStyle,
            hasGeneralUnlinkedBibliography = hasGeneralUnlinkedBibliography,
        )
    }

    /**
     * Vincula las citas de la Bibliografía General o de Unidad con los puntos del
     * programa mediante mención explícita de autor, intersección léxica de tokens y
     * distancia de Hamming SimHash. Si no se alcanza el umbral `>= 0.34` y la cita no
     * tiene unidad, se marca como referencia global (`isGlobalReference`), sin persistir
     * ningún rol material.
     */
    private fun reconcileCitationsWithSyllabusGraph(
        graph: SyllabusGraph,
        rawCitations: List<SyllabusCitationEntry>,
    ): List<SyllabusCitationEntry> {
        if (rawCitations.isEmpty()) return emptyList()
        return rawCitations.map { citation ->
            if (citation.pointOfficialCode != null) return@map citation

            val candidateUnits = if (citation.unitNumber > 0) {
                graph.units.filter { it.unitNumber == citation.unitNumber }
            } else {
                graph.units
            }
            var bestUnitNumber: Int? = if (citation.unitNumber > 0) citation.unitNumber else null
            var bestPointCode: String? = null
            var highestAffinityScore = 0.0

            val surname = extractCanonicalHispanicSurname(citation.authors.firstOrNull().orEmpty())
            val titleTokens = AcademicTextNormalizer.tokenizeSignificant(
                AcademicTextNormalizer.normalize(citation.title),
            )
            val titleSimHash = AcademicTextNormalizer.simHash64(
                AcademicTextNormalizer.normalize(citation.title),
            )

            for (unit in candidateUnits) {
                for (point in unit.points) {
                    val pointNormalizedText = AcademicTextNormalizer.normalize(
                        "${unit.unitTitle} ${point.officialTitle} " +
                            point.primaryConcepts.joinToString(" ") { it.canonicalName },
                    )
                    val pointTokens = AcademicTextNormalizer.tokenizeSignificant(pointNormalizedText)
                    val pointSimHash = AcademicTextNormalizer.simHash64(pointNormalizedText)

                    val authorMentionBonus = if (
                        surname.length >= 3 && pointNormalizedText.contains(surname)
                    ) 0.55 else 0.0
                    val sharedTokens = titleTokens.intersect(pointTokens).size
                    val tokenOverlapScore = if (titleTokens.isNotEmpty()) {
                        sharedTokens.toDouble() / titleTokens.size.coerceAtLeast(1)
                    } else 0.0
                    val hammingDistance = AcademicTextNormalizer.hammingDistance(titleSimHash, pointSimHash)
                    val simHashSimilarity = ((64 - hammingDistance).coerceAtLeast(0)) / 64.0
                    val combinedAffinity = authorMentionBonus +
                        (0.65 * tokenOverlapScore) +
                        (0.35 * simHashSimilarity)

                    if (combinedAffinity > highestAffinityScore) {
                        highestAffinityScore = combinedAffinity
                        bestUnitNumber = unit.unitNumber
                        bestPointCode = point.pointCode
                    }
                }
            }

            when {
                highestAffinityScore >= 0.34 && bestPointCode != null -> {
                    citation.copy(
                        unitNumber = bestUnitNumber ?: citation.unitNumber,
                        pointOfficialCode = bestPointCode,
                    )
                }
                citation.unitNumber > 0 -> {
                    val firstPointOfUnit = graph.units
                        .firstOrNull { it.unitNumber == citation.unitNumber }
                        ?.points?.firstOrNull()?.pointCode
                    citation.copy(pointOfficialCode = firstPointOfUnit)
                }
                else -> {
                    citation.copy(isGlobalReference = true)
                }
            }
        }
    }

    private fun parseCitationLine(
        line: String,
        scope: BibliographyScopeOrigin,
        unitNumber: Int,
        pointCode: String?,
    ): SyllabusCitationEntry? {
        val cleaned = line.trim().removePrefix("-").removePrefix("•").removePrefix("*").trim()
        if (cleaned.length < 10) return null

        val match = CITATION_LINE_DETECTOR_REGEX.find(cleaned)
        val rawSurname: String
        val rawGivenName: String
        val year: Int?
        if (match != null) {
            rawSurname = match.groupValues[1].trim()
            rawGivenName = match.groupValues[2].trim()
            val yearStr = match.groupValues[3].ifEmpty { match.groupValues[4] }
            year = yearStr.take(4).toIntOrNull()
                ?: YEAR_EXTRACTOR_REGEX.find(cleaned)?.groupValues?.get(1)?.toIntOrNull()
        } else {
            if (scope == BibliographyScopeOrigin.INLINE) return null
            val parts = cleaned.split(",", ":", ".", limit = 3)
            if (parts.size < 2) return null
            rawSurname = parts[0].trim()
            rawGivenName = parts.getOrNull(1)?.trim().orEmpty()
            year = YEAR_EXTRACTOR_REGEX.find(cleaned)?.groupValues?.get(1)?.toIntOrNull()
        }

        val normalizedSurname = extractCanonicalHispanicSurname(rawSurname)
        val pageMatch = PAGE_RANGE_REGEX.find(cleaned)
        val pageStart = pageMatch?.groupValues?.get(1)?.toIntOrNull()
        val pageEnd = pageMatch?.groupValues?.get(2)?.toIntOrNull() ?: pageStart
        val extractedTitle = extractWorkTitleFromCitation(cleaned, rawSurname, year)
        val normalizedTitle = AcademicTextNormalizer.normalize(extractedTitle)
        val deterministicId = "CIT-" + UUID.nameUUIDFromBytes(
            "$normalizedSurname|${year ?: 0}|$normalizedTitle".toByteArray(),
        ).toString().take(8).uppercase(Locale.ROOT)

        return SyllabusCitationEntry(
            citationId = deterministicId,
            unitNumber = unitNumber,
            pointOfficialCode = pointCode,
            rawCitation = cleaned,
            authors = listOf("$rawSurname, $rawGivenName".trim(',', ' ')),
            title = extractedTitle,
            pageRangeStart = pageStart,
            pageRangeEnd = pageEnd,
            publicationYear = year,
            scopeOrigin = scope,
            isGlobalReference = false,
        )
    }

    private fun extractWorkTitleFromCitation(
        fullCitation: String,
        authorSurname: String,
        year: Int?,
    ): String {
        var working = fullCitation
        val quotedRegex = Regex("""["«“]([^"»”]{6,160})["»”]""")
        val quotedMatch = quotedRegex.find(working)
        if (quotedMatch != null) {
            return quotedMatch.groupValues[1].trim()
        }
        if (year != null) {
            val yearIdx = working.indexOf(year.toString())
            if (yearIdx != -1 && yearIdx + 4 < working.length) {
                working = working.substring(yearIdx + 4)
                    .trimStart(')', ']', '.', ':', ',', '-', '—', ' ')
            }
        } else {
            val surnameIdx = working.indexOf(authorSurname, ignoreCase = true)
            if (surnameIdx != -1) {
                val afterAuthor = working.substring(surnameIdx + authorSurname.length)
                val sepIdx = afterAuthor.indexOfFirst { it == ':' || it == '.' }
                if (sepIdx != -1 && sepIdx + 1 < afterAuthor.length) {
                    working = afterAuthor.substring(sepIdx + 1).trim()
                }
            }
        }
        val cutRegex = Regex(
            """\b(?:Editorial|Ed\.|Ediciones|pp\.|pág\.|págs\.|cap\.|en\s+[A-ZÁÉÍÓÚÑ])\b""",
            RegexOption.IGNORE_CASE,
        )
        val cutMatch = cutRegex.find(working)
        if (cutMatch != null && cutMatch.range.first > 8) {
            working = working.substring(0, cutMatch.range.first)
        }
        return working.trim('.', ',', ';', ' ', '-', '—')
    }

    /**
     * Extrae el apellido patronímico primario normalizado removiendo partículas
     * hispanas/internacionales ("Aquín de Brignone" -> "aquin", "De la Torre" -> "torre").
     */
    private fun extractCanonicalHispanicSurname(rawAuthorSegment: String): String {
        val normalized = AcademicTextNormalizer.normalize(rawAuthorSegment)
        val particlesToStrip = setOf(
            "de", "del", "la", "las", "los", "vda", "viuda", "van", "von", "da", "dos", "san", "santa",
        )
        val tokens = normalized.split(" ").filter { it.isNotBlank() && it !in particlesToStrip }
        return tokens.firstOrNull().orEmpty()
    }

    private fun sanitizeAndSplitLines(rawText: String): List<String> {
        val ocrFixed = rawText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("""(?<=[a-záéíóúñA-ZÁÉÍÓÚÑ])@(?=[a-záéíóúñA-ZÁÉÍÓÚÑ])"""), "a")
            .replace(Regex("""(?<=[a-záéíóúñA-ZÁÉÍÓÚÑ])0(?=[a-záéíóúñA-ZÁÉÍÓÚÑ])"""), "o")
        return ocrFixed.split('\n')
    }

    /**
     * Detecta un subtítulo temático libre (programa desestructurado): línea corta
     * (8..96 chars), íntegra en MAYÚSCULAS, sin punto final y sin marcadores
     * institucionales. Sirve para abrir un punto dentro de una unidad implícita cuando
     * no existen contenedores estructurados (Unidad/Bolilla/Módulo/…).
     */
    private fun isUnstructuredSubtitle(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 8 || trimmed.length > 96) return false
        if (trimmed.endsWith('.')) return false
        if (trimmed.contains("UNIVERSIDAD") || trimmed.contains("FACULTAD") || trimmed.contains("PROGRAMA")) {
            return false
        }
        val letters = trimmed.filter { it.isLetter() }
        if (letters.length < 3) return false
        return letters.all { it.isUpperCase() }
    }

    private fun collapseWhitespace(value: String): String =
        value.trim().replace(WHITESPACE_RUN_REGEX, " ")

    /** ¿La línea arranca como oración (mayúscula o signo de apertura)? */
    private fun startsWithSentenceCase(line: String): Boolean {
        val first = line.trimStart().firstOrNull() ?: return false
        return first.isUpperCase() || first in SENTENCE_OPENERS
    }

    /** ¿La línea cierra oración, aun con comillas o paréntesis finales? */
    private fun endsSentence(line: String): Boolean {
        val tail = line.trimEnd().trimEnd(*SENTENCE_TRAILING_CLOSERS)
        return tail.lastOrNull()?.let { it in SENTENCE_TERMINATORS } ?: false
    }

    private fun createPointBuilderFromText(officialCode: String, rawTitleAndTopics: String): PointBuilder {
        val segments = rawTitleAndTopics.split(INLINE_TOPIC_SPLITTER_REGEX)
            .map { it.trim().trimEnd('.', ';', ':') }
            .filter { it.length >= 3 }
        val mainTitle = collapseWhitespace(segments.firstOrNull() ?: rawTitleAndTopics)
        val concepts = extractConceptsFromPointSegments(
            officialCode,
            segments.ifEmpty { listOf(mainTitle) },
        )
        return PointBuilder(
            officialCode = officialCode,
            title = mainTitle,
            declaredContent = collapseWhitespace(rawTitleAndTopics),
            concepts = concepts,
        )
    }

    private fun appendAdditionalTopicsToPoint(pointBuilder: PointBuilder, extraLine: String) {
        val extraSegments = extraLine.split(INLINE_TOPIC_SPLITTER_REGEX)
            .map { it.trim().trimEnd('.', ';', ':') }
            .filter { it.length >= 3 }
        val nextStartIndex = pointBuilder.concepts.size + 1
        extraSegments.forEachIndexed { idx, seg ->
            val conceptIndex = nextStartIndex + idx
            pointBuilder.concepts.add(
                buildConcept("CONC-${pointBuilder.officialCode.replace('.', '-')}-$conceptIndex", seg),
            )
        }
        val extraText = collapseWhitespace(extraLine)
        if (extraText.isNotEmpty()) {
            pointBuilder.declaredContent = (pointBuilder.declaredContent + " " + extraText).trim()
        }
    }

    private fun extractConceptsFromPointSegments(
        officialCode: String,
        segments: List<String>,
    ): MutableList<ConceptDescriptor> {
        val list = ArrayList<ConceptDescriptor>(segments.size.coerceAtLeast(1))
        segments.forEachIndexed { index, segment ->
            val cleanName = segment.trim()
            if (cleanName.isNotEmpty()) {
                list.add(buildConcept("CONC-${officialCode.replace('.', '-')}-${index + 1}", cleanName))
            }
        }
        return list
    }

    private fun extractConceptsFromSegment(
        officialCode: String,
        rawSegment: String,
    ): List<ConceptDescriptor> = extractConceptsFromPointSegments(officialCode, listOf(rawSegment))

    private fun buildConcept(conceptId: String, canonicalName: String): ConceptDescriptor {
        val trimmed = canonicalName.take(95)
        return ConceptDescriptor(
            conceptId = conceptId,
            canonicalName = trimmed,
            propositionCount = computePropositionCount(trimmed),
            lexicalEntropyBits = computeLexicalEntropy(trimmed),
        )
    }

    private fun computePropositionCount(canonicalName: String): Int {
        val tokens = AcademicTextNormalizer.tokenizeSignificant(
            AcademicTextNormalizer.normalize(canonicalName),
        )
        return (tokens.size + 1).coerceIn(1, 6)
    }

    private fun computeLexicalEntropy(text: String): Double {
        val uniqueTokens = AcademicTextNormalizer.tokenizeSignificant(
            AcademicTextNormalizer.normalize(text),
        )
        if (uniqueTokens.isEmpty()) return 0.0
        return Math.log(uniqueTokens.size.toDouble()) / Math.log(2.0)
    }

    private fun createImplicitUnit(accumulator: MutableList<UnitBuilder>): UnitBuilder {
        val nextNum = accumulator.size + 1
        return UnitBuilder(
            unitNumber = nextNum,
            officialLabel = "Unidad $nextNum",
            title = "Contenidos Analíticos Unidad $nextNum",
            isImplicit = true,
        ).also { accumulator.add(it) }
    }

    /**
     * Convierte un token de numeración (arábiga, romana `I..XXX`, letra `A..Z` u
     * ordinal en español `Primera..Décima`) en su índice entero 1-based.
     */
    internal fun parseOrdinalOrRomanToInt(rawToken: String, fallbackValue: Int): Int {
        val clean = AcademicTextNormalizer.normalize(rawToken).uppercase(Locale.ROOT)
        clean.toIntOrNull()?.let { return it }

        val wordMap = mapOf(
            "PRIMER" to 1, "PRIMERO" to 1, "PRIMERA" to 1, "UNO" to 1,
            "SEGUNDO" to 2, "SEGUNDA" to 2, "DOS" to 2,
            "TERCER" to 3, "TERCERO" to 3, "TERCERA" to 3, "TRES" to 3,
            "CUARTO" to 4, "CUARTA" to 4, "CUATRO" to 4,
            "QUINTO" to 5, "QUINTA" to 5, "CINCO" to 5,
            "SEXTO" to 6, "SEXTA" to 6, "SEIS" to 6,
            "SEPTIMO" to 7, "SEPTIMA" to 7, "SIETE" to 7,
            "OCTAVO" to 8, "OCTAVA" to 8, "OCHO" to 8,
            "NOVENO" to 9, "NOVENA" to 9, "NUEVE" to 9,
            "DECIMO" to 10, "DECIMA" to 10, "DIEZ" to 10,
        )
        wordMap[clean]?.let { return it }

        val romanValues = mapOf(
            'I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000,
        )
        if (clean.isNotEmpty() && clean.all { it in romanValues }) {
            var total = 0
            var prev = 0
            for (i in clean.length - 1 downTo 0) {
                val current = romanValues[clean[i]] ?: 0
                if (current < prev) total -= current else total += current
                prev = current
            }
            if (total in 1..50) return total
        }

        if (clean.length == 1 && clean[0] in 'A'..'Z') {
            return clean[0] - 'A' + 1
        }
        return fallbackValue
    }

    private class UnitBuilder(
        val unitNumber: Int,
        val officialLabel: String,
        var title: String,
        val points: MutableList<PointBuilder> = ArrayList(),
        val isImplicit: Boolean = false,
    )

    private class PointBuilder(
        val officialCode: String,
        val title: String,
        var declaredContent: String,
        val concepts: MutableList<ConceptDescriptor> = ArrayList(),
        val subpoints: MutableList<SubpointBuilder> = ArrayList(),
    )

    private class SubpointBuilder(
        val parentPointCode: String,
        val displayCode: String,
        val title: String,
    )

    private companion object {
        private val MACRO_CONTAINER_REGEX = Regex(
            pattern = """^\s*(?:(?:\d+[\.\-\)]\s*)?)(UNIDAD(?:\s+TEM[AÁ]TICA)?|BOLILLA|M[OÓ]DULO|EJE(?:\s+TEM[AÁ]TICO)?|BLOQUE(?:\s+TEM[AÁ]TICO)?|GU[IÍ]A(?:\s+DE\s+APRENDIZAJE|\s+DE\s+ESTUDIO)?|PARTE|SECCI[OÓ]N|CAP[IÍ]TULO)\s*(?:N\s*[°ºo\.]?\s*)?([IVXLCDM]+|\d+|[A-Z](?=[\.\:\-\s])|PRIMER[OA]?|SEGUND[OA]|TERCER[OA]?|CUART[OA]|QUINT[OA]|SEXT[OA]|S[EÉ]PTIM[OA]|OCTAV[OA]|NOVEN[OA]|D[EÉ]CIM[OA]|UNO|DOS|TRES|CUATRO|CINCO|SEIS|SIETE|OCHO|NUEVE|DIEZ)\b[\s\.\:\-—–]*(.*)$""",
            option = RegexOption.IGNORE_CASE,
        )
        private val DECIMAL_POINT_REGEX = Regex(
            pattern = """^\s*(?:TEMA|PUNTO|CONTENIDO|APARTADO)?\s*(\d{1,2}(?:\.\d{1,2}){1,3})[\.\)\-\s—–:]+\s*(.+)$""",
            option = RegexOption.IGNORE_CASE,
        )
        private val ORDINAL_POINT_REGEX = Regex(
            pattern = """^\s*(?:(?:TEMA|PUNTO|SUBTEMA|CONTENIDO)\b\s*(\d{1,2}|[A-Z])|(\d{1,2})\s*[\)\.\-—–])\s*[\.\:\-—–]?\s*(.+)$""",
            option = RegexOption.IGNORE_CASE,
        )
        private val LETTER_SUBPOINT_REGEX = Regex(
            pattern = """^\s*([a-zA-Z])[\)\.\-]\s+(.+)$""",
        )
        private val GENERAL_BIBLIOGRAPHY_HEADER_REGEX = Regex(
            pattern = """^\s*(?:\d+[\.\-\)]\s*)?(?:BIBLIOGRAF[IÍ]A\s+GENERAL(?:\s+DE\s+LA\s+C[AÁ]TEDRA|\s+DEL\s+PROGRAMA)?|REFERENCIAS\s+BIBLIOGR[AÁ]FICAS\s+GENERALES|OBRAS\s+CITADAS|FUENTES\s+DOCUMENTALES\s+GENERALES)\s*:?\s*$""",
            option = RegexOption.IGNORE_CASE,
        )
        private val UNIT_BIBLIOGRAPHY_HEADER_REGEX = Regex(
            pattern = """^\s*(?:•|\-|\*|\d+[\.\)])?\s*(?:BIBLIOGRAF[IÍ]A(?:\s+DE\s+LA\s+UNIDAD|\s+ESPEC[IÍ]FICA|\s+DEL\s+M[OÓ]DULO|\s+DE\s+LA\s+BOLILLA)?|LECTURAS\s+RECOMENDADAS|MATERIAL\s+DE\s+LECTURA|FUENTES\s+DE\s+INFORMACI[OÓ]N)\s*:?\s*(.*)$""",
            option = RegexOption.IGNORE_CASE,
        )
        private val MANDATORY_BIB_SUBHEADER_REGEX = Regex(
            pattern = """\b(OBLIGATORIA|TRONCAL|DOCTRINA\s+CENTRAL|FUNDAMENTAL|B[AÁ]SICA|ESPEC[IÍ]FICA)\b""",
            option = RegexOption.IGNORE_CASE,
        )
        private val COMPLEMENTARY_BIB_SUBHEADER_REGEX = Regex(
            pattern = """\b(COMPLEMENTARIA|DE\s+CONSULTA|AMPLIATORIA|OPTATIVA|PR[AÁ]CTICA|CASU[IÍ]STICA|JURISPRUDENCIA|FALLOS)\b""",
            option = RegexOption.IGNORE_CASE,
        )
        private val CITATION_LINE_DETECTOR_REGEX = Regex(
            pattern = """^\s*(?:[\-•\*]\s*|\[\d+\]\s*|\d+\.\s*)?([A-ZÁÉÍÓÚÑÜ][a-záéíóúñüA-ZÁÉÍÓÚÑÜ\-\s]{1,35}),\s*([A-ZÁÉÍÓÚÑÜ][a-záéíóúñü\.\s]{0,25}?)(?:\s*[\(\[]\s*(\d{4}[a-z]?)\s*[\)\]]|\s*[\.,;]\s*(\d{4}[a-z]?)\b|\s*[\:\.\-—]\s*["«“]?[A-ZÁÉÍÓÚÑÜ])""",
            option = RegexOption.IGNORE_CASE,
        )
        private val PAGE_RANGE_REGEX = Regex(
            pattern = """\b(?:pp?\.|p[aá]gs?\.|p[aá]ginas?)\s*(\d{1,4})\s*(?:[\-–—a]\s*(\d{1,4}))?\b""",
            option = RegexOption.IGNORE_CASE,
        )
        private val YEAR_EXTRACTOR_REGEX = Regex("""\b(18\d{2}|19\d{2}|20[0-3]\d)[a-z]?\b""")
        private val INLINE_TOPIC_SPLITTER_REGEX = Regex("""(?:\.\s+\-\s+|(?<=[\.\!\?;])\s+)""")
        private val WHITESPACE_RUN_REGEX = Regex("""\s+""")

        /** Etiqueta estructural del bloque de temas de una unidad. */
        private val CONTENTS_HEADER_REGEX = Regex(
            pattern = """^\s*CONTENIDOS?(?:\s+M[IÍ]NIMOS)?\s*:?\s*$""",
            option = RegexOption.IGNORE_CASE,
        )

        /** Signos con los que un párrafo de contenidos puede abrir oración. */
        private val SENTENCE_OPENERS = setOf('¿', '¡', '“', '"', '‘', '\'', '(', '[')

        /** Puntuación que indica que el párrafo anterior terminó una oración. */
        private val SENTENCE_TERMINATORS = setOf('.', ';', ':', '!', '?', '…')

        /** Cierres que pueden seguir al punto final y no deben ocultarlo. */
        private val SENTENCE_TRAILING_CLOSERS = charArrayOf('"', '\'', '”', '’', ')', ']', '}')

        /** Ítem de contenido: "a.- ...", "b) ...", "c. ...", "F- ...". */
        private val LETTERED_CONTENT_ITEM_REGEX = Regex(
            pattern = """^\s*([a-zA-Z])\s*[\)\.\-—–]+\s*(.+)$""",
        )
    }
}
