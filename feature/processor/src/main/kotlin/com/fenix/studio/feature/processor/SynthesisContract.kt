/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 16:10:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/SynthesisContract.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.document.queue.NonTransientSynthesisException
import com.fenix.studio.core.document.queue.PointExecutionStage
import com.fenix.studio.core.document.queue.SynthesizedStage
import com.fenix.studio.domain.protocolv3.validation.EpistemicStateTag
import com.fenix.studio.domain.protocolv3.validation.OntologicalPropositionTag
import java.text.Normalizer

/** Pasaje real de una fuente asignada al punto, con su ubicación. */
data class SourceExcerpt(
    val fileName: String,
    val pageNumber: Int,
    val text: String,
)

/**
 * Contexto verificable para sintetizar un punto: títulos, conceptos y pasajes del
 * material que la persona usuaria asignó a ese punto en `P-05b`.
 *
 * Si [excerpts] está vacío no se sintetiza: no hay fuente que sostenga el bloque.
 */
data class PointSynthesisContext(
    val catedraId: String,
    val classroomTitle: String,
    val unitNumber: Int,
    val unitTitle: String,
    val pointCode: String,
    val pointTitle: String,
    /**
     * Contenido oficial completo declarado en el programa para este punto. Describe la
     * cobertura esperada; no es una cita de la fuente y no debe declararse como `FUENTE`.
     */
    val declaredContent: String = "",
    val concepts: List<String>,
    val excerpts: List<SourceExcerpt>,
)

/** Resuelve el contexto de un punto desde la persistencia. */
fun interface PointSynthesisContextProvider {
    suspend fun contextFor(catedraId: String, unitId: String, pointCode: String): PointSynthesisContext?
}

/** Procedencia declarada por el sintetizador; nunca se adivina desde el texto. */
enum class DeclaredProvenance(val wireValue: String) {
    SOURCE("FUENTE"),
    SYNTHESIS("SINTESIS"),
    EXTERNAL("EXTERNO"),
}

/** Respuesta ya validada contra el contrato de salida. */
data class ParsedStageSynthesis(
    val provenance: DeclaredProvenance,
    val tag: OntologicalPropositionTag,
    val text: String,
)

/**
 * Contrato de entrada/salida de la síntesis (`P1`).
 *
 * El modelo **declara** la procedencia y la etiqueta; este objeto las parsea y las
 * contrasta con el corpus. No hay valores por defecto: una respuesta sin las tres líneas
 * obligatorias se rechaza, y una procedencia `FUENTE` que no aparece en los pasajes se
 * rechaza aunque el texto suene plausible.
 */
object StageSynthesisContract {

    /**
     * Presupuesto de corpus enviado al modelo por etapa.
     *
     * No es un límite de extracción: el documento completo ya está en disco y en Room. Es
     * el contexto que entra en una sola llamada, y se recorta por pasajes completos, nunca
     * partiendo una oración.
     */
    const val MAX_PROMPT_CORPUS_CHARS: Int = 12_000

    private val provenanceRegex =
        Regex("(?im)^\\s*PROCEDENCIA\\s*:\\s*(FUENTE|S[IÍ]NTESIS|SINTESIS|EXTERNO)\\s*$")
    private val tagRegex = Regex("(?im)^\\s*ETIQUETA\\s*:\\s*(\\[[^\\]]+\\]|[^\\r\\n]+)\\s*$")
    private val textRegex = Regex("(?im)^\\s*TEXTO\\s*:\\s*$")

    /** Instrucción específica de la etapa. No menciona carreras ni disciplinas. */
    fun instructionFor(stage: PointExecutionStage): String = when (stage) {
        PointExecutionStage.PARTE_0_MAPA ->
            "Armá el inventario de conceptos del punto y su ubicación en el material. " +
                "No desarrolles todavía."
        PointExecutionStage.PARTE_A_DESARROLLO ->
            "Desarrollá el punto de forma expositiva y completa, apoyándote solo en los " +
                "pasajes entregados."
        PointExecutionStage.PARTE_B_CUADRO ->
            "Extraé citas literales relevantes, cada una con archivo y página."
        PointExecutionStage.PARTE_C_DEBATE ->
            "Planteá casos aplicados y tensiones entre posturas presentes en el material."
        PointExecutionStage.PARTE_D_AUTOEVALUACION ->
            "Redactá exactamente 15 preguntas de recuperación activa con su respuesta breve."
        PointExecutionStage.PARTE_E_GLOSARIO ->
            "Armá el glosario técnico de los términos del punto con definiciones ancladas " +
                "en el material."
    }

