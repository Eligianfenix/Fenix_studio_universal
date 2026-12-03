/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-10-26 00:40:50 -03:00
 * ARCHIVO: feature/settings/src/main/kotlin/com/fenix/studio/feature/settings/SettingsAndByokVaultViewModel.kt
 * ================================================================================
 */

package com.fenix.studio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fenix.studio.core.database.entity.ProviderModelEntity
import com.fenix.studio.core.designsystem.theme.FenixThemeMode
import com.fenix.studio.core.designsystem.theme.FenixTouchTargetProfile
import com.fenix.studio.core.network.catalog.AiProviderCatalog
import com.fenix.studio.core.network.catalog.CustomProviderRecord
import com.fenix.studio.core.network.catalog.CustomProviderRegistry
import com.fenix.studio.core.network.catalog.CustomProviderWriter
import com.fenix.studio.core.network.catalog.ProviderConnectionProbe
import com.fenix.studio.core.network.discovery.DynamicModelDiscoveryService
import com.fenix.studio.core.security.archive.FenixPackageManifest
import com.fenix.studio.core.security.archive.FenixSovereignArchiveManager
import com.fenix.studio.core.security.keystore.AndroidHardwareKeyProvider
import com.fenix.studio.core.security.keystore.FenixKeystoreVault
import com.fenix.studio.core.security.keystore.JvmMemoryMasterKeyProvider
import com.fenix.studio.core.security.keystore.SharedPreferencesEncryptedSlotStore
import com.fenix.studio.core.security.quota.BetaTesterApplicationStatus
import com.fenix.studio.core.security.quota.RemoteUserPermissionsProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.OutputStream

/**
 * ViewModel para `P-03` (`P-03b..e`, incluyendo **Programa Fenix Beta Testers** y Telemetría Anónima)
 * y `P-04` (Bóveda BYOK y Proveedor `"Fénix IA"` activo de fábrica, `MF-4.3`, `MF-4.4`).
 */
