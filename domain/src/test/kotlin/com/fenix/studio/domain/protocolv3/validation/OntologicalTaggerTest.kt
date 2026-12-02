/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 12:45:00 -03:00
 * ARCHIVO: domain/src/test/kotlin/com/fenix/studio/domain/protocolv3/validation/OntologicalTaggerTest.kt
 * ================================================================================
 */

package com.fenix.studio.domain.protocolv3.validation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OntologicalTaggerTest {

    private fun tagOf(text: String, provenance: PropositionProvenance = PropositionProvenance.ENGINE_SYNTHESIS) =
        OntologicalTagger.classify("p1", text, provenance)?.ontologicalTag

    @Test
    fun `classifies deontic rules by explicit operators`() {
        assertEquals(
            OntologicalPropositionTag.DEONTIC_NORM_RULE,
            tagOf("Es obligatorio presentar el trabajo final antes del plazo."),
        )
        assertEquals(
            OntologicalPropositionTag.DEONTIC_NORM_RULE,
            tagOf("El estudiante deberá aprobar dos parciales."),
        )
    }

    @Test
    fun `classifies formal proofs`() {
        assertEquals(
            OntologicalPropositionTag.FORMAL_AXIOM_PROOF,
            tagOf("Teorema: la suma de los ángulos internos es 180 grados."),
        )
        assertEquals(
            OntologicalPropositionTag.FORMAL_AXIOM_PROOF,
            tagOf("La demostración se apoya en el axioma anterior."),
        )
    }

    @Test
    fun `classifies authorial interpretations by attribution anchors`() {
        assertEquals(
            OntologicalPropositionTag.AUTHORIAL_INTERPRETATION,
            tagOf("Según Weber, la burocracia tiende a la impersonalidad."),
        )
        assertEquals(
            OntologicalPropositionTag.AUTHORIAL_INTERPRETATION,
            tagOf("La lectura propuesta sostiene que el concepto es relacional (1998)."),
        )
    }

    @Test
    fun `classifies correlations without claiming causation`() {
        assertEquals(
            OntologicalPropositionTag.CORRELATION_ASSOCIATION,
            tagOf("El nivel educativo se asocia con el ingreso."),
        )
        assertEquals(
            OntologicalPropositionTag.CORRELATION_ASSOCIATION,
            tagOf("Se observó una correlación negativa entre ambas variables."),
        )
    }

    @Test
    fun `classifies empirical facts by measurement markers`() {
        assertEquals(
            OntologicalPropositionTag.EMPIRICAL_FACT,
            tagOf("El 62 % de la muestra respondió afirmativamente."),
        )
        assertEquals(
            OntologicalPropositionTag.EMPIRICAL_FACT,
            tagOf("La encuesta registró un promedio de 4,2 sobre 5."),
        )
    }

    @Test
    fun `classifies theoretical hypotheses`() {
        assertEquals(
            OntologicalPropositionTag.THEORETICAL_HYPOTHESIS,
            tagOf("La hipótesis de trabajo supone una relación estable."),
        )
        assertEquals(
            OntologicalPropositionTag.THEORETICAL_HYPOTHESIS,
            tagOf("El modelo teórico permite ordenar los conceptos."),
        )
    }

    @Test
    fun `does not invent a tag when no marker supports it`() {
        assertNull(tagOf("Texto neutro sin marcadores discursivos."))
        assertNull(tagOf("   "))
        assertNull(tagOf(""))
    }

    @Test
    fun `epistemic state comes from provenance and never from the text`() {
        val verbatim = OntologicalTagger.classify(
            id = "p1",
            text = "Teorema: la suma de los ángulos internos es 180 grados.",
            provenance = PropositionProvenance.VERBATIM_SOURCE,
        )
        val synthesized = OntologicalTagger.classify(
            id = "p2",
            text = "Teorema: la suma de los ángulos internos es 180 grados.",
            provenance = PropositionProvenance.ENGINE_SYNTHESIS,
        )
        val external = OntologicalTagger.classify(
            id = "p3",
            text = "Teorema: la suma de los ángulos internos es 180 grados.",
            provenance = PropositionProvenance.EXTERNAL_KNOWLEDGE,
        )

        assertEquals(EpistemicStateTag.FUENTE, verbatim?.epistemicState)
        assertEquals(EpistemicStateTag.INFERENCIA, synthesized?.epistemicState)
        assertEquals(EpistemicStateTag.EXTERNO, external?.epistemicState)
        assertEquals(verbatim?.ontologicalTag, synthesized?.ontologicalTag)
    }

    @Test
    fun `tagger output survives the linter when the tag is honest`() {
        val candidate = OntologicalTagger.classify(
            id = "p1",
            text = "El nivel educativo se asocia con el ingreso.",
            provenance = PropositionProvenance.ENGINE_SYNTHESIS,
        )
        assertTrue(candidate != null)
        val report = OntologicalLinter.lintProposition(candidate!!)
        assertTrue(report.isValid, report.violations.joinToString(" "))
    }
}
