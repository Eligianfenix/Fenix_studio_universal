/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-10-26 00:40:15 -03:00
 * ARCHIVO: feature/auth/src/test/kotlin/com/fenix/studio/feature/auth/OnboardingAuthViewModelTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnboardingAuthViewModelTest {

    @Test
    fun `proceed is blocked until user scrolls to bottom and accepts current TyC version RN-16`() {
        val viewModel = OnboardingAuthViewModel()
        assertFalse(viewModel.uiState.value.isProceedEnabled)
        assertFalse(viewModel.onProceedToHomeChat())

        viewModel.onToggleTycAcceptance(checked = true, nowEpochMs = 1_730_000_000_000L)
        assertFalse(viewModel.uiState.value.isProceedEnabled)

        viewModel.onTycScrolledToBottom()
        viewModel.onToggleTycAcceptance(checked = true, nowEpochMs = 1_730_000_000_500L)

        assertTrue(viewModel.uiState.value.isProceedEnabled)
        assertEquals("1.1", viewModel.uiState.value.acceptedTycVersion)
        assertNotNull(viewModel.uiState.value.acceptedTimestampEpochMs)
        assertTrue(viewModel.onProceedToHomeChat())
        assertTrue(viewModel.uiState.value.hasCompletedOnboarding)
    }

    @Test
    fun `updating required TyC version invalidates prior acceptance until re-accepted RN-16`() {
        val viewModel = OnboardingAuthViewModel(initialStoredTycVersion = "1.1")
        assertTrue(viewModel.uiState.value.isProceedEnabled)

        viewModel.onRequiredTycVersionUpdated("1.2")
        assertFalse(viewModel.uiState.value.isProceedEnabled)
        assertFalse(viewModel.onProceedToHomeChat())
    }

    @Test
    fun `accepting the TyC persists version and timestamp`() {
        val saved = mutableListOf<Pair<String?, Long?>>()
        val viewModel = OnboardingAuthViewModel(
            persistTycAcceptance = { version, timestamp -> saved += version to timestamp },
        )

        viewModel.onTycScrolledToBottom()
        viewModel.onToggleTycAcceptance(checked = true, nowEpochMs = 1_730_000_000_000L)

        assertEquals(listOf<Pair<String?, Long?>>("1.1" to 1_730_000_000_000L), saved)
    }

    @Test
    fun `accepting before scrolling persists nothing`() {
        val saved = mutableListOf<Pair<String?, Long?>>()
        val viewModel = OnboardingAuthViewModel(
            persistTycAcceptance = { version, timestamp -> saved += version to timestamp },
        )

        viewModel.onToggleTycAcceptance(checked = true, nowEpochMs = 1_730_000_000_000L)

        assertTrue(saved.isEmpty(), "la aceptación sin leer el contrato no debe persistirse")
        assertFalse(viewModel.uiState.value.isProceedEnabled)
    }

    @Test
    fun `revoking the acceptance clears the persisted record`() {
        val saved = mutableListOf<Pair<String?, Long?>>()
        val viewModel = OnboardingAuthViewModel(
            persistTycAcceptance = { version, timestamp -> saved += version to timestamp },
        )

        viewModel.onTycScrolledToBottom()
        viewModel.onToggleTycAcceptance(checked = true, nowEpochMs = 1_730_000_000_000L)
        viewModel.onToggleTycAcceptance(checked = false, nowEpochMs = 1_730_000_001_000L)

        assertEquals(listOf<Pair<String?, Long?>>("1.1" to 1_730_000_000_000L, null to null), saved)
        assertNull(viewModel.uiState.value.acceptedTycVersion)
    }

    @Test
    fun `only the current version is restored on startup`() {
        val current = OnboardingAuthViewModel(
            initialStoredTycVersion = OnboardingAuthState.CURRENT_TYC_VERSION,
            initialAcceptedTimestampEpochMs = 1_730_000_000_000L,
        )
        assertTrue(current.uiState.value.isProceedEnabled)
        assertEquals(1_730_000_000_000L, current.uiState.value.acceptedTimestampEpochMs)

        val outdated = OnboardingAuthViewModel(
            initialStoredTycVersion = "0.9",
            initialAcceptedTimestampEpochMs = 1_700_000_000_000L,
        )
        assertFalse(outdated.uiState.value.isProceedEnabled)
        assertNull(outdated.uiState.value.acceptedTimestampEpochMs)
    }
}
