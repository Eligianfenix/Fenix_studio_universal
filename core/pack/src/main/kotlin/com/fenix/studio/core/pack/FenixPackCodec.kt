/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:50:00 -03:00
 * ARCHIVO: core/pack/src/main/kotlin/com/fenix/studio/core/pack/FenixPackCodec.kt
 * ================================================================================
 */

package com.fenix.studio.core.pack

import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Lectura y escritura del Paquete Fénix (`.fenixpack`).
 *
 * El formato es un ZIP con tres entradas JSON: `manifest.json`, `estructura.json` y
 * `material.json`. Los assets binarios opcionales se ignoran en esta versión: App 2
 * los resolverá cuando exista el primer paquete que los use.
 *
 * Reglas de seguridad:
 * - tope por entrada y tope total (anti zip-bomb);
 * - el manifiesto declara el esquema y el hash del contenido;
 * - el hash se recalcula al leer: un paquete alterado no se importa.
 */
object FenixPackCodec {

    const val MAX_ENTRY_BYTES: Long = 16L * 1024 * 1024
    const val MAX_TOTAL_BYTES: Long = 64L * 1024 * 1024
    const val MAX_ENTRIES: Int = 256

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun write(content: FenixPackContent, output: OutputStream) {
        FenixPackValidator.validate(content)

        val structureBytes = json.encodeToString(PackStructure.serializer(), content.structure)
            .toByteArray(Charsets.UTF_8)
        val materialBytes = json.encodeToString(PackMaterial.serializer(), content.material)
            .toByteArray(Charsets.UTF_8)
        val contentHash = sha256(structureBytes, materialBytes)

        val manifest = content.manifest.copy(
            schemaVersion = FENIX_PACK_SCHEMA_VERSION,
            contentSha256 = contentHash,
        )
        val manifestBytes = json.encodeToString(FenixPackManifest.serializer(), manifest)
            .toByteArray(Charsets.UTF_8)

        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(PACK_ENTRY_MANIFEST))
            zip.write(manifestBytes)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(PACK_ENTRY_STRUCTURE))
            zip.write(structureBytes)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(PACK_ENTRY_MATERIAL))
            zip.write(materialBytes)
            zip.closeEntry()
        }
    }

    fun read(input: InputStream): FenixPackContent {
        val entries = readEntries(input)

        val manifestBytes = entries[PACK_ENTRY_MANIFEST]
            ?: throw FenixPackException.MissingEntryException(PACK_ENTRY_MANIFEST)
        val structureBytes = entries[PACK_ENTRY_STRUCTURE]
            ?: throw FenixPackException.MissingEntryException(PACK_ENTRY_STRUCTURE)
        val materialBytes = entries[PACK_ENTRY_MATERIAL]
            ?: throw FenixPackException.MissingEntryException(PACK_ENTRY_MATERIAL)

        val manifest = decode(FenixPackManifest.serializer(), manifestBytes)
        if (manifest.schemaVersion > FENIX_PACK_SCHEMA_VERSION) {
            throw FenixPackException.UnsupportedSchemaException(
                found = manifest.schemaVersion,
                supported = FENIX_PACK_SCHEMA_VERSION,
            )
        }

        val expectedHash = sha256(structureBytes, materialBytes)
        if (manifest.contentSha256.isBlank() || manifest.contentSha256 != expectedHash) {
            throw FenixPackException.IntegrityException()
        }

        val content = FenixPackContent(
            manifest = manifest,
            structure = decode(PackStructure.serializer(), structureBytes),
            material = decode(PackMaterial.serializer(), materialBytes),
        )
        FenixPackValidator.validate(content)
        return content
    }

    private fun readEntries(input: InputStream): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var total = 0L
        var entries = 0

        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    if (entries > MAX_ENTRIES) {
                        throw FenixPackException.TooLargeException("demasiadas entradas")
                    }
                    if (!entry.isDirectory && entry.name in REQUIRED_ENTRIES) {
                        val bytes = readBounded(zip, entry.name)
                        total += bytes.size
                        if (total > MAX_TOTAL_BYTES) {
                            throw FenixPackException.TooLargeException("contenido total")
                        }
                        result[entry.name] = bytes
                    }
                    zip.closeEntry()
                }
            }
        } catch (error: FenixPackException) {
            throw error
        } catch (error: Exception) {
            throw FenixPackException.NotAResourceException(
                "El archivo no es un Paquete Fénix válido.",
                error,
            )
        }
        return result
    }

    private fun readBounded(zip: ZipInputStream, name: String): ByteArray {
        val buffer = ByteArray(8 * 1024)
        val output = java.io.ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = zip.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_ENTRY_BYTES) {
                throw FenixPackException.TooLargeException(name)
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, bytes: ByteArray): T =
        try {
            json.decodeFromString(serializer, bytes.toString(Charsets.UTF_8))
        } catch (error: Exception) {
            throw FenixPackException.NotAResourceException(
                "El contenido del paquete no se pudo interpretar.",
                error,
            )
        }

    private fun sha256(vararg blocks: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        blocks.forEach { block -> digest.update(block) }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    private val REQUIRED_ENTRIES = setOf(
        PACK_ENTRY_MANIFEST,
        PACK_ENTRY_STRUCTURE,
        PACK_ENTRY_MATERIAL,
    )
}

