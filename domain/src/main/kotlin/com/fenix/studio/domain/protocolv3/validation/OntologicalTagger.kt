/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 12:40:00 -03:00
 * ARCHIVO: domain/src/main/kotlin/com/fenix/studio/domain/protocolv3/validation/OntologicalTagger.kt
 * ================================================================================
 */

package com.fenix.studio.domain.protocolv3.validation

/**
 * Origen verificable de una proposición. Determina el **estado epistémico** y no se
 * deduce del texto: lo declara quien produce la proposición.
 *
 * - [VERBATIM_SOURCE]: copiada o extraída literalmente del documento de la cátedra.
 * - [ENGINE_SYNTHESIS]: redactada por el motor a partir del material (reformulación,
 *   integración, cuadro comparativo, preguntas de autoevaluación).
 * - [EXTERNAL_KNOWLEDGE]: aportada fuera del corpus (conocimiento general del modelo,
 *   fuente externa que no está entre los documentos cargados).
 */
enum class PropositionProvenance {
    VERBATIM_SOURCE,
    ENGINE_SYNTHESIS,
    EXTERNAL_KNOWLEDGE,
}

/**
 * Clasificador ontológico determinista previo al `OntologicalLinter` (`MF-3.3`).
 *
 * No reemplaza al desambiguador del Motor v3: es la red de seguridad barata que evita
 * etiquetar todo como `[HECHO / DATO EMPÍRICO]`. Solo asigna una de las seis etiquetas
 * cuando el texto contiene un marcador léxico que la sostiene; si no hay marcador,
 * devuelve `null` y el llamador **no debe persistir** la proposición con una etiqueta
 * inventada.
 *
 * Reglas ordenadas de la más específica a la más general. Ninguna depende de carrera,
 * universidad ni disciplina: son marcadores discursivos del español académico.
 */
object OntologicalTagger {

    private data class Rule(
        val tag: OntologicalPropositionTag,
        val patterns: List<Regex>,
    )

    // `(?U)` habilita clases Unicode: sin eso, `\b` no reconoce límites tras una vocal
    // acentuada ("deberá", "podrá") y las reglas deónticas no coincidirían.
    private fun regex(pattern: String): Regex = Regex("(?U)$pattern", RegexOption.IGNORE_CASE)

    private val RULES: List<Rule> = listOf(
        Rule(
            OntologicalPropositionTag.FORMAL_AXIOM_PROOF,
            listOf(
                regex("\\bteorema(s)?\\b"),
                regex("\\baxioma(s)?\\b"),
                regex("\\bdemostraci[oó]n(es)?\\b"),
                regex("\\bcorolario(s)?\\b"),
                regex("\\blema(s)?\\b"),
                regex("\\bq\\.?\\s?e\\.?\\s?d\\.?\\b"),
            ),
        ),
        Rule(
            OntologicalPropositionTag.DEONTIC_NORM_RULE,
            listOf(
                regex("\\bobligatori[oa]s?\\b"),
                regex("\\bprohibid[oa]s?\\b"),
                regex("\\bfacultativ[oa]s?\\b"),
                regex("\\bdebe(r[aá]n?|r[aá])?\\b"),
                regex("\\bno podr[aá]n?\\b"),
                regex("\\bplazo(s)?\\b"),
                regex("\\breglamentaci[oó]n\\b"),
            ),
        ),
        Rule(
            OntologicalPropositionTag.AUTHORIAL_INTERPRETATION,
            listOf(
                regex("\\bseg[uú]n\\b"),
                regex("\\bsostiene(n)?\\b"),
                regex("\\bplantea(n)?\\b"),
                regex("\\bpostula(n)?\\b"),
                regex("\\bconforme a\\b"),
                regex("\\ba juicio de\\b"),
                regex("\\ben opini[oó]n de\\b"),
                regex("\\(\\d{4}[a-z]?\\)"),
            ),
        ),
        Rule(
            OntologicalPropositionTag.CORRELATION_ASSOCIATION,
            listOf(
                regex("\\bse asocia(n)?\\b"),
                regex("\\basociad[oa]s?\\b"),
                regex("\\bcorrelaci[oó]n(es)?\\b"),
                regex("\\bcorrelacionad[oa]s?\\b"),
                regex("\\bcovari(a|an|aci[oó]n)\\b"),
                regex("\\bcoeficiente de\\b"),
                regex("\\ba mayor\\b.*\\bmayor\\b"),
                regex("\\ben la medida en que\\b"),
            ),
        ),
        Rule(
            OntologicalPropositionTag.EMPIRICAL_FACT,
            listOf(
                regex("\\d+([.,]\\d+)?\\s?%"),
                regex("\\bporcentaje(s)?\\b"),
                regex("\\bencuesta(s)?\\b"),
                regex("\\bmuestra(s)?\\b"),
                regex("\\bestudio(s)?\\b"),
                regex("\\bdatos\\b"),
                regex("\\bmedici[oó]n(es)?\\b"),
                regex("\\bfrecuencia(s)?\\b"),
                regex("\\bpromedio(s)?\\b"),
                regex("\\bestad[ií]stic[oa]s?\\b"),
            ),
        ),
        Rule(
            OntologicalPropositionTag.THEORETICAL_HYPOTHESIS,
            listOf(
                regex("\\bhip[oó]tesis\\b"),
                regex("\\bhipot[eé]tic[oa]s?\\b"),
                regex("\\bmodelo(s)?\\b"),
                regex("\\bsupone(n)?\\b"),
                regex("\\bsupuesto(s)?\\b"),
                regex("\\bse presume\\b"),
                regex("\\bteor[ií]a(s)?\\b"),
                regex("\\bmarco te[oó]rico\\b"),
            ),
        ),
    )

    /** Estado epistémico que corresponde a [provenance]; nunca se adivina desde el texto. */
    fun epistemicStateFor(provenance: PropositionProvenance): EpistemicStateTag =
        when (provenance) {
            PropositionProvenance.VERBATIM_SOURCE -> EpistemicStateTag.FUENTE
            PropositionProvenance.ENGINE_SYNTHESIS -> EpistemicStateTag.INFERENCIA
            PropositionProvenance.EXTERNAL_KNOWLEDGE -> EpistemicStateTag.EXTERNO
        }

    /**
     * Clasifica [text] con la primera regla que coincida.
     *
     * @return la proposición etiquetada, o `null` si el texto está vacío o ningún marcador
     *   sostiene una de las seis etiquetas. `null` significa "no clasificable por reglas":
     *   el llamador debe pedir clasificación real (LLM/desambiguador) o fallar, nunca
     *   asumir `EMPIRICAL_FACT`.
     */
    fun classify(
        id: String,
        text: String,
        provenance: PropositionProvenance,
    ): TaggedPropositionCandidate? {
        val statement = text.trim()
        if (statement.isEmpty()) return null

        val tag = RULES
            .firstOrNull { rule -> rule.patterns.any { it.containsMatchIn(statement) } }
            ?.tag
            ?: return null

        return TaggedPropositionCandidate(
            id = id,
            ontologicalTag = tag,
            epistemicState = epistemicStateFor(provenance),
            statementText = statement,
        )
    }
}
