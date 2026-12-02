/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 20:12:00 -03:00
 * ARCHIVO: feature/auth/src/test/kotlin/com/fenix/studio/feature/auth/OnboardingGateTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.auth

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnboardingGateTest {

    @Test
    fun `sin aceptacion guardada el onboarding es obligatorio`() {
        assertTrue(OnboardingGate.isOnboardingRequired(null))
    }

    @Test
    fun `aceptacion de la version vigente permite abrir directo en el inicio`() {
        assertFalse(
            OnboardingGate.isOnboardingRequired(OnboardingAuthState.CURRENT_TYC_VERSION),
        )
    }

    @Test
    fun `una version anterior vuelve a pedir lectura y aceptacion`() {
        assertTrue(OnboardingGate.isOnboardingRequired("1.0"))
    }
}
