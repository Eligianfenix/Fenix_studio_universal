/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/CatedraProposalBuilder.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import com.fenix.studio.core.database.model.ClassroomModality
import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.matching.AcademicTextNormalizer
import com.fenix.studio.core.document.matching.SyllabusCitationEntry
import com.fenix.studio.core.document.syllabus.CurricularSyllabusParser
import com.fenix.studio.core.document.syllabus.ParsedSyllabusResult
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import java.security.MessageDigest

/**
 * Un archivo del lote ya listo para mapear, ligado a su URI SAF local.
 *
 * [localUri] viaja tal cual la entrega el caller y se conserva para el caso de uso de
 * persistencia (`CatedraPersistenceUseCase`, P0-7a): el caller es responsable de tomar
 * permiso persistible o copiar el archivo antes de persistir.
 */
data class CatedraMaterialDocument(
    val localUri: String,
    val document: RawAcademicDocument,
)

/**
 * Producto completo del constructor de propuestas: grafo curricular, inventario de citas
 * y propuesta de mapeo pre-ordenado, todo listo para revisión táctil. No se persiste acá.
 *
 * [programSha256] identifica cuál de los [materials] fue elegido como programa rector; el
 * `catedraKey` del paquete (identidad exportable) se calcula **aparte** con [CatedraKey].
 */
data class CatedraProposalBundle(
    val catedraId: String,
    val subjectTitle: String,
    val graph: SyllabusGraph,
    val citations: List<SyllabusCitationEntry>,
    val proposal: CatedraPreorderedMappingProposal,
    val programSha256: String,
    val materials: List<CatedraMaterialDocument>,
)

/**
 * Construye la propuesta real de mapeo de una cátedra a partir del material pre-ingestado
 * (P0-7b1). Es el puente entre el lote escaneado en `PreIngestionViewModel` y el motor
 * difuso `CatedraPreorderedMapper`, sin tocar UI, navegación, persistencia ni el parser.
 *
 * Identificación del programa rector (sin hardcodear carrera ni universidad):
 * 1. Se parsea el texto completo de **cada** documento con [CurricularSyllabusParser].
 * 2. Un documento solo es **candidato** a programa si aporta al menos una señal de
 *    evidencia curricular: un término estructural en el encabezado/nombre ("programa",
 *    "plan de estudios", "syllabus", "programa analítico", "plan de la asignatura",
 *    "contenidos mínimos"), al menos una cita bibliográfica, o al menos una unidad
 *    **explícita** (`isImplicit == false`).
 * 3. Entre los candidatos se elige el de **más unidades**; en empate, el de **más citas**;
 *    en doble empate, el primero en el orden de carga (determinista).
 * 4. Si ningún documento califica, falla con un error claro.
 *
 * El programa elegido se marca **siempre** como `SYLLABUS_RECTOR` en
 * `globalOrUnassignedDocuments` (score 1.0), sin importar su cantidad de páginas; si el
 * mapper lo había anclado a un punto, se lo retira de `assignmentsByPointCode`.
 *
 * [parseSyllabus] es inyectable para tests: la implementación por defecto usa el parser
 * curricular real. [mapper] es el motor de mapeo difuso estándar.
 */
