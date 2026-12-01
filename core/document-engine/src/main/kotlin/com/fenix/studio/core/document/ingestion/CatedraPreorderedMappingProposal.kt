/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-11-15 01:50:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/CatedraPreorderedMappingProposal.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.matching.AcademicTextNormalizer
import com.fenix.studio.core.document.matching.AuthorCanonical
import com.fenix.studio.core.document.matching.BibliographicFuzzyMatcher
import com.fenix.studio.core.document.matching.CitationMatchResult
import com.fenix.studio.core.document.matching.MaterialType
import com.fenix.studio.core.document.matching.SyllabusCitationEntry
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import kotlinx.serialization.Serializable
import kotlin.math.min

/** Piso de asignación por cita: por debajo de `0.60` el archivo queda huérfano (ADR-0017, P0-4). */
internal const val ASSIGNMENT_FLOOR: Double = 0.60

/** Afinidad conceptual mínima para anclar un archivo sin cita a un punto del grafo (Dossier 3, Q24). */
internal const val CONCEPTUAL_AFFINITY_THRESHOLD: Double = 0.42

/**
 * Asignación propuesta por el motor difuso entre un archivo del lote y un punto del
 * programa. Es una **propuesta**, no una verdad: la persona usuaria la confirma o la
 * corrige antes de ingerir.
 */
@Serializable
data class MatchedDocumentAssignment(
    val documentId: String,
    val originalFileName: String,
    val sha256Hash: String,
    val totalPages: Int,
    val isScannedOnly: Boolean,
    val detectedAuthorCanonical: AuthorCanonical?,
    val detectedTitle: String,
    val assignedUnitNumber: Int?,
    val assignedPointOfficialCode: String?,
    val assignedMaterialType: MaterialRoleType,
    val matchedCitationId: String?,
    val targetPhysicalPageStart: Int?,
    val targetPhysicalPageEnd: Int?,
    val pageOffsetDelta: Int,
    val combinedConfidenceScore: Double,
    val matchJustification: String,
    val isSuggestion: Boolean = false,
)

/**
 * Propuesta completa de mapeo pre-ordenado de una cátedra, lista para revisión táctil.
 *
 * [assignmentsByPointCode] agrupa por código oficial de punto (o `UNIDAD_n` si la cita
 * no tiene punto). [globalOrUnassignedDocuments] contiene lo que el motor no pudo
 * anclar: material complementario, programa oficial, referencias globales y huérfanos.
 */
@Serializable
data class CatedraPreorderedMappingProposal(
    val catedraId: String,
    val subjectTitle: String,
    val syllabusGraph: SyllabusGraph? = null,
    val assignmentsByPointCode: Map<String, List<MatchedDocumentAssignment>> = emptyMap(),
    val globalOrUnassignedDocuments: List<MatchedDocumentAssignment> = emptyList(),
    val consolidatedAuthors: List<AuthorCanonical> = emptyList(),
    val warnings: List<String> = emptyList(),
) {
    val totalAssigned: Int
        get() = assignmentsByPointCode.values.sumOf { it.size }

    val totalDocuments: Int
        get() = totalAssigned + globalOrUnassignedDocuments.size
}

/**
 * Motor de mapeo difuso archivo → punto curricular (`F4b`).
 *
 * No modifica el parser curricular ni la base de datos: produce una propuesta
 * serializable que después la UI revisa y persiste.
 *
 * Reglas de decisión, en orden:
 * 1. Si el archivo se anuncia como programa analítico **y supera las 25 páginas**, se
 *    marca `SYLLABUS_RECTOR`; si no, lo clasifica la cascada Q24 (regla 5).
 * 2. Si coincide con una cita (`≥ 0.72`) se asigna fuerte a su punto; entre `0.60` y
 *    `0.72` queda como **sugerencia** a confirmar. Por debajo de `0.60` no se asigna.
 * 3. Las citas `isGlobalReference` o con `unitNumber <= 0` no se anclan a ningún punto
 *    y no crean `UNIDAD_0`: van a `globalOrUnassignedDocuments` como
 *    `COMPLEMENTARY_SUPPORT` (Resolución Forense 12). Nota: esta regla aplica solo
 *    cuando la cita global alcanza el piso de asignación (`≥ 0.60`). Una cita global
 *    con score `< 0.60` no se considera coincidencia: el documento sigue el flujo
 *    normal (afinidad conceptual si hay grafo, o cascada Q24).
 * 4. Si no hay cita, se busca afinidad conceptual contra los puntos del grafo (`≥ 0.42`);
 *    si alcanza el umbral, se asigna como sugerencia. Sin grafo, no aplica.
 * 5. Si nada de lo anterior aplica, se clasifica por la cascada Q24 (extensión, páginas
 *    y encabezados) y queda fuera de los puntos para revisión humana.
 */