    /** Etapas donde solo se admite texto sostenido por las fuentes. */
    fun requiresSourceGrounding(stage: PointExecutionStage): Boolean = when (stage) {
        PointExecutionStage.PARTE_A_DESARROLLO,
        PointExecutionStage.PARTE_B_CUADRO,
        PointExecutionStage.PARTE_E_GLOSARIO,
        -> true
        PointExecutionStage.PARTE_0_MAPA,
        PointExecutionStage.PARTE_C_DEBATE,
        PointExecutionStage.PARTE_D_AUTOEVALUACION,
        -> false
    }

    /** Prompt de sistema: rol, reglas inviolables y formato de salida. */
    fun systemPrompt(stage: PointExecutionStage): String = buildString {
        appendLine("SISTEMA: MOTOR DE PROCESAMIENTO ACADÉMICO MODULAR FÉNIX v3.0")
        appendLine("TAREA: sintetizar la etapa ${stage.name} de un punto curricular.")
        appendLine("INSTRUCCIÓN DE LA ETAPA: ${instructionFor(stage)}")
        appendLine("REGLAS INVIOLABLES:")
        appendLine("1. Usá únicamente los pasajes entregados. No agregues conocimiento externo.")
        appendLine("2. No inventes citas, páginas, autores ni datos que no estén en los pasajes.")
        appendLine("3. Declará la procedencia real: FUENTE si el texto es literal de un pasaje;")
        appendLine("   SINTESIS si lo redactaste a partir de los pasajes.")
        appendLine("4. Etiquetá la proposición con una sola de las seis etiquetas canónicas.")
        appendLine("5. Respondé solo con el formato pedido, sin explicaciones ni markdown.")
        appendLine("6. El CONTENIDO OFICIAL DEL PUNTO describe la cobertura esperada del programa:")
        appendLine("   usalo para verificar que no falte ningún tema, pero no lo cites como fuente.")
        appendLine("ETIQUETAS CANÓNICAS:")
        OntologicalPropositionTag.entries.forEach { tag ->
            appendLine("   ${tag.wireLabel}")
        }
        appendLine("FORMATO DE SALIDA OBLIGATORIO:")
        appendLine("PROCEDENCIA: FUENTE|SINTESIS")
        appendLine("ETIQUETA: <una etiqueta canónica, con corchetes>")
        appendLine("TEXTO:")
        appendLine("<contenido de la etapa>")
    }.trim()

    /** Prompt de usuario: datos del punto y pasajes completos dentro del presupuesto. */
    fun userPrompt(context: PointSynthesisContext): String = buildString {
        appendLine("AULA: ${context.classroomTitle}")
        appendLine("UNIDAD ${context.unitNumber}: ${context.unitTitle}")
        appendLine("PUNTO ${context.pointCode}: ${context.pointTitle}")
        if (context.declaredContent.isNotBlank() &&
            !context.declaredContent.equals(context.pointTitle, ignoreCase = true)
        ) {
            appendLine("CONTENIDO OFICIAL DEL PUNTO (cobertura esperada, no es una cita):")
            appendLine(context.declaredContent)
        }
        if (context.concepts.isNotEmpty()) {
            appendLine("CONCEPTOS DECLARADOS: ${context.concepts.joinToString(", ")}")
        }
        appendLine("PASAJES DE LAS FUENTES:")
        var used = 0
        for (excerpt in context.excerpts) {
            val block = "[${excerpt.fileName}, pág. ${excerpt.pageNumber}]\n${excerpt.text.trim()}"
            if (used > 0 && used + block.length > MAX_PROMPT_CORPUS_CHARS) break
            appendLine(block)
            appendLine()
            used += block.length
        }
    }.trim()

    /**
     * Parsea la respuesta del modelo.
     *
     * @throws StageSynthesisContractException si falta alguna de las tres secciones o la
     *   etiqueta no es una de las seis canónicas.
     */
    fun parse(rawResponse: String): ParsedStageSynthesis {
        val response = rawResponse.trim()
        if (response.isEmpty()) {
            throw StageSynthesisContractException("El modelo devolvió una respuesta vacía.")
        }

        val provenanceMatch = provenanceRegex.find(response)
            ?: throw StageSynthesisContractException(
                "La respuesta no declara PROCEDENCIA. Se esperaba una de: FUENTE, SINTESIS.",
            )
        val tagMatch = tagRegex.find(response)
            ?: throw StageSynthesisContractException(
                "La respuesta no declara ETIQUETA canónica.",
            )
        val textMatch = textRegex.find(response)
            ?: throw StageSynthesisContractException(
                "La respuesta no contiene la sección TEXTO:.",
            )

        val provenance = when (normalizeToken(provenanceMatch.groupValues[1])) {
            "FUENTE" -> DeclaredProvenance.SOURCE
            "SINTESIS" -> DeclaredProvenance.SYNTHESIS
            "EXTERNO" -> DeclaredProvenance.EXTERNAL
            else -> throw StageSynthesisContractException(
                "Procedencia desconocida: '${provenanceMatch.groupValues[1]}'.",
            )
        }

        val declaredTag = tagMatch.groupValues[1].trim()
        val tag = OntologicalPropositionTag.entries.firstOrNull {
            normalizeLabel(it.wireLabel) == normalizeLabel(declaredTag)
        } ?: throw StageSynthesisContractException(
            "Etiqueta no canónica: '$declaredTag'. Se esperaba una de las seis del protocolo.",
        )

        val text = response.substring(textMatch.range.last + 1).trim()
        if (text.isEmpty()) {
            throw StageSynthesisContractException("La sección TEXTO: está vacía.")
        }

        return ParsedStageSynthesis(provenance = provenance, tag = tag, text = text)
    }