class CatedraProposalBuilder(
    private val parseSyllabus: (rawText: String, classroomId: String) -> ParsedSyllabusResult =
        { raw, classroomId -> CurricularSyllabusParser().parseSyllabusText(raw, classroomId) },
    private val mapper: CatedraPreorderedMapper = CatedraPreorderedMapper(),
    private val candidateExtractor: DocumentCandidateExtractor = DocumentCandidateExtractor(),
) {

    fun build(
        catedraId: String,
        subjectTitle: String,
        materials: List<CatedraMaterialDocument>,
    ): Result<CatedraProposalBundle> {
        if (materials.isEmpty()) {
            return Result.failure(IllegalStateException(NO_PROGRAM_ERROR))
        }

        data class Candidate(
            val material: CatedraMaterialDocument,
            val result: ParsedSyllabusResult,
        )

        val candidates = materials.map { material ->
            Candidate(material, parseSyllabus(material.document.fullText, catedraId))
        }

        val program = candidates
            .filter { isEligibleProgramCandidate(it.material.document, it.result) }
            .maxWithOrNull(
                compareBy<Candidate> { it.result.syllabusGraph.units.size }
                    .thenBy { it.result.citationsInventory.size },
            ) ?: return Result.failure(IllegalStateException(NO_PROGRAM_ERROR))

        val graph = program.result.syllabusGraph
        if (graph.units.isEmpty()) {
            return Result.failure(IllegalStateException(NO_PROGRAM_ERROR))
        }

        val citations = program.result.citationsInventory
        val rawProposal = mapper.propose(
            catedraId = catedraId,
            subjectTitle = subjectTitle,
            documents = materials.map { it.document },
            citations = citations,
            syllabusGraph = graph,
        )

        return Result.success(
            CatedraProposalBundle(
                catedraId = catedraId,
                subjectTitle = subjectTitle,
                graph = graph,
                citations = citations,
                proposal = enforceRectorRole(rawProposal, program.material),
                programSha256 = program.material.document.sha256Hex,
                materials = materials,
            ),
        )
    }

    /**
     * Señales de evidencia curricular. Basta una: término estructural en el encabezado o
     * nombre, al menos una cita bibliográfica, o al menos una unidad explícita. La unidad
     * implícita que el parser sintetiza para cualquier texto NO cuenta como evidencia.
     */
    private fun isEligibleProgramCandidate(
        document: RawAcademicDocument,
        result: ParsedSyllabusResult,
    ): Boolean {
        if (hasStructuralProgramTerm(document)) return true
        if (result.citationsInventory.isNotEmpty()) return true
        return result.syllabusGraph.units.any { !it.isImplicit }
    }

    private fun hasStructuralProgramTerm(document: RawAcademicDocument): Boolean {
        val header = document.pages.take(HEADER_PAGES).joinToString("\n") { it.text }
        val normalized = AcademicTextNormalizer.normalize("${document.fileName}\n$header")
        return PROGRAM_STRUCTURAL_TERM_REGEX.containsMatchIn(normalized)
    }

    /**
     * Garantiza que el documento elegido como programa quede en `globalOrUnassignedDocuments`
     * como `SYLLABUS_RECTOR` con score 1.0, sin depender de la heurística de páginas del
     * mapper. Si el mapper lo había anclado a un punto, se lo retira de ahí.
     */
    private fun enforceRectorRole(
        proposal: CatedraPreorderedMappingProposal,
        programMaterial: CatedraMaterialDocument,
    ): CatedraPreorderedMappingProposal {
        val sha = programMaterial.document.sha256Hex
        val cleanedAssignments = proposal.assignmentsByPointCode
            .mapNotNull { (pointCode, assignments) ->
                val kept = assignments.filterNot { it.sha256Hash == sha }
                if (kept.isEmpty()) null else pointCode to kept
            }
            .toMap()
        val cleanedGlobal = proposal.globalOrUnassignedDocuments
            .filterNot { it.sha256Hash == sha } + rectorAssignment(programMaterial)
        return proposal.copy(
            assignmentsByPointCode = cleanedAssignments,
            globalOrUnassignedDocuments = cleanedGlobal,
        )
    }

    private fun rectorAssignment(material: CatedraMaterialDocument): MatchedDocumentAssignment {
        val candidate = candidateExtractor.extract(material.document)
        return MatchedDocumentAssignment(
            documentId = candidate.documentId,
            originalFileName = candidate.originalFileName,
            sha256Hash = candidate.sha256Hash,
            totalPages = candidate.totalPages,
            isScannedOnly = candidate.isScannedOnly,
            detectedAuthorCanonical = null,
            detectedTitle = candidate.candidateTitle,
            assignedUnitNumber = null,
            assignedPointOfficialCode = null,
            assignedMaterialType = MaterialRoleType.SYLLABUS_RECTOR,
            matchedCitationId = null,
            targetPhysicalPageStart = 1,
            targetPhysicalPageEnd = candidate.totalPages.coerceAtLeast(1),
            pageOffsetDelta = candidate.calculatedPageOffset,
            combinedConfidenceScore = 1.0,
            matchJustification = "Programa oficial seleccionado",
            isSuggestion = false,
        )
    }

    companion object {

        /** Mensaje de error claro cuando ningún documento es un programa analítico legible. */
        const val NO_PROGRAM_ERROR: String =
            "No se encontró un programa analítico legible entre los documentos cargados."

        private const val HEADER_PAGES = 3

        /**
         * Términos estructurales de un programa, sobre texto normalizado (minúsculas y sin
         * acentos). Se usan límites de palabra para no confundir "programa" con "programación".
         * No se menciona ninguna carrera ni universidad (Regla Inviolable 2 y 3).
         */
        private val PROGRAM_STRUCTURAL_TERM_REGEX = Regex(
            """\b(programa|syllabus|plan de estudios|plan de la asignatura|contenidos minimos)\b""",
        )

        /**
         * Identificador local determinista de la cátedra, usado como `classroomId` del grafo
         * y como clave primaria local. Deriva del título normalizado + año + modalidad, de
         * modo que dos configuraciones idénticas producen el mismo `catedraId` sin depender
         * del orden de carga ni del archivo fuente.
         *
         * Nota: esto NO es la identidad exportable del paquete. El `catedraKey` de exportación
         * se calcula aparte con `com.fenix.studio.core.pack.CatedraKey` (incluye universidad,
         * facultad y carrera). Acá solo se necesita un identificador local estable.
         */
        fun catedraIdFor(subjectTitle: String, year: Int?, modality: ClassroomModality): String {
            val seed = "${AcademicTextNormalizer.normalize(subjectTitle)}|${year ?: ""}|${modality.name}"
            return "catedra_" + sha256Hex(seed).take(16)
        }

        private fun sha256Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { byte -> "%02x".format(byte) }
        }
    }
}
