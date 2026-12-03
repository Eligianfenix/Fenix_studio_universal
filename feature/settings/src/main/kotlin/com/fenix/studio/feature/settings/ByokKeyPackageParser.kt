/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 23:20:00 -03:00
 * ARCHIVO: feature/settings/src/main/kotlin/com/fenix/studio/feature/settings/ByokKeyPackageParser.kt
 * ================================================================================
 */

package com.fenix.studio.feature.settings

import com.fenix.studio.core.network.catalog.AiProviderCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Una clave válida leída de un paquete de importación.
 *
 * [label] identifica la cuenta (por ejemplo el correo) a la que pertenece la clave, para
 * poder saber cuál se cayó sin adivinar. La clave **nunca** se expone en `toString()`.
 */
data class ParsedByokKey(
    val providerId: String,
    val apiKey: String,
    val label: String? = null,
) {
    override fun toString(): String =
        "ParsedByokKey(providerId=$providerId, label=$label, apiKey=***)"
}

/** Proveedor OpenAI-compatible declarado dentro de un paquete de importación. */
data class ParsedCustomProvider(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val defaultModelId: String? = null,
    val ring: Int = 2,
    val modelsUrl: String? = null,
)

/**
 * Resultado de leer un paquete de claves. `rejected` describe los problemas encontrados
 * sin incluir jamás el valor de una clave.
 */
data class ByokKeyPackage(
    val keys: List<ParsedByokKey> = emptyList(),
    val customProviders: List<ParsedCustomProvider> = emptyList(),
    val rejected: List<String> = emptyList(),
    val error: String? = null,
)

/**
 * Lector de paquetes de claves BYOK para la edición `creator`.
 *
 * Formato recomendado (v2), con etiqueta por cuenta y proveedores propios:
 * ```json
 * {
 *   "version": 2,
 *   "providers": [
 *     {"id": "mi_api", "name": "Mi API", "base_url": "https://api.mi-api.com/v1",
 *      "model": "modelo-x", "ring": 2}
 *   ],
 *   "keys": [
 *     {"provider": "gemini", "label": "cuenta1@gmail.com", "api_key": "..."},
 *     {"provider": "mi_api", "label": "cuenta2@gmail.com", "api_key": "..."}
 *   ]
 * }
 * ```
 *
 * También acepta los formatos anteriores:
 * - Plano: `{"gemini": "AIza...", "groq": "gsk_..."}`
 * - Anidado: `{"gemini": {"api_key": "AIza...", "label": "cuenta@gmail.com"}}`
 * - Envoltorio `{"keys": { ... }}`
 */
object ByokKeyPackageParser {

    const val MAX_ENTRIES: Int = 200
    const val MIN_KEY_LENGTH: Int = 8
    const val MAX_KEY_LENGTH: Int = 512
    const val MAX_LABEL_LENGTH: Int = 120

    private val printableAscii = Regex("^[\\x21-\\x7E]+$")
    private val providerIdPattern = Regex("^[a-z0-9][a-z0-9_.-]{2,39}$")

    fun parse(
        rawJson: String,
        knownProviderIds: Set<String> = emptySet(),
    ): ByokKeyPackage {
        val text = rawJson.trim()
        if (text.isEmpty()) {
            return ByokKeyPackage(error = "El archivo está vacío.")
        }

        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            return ByokKeyPackage(error = "El archivo no es un JSON válido.")
        }

        val rootObject = root as? JsonObject
            ?: return ByokKeyPackage(error = "El paquete debe ser un objeto JSON con claves por proveedor.")

        val rejected = mutableListOf<String>()
        val customProviders = parseCustomProviders(rootObject["providers"], rejected)

        val declaredIds = customProviders.map { it.id }.toSet()
        val knownIds = AiProviderCatalog.providers.map { it.id }.toSet() + knownProviderIds + declaredIds

        val keys = parseKeys(rootObject, knownIds, rejected)

        if (keys.isEmpty() && customProviders.isEmpty()) {
            return ByokKeyPackage(
                rejected = rejected,
                error = "No se encontró ninguna clave ni proveedor válido.",
            )
        }

