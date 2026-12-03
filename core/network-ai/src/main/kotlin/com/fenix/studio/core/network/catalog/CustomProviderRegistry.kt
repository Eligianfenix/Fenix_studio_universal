/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 23:10:00 -03:00
 * ARCHIVO: core/network-ai/src/main/kotlin/com/fenix/studio/core/network/catalog/CustomProviderRegistry.kt
 * ================================================================================
 */

package com.fenix.studio.core.network.catalog

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Proveedor OpenAI-compatible definido por la persona usuaria (edición `creator`).
 *
 * Solo se guardan datos de conexión: la clave sigue cifrada en la bóveda.
 * [baseUrl] apunta a la raíz de la API (por ejemplo `https://api.ejemplo.com/v1`).
 */
@Serializable
data class CustomProviderRecord(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val defaultModelId: String? = null,
    val ring: Int = 2,
    val modelsUrl: String? = null,
)

/**
 * Operaciones mínimas que la bóveda necesita para crear proveedores desde un paquete.
 * Permite sustituir la persistencia por un doble en pruebas JVM.
 */
interface CustomProviderWriter {
    fun records(): List<CustomProviderRecord>
    fun upsert(record: CustomProviderRecord)
}

/**
 * Registro persistente de proveedores personalizados.
 *
 * Se guarda en `SharedPreferences` como JSON (sin claves) y se publica en
 * [AiProviderCatalog] para que el router y la bóveda los vean como un proveedor más.
 */
class CustomProviderRegistry(
    context: Context,
    preferencesName: String = PREFERENCES_NAME,
) : CustomProviderWriter {
    private val preferences = context.applicationContext
        .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun all(): List<AiProviderSpec> = read().map { it.toSpec() }

    override fun records(): List<CustomProviderRecord> = read()

    override fun upsert(record: CustomProviderRecord) {
        val normalized = record.normalized()
        require(normalized.isValid()) { "El proveedor personalizado tiene datos inválidos." }
        val current = read().associateBy { it.id }.toMutableMap()
        current[normalized.id] = normalized
        write(current.values.sortedBy { it.id })
        publish()
    }

    fun remove(id: String) {
        write(read().filterNot { it.id == id.trim().lowercase() })
        publish()
    }

    private fun publish() {
        AiProviderCatalog.installCustomProviders(all())
    }

    private fun read(): List<CustomProviderRecord> {
        val raw = preferences.getString(KEY_PROVIDERS, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(CustomProviderRecord.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun write(list: List<CustomProviderRecord>) {
        preferences.edit()
            .putString(
                KEY_PROVIDERS,
                json.encodeToString(ListSerializer(CustomProviderRecord.serializer()), list),
            )
            .apply()
    }

    companion object {
        private const val PREFERENCES_NAME = "fenix_custom_providers"
        private const val KEY_PROVIDERS = "custom_providers_v1"

        @Volatile
        private var instance: CustomProviderRegistry? = null

        /** Debe llamarse una vez al arrancar la app, antes de construir el router. */
        fun initialize(context: Context): CustomProviderRegistry {
            val registry = instance ?: CustomProviderRegistry(context).also { instance = it }
            AiProviderCatalog.installCustomProviders(registry.all())
            return registry
        }

        fun current(): CustomProviderRegistry? = instance
    }
}

private const val CUSTOM_PROVIDER_ID_PATTERN = "^[a-z0-9][a-z0-9_.-]{2,39}$"

internal fun CustomProviderRecord.normalized(): CustomProviderRecord = copy(
    id = id.trim().lowercase(),
    displayName = displayName.trim().ifBlank { id.trim().lowercase() }.take(60),
    baseUrl = baseUrl.trim().trimEnd('/'),
    defaultModelId = defaultModelId?.trim()?.takeIf { it.isNotEmpty() }?.take(120),
    ring = ring.coerceIn(1, 4),
    modelsUrl = modelsUrl?.trim()?.takeIf { it.isNotEmpty() }?.trimEnd('/'),
)

internal fun CustomProviderRecord.isValid(): Boolean =
    id.matches(Regex(CUSTOM_PROVIDER_ID_PATTERN)) &&
        baseUrl.startsWith("https://") &&
        baseUrl.length <= 300 &&
        (modelsUrl == null || modelsUrl.startsWith("https://"))

/**
 * Convierte el registro en la especificación que usa el router.
 *
 * [baseUrl] debe ser la raíz de la API; el endpoint de chat se deriva agregando
 * `/chat/completions` y el de modelos `/models` cuando la raíz termina en `/v1`.
 */
internal fun CustomProviderRecord.toSpec(): AiProviderSpec {
    val base = baseUrl.trim().trimEnd('/')
    val chatUrl = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    val derivedModelsUrl = when {
        modelsUrl != null -> modelsUrl
        base.endsWith("/v1") -> "$base/models"
        else -> null
    }
    return AiProviderSpec(
        id = id,
        displayName = displayName,
        chatCompletionsUrl = chatUrl,
        modelsUrl = derivedModelsUrl,
        authStyle = ProviderAuthStyle.BEARER,
        ring = when (ring) {
            1 -> ProviderRing.RING_1
            2 -> ProviderRing.RING_2
            3 -> ProviderRing.RING_3
            else -> ProviderRing.RING_4
        },
        keyless = false,
        defaultModelId = defaultModelId,
        notes = "Proveedor personalizado · $base",
        endpointVerified = false,
    )
}
