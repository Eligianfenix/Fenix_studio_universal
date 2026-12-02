/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 20:10:00 -03:00
 * ARCHIVO: feature/auth/src/main/kotlin/com/fenix/studio/feature/auth/OnboardingGate.kt
 * ================================================================================
 */

package com.fenix.studio.feature.auth

/**
 * Decisión de arranque del onboarding (`RN-16`).
 *
 * El contrato se acepta una vez por versión. Si la aceptación guardada corresponde
 * a la versión vigente, la app abre directamente en el inicio; si el TyC sube de
 * versión, la aceptación anterior deja de valer y se vuelve a pedir lectura.
 *
 * Es una función pura para poder probarla sin Android: la persistencia solo aporta
 * la versión guardada.
 */
object OnboardingGate {

    /** `true` cuando hay que mostrar `P-01` (nunca se aceptó o cambió la versión). */
    fun isOnboardingRequired(storedTycVersion: String?): Boolean =
        storedTycVersion != OnboardingAuthState.CURRENT_TYC_VERSION
}