class SettingsAndByokVaultViewModel(
    private val keystoreVault: FenixKeystoreVault = FenixKeystoreVault(JvmMemoryMasterKeyProvider()),
    private val archiveManager: FenixSovereignArchiveManager = FenixSovereignArchiveManager(),
    private val discoveryService: DynamicModelDiscoveryService? = null,
    private val providerProbe: ProviderConnectionProbe = ProviderConnectionProbe(),
    private val customProviderRegistry: CustomProviderWriter? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsAndVaultUiState())
    val uiState: StateFlow<SettingsAndVaultUiState> = _uiState.asStateFlow()

    init {
        refreshProviderCards()
    }

    fun onSelectThemeMode(mode: FenixThemeMode) {
        _uiState.update { current ->
            current.copy(
                accessibilityConfig = current.accessibilityConfig.copy(themeMode = mode),
            )
        }
    }

    fun onToggleOpenDyslexicFont(enabled: Boolean) {
        _uiState.update { current ->
            current.copy(
                accessibilityConfig = current.accessibilityConfig.copy(useOpenDyslexicFont = enabled),
            )
        }
    }

    fun onSelectTouchTargetProfile(profile: FenixTouchTargetProfile) {
        _uiState.update { current ->
            current.copy(
                accessibilityConfig = current.accessibilityConfig.copy(touchTargetProfile = profile),
            )
        }
    }

    /**
     * Sincroniza desde `Fenix Admin` (Supabase) el perfil verificado de rol (`beta_tester` / `student_free`),
     * la aprobación explícita del creador (`isApprovedByCreatorInSupabase`) y la vigencia temporal.
     */
    fun onSyncBetaTesterProfile(
        profile: RemoteUserPermissionsProfile,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) {
        val verifiedRole = if (!profile.supabaseUserId.isNullOrBlank() && profile.isApprovedByCreatorInSupabase) {
            profile.roleName
        } else {
            RemoteUserPermissionsProfile.ROLE_STUDENT_FREE
        }
        _uiState.update { current ->
            current.copy(
                supabaseUserId = profile.supabaseUserId,
                activeRoleName = verifiedRole,
                isApprovedByCreatorInSupabase = profile.isApprovedByCreatorInSupabase,
                isBetaTesterProgramEnabledByAdmin = profile.isBetaTesterProgramEnabledByAdmin,
                hasAcceptedAnonymousTelemetryConsent = profile.hasAcceptedAnonymousTelemetryConsent,
                betaTesterExpirationEpochMs = profile.betaTesterExpirationEpochMs,
                betaTesterDailyQuotaPerTool = profile.betaTesterDailyQuotaPerTool,
                betaTesterApplicationStatus = profile.resolveBetaTesterStatus(nowEpochMs),
                zeroTelemetryVerified = !profile.hasAcceptedAnonymousTelemetryConsent,
            )
        }
    }

    /**
     * Permite otorgar o revocar el consentimiento de telemetría técnica anónima (sin PII) para postularse
     * al **Programa Fenix Beta Testers**.
     * Regla 5 (Seguridad de Acceso): Este método NUNCA auto-atribuye el rol `"beta_tester"`; si el usuario no
     * fue aprobado en Supabase por el creador, permanece con rol `"student_free"` y estado `PENDING_ADMIN_APPROVAL`.
     */
    fun onToggleAnonymousTelemetryConsent(accepted: Boolean) {
        _uiState.update { current ->
            val nextStatus = when {
                !accepted -> BetaTesterApplicationStatus.NOT_APPLIED
                !current.supabaseUserId.isNullOrBlank() &&
                    current.isApprovedByCreatorInSupabase &&
                    current.activeRoleName == RemoteUserPermissionsProfile.ROLE_BETA_TESTER &&
                    current.isBetaTesterProgramEnabledByAdmin -> BetaTesterApplicationStatus.APPROVED_ACTIVE
                else -> BetaTesterApplicationStatus.PENDING_ADMIN_APPROVAL
            }
            current.copy(
                hasAcceptedAnonymousTelemetryConsent = accepted,
                betaTesterApplicationStatus = nextStatus,
                zeroTelemetryVerified = !accepted,
            )
        }
    }

    /**
     * Almacena una clave BYOK cifrada en `FenixKeystoreVault` en el slot `[0..5]` sin exponer el texto plano en el estado UI.
     */
    fun onSaveByokKeyInSlot(
        providerId: String,
        slotIndex: Int,
        plaintextKey: String,
    ) {
        val trimmed = plaintextKey.trim()
        if (trimmed.isEmpty()) return
        keystoreVault.storeApiKey(providerId, slotIndex, trimmed)
        val suffix = trimmed.takeLast(4).padStart(8, '*')
        refreshSlotsForProvider(providerId, updatedSlotIndex = slotIndex, maskedHint = suffix)
        refreshProviderCards()
        _uiState.update { it.copy(providerProbe = null) }
    }

    fun onRemoveByokKeySlot(providerId: String, slotIndex: Int) {
        keystoreVault.removeApiKeySlot(providerId, slotIndex)
        refreshSlotsForProvider(providerId, updatedSlotIndex = null, maskedHint = null)
        refreshProviderCards()
        _uiState.update { it.copy(providerProbe = null) }
    }

    /**
     * Importa un paquete JSON con varias claves BYOK de una sola vez.
     *
     * Reglas:
     * - Cada clave se identifica por proveedor + etiqueta (correo). Varias cuentas del
     *   mismo proveedor conviven en ranuras distintas (hasta 6).
     * - Si la etiqueta ya existe y la clave es la misma, no se toca nada.
     * - Si la etiqueta existe pero la clave cambió, se actualiza esa ranura.
     * - Si no existe la etiqueta, se usa una ranura libre. Una clave idéntica sin etiqueta
     *   adopta la etiqueta en lugar de duplicarse.
     * - Los `providers` del paquete crean o actualizan proveedores personalizados.
     *
     * Las claves nunca se escriben en el estado de la UI ni en logs.
     */
    fun onImportKeyPackage(json: String) {
        val knownProviderIds = AiProviderCatalog.allProviders().map { it.id }.toSet()
        val parsed = ByokKeyPackageParser.parse(json, knownProviderIds)
        if (parsed.error != null) {
            _uiState.update {
                it.copy(
                    keyPackageImport = ByokImportUiModel(
                        rejected = parsed.rejected,
                        error = parsed.error,
                    ),
                )
            }
            return
        }

        val failures = mutableListOf<String>()
        var customCreated = 0
        var customUpdated = 0
        val registry = customProviderRegistry

        parsed.customProviders.forEach { provider ->
            if (registry == null) {
                failures += "«${provider.id}»: registro de proveedores no disponible"
                return@forEach
            }
            try {
                val existed = registry.records().any { it.id == provider.id }
                registry.upsert(
                    CustomProviderRecord(
                        id = provider.id,
                        displayName = provider.displayName,
                        baseUrl = provider.baseUrl,
                        defaultModelId = provider.defaultModelId,
                        ring = provider.ring,
                        modelsUrl = provider.modelsUrl,
                    ),
                )
                if (existed) customUpdated++ else customCreated++
            } catch (_: Exception) {
                failures += "«${provider.id}»: no se pudo guardar el proveedor"
            }
        }

        var added = 0
        var updated = 0
        var unchanged = 0
        val notices = mutableListOf<String>()

        parsed.keys.forEach { entry ->
            val slots = keystoreVault.listConfiguredSlots(entry.providerId)
            val byLabel = entry.label?.let { wanted ->
                slots.firstOrNull { it.label?.equals(wanted, ignoreCase = true) == true }
            }

            // Una clave idéntica ya guardada reutiliza su ranura: reimportar no duplica.
            val identical = if (byLabel == null) {
                slots.firstOrNull { slot ->
                    runCatching {
                        keystoreVault.getDecryptedApiKey(entry.providerId, slot.slotIndex)
                    }.getOrNull() == entry.apiKey
                }
            } else {
                null
            }

            // La etiqueta del paquete se adopta solo si la ranura todavía no tenía una.
            val adoptable = identical?.takeIf { entry.label != null && it.label == null }
            val existing = byLabel ?: identical
            val targetSlot = existing?.slotIndex
                ?: (0 until FenixKeystoreVault.MAX_SLOTS_PER_PROVIDER)
                    .firstOrNull { idx -> slots.none { it.slotIndex == idx } }

            if (targetSlot == null) {
                failures += "«${entry.providerId}» ${entry.label ?: "sin etiqueta"}: sin ranura libre (máximo 6)"
                return@forEach
            }

            if (existing != null) {
                val current = runCatching {
                    keystoreVault.getDecryptedApiKey(entry.providerId, targetSlot)
                }.getOrNull()
                val sameKey = current == entry.apiKey
                // Sin cambios: misma clave y la etiqueta ya está puesta (o el paquete no trae una).
                if (sameKey && (entry.label == null || existing.label != null)) {
                    // Dos cuentas declaradas con la misma clave comparten credencial: se avisa
                    // en lugar de duplicar el secreto en dos ranuras.
                    val incoming = entry.label
                    val stored = existing.label
                    if (incoming != null && stored != null && !incoming.equals(stored, ignoreCase = true)) {
                        notices += "«${entry.providerId}» $incoming: usa la misma clave que «$stored»; " +
                            "se conserva una sola ranura"
                    }
                    unchanged++
                    return@forEach
                }
            }

            try {
                keystoreVault.storeApiKey(
                    providerId = entry.providerId,
                    slotIndex = targetSlot,
                    plaintextApiKey = entry.apiKey,
                    label = entry.label,
                )
                when {
                    byLabel != null -> updated++
                    adoptable != null -> updated++
                    else -> added++
                }
                val suffix = entry.apiKey.takeLast(4).padStart(8, '*')
                refreshSlotsForProvider(
                    providerId = entry.providerId,
                    updatedSlotIndex = targetSlot,
                    maskedHint = suffix,
                )
            } catch (_: Exception) {
                failures += "«${entry.providerId}» ${entry.label ?: "sin etiqueta"}: no se pudo cifrar"
            }
        }

        refreshProviderCards()
        _uiState.update {
            it.copy(
                keyPackageImport = ByokImportUiModel(
                    imported = added,
                    updated = updated,
                    unchanged = unchanged,
                    customProvidersCreated = customCreated,
                    customProvidersUpdated = customUpdated,
                    rejected = parsed.rejected + failures,
                    notices = notices,
                ),
                providerProbe = null,
            )
        }
    }

    /**
     * Prueba la conexión real contra el proveedor usando la clave de la ranura indicada.
     * No consume cuota de generación: consulta `GET /models`.
     */
    fun onProbeProvider(providerId: String, slotIndex: Int = 0) {
        val spec = AiProviderCatalog.byId(providerId) ?: return
        _uiState.update { it.copy(probingProviderId = providerId) }

        viewModelScope.launch {
            val apiKey = if (spec.keyless) {
                ""
            } else {
                keystoreVault.getDecryptedApiKey(providerId, slotIndex).orEmpty()
            }
            val result = providerProbe.probe(spec, apiKey)
            _uiState.update { current ->
                current.copy(
                    probingProviderId = null,
                    providerProbe = ProviderProbeUiModel(
                        providerId = providerId,
                        status = result.status,
                        message = result.message,
                        modelsFound = result.modelsFound,
                        sampleModels = result.sampleModels,
                        slotLabel = keystoreVault.listConfiguredSlots(providerId)
                            .firstOrNull { it.slotIndex == slotIndex }
                            ?.label,
                    ),
                )
            }
        }
    }

    private fun refreshProviderCards() {
        val cards = AiProviderCatalog.allProviders().map { spec ->
            val configuredSlots = if (spec.keyless) emptyList() else {
                keystoreVault.listConfiguredSlots(spec.id)
            }
            val configured = configuredSlots.map { it.slotIndex }
            val labels = configuredSlots
                .mapNotNull { slot -> slot.label?.let { slot.slotIndex to it } }
                .toMap()
            ProviderCardUiModel(
                providerId = spec.id,
                displayName = spec.displayName,
                ringLabel = spec.ring.label,
                isKeyless = spec.keyless,
                configuredSlots = configured.size,
                configuredSlotIndices = configured,
                slotLabels = labels,
                defaultModelId = spec.defaultModelId,
                notes = spec.notes,
                endpointVerified = spec.endpointVerified,
            )
        }
        _uiState.update { it.copy(providerCards = cards) }
    }

    suspend fun onTriggerDynamicModelDiscovery(
        providerId: String,
        baseUrl: String,
        slotIndex: Int = 0,
    ): List<ProviderModelEntity> {
        val service = discoveryService ?: return emptyList()
        val key = keystoreVault.getDecryptedApiKey(providerId, slotIndex).orEmpty()
        val discovered = service.discoverAndPersistModels(
            providerId = providerId,
            baseUrl = baseUrl,
            apiKey = key,
        )
        _uiState.update { it.copy(discoveredModels = discovered) }
        return discovered
    }

    fun onExportSovereignArchive(
        manifest: FenixPackageManifest,
        outputStream: OutputStream,
    ) {
        archiveManager.exportArchiveToStream(manifest, outputStream)
        _uiState.update { it.copy(lastExportedArchiveSanitized = manifest.isSanitizedForCommunity) }
    }

    private fun refreshSlotsForProvider(
        providerId: String,
        updatedSlotIndex: Int?,
        maskedHint: String?,
    ) {
        val configuredIndices = keystoreVault.listConfiguredSlots(providerId).map { it.slotIndex }.toSet()
        _uiState.update { current ->
            val updatedList = current.byokSlots.map { slot ->
                when {
                    slot.slotIndex !in configuredIndices ->
                        slot.copy(status = ByokSlotVisualStatus.EMPTY, maskedKeyHint = "Vacío")
                    slot.slotIndex == updatedSlotIndex && maskedHint != null ->
                        slot.copy(status = ByokSlotVisualStatus.HEALTHY, maskedKeyHint = maskedHint)
                    else ->
                        slot.copy(status = ByokSlotVisualStatus.HEALTHY)
                }
            }
            current.copy(byokSlots = updatedList)
        }
    }

    companion object {
        /**
         * Instancia de producción: llave maestra en el `AndroidKeyStore` real y sobres
         * cifrados persistidos en disco, para que las claves sobrevivan al cierre.
         */
        fun persistent(context: android.content.Context): SettingsAndByokVaultViewModel =
            SettingsAndByokVaultViewModel(
                keystoreVault = FenixKeystoreVault(
                    masterKeyProvider = AndroidHardwareKeyProvider(),
                    slotStore = SharedPreferencesEncryptedSlotStore(context.applicationContext),
                ),
                customProviderRegistry = CustomProviderRegistry.initialize(context.applicationContext),
            )
    }
}
