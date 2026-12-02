/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 18:15:00 -03:00
 * ARCHIVO: feature/processor/src/test/kotlin/com/fenix/studio/feature/processor/ByokStageSynthesizerTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.document.queue.NonTransientSynthesisException
import com.fenix.studio.core.document.queue.PointExecutionStage
import com.fenix.studio.core.network.router.TeacherChatEngine
import com.fenix.studio.core.network.teacher.TeacherChatFailureKind
import com.fenix.studio.core.network.teacher.TeacherChatHistoryTurn
import com.fenix.studio.core.network.teacher.TeacherChatOutcome
import com.fenix.studio.domain.protocolv3.validation.EpistemicStateTag
import com.fenix.studio.domain.protocolv3.validation.OntologicalPropositionTag
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.reflect.KClass

class ByokStageSynthesizerTest {

    private val context = PointSynthesisContext(
        catedraId = "cat-1",
        classroomTitle = "Materia",
        unitNumber = 1,
        unitTitle = "Unidad uno",
        pointCode = "1.1",
        pointTitle = "Punto uno",
        concepts = emptyList(),
        excerpts = listOf(
            SourceExcerpt(
                fileName = "apunte.pdf",
                pageNumber = 3,
                text = "La norma establece que es obligatorio presentar el trabajo final " +
                    "en el plazo indicado por la cátedra.",
            ),
        ),
    )

    private class FakeChat(private val outcome: TeacherChatOutcome) : TeacherChatEngine {
        var systemInstruction: String? = null
        var userPrompt: String? = null

        override suspend fun sendChatToFenixTeacherResult(
            userPrompt: String,
            systemInstruction: String,
            conversationHistory: List<TeacherChatHistoryTurn>,
            startEndpointIndex: Int,
        ): TeacherChatOutcome {
            this.userPrompt = userPrompt
            this.systemInstruction = systemInstruction
            return outcome
        }
    }

    private fun providerFor(value: PointSynthesisContext?) =
        PointSynthesisContextProvider { _, _, _ -> value }

    /** Ejecuta un bloque suspend y devuelve la excepción si es del tipo esperado. */
    private suspend fun <T : Throwable> expectFailure(
        expected: KClass<T>,
        block: suspend () -> Unit,
    ): T {
        try {
            block()
        } catch (throwable: Throwable) {
            if (expected.isInstance(throwable)) {
                @Suppress("UNCHECKED_CAST")
                return throwable as T
            }
            throw throwable
        }
        throw AssertionError("Se esperaba ${expected.simpleName} y no se lanzó ninguna excepción.")
    }

    @Test
    fun `returns the declared block when the contract is satisfied`() = runTest {
        val chat = FakeChat(
            TeacherChatOutcome.Success(
                "PROCEDENCIA: FUENTE\n" +
                    "ETIQUETA: [NORMA / REGLA DEÓNTICA]\n" +
                    "TEXTO:\nEs obligatorio presentar el trabajo final en el plazo indicado.",
            ),
        )
        val synthesizer = ByokStageSynthesizer(chat, providerFor(context))

        val result = synthesizer.synthesize(
            catedraId = "cat-1",
            unitId = "cat-1_u1",
            pointCode = "1.1",
            stage = PointExecutionStage.PARTE_A_DESARROLLO,
        )

        assertEquals(OntologicalPropositionTag.DEONTIC_NORM_RULE, result.ontologicalTag)
        assertEquals(EpistemicStateTag.FUENTE, result.epistemicState)
        assertTrue(result.text.contains("obligatorio"))
        assertNotNull(chat.systemInstruction)
        assertTrue(chat.systemInstruction!!.contains("PARTE_A_DESARROLLO"))
        assertTrue(chat.userPrompt!!.contains("apunte.pdf"))
    }

    @Test
    fun `fails without context instead of inventing a block`() = runTest {
        val synthesizer = ByokStageSynthesizer(
            FakeChat(TeacherChatOutcome.Success("no importa")),
            providerFor(null),
        )

        expectFailure(NonTransientSynthesisException::class) {
            synthesizer.synthesize("cat-1", "cat-1_u1", "1.1", PointExecutionStage.PARTE_0_MAPA)
        }
    }

    @Test
    fun `fails when the point has no assigned excerpts`() = runTest {
        val synthesizer = ByokStageSynthesizer(
            FakeChat(TeacherChatOutcome.Success("no importa")),
            providerFor(context.copy(excerpts = emptyList())),
        )

        expectFailure(NonTransientSynthesisException::class) {
            synthesizer.synthesize("cat-1", "cat-1_u1", "1.1", PointExecutionStage.PARTE_0_MAPA)
        }
    }

    @Test
    fun `provider failure is transient so the worker can retry`() = runTest {
        val synthesizer = ByokStageSynthesizer(
            FakeChat(TeacherChatOutcome.Failure(TeacherChatFailureKind.TIMEOUT, "timeout")),
            providerFor(context),
        )

        val failure = expectFailure(SynthesisProviderFailureException::class) {
            synthesizer.synthesize("cat-1", "cat-1_u1", "1.1", PointExecutionStage.PARTE_0_MAPA)
        }

        // La excepción de proveedor no hereda de NonTransientSynthesisException, así que el
        // worker la trata como reintentable y no descarta el punto.
        assertTrue(failure.message!!.contains("BYOK"))
    }

    @Test
    fun `contract violation is not silently persisted`() = runTest {
        val synthesizer = ByokStageSynthesizer(
            FakeChat(TeacherChatOutcome.Success("Texto suelto sin contrato")),
            providerFor(context),
        )

        expectFailure(StageSynthesisContractException::class) {
            synthesizer.synthesize("cat-1", "cat-1_u1", "1.1", PointExecutionStage.PARTE_0_MAPA)
        }
    }

    @Test
    fun `external knowledge declared by the model is rejected`() = runTest {
        val synthesizer = ByokStageSynthesizer(
            FakeChat(
                TeacherChatOutcome.Success(
                    "PROCEDENCIA: EXTERNO\n" +
                        "ETIQUETA: [NORMA / REGLA DEÓNTICA]\n" +
                        "TEXTO:\nSegún la doctrina general, corresponde entregar en diciembre.",
                ),
            ),
            providerFor(context),
        )

        expectFailure(ExternalKnowledgeProhibitedException::class) {
            synthesizer.synthesize("cat-1", "cat-1_u1", "1.1", PointExecutionStage.PARTE_C_DEBATE)
        }
    }
}