class CatedraPreorderedMapper(
    private val matcher: BibliographicFuzzyMatcher = BibliographicFuzzyMatcher(),
    private val candidateExtractor: DocumentCandidateExtractor = DocumentCandidateExtractor(),
) {

    fun propose(
        catedraId: String,
        subjectTitle: String,
        documents: List<RawAcademicDocument>,
        citations: List<SyllabusCitationEntry>,
        syllabusGraph: SyllabusGraph? = null,
    ): CatedraPreorderedMappingProposal {
        val warnings = mutableListOf<String>()
        val seenHashes = mutableSetOf<String>()
        val assigned = linkedMapOf<String, MutableList<MatchedDocumentAssignment>>()
        val unassigned = mutableListOf<MatchedDocumentAssignment>()
        val authors = linkedMapOf<String, AuthorCanonical>()

        documents.forEach { document ->
            if (!seenHashes.add(document.sha256Hex)) {
                warnings += "'${document.fileName}' está repetido en el lote (SHA-256 idéntico); se procesó una sola vez."
                return@forEach
            }

            val candidate = candidateExtractor.extract(document)

            if (isAnnouncedProgram(candidate)) {
                unassigned += baseAssignment(
                    candidate = candidate,
                    role = MaterialType.CANONICAL_PROGRAM.toMaterialRoleType(),
                    score = 1.0,
                    justification = "Detectado como programa oficial de cátedra.",
                )
                return@forEach
            }

            val best = matcher.bestCitationMatch(candidate, citations)

            if (best != null && assignmentDisposition(best.combinedScore) != AssignmentDisposition.ORPHAN) {
                // Referencia global (Resolución Forense 12): no se ancla a ningún punto
                // y jamás crea una clave `UNIDAD_0`.
                if (best.citation.isGlobalReference || best.citation.unitNumber <= 0) {
                    unassigned += baseAssignment(
                        candidate = candidate,
                        role = MaterialType.GLOBAL_REFERENCE_MATERIAL.toMaterialRoleType(),
                        score = best.combinedScore,
                        justification = "Referencia global de cátedra: no se ancla a un punto.",
                        isSuggestion = assignmentDisposition(best.combinedScore) == AssignmentDisposition.SUGGESTION,
                    )
                    return@forEach
                }

                val assignment = toAssignment(candidate, best)
                val groupKey = assignment.assignedPointOfficialCode
                    ?: "UNIDAD_${assignment.assignedUnitNumber ?: 0}"
                assigned.getOrPut(groupKey) { mutableListOf() } += assignment
                best.authorCanonical?.let { canonical ->
                    val existing = authors[canonical.rootPatronymicLexeme]
                    authors[canonical.rootPatronymicLexeme] = if (existing != null) {
                        existing.copy(aliases = existing.aliases + canonical.aliases)
                    } else {
                        canonical
                    }
                }
                return@forEach
            }

            // Afinidad conceptual (≥ 0.42): solo si no hubo cita asignable y hay grafo.
            if (syllabusGraph != null) {
                val conceptual = findBestConceptualPoint(candidate, syllabusGraph)
                if (conceptual != null) {
                    assigned.getOrPut(conceptual.pointCode) { mutableListOf() } += baseAssignment(
                        candidate = candidate,
                        role = MaterialType.CORE_THEORY.toMaterialRoleType(),
                        score = conceptual.score,
                        justification = "Afinidad conceptual",
                        assignedUnitNumber = conceptual.unitNumber,
                        assignedPointOfficialCode = conceptual.pointCode,
                        isSuggestion = true,
                    )
                    return@forEach
                }
            }

            unassigned += baseAssignment(
                candidate = candidate,
                role = classifyUnassigned(candidate).toMaterialRoleType(),
                score = best?.combinedScore ?: 0.0,
                justification = best?.let {
                    "Sin coincidencia suficiente (${it.justification}). Queda para asignación manual."
                } ?: "Sin citas comparables en el programa. Queda para asignación manual.",
            )
        }

        return CatedraPreorderedMappingProposal(
            catedraId = catedraId,
            subjectTitle = subjectTitle,
            syllabusGraph = syllabusGraph,
            assignmentsByPointCode = assigned,
            globalOrUnassignedDocuments = unassigned,
            consolidatedAuthors = authors.values.toList(),
            warnings = warnings,
        )
    }

    private fun toAssignment(
        candidate: DocumentCandidateMetadata,
        match: CitationMatchResult,
    ): MatchedDocumentAssignment {
        val citation = match.citation
        val offset = candidate.calculatedPageOffset
        val lastPage = candidate.totalPages.coerceAtLeast(1)
        val physicalStart = citation.pageRangeStart
            ?.let { printed -> (printed + offset).coerceIn(1, lastPage) }
        val physicalEnd = citation.pageRangeEnd
            ?.let { printed -> (printed + offset).coerceIn(physicalStart ?: 1, lastPage) }

        return MatchedDocumentAssignment(
            documentId = candidate.documentId,
            originalFileName = candidate.originalFileName,
            sha256Hash = candidate.sha256Hash,
            totalPages = candidate.totalPages,
            isScannedOnly = candidate.isScannedOnly,
            detectedAuthorCanonical = match.authorCanonical,
            detectedTitle = citation.title.ifBlank { candidate.candidateTitle },
            assignedUnitNumber = citation.unitNumber,
            assignedPointOfficialCode = citation.pointOfficialCode,
            assignedMaterialType = roleFor(citation),
            matchedCitationId = citation.citationId,
            targetPhysicalPageStart = physicalStart ?: 1,
            targetPhysicalPageEnd = physicalEnd ?: lastPage,
            pageOffsetDelta = offset,
            combinedConfidenceScore = match.combinedScore,
            matchJustification = if (match.isStrongMatch) {
                "Coincidencia fuerte: ${match.justification}."
            } else {
                "Sugerencia a confirmar: ${match.justification}."
            },
            isSuggestion = !match.isStrongMatch,
        )
    }

    private fun baseAssignment(
        candidate: DocumentCandidateMetadata,
        role: MaterialRoleType,
        score: Double,
        justification: String,
        assignedUnitNumber: Int? = null,
        assignedPointOfficialCode: String? = null,
        isSuggestion: Boolean = false,
    ): MatchedDocumentAssignment = MatchedDocumentAssignment(
        documentId = candidate.documentId,
        originalFileName = candidate.originalFileName,
        sha256Hash = candidate.sha256Hash,
        totalPages = candidate.totalPages,
        isScannedOnly = candidate.isScannedOnly,
        detectedAuthorCanonical = null,
        detectedTitle = candidate.candidateTitle,
        assignedUnitNumber = assignedUnitNumber,
        assignedPointOfficialCode = assignedPointOfficialCode,
        assignedMaterialType = role,
        matchedCitationId = null,
        targetPhysicalPageStart = 1,
        targetPhysicalPageEnd = candidate.totalPages.coerceAtLeast(1),
        pageOffsetDelta = candidate.calculatedPageOffset,
        combinedConfidenceScore = min(1.0, score),
        matchJustification = justification,
        isSuggestion = isSuggestion,
    )

    /**
     * Detecta un programa analítico rector solo cuando además supera el umbral de
     * páginas de Q24 (`> CANONICAL_PROGRAM_MIN_PAGES`). Un archivo corto con la
     * palabra "Programa" en el nombre o el encabezado **no** es programa rector: se
     * deja que la cascada Q24 lo clasifique.
     *
     * Si en el futuro la UI marca explícitamente "este archivo es el programa", ese
     * flag reemplazará esta heurística (no habrá que inferirlo por texto/páginas).
     */
    private fun isAnnouncedProgram(candidate: DocumentCandidateMetadata): Boolean =
        candidate.totalPages > CANONICAL_PROGRAM_MIN_PAGES &&
            (PROGRAM_PATTERN.containsMatchIn(candidate.rawHeaderText) ||
                PROGRAM_PATTERN.containsMatchIn(candidate.originalFileName))

    /**
     * Cascada determinista de la Resolución Forense 24. No adivina contenido: usa
     * formato, cantidad de páginas y encabezados explícitos. Devuelve el
     * [MaterialType] del informe; el rol persistido se obtiene con [MaterialType.toMaterialRoleType].
     *
     * Reglas, en orden (fieles a `Arquitectura e Ingesta Fénix v3.0` §2.2):
     * 1. `.pptx` / `.ppt` / `.odp` → `CLASS_NOTES` (diapositivas).
     * 2. 1–4 páginas + encabezado complementario → `COMPLEMENTARY_CASE`.
     * 3. nombre de archivo con encabezado complementario → `COMPLEMENTARY_CASE`.
     * 4. >25 páginas + "Programa" → `CANONICAL_PROGRAM`.
     * 5. ≤8 páginas → `COMPLEMENTARY_CASE`; si no, `CORE_THEORY`.
     */
    internal fun classifyUnassigned(candidate: DocumentCandidateMetadata): MaterialType {
        val extension = candidate.fileExtension.lowercase()
        if (extension in PRESENTATION_EXTENSIONS) return MaterialType.CLASS_NOTES
        if (candidate.totalPages in 1..COMPLEMENTARY_CASE_MAX_PAGES &&
            COMPLEMENTARY_PATTERN.containsMatchIn(candidate.rawHeaderText)
        ) {
            return MaterialType.COMPLEMENTARY_CASE
        }
        if (COMPLEMENTARY_PATTERN.containsMatchIn(candidate.originalFileName)) {
            return MaterialType.COMPLEMENTARY_CASE
        }
        if (candidate.totalPages > CANONICAL_PROGRAM_MIN_PAGES &&
            PROGRAM_PATTERN.containsMatchIn(candidate.rawHeaderText)
        ) {
            return MaterialType.CANONICAL_PROGRAM
        }
        return if (candidate.totalPages <= SHORT_DOCUMENT_MAX_PAGES) {
            MaterialType.COMPLEMENTARY_CASE
        } else {
            MaterialType.CORE_THEORY
        }
    }

    /**
     * Busca el punto del grafo con mayor afinidad conceptual con un archivo sin cita.
     * Compara los tokens significativos del archivo contra `officialTitle` +
     * `primaryConcepts` de cada punto. Devuelve el mejor solo si alcanza
     * [CONCEPTUAL_AFFINITY_THRESHOLD].
     */
    private fun findBestConceptualPoint(
        candidate: DocumentCandidateMetadata,
        graph: SyllabusGraph,
    ): ConceptualAffinityMatch? {
        var bestUnit: Int? = null
        var bestPoint: String? = null
        var bestScore = 0.0

        for (unit in graph.units) {
            for (point in unit.points) {
                val pointText = AcademicTextNormalizer.normalize(
                    "${point.officialTitle} ${point.primaryConcepts.joinToString(" ") { it.canonicalName }}",
                )
                val pointTokens = AcademicTextNormalizer.tokenizeSignificant(pointText)
                val similarity = matcher.computeTokenWeightedLevenshteinSimilarity(
                    tokensA = pointTokens,
                    tokensB = candidate.significantTokens,
                )
                if (similarity > bestScore) {
                    bestScore = similarity
                    bestUnit = unit.unitNumber
                    bestPoint = point.pointCode
                }
            }
        }

        if (bestUnit == null || bestPoint == null || bestScore < CONCEPTUAL_AFFINITY_THRESHOLD) {
            return null
        }
        return ConceptualAffinityMatch(bestUnit, bestPoint, bestScore)
    }

    private fun roleFor(citation: SyllabusCitationEntry): MaterialRoleType =
        materialTypeFor(citation).toMaterialRoleType()

    private fun materialTypeFor(citation: SyllabusCitationEntry): MaterialType {
        val marker = AcademicTextNormalizer.normalize(citation.rawCitation)
        return when {
            citation.isGlobalReference -> MaterialType.GLOBAL_REFERENCE_MATERIAL
            COMPLEMENTARY_PATTERN.containsMatchIn(citation.rawCitation) -> MaterialType.COMPLEMENTARY_CASE
            marker.contains("anexo") || marker.contains("anexos") -> MaterialType.CLASS_NOTES
            else -> MaterialType.CORE_THEORY
        }
    }

    private data class ConceptualAffinityMatch(
        val unitNumber: Int,
        val pointCode: String,
        val score: Double,
    )

    private companion object {
        const val COMPLEMENTARY_CASE_MAX_PAGES = 4
        const val CANONICAL_PROGRAM_MIN_PAGES = 25
        const val SHORT_DOCUMENT_MAX_PAGES = 8

        val PRESENTATION_EXTENSIONS = setOf("pptx", "ppt", "odp")
        val PROGRAM_PATTERN = Regex(
            """\b(PROGRAMA\s+ANAL[IÍ]TICO|PROGRAMA\s+DE\s+EXAMEN|PROGRAMA\s+DE\s+LA\s+ASIGNATURA|PLANIFICACI[OÓ]N\s+DE\s+C[AÁ]TEDRA)\b""",
            RegexOption.IGNORE_CASE,
        )
        val COMPLEMENTARY_PATTERN = Regex(
            """\b(TRABAJO\s+PR[AÁ]CTICO|GU[IÍ]A\s+DE\s+LECTURA|GU[IÍ]A\s+DE\s+ESTUDIO|FALLO|SENTENCIA|JURISPRUDENCIA|NOTICIA|CR[OÓ]NICA|ART[IÍ]CULO\s+PERIOD[IÍ]STICO|CASO\s+PR[AÁ]CTICO)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}

/**
 * Disposición de un resultado de conciliación según sus umbrales (ADR-0017, P0-4).
 */
internal enum class AssignmentDisposition {
    /** `≥ 0.72`: asignación automática fuerte. */
    STRONG,

    /** `0.60 ..< 0.72`: sugerencia a confirmar. */
    SUGGESTION,

    /** `< 0.60`: huérfano, sin asignación. */
    ORPHAN,
}

/**
 * Clasifica un score de conciliación en fuerte / sugerencia / huérfano.
 *
 * - `≥ 0.72` ([[BibliographicFuzzyMatcher.STRONG_CITATION_MATCH_THRESHOLD]]) → fuerte.
 * - `≥ 0.60` ([ASSIGNMENT_FLOOR]) → sugerencia.
 * - `< 0.60` → huérfano.
 */
internal fun assignmentDisposition(score: Double): AssignmentDisposition = when {
    score >= BibliographicFuzzyMatcher.STRONG_CITATION_MATCH_THRESHOLD -> AssignmentDisposition.STRONG
    score >= ASSIGNMENT_FLOOR -> AssignmentDisposition.SUGGESTION
    else -> AssignmentDisposition.ORPHAN
}

/**
 * Mapeo explícito `MaterialType → MaterialRoleType` (ADR-0017, P0-4).
 *
 * `MaterialType` es el lenguaje del informe (Auditoría Forense Q22);
 * `MaterialRoleType` es el rol persistido en Room. No se alteran los valores de
 * `MaterialRoleType` (persistidos): se traduce un vocabulario al otro.
 *
 * | MaterialType              | MaterialRoleType      |
 * |---------------------------|-----------------------|
 * | CORE_THEORY               | PRIMARY_DOCTRINE      |
 * | COMPLEMENTARY_CASE        | PRACTICAL_CASUISTRY   |
 * | CLASS_NOTES               | COMPLEMENTARY_SUPPORT |
 * | CANONICAL_PROGRAM         | SYLLABUS_RECTOR       |
 * | GLOBAL_REFERENCE_MATERIAL | COMPLEMENTARY_SUPPORT | ← además `isGlobalReference`
 */
internal fun MaterialType.toMaterialRoleType(): MaterialRoleType = when (this) {
    MaterialType.CORE_THEORY -> MaterialRoleType.PRIMARY_DOCTRINE
    MaterialType.COMPLEMENTARY_CASE -> MaterialRoleType.PRACTICAL_CASUISTRY
    MaterialType.CLASS_NOTES -> MaterialRoleType.COMPLEMENTARY_SUPPORT
    MaterialType.CANONICAL_PROGRAM -> MaterialRoleType.SYLLABUS_RECTOR
    MaterialType.GLOBAL_REFERENCE_MATERIAL -> MaterialRoleType.COMPLEMENTARY_SUPPORT
}
