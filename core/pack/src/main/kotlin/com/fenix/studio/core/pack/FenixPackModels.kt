/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:45:00 -03:00
 * ARCHIVO: core/pack/src/main/kotlin/com/fenix/studio/core/pack/FenixPackModels.kt
 * ================================================================================
 */

package com.fenix.studio.core.pack

import kotlinx.serialization.Serializable

/** Versión de esquema del paquete. Subir solo con migración explícita en App 2. */
const val FENIX_PACK_SCHEMA_VERSION: Int = 1

const val PACK_ENTRY_MANIFEST: String = "manifest.json"
const val PACK_ENTRY_STRUCTURE: String = "estructura.json"
const val PACK_ENTRY_MATERIAL: String = "material.json"

/** Clase de paquete. Un add-on referencia siempre a un `BASE`. */
@Serializable
enum class PackKind {
    BASE,
    AUDIO_ADDON,
    UPDATE,
}

/** Alcance del paquete: cátedra completa o unidades elegidas. */
@Serializable
enum class PackScope {
    FULL_CATEDRA,
    SELECTED_UNITS,
}

/**
 * Cabecera del paquete.
 *
 * Identidad por hash, no por UUID:
 * - [catedraKey] identifica la cátedra de un programa (carrera, facultad, año y texto
 *   del programa normalizados). Es estable entre dispositivos y entre exportaciones.
 * - [contentFingerprint] identifica el material concreto que se procesó. Cambia si se
 *   agrega o reemplaza un documento.
 * - [contentSha256] es la integridad del ZIP y la calcula el codec al escribir.
 *
 * Un `AUDIO_ADDON` o `UPDATE` declara [baseCatedraKey] y [baseContentFingerprint] para
 * vincularse al aula correcta, aunque se importe antes o después del `BASE`.
 */
@Serializable
data class FenixPackManifest(
    val schemaVersion: Int = FENIX_PACK_SCHEMA_VERSION,
    val kind: PackKind = PackKind.BASE,
    val catedraKey: String,
    val contentFingerprint: String,
    val catedraName: String,
    val scope: PackScope = PackScope.FULL_CATEDRA,
    val unitIds: List<String> = emptyList(),
    val createdAtEpochMs: Long,
    val engineVersion: String,
    val pricingVersion: String? = null,
    val buyerRef: String? = null,
    val baseCatedraKey: String? = null,
    val baseContentFingerprint: String? = null,
    val contentSha256: String = "",
)

@Serializable
data class PackStructure(
    val units: List<PackUnit> = emptyList(),
)

@Serializable
data class PackUnit(
    val id: String,
    val ordinal: Int,
    val title: String,
    val bolillas: List<PackBolilla> = emptyList(),
)

@Serializable
data class PackBolilla(
    val id: String,
    val ordinal: Int,
    val title: String,
    val temas: List<PackTema> = emptyList(),
)

@Serializable
data class PackTema(
    val id: String,
    val title: String,
    val summary: String? = null,
)

@Serializable
data class PackMaterial(
    val items: List<PackMaterialItem> = emptyList(),
)

@Serializable
enum class PackMaterialKind {
    SUMMARY,
    STUDY_GUIDE,
    FLASHCARD,
    CITATION,
    GLOSSARY,
}

/**
 * Material derivado del procesamiento. Nunca es el archivo original: [source] solo
 * guarda la referencia para que el cliente pueda vincular su propia copia.
 */
@Serializable
data class PackMaterialItem(
    val id: String,
    val kind: PackMaterialKind,
    val unitId: String,
    val bolillaId: String? = null,
    val temaId: String? = null,
    val title: String,
    val body: String,
    val source: PackSource? = null,
)

@Serializable
data class PackSource(
    val documentName: String,
    val page: Int? = null,
    val anchor: String? = null,
    val sha256: String? = null,
)

/** Contenido completo de un paquete listo para escribir o recién leído. */
data class FenixPackContent(
    val manifest: FenixPackManifest,
    val structure: PackStructure,
    val material: PackMaterial,
)

/** Errores tipados: la UI puede mostrar un mensaje humano sin exponer detalles internos. */
sealed class FenixPackException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotAResourceException(message: String, cause: Throwable? = null) : FenixPackException(message, cause)
    class MissingEntryException(entry: String) : FenixPackException("El paquete no contiene '$entry'.")
    class UnsupportedSchemaException(found: Int, supported: Int) :
        FenixPackException("Esquema del paquete $found no soportado (máximo $supported).")

    class IntegrityException :
        FenixPackException("El paquete está dañado: el hash del contenido no coincide.")

    class TooLargeException(entry: String) :
        FenixPackException("La entrada '$entry' excede el límite permitido.")

    class InvalidContentException(detail: String) : FenixPackException(detail)
}