/**
 * Valida la coherencia interna del paquete antes de escribirlo o después de leerlo.
 *
 * No valida contra la base de datos: eso lo hace el importador de App 2 al aplicar
 * el paquete en una transacción.
 */
object FenixPackValidator {

    fun validate(content: FenixPackContent) {
        val manifest = content.manifest
        if (manifest.catedraKey.isBlank()) invalid("El paquete no tiene clave de cátedra.")
        if (manifest.contentFingerprint.isBlank()) invalid("El paquete no tiene huella de contenido.")
        if (manifest.catedraName.isBlank()) invalid("El paquete no tiene nombre de cátedra.")
        if (content.structure.units.isEmpty()) invalid("El paquete no tiene unidades.")

        if (manifest.kind != PackKind.BASE) {
            val baseKey = manifest.baseCatedraKey
                ?: invalid("El add-on no declara la cátedra base.")
            if (baseKey != manifest.catedraKey) {
                invalid("El add-on pertenece a otra cátedra.")
            }
            if (manifest.baseContentFingerprint.isNullOrBlank()) {
                invalid("El add-on no declara la huella del contenido base.")
            }
        }

        val unitIds = HashSet<String>()
        content.structure.units.forEach { unit ->
            if (unit.id.isBlank()) invalid("Hay una unidad sin identificador.")
            if (!unitIds.add(unit.id)) invalid("Unidad duplicada: ${unit.id}.")
            if (unit.ordinal <= 0) invalid("Unidad con ordinal inválido: ${unit.id}.")

            val bolillaIds = HashSet<String>()
            unit.bolillas.forEach { bolilla ->
                if (bolilla.id.isBlank()) invalid("Hay una bolilla sin identificador.")
                if (!bolillaIds.add(bolilla.id)) invalid("Bolilla duplicada: ${bolilla.id}.")
                if (bolilla.ordinal <= 0) invalid("Bolilla con ordinal inválido: ${bolilla.id}.")

                val temaIds = HashSet<String>()
                bolilla.temas.forEach { tema ->
                    if (tema.id.isBlank()) invalid("Hay un tema sin identificador.")
                    if (!temaIds.add(tema.id)) invalid("Tema duplicado: ${tema.id}.")
                }
            }
        }

        val materialIds = HashSet<String>()
        content.material.items.forEach { item ->
            if (item.id.isBlank()) invalid("Hay material sin identificador.")
            if (!materialIds.add(item.id)) invalid("Material duplicado: ${item.id}.")
            if (item.title.isBlank()) invalid("Material sin título: ${item.id}.")
            if (item.body.isBlank()) invalid("Material vacío: ${item.id}.")

            val unit = content.structure.units.firstOrNull { it.id == item.unitId }
                ?: invalid("El material ${item.id} apunta a una unidad inexistente.")
            if (item.bolillaId != null) {
                val bolilla = unit.bolillas.firstOrNull { it.id == item.bolillaId }
                    ?: invalid("El material ${item.id} apunta a una bolilla inexistente.")
                if (item.temaId != null) {
                    bolilla.temas.firstOrNull { it.id == item.temaId }
                        ?: invalid("El material ${item.id} apunta a un tema inexistente.")
                }
            }
        }
    }

    private fun invalid(detail: String): Nothing =
        throw FenixPackException.InvalidContentException(detail)
}