    /**
     * Convierte la respuesta validada en el bloque que consume la cola.
     *
     * @throws UngroundedSourceClaimException si declara `FUENTE` y el texto no está en los
     *   pasajes entregados.
     * @throws ExternalKnowledgeProhibitedException si declara `EXTERNO`.
     */
    fun toSynthesizedStage(
        parsed: ParsedStageSynthesis,
        context: PointSynthesisContext,
        stage: PointExecutionStage,
    ): SynthesizedStage {
        if (parsed.provenance == DeclaredProvenance.EXTERNAL) {
            throw ExternalKnowledgeProhibitedException(stage)
        }
        if (parsed.provenance == DeclaredProvenance.SOURCE && !isGrounded(parsed.text, context)) {
            throw UngroundedSourceClaimException(stage, parsed.text)
        }
        if (requiresSourceGrounding(stage) && parsed.provenance != DeclaredProvenance.SOURCE) {
            // A, B y E son doctrinales: si el modelo no pudo anclarlas, no se publican.
            throw StageSynthesisContractException(
                "La etapa ${stage.name} exige procedencia FUENTE y el modelo declaró " +
                    "${parsed.provenance.wireValue}.",
            )
        }
        val epistemic = when (parsed.provenance) {
            DeclaredProvenance.SOURCE -> EpistemicStateTag.FUENTE
            DeclaredProvenance.SYNTHESIS -> EpistemicStateTag.INFERENCIA
            DeclaredProvenance.EXTERNAL -> EpistemicStateTag.EXTERNO
        }
        return SynthesizedStage(
            text = parsed.text,
            epistemicState = epistemic,
            ontologicalTag = parsed.tag,
        )
    }

    /** Verifica que [text] esté contenido en el corpus entregado, ignorando formato. */
    fun isGrounded(text: String, context: PointSynthesisContext): Boolean {
        val corpus = normalizeForGrounding(context.excerpts.joinToString(" ") { it.text })
        if (corpus.isEmpty()) return false
        val needle = normalizeForGrounding(text)
        if (needle.length < 20) return corpus.contains(needle)
        if (corpus.contains(needle)) return true

        // Tolerancia a puntuación/elisiones: se exige que el 85 % de las ventanas de
        // cinco palabras del texto aparezcan en el corpus.
        val words = needle.split(' ').filter { it.isNotEmpty() }
        if (words.size < 5) return false
        val windows = words.windowed(5)
        val present = windows.count { window -> corpus.contains(window.joinToString(" ")) }
        return present.toDouble() / windows.size >= 0.85
    }

    private fun normalizeForGrounding(value: String): String =
        Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9áéíóúñü ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun normalizeToken(value: String): String =
        Normalizer.normalize(value.uppercase().trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")

    private fun normalizeLabel(value: String): String =
        normalizeToken(value.replace("[", "").replace("]", ""))
            .replace(Regex("[^A-Z0-9/ ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}

/** La respuesta del modelo no respeta el contrato de salida. */
class StageSynthesisContractException(message: String) :
    NonTransientSynthesisException(message)

/** La etapa doctrinal se devolvió como síntesis sin anclaje literal. */
class UngroundedSourceClaimException(stage: PointExecutionStage, text: String) :
    NonTransientSynthesisException(
        "La etapa ${stage.name} declara FUENTE pero el texto no aparece en los pasajes " +
            "entregados: '${text.take(120)}…'.",
    )

/** El modelo intentó aportar conocimiento externo al protocolo. */
class ExternalKnowledgeProhibitedException(stage: PointExecutionStage) :
    NonTransientSynthesisException(
        "La etapa ${stage.name} declaró EXTERNO: el protocolo solo admite material de la cátedra.",
    )

/** No hay contexto suficiente para sintetizar el punto. */
class MissingPointSynthesisContextException(catedraId: String, unitId: String, pointCode: String) :
    NonTransientSynthesisException(
        "No hay contexto persistido para sintetizar el punto $pointCode " +
            "(catedraId=$catedraId, unitId=$unitId).",
    )
