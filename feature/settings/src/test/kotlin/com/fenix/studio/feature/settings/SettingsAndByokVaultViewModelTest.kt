/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-10-26 00:53:20 -03:00
 * ARCHIVO: feature/settings/src/test/kotlin/com/fenix/studio/feature/settings/SettingsAndByokVaultViewModelTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.settings

import com.fenix.studio.core.designsystem.theme.FenixThemeMode
import com.fenix.studio.core.designsystem.theme.FenixTouchTargetProfile
import com.fenix.studio.core.network.model.AiProviderConfig
import com.fenix.studio.core.security.keystore.FenixKeystoreVault
import com.fenix.studio.core.security.keystore.JvmMemoryMasterKeyProvider
import com.fenix.studio.core.security.quota.BetaTesterApplicationStatus
import com.fenix.studio.core.security.quota.RemoteUserPermissionsProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SettingsAndByokVaultViewModelTest {

    @Test
    fun `default provider is Fenix IA Assisted Free Mode RN-25 and passive sandbox uses 0 MB`() {
        val viewModel = SettingsAndByokVaultViewModel()
        val state = viewModel.uiState.value

        assertEquals(AiProviderConfig.DEFAULT_FENIX_IA_PROVIDER_ID, state.activeProvider.providerId)
        assertTrue(state.activeProvider.isDefaultAssistedPool)
        assertEquals(0, state.passiveSandboxState.activeRamUsageMb)
        assertFalse(state.passiveSandboxState.isRunning)
    }

    @Test
    fun `storing 6 BYOK keys encrypts in vault and never leaks plaintext into UI state`() {
        val vault = FenixKeystoreVault(JvmMemoryMasterKeyProvider())
        val viewModel = SettingsAndByokVaultViewModel(keystoreVault = vault)
        val rawSecret = "sk-live-super-secret-value-9876"

        viewModel.onSaveByokKeyInSlot(
            providerId = "custom_openai_compatible",
            slotIndex = 2,
            plaintextKey = rawSecret,
        )

        val slotUi = viewModel.uiState.value.byokSlots[2]
        assertEquals(ByokSlotVisualStatus.HEALTHY, slotUi.status)
        assertFalse(slotUi.maskedKeyHint.contains("super-secret"))
        assertTrue(slotUi.maskedKeyHint.endsWith("9876"))
        assertEquals(rawSecret, vault.getDecryptedApiKey("custom_openai_compatible", 2))
    }

    @Test
    fun `accessibility mode and Programa Fenix Beta Testers prevent self-attribution until Supabase approval`() {
        val viewModel = SettingsAndByokVaultViewModel()
        viewModel.onSelectThemeMode(FenixThemeMode.HIGH_CONTRAST_OLED)
        viewModel.onToggleOpenDyslexicFont(true)
        viewModel.onSelectTouchTargetProfile(FenixTouchTargetProfile.MACRO_LARGE)

        val config = viewModel.uiState.value.accessibilityConfig
        assertEquals(FenixThemeMode.HIGH_CONTRAST_OLED, config.themeMode)
        assertTrue(config.useOpenDyslexicFont)
        assertEquals(FenixTouchTargetProfile.MACRO_LARGE, config.touchTargetProfile)

        // Si el usuario acepta telemetría localmente sin estar aprobado por el creador en Supabase, NO obtiene beta_tester
        viewModel.onToggleAnonymousTelemetryConsent(true)
        assertEquals(RemoteUserPermissionsProfile.ROLE_STUDENT_FREE, viewModel.uiState.value.activeRoleName)
        assertEquals(BetaTesterApplicationStatus.PENDING_ADMIN_APPROVAL, viewModel.uiState.value.betaTesterApplicationStatus)

        // Cuando Supabase sincroniza el perfil aprobado por el creador, recibe el rol beta_tester
        viewModel.onSyncBetaTesterProfile(
            profile = RemoteUserPermissionsProfile(
                userId = "usr-beta-01",
                supabaseUserId = "supa-approved-99",
                roleName = RemoteUserPermissionsProfile.ROLE_BETA_TESTER,
                isApprovedByCreatorInSupabase = true,
                isBetaTesterProgramEnabledByAdmin = true,
                betaTesterExpirationEpochMs = 1_800_000_000_000L,
                betaTesterDailyQuotaPerTool = 500,
                hasAcceptedAnonymousTelemetryConsent = true,
            ),
            nowEpochMs = 1_730_000_000_000L,
        )
        assertEquals(RemoteUserPermissionsProfile.ROLE_BETA_TESTER, viewModel.uiState.value.activeRoleName)
        assertEquals(BetaTesterApplicationStatus.APPROVED_ACTIVE, viewModel.uiState.value.betaTesterApplicationStatus)
    }

    @Test
    fun `provider catalog shows keyless and byok providers and saving a key updates its card`() {
        val vault = FenixKeystoreVault(JvmMemoryMasterKeyProvider())
        val viewModel = SettingsAndByokVaultViewModel(keystoreVault = vault)

        val initial = viewModel.uiState.value.providerCards
        assertTrue(initial.any { it.providerId == "pollinations" && it.isKeyless })
        assertTrue(initial.any { it.providerId == "groq" && !it.isKeyless })
        assertEquals(0, initial.first { it.providerId == "groq" }.configuredSlots)

        viewModel.onSaveByokKeyInSlot("groq", slotIndex = 2, plaintextKey = "gsk-test-key-1234")

        val groq = viewModel.uiState.value.providerCards.first { it.providerId == "groq" }
        assertEquals(1, groq.configuredSlots)
        assertEquals(listOf(2), groq.configuredSlotIndices)
        assertEquals("****1234", viewModel.uiState.value.byokSlots[2].maskedKeyHint)
    }

    @Test
    fun `importing a key package stores every key encrypted and reimporting updates instead of duplicating`() {
        val vault = FenixKeystoreVault(JvmMemoryMasterKeyProvider())
        val viewModel = SettingsAndByokVaultViewModel(keystoreVault = vault)
        val packageJson = """
            {
              "gemini": "AIza-clave-valida-123456",
              "groq": {"api_key": "gsk_clave_valida_123456"},
              "inventado": "clave-cualquiera-123"
            }
        """.trimIndent()

        viewModel.onImportKeyPackage(packageJson)

        assertEquals("AIza-clave-valida-123456", vault.getDecryptedApiKey("gemini", 0))
        assertEquals("gsk_clave_valida_123456", vault.getDecryptedApiKey("groq", 0))
        val first = viewModel.uiState.value.keyPackageImport!!
        assertEquals(2, first.imported)
        assertEquals(0, first.updated)
        assertEquals(1, first.rejected.size)
        assertFalse(viewModel.uiState.value.toString().contains("AIza-clave-valida-123456"))

        viewModel.onImportKeyPackage(packageJson)

        // Reimportar el mismo paquete no duplica ni reescribe: informa "sin cambios".
        val second = viewModel.uiState.value.keyPackageImport!!
        assertEquals(0, second.imported)
        assertEquals(0, second.updated)
        assertEquals(2, second.unchanged)
        assertEquals(1, vault.listConfiguredSlots("gemini").size)
        assertEquals(1, vault.listConfiguredSlots("groq").size)
    }

    @Test
    fun `three accounts of the same provider live in three slots and reimporting only changes the dead key`() {
        val vault = FenixKeystoreVault(JvmMemoryMasterKeyProvider())
        val viewModel = SettingsAndByokVaultViewModel(keystoreVault = vault)
        val packageJson = """
            {"keys":[
              {"provider":"gemini","label":"uno@gmail.com","api_key":"AIza-cuenta-uno-111111"},
              {"provider":"gemini","label":"dos@gmail.com","api_key":"AIza-cuenta-dos-222222"},
              {"provider":"gemini","label":"tres@gmail.com","api_key":"AIza-cuenta-tres-333333"}
            ]}
        """.trimIndent()

        viewModel.onImportKeyPackage(packageJson)

        val card = viewModel.uiState.value.providerCards.first { it.providerId == "gemini" }
        assertEquals(3, card.configuredSlots)
        assertEquals(listOf(0, 1, 2), card.configuredSlotIndices)
        assertEquals("uno@gmail.com", card.slotLabels[0])
        assertEquals("dos@gmail.com", card.slotLabels[1])
        assertEquals("tres@gmail.com", card.slotLabels[2])

        viewModel.onImportKeyPackage(packageJson)
        val repeated = viewModel.uiState.value.keyPackageImport!!
        assertEquals(0, repeated.imported)
        assertEquals(0, repeated.updated)
        assertEquals(3, repeated.unchanged)

        viewModel.onImportKeyPackage(packageJson.replace("AIza-cuenta-dos-222222", "AIza-cuenta-dos-999999"))
        val changed = viewModel.uiState.value.keyPackageImport!!
        assertEquals(0, changed.imported)
        assertEquals(1, changed.updated)
        assertEquals(2, changed.unchanged)
        assertEquals("AIza-cuenta-dos-999999", vault.getDecryptedApiKey("gemini", 1))
        assertEquals(3, vault.listConfiguredSlots("gemini").size)
    }

    @Test
    fun `a package with custom providers registers them and keeps their keys`() {
        val vault = FenixKeystoreVault(JvmMemoryMasterKeyProvider())
        val writer = FakeCustomProviderWriter()
        val viewModel = SettingsAndByokVaultViewModel(
            keystoreVault = vault,
            customProviderRegistry = writer,
        )
        val packageJson = """
            {
              "version": 2,
              "providers": [
                {"id":"mi_api","name":"Mi API","base_url":"https://api.mi-api.com/v1","model":"modelo-x"}
              ],
              "keys": [
                {"provider":"mi_api","label":"cuenta@mi-api.com","api_key":"miapi-clave-123456"}
              ]
            }
        """.trimIndent()

        viewModel.onImportKeyPackage(packageJson)

        assertEquals(1, writer.stored.size)
        assertEquals("https://api.mi-api.com/v1", writer.stored["mi_api"]?.baseUrl)
        assertEquals("miapi-clave-123456", vault.getDecryptedApiKey("mi_api", 0))
        val summary = viewModel.uiState.value.keyPackageImport!!
        assertEquals(1, summary.customProvidersCreated)
        assertEquals(1, summary.imported)
    }

    @Test
    fun `two accounts that declare the same key keep one slot and get a notice`() {
        val vault = FenixKeystoreVault(JvmMemoryMasterKeyProvider())
        val viewModel = SettingsAndByokVaultViewModel(keystoreVault = vault)
        val packageJson = """
            {"keys":[
              {"provider":"gemini","label":"uno@gmail.com","api_key":"AIza-clave-compartida-123456"},
              {"provider":"gemini","label":"dos@gmail.com","api_key":"AIza-clave-compartida-123456"}
            ]}
        """.trimIndent()

        viewModel.onImportKeyPackage(packageJson)

        val summary = viewModel.uiState.value.keyPackageImport!!
        assertEquals(1, summary.imported)
        assertEquals(1, summary.unchanged)
        assertEquals(1, vault.listConfiguredSlots("gemini").size)
        assertEquals(1, summary.notices.size)
        assertTrue(summary.notices[0].contains("dos@gmail.com"))
        assertTrue(summary.notices[0].contains("uno@gmail.com"))
    }

    private class FakeCustomProviderWriter : com.fenix.studio.core.network.catalog.CustomProviderWriter {
        val stored = mutableMapOf<String, com.fenix.studio.core.network.catalog.CustomProviderRecord>()

        override fun records() = stored.values.toList()

        override fun upsert(record: com.fenix.studio.core.network.catalog.CustomProviderRecord) {
            stored[record.id] = record
        }
    }
}
