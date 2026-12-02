/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 14:40:00 -03:00
 * ARCHIVO: feature/auth/src/main/kotlin/com/fenix/studio/feature/auth/OnboardingPreferences.kt
 * ================================================================================
 */

package com.fenix.studio.feature.auth

import android.content.Context

/**
 * Persistencia local de la aceptación del contrato TyC (`RN-16`).
 *
 * Guarda la **versión** aceptada y el instante de aceptación, no un booleano: si el
 * contrato sube de versión, la aceptación anterior deja de valer sola y el onboarding
 * vuelve a pedir lectura y aceptación. No se guarda ningún dato personal.
 */
class OnboardingPreferences(context: Context) {

    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    /** Versión aceptada, o `null` si nunca se aceptó (o se revocó). */
    fun storedTycVersion(): String? = preferences.getString(KEY_TYC_VERSION, null)

    /** Instante de aceptación en epoch ms, o `null` si no hay aceptación vigente. */
    fun storedAcceptedTimestamp(): Long? =
        preferences.getLong(KEY_ACCEPTED_AT, 0L).takeIf { it > 0L }

    /** Guarda (o borra, con `null`) la aceptación vigente. */
    fun saveAcceptance(version: String?, timestampEpochMs: Long?) {
        preferences.edit().apply {
            if (version == null) {
                remove(KEY_TYC_VERSION)
            } else {
                putString(KEY_TYC_VERSION, version)
            }
            if (timestampEpochMs == null || timestampEpochMs <= 0L) {
                remove(KEY_ACCEPTED_AT)
            } else {
                putLong(KEY_ACCEPTED_AT, timestampEpochMs)
            }
        }.apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "fenix_onboarding_prefs"
        const val KEY_TYC_VERSION = "tyc_accepted_version"
        const val KEY_ACCEPTED_AT = "tyc_accepted_at_epoch_ms"
    }
}
