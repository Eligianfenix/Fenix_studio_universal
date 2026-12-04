/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 18:00:00 -03:00
 * ARCHIVO: feature/processor/src/test/kotlin/com/fenix/studio/feature/processor/StageSynthesisContractTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.document.queue.PointExecutionStage
import com.fenix.studio.domain.protocolv3.validation.EpistemicStateTag
import com.fenix.studio.domain.protocolv3.validation.OntologicalPropositionTag
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StageSynthesisContractTest {

    private val context = PointSynthesisContext(
        catedraId = "cat-1",
        classroomTitle = "Materia",
        unitNumber = 1,
        unitTitle = "Unidad uno",
        pointCode = "1.1",
        pointTitle = "Punto uno",
        declaredContent = "Concepto uno. Concepto dos. Concepto tres.",
        concepts = listOf("plazo", "trabajo final"),
        excerpts = listOf(
            SourceExcerpt(
                fileName = "apunte.pdf",
                pageNumber = 3,
                text = "La norma establece que es obligatorio presentar el trabajo final " +
                    "en el plazo indicado por la cátedra.",
            ),
        ),
    )

    private fun response(
        provenance: String = "FUENTE",
        tag: String = "[NORMA / REGLA DEÓNTICA]",
        text: String = "Es obligatorio presentar el trabajo final en el plazo indicado.",
    ): String = "PROCEDENCIA: $provenance\nETIQUETA: $tag\nTEXTO:\n$text"

    @Test
    fun `parses a complete response into a tagged synthesis`() {
        val parsed = StageSynthesisContract.parse(response())

        assertEquals(DeclaredProvenance.SOURCE, parsed.provenance)
        assertEquals(OntologicalPropositionTag.DEONTIC_NORM_RULE, parsed.tag)
        assertEquals(
            "Es obligatorio presentar el trabajo final en el plazo indicado.",
            parsed.text,
        )
    }

    @Test
    fun `rejects responses without provenance tag or text section`() {
        assertThrows(StageSynthesisContractException::class.java) {
            StageSynthesisContract.parse("ETIQUETA: [NORMA / REGLA DEÓNTICA]\nTEXTO:\nx")
        }
        assertThrows(StageSynthesisContractException::class.java) {
            StageSynthesisContract.parse("PROCEDENCIA: FUENTE\nTEXTO:\nx")
        }
        assertThrows(StageSynthesisContractException::class.java) {
            StageSynthesisContract.parse("PROCEDENCIA: FUENTE\nETIQUETA: [NORMA / REGLA DEÓNTICA]")
        }
        assertThrows(StageSynthesisContractException::class.java) {
            StageSynthesisContract.parse("")
        }
    }

    @Test
    fun `rejects a non canonical tag instead of guessing one`() {
        assertThrows(StageSynthesisContractException::class.java) {
            StageSynthesisContract.parse(response(tag = "[SENTIDO COMÚN]"))
        }
    }

    @Test
    fun `accepts the canonical label without accents and without brackets`() {
        val parsed = StageSynthesisContract.parse(
            response(tag = "NORMA / REGLA DEONTICA"),
        )

        assertEquals(OntologicalPropositionTag.DEONTIC_NORM_RULE, parsed.tag)
    }

    @Test
    fun `maps declared provenance to epistemic state`() {
        val source = StageSynthesisContract.toSynthesizedStage(
            StageSynthesisContract.parse(response(provenance = "FUENTE")),
            context,
            PointExecutionStage.PARTE_A_DESARROLLO,
        )
        val synthesis = StageSynthesisContract.toSynthesizedStage(
            StageSynthesisContract.parse(
                response(
                    provenance = "SINTESIS",
                    tag = "[HIPÓTESIS / MODELO TEÓRICO]",
                    text = "El plazo indicado ordena la entrega del trabajo final.",
                ),
            ),
            context,
            PointExecutionStage.PARTE_C_DEBATE,
        )

        assertEquals(EpistemicStateTag.FUENTE, source.epistemicState)
        assertEquals(EpistemicStateTag.INFERENCIA, synthesis.epistemicState)
    }

    @Test
    fun `rejects a FUENTE claim that is not in the excerpts`() {
        assertThrows(UngroundedSourceClaimException::class.java) {
            StageSynthesisContract.toSynthesizedStage(
                StageSynthesisContract.parse(
                    response(
                        text = "El trabajo final se entrega en diciembre y vale el 100 % de la nota.",
                    ),
                ),
                context,
                PointExecutionStage.PARTE_A_DESARROLLO,
            )
        }
    }

    @Test
    fun `rejects external knowledge in every stage`() {
        assertThrows(ExternalKnowledgeProhibitedException::class.java) {
            StageSynthesisContract.toSynthesizedStage(
                StageSynthesisContract.parse(
                    response(
                        provenance = "EXTERNO",
                        text = "Es obligatorio presentar el trabajo final en el plazo indicado.",
                    ),
                ),
                context,
                PointExecutionStage.PARTE_C_DEBATE,
            )
        }
    }

    @Test
    fun `doctrinal stages require literal source grounding`() {
        assertThrows(StageSynthesisContractException::class.java) {
            StageSynthesisContract.toSynthesizedStage(
                StageSynthesisContract.parse(
                    response(
                        provenance = "SINTESIS",
                        text = "El plazo indicado ordena la entrega del trabajo final.",
                    ),
                ),
                context,
                PointExecutionStage.PARTE_A_DESARROLLO,
            )
        }
    }

    @Test
    fun `grounding tolerates punctuation and spacing differences`() {
        val parsed = StageSynthesisContract.parse(
            response(
                text = "es obligatorio presentar el trabajo final, en el plazo indicado",
            ),
        )

        assertTrue(StageSynthesisContract.isGrounded(parsed.text, context))
        assertFalse(
            StageSynthesisContract.isGrounded(
                "El trabajo final se entrega en diciembre con una defensa oral.",
                context,
            ),
        )
    }

    @Test
    fun `prompt carries the point data and the real excerpts`() {
        val prompt = StageSynthesisContract.userPrompt(context)

        assertTrue(prompt.contains("PUNTO 1.1: Punto uno"))
        assertTrue(prompt.contains("apunte.pdf, pág. 3"))
        assertTrue(prompt.contains("es obligatorio presentar el trabajo final"))
    }

    @Test
    fun `prompt declares the full official point content as expected coverage`() {
        val prompt = StageSynthesisContract.userPrompt(context)

        assertTrue(prompt.contains("CONTENIDO OFICIAL DEL PUNTO"))
        assertTrue(prompt.contains("Concepto uno. Concepto dos. Concepto tres."))
        assertTrue(prompt.contains("no es una cita"))
    }

    @Test
    fun `prompt corpus budget keeps whole excerpts and never cuts mid sentence`() {
        val many = (1..40).map { index ->
            SourceExcerpt("fuente.pdf", index, "Oración completa número $index. ".repeat(50))
        }
        val huge = context.copy(excerpts = many)

        val prompt = StageSynthesisContract.userPrompt(huge)

        assertTrue(prompt.contains("Oración completa número 1."))
        assertFalse(prompt.contains("Oración completa número 40."))
    }
}