        return ByokKeyPackage(
            keys = keys,
            customProviders = customProviders,
            rejected = rejected,
        )
    }

    private fun parseKeys(
        root: JsonObject,
        knownProviderIds: Set<String>,
        rejected: MutableList<String>,
    ): List<ParsedByokKey> {
        val keysElement = root["keys"]
        val entries: List<Pair<String, JsonElement>> = when {
            keysElement is JsonArray -> keysElement.mapNotNull { element ->
                val obj = element as? JsonObject
                if (obj == null) {
                    rejected += "Entrada de clave con formato inválido"
                    null
                } else {
                    val provider = (obj["provider"] as? JsonPrimitive)
                        ?.content?.trim()?.lowercase()
                    if (provider.isNullOrEmpty()) {
                        rejected += "Entrada de clave sin proveedor"
                        null
                    } else {
                        provider to obj
                    }
                }
            }
            keysElement is JsonObject -> keysElement.entries.map { it.key to it.value }
            root.containsKey("providers") || root.containsKey("version") -> emptyList()
            else -> root.entries.map { it.key to it.value }
        }

        if (entries.size > MAX_ENTRIES) {
            rejected += "El paquete tiene más de $MAX_ENTRIES entradas; se ignoró el excedente"
        }

        val accepted = LinkedHashMap<String, ParsedByokKey>()

        entries.take(MAX_ENTRIES).forEach { (rawProviderId, value) ->
            val providerId = rawProviderId.trim().lowercase()
            if (providerId.isEmpty()) {
                rejected += "Entrada sin nombre de proveedor"
                return@forEach
            }
            if (providerId !in knownProviderIds) {
                rejected += "«$providerId»: proveedor desconocido (agregá su base_url en providers)"
                return@forEach
            }

            val rawKey = extractKey(value)
            if (rawKey == null) {
                rejected += "«$providerId»: formato no reconocido (texto o {\"api_key\": \"...\"})"
                return@forEach
            }

            val key = rawKey.trim()
            when {
                key.isEmpty() -> {
                    rejected += "«$providerId»: clave vacía"
                    return@forEach
                }
                key.length < MIN_KEY_LENGTH || key.length > MAX_KEY_LENGTH -> {
                    rejected += "«$providerId»: longitud inválida (${key.length})"
                    return@forEach
                }
                !printableAscii.matches(key) -> {
                    rejected += "«$providerId»: contiene espacios o caracteres de control"
                    return@forEach
                }
            }

            val label = extractLabel(value)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.take(MAX_LABEL_LENGTH)

            // La identidad es proveedor + etiqueta: dos cuentas del mismo proveedor conviven.
            val identity = "$providerId#${label?.lowercase() ?: ""}"
            accepted[identity] = ParsedByokKey(providerId, key, label)
        }

        return accepted.values.toList()
    }

    private fun parseCustomProviders(
        element: JsonElement?,
        rejected: MutableList<String>,
    ): List<ParsedCustomProvider> {
        val array = element as? JsonArray ?: return emptyList()
        val accepted = LinkedHashMap<String, ParsedCustomProvider>()

        array.forEach { item ->
            val obj = item as? JsonObject
            if (obj == null) {
                rejected += "Proveedor personalizado con formato inválido"
                return@forEach
            }
            val id = (obj["id"] as? JsonPrimitive)?.content?.trim()?.lowercase().orEmpty()
            if (!id.matches(providerIdPattern)) {
                rejected += "Proveedor personalizado con id inválido: «$id»"
                return@forEach
            }
            if (AiProviderCatalog.providers.any { it.id == id }) {
                rejected += "«$id»: ese id ya existe en el catálogo fijo"
                return@forEach
            }
            val baseUrl = (obj["base_url"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (!baseUrl.startsWith("https://")) {
                rejected += "«$id»: base_url debe empezar con https://"
                return@forEach
            }
            val displayName = (obj["name"] as? JsonPrimitive)?.content?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: id
            val defaultModel = (obj["model"] as? JsonPrimitive)?.content?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (defaultModel == null) {
                rejected += "«$id»: falta model (el router no adivina modelos)"
                return@forEach
            }
            val modelsUrl = (obj["models_url"] as? JsonPrimitive)?.content?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (modelsUrl != null && !modelsUrl.startsWith("https://")) {
                rejected += "«$id»: models_url debe empezar con https://"
                return@forEach
            }
            val ring = (obj["ring"] as? JsonPrimitive)?.intOrNull?.coerceIn(1, 4) ?: 2

            accepted[id] = ParsedCustomProvider(
                id = id,
                displayName = displayName.take(60),
                baseUrl = baseUrl.take(300),
                defaultModelId = defaultModel?.take(120),
                ring = ring,
                modelsUrl = modelsUrl?.take(300),
            )
        }

        return accepted.values.toList()
    }

    private fun extractKey(value: JsonElement): String? = when (value) {
        is JsonPrimitive -> value.content.takeIf { value.isString }
        is JsonObject -> {
            val candidate = value["api_key"] ?: value["apiKey"] ?: value["key"]
            (candidate as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
        else -> null
    }

    private fun extractLabel(value: JsonElement): String? = when (value) {
        is JsonObject -> {
            val candidate = value["label"] ?: value["email"] ?: value["account"]
            (candidate as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
        else -> null
    }
}
