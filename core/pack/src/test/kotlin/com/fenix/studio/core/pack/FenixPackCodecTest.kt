/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:55:00 -03:00
 * ARCHIVO: core/pack/src/test/kotlin/com/fenix/studio/core/pack/FenixPackCodecTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.pack

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FenixPackCodecTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun `write and read roundtrip preserves content and stamps integrity hash`() {
        val original = sampleContent()
        val bytes = writeToBytes(original)

        val read = FenixPackCodec.read(ByteArrayInputStream(bytes))

        assertEquals(FENIX_PACK_SCHEMA_VERSION, read.manifest.schemaVersion)
        assertEquals(64, read.manifest.contentSha256.length)
        assertEquals(original.structure, read.structure)
        assertEquals(original.material, read.material)
        assertEquals(original.manifest.catedraKey, read.manifest.catedraKey)
        assertEquals(original.manifest.catedraName, read.manifest.catedraName)
    }

    @Test
    fun `read rejects a package whose material was altered`() {
        val bytes = writeToBytes(sampleContent())
        val entries = unzip(bytes).toMutableMap()
        entries[PACK_ENTRY_MATERIAL] = entries.getValue(PACK_ENTRY_MATERIAL)
            .replace("Texto derivado", "Texto alterado")

        val tampered = zipOf(entries)
        assertThrows(FenixPackException.IntegrityException::class.java) {
            FenixPackCodec.read(ByteArrayInputStream(tampered))
        }
    }

    @Test
    fun `read rejects an unsupported schema version`() {
        val manifest = sampleManifest().copy(schemaVersion = FENIX_PACK_SCHEMA_VERSION + 1)
        val bytes = zipOf(
            mapOf(
                PACK_ENTRY_MANIFEST to json.encodeToString(FenixPackManifest.serializer(), manifest),
                PACK_ENTRY_STRUCTURE to json.encodeToString(PackStructure.serializer(), sampleContent().structure),
                PACK_ENTRY_MATERIAL to json.encodeToString(PackMaterial.serializer(), sampleContent().material),
            ),
        )

        assertThrows(FenixPackException.UnsupportedSchemaException::class.java) {
            FenixPackCodec.read(ByteArrayInputStream(bytes))
        }
    }

    @Test
    fun `read rejects a package without material entry`() {
        val bytes = zipOf(
            mapOf(
                PACK_ENTRY_MANIFEST to json.encodeToString(FenixPackManifest.serializer(), sampleManifest()),
                PACK_ENTRY_STRUCTURE to json.encodeToString(PackStructure.serializer(), sampleContent().structure),
            ),
        )

        assertThrows(FenixPackException.MissingEntryException::class.java) {
            FenixPackCodec.read(ByteArrayInputStream(bytes))
        }
    }

    @Test
    fun `validator rejects material pointing to an unknown unit`() {
        val broken = sampleContent().copy(
            material = PackMaterial(
                items = listOf(
                    PackMaterialItem(
                        id = "m1",
                        kind = PackMaterialKind.SUMMARY,
                        unitId = "unidad-inexistente",
                        title = "Resumen",
                        body = "Texto",
                    ),
                ),
            ),
        )

        val error = assertThrows(FenixPackException.InvalidContentException::class.java) {
            FenixPackValidator.validate(broken)
        }
        assertTrue(error.message!!.contains("unidad inexistente"))
    }

    private fun writeToBytes(content: FenixPackContent): ByteArray {
        val output = ByteArrayOutputStream()
        FenixPackCodec.write(content, output)
        return output.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val read = zip.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                result[entry.name] = output.toByteArray().toString(Charsets.UTF_8)
                zip.closeEntry()
            }
        }
        return result
    }

    private fun zipOf(entries: Map<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun sampleManifest() = FenixPackManifest(
        catedraKey = CatedraKey.compute(sampleDescriptor()),
        contentFingerprint = CatedraKey.contentFingerprint(
            programaTexto = "Programa analítico de prueba. Unidad 1. Bolilla 1.",
            documentos = listOf("Texto del documento uno.", "Texto del documento dos."),
        ),
        catedraName = "Cátedra de prueba",
        createdAtEpochMs = 1_764_000_000_000,
        engineVersion = "3.0.0",
        pricingVersion = "2026-12-launch",
        buyerRef = "cliente-001",
    )

    private fun sampleDescriptor() = CatedraDescriptor(
        universidad = "Universidad de prueba",
        facultad = "Facultad de prueba",
        carrera = "Carrera de prueba",
        catedra = "Cátedra de prueba",
        programaYear = "2026",
    )

    private fun sampleContent() = FenixPackContent(
        manifest = sampleManifest(),
        structure = PackStructure(
            units = listOf(
                PackUnit(
                    id = "u1",
                    ordinal = 1,
                    title = "Unidad 1",
                    bolillas = listOf(
                        PackBolilla(
                            id = "b1",
                            ordinal = 1,
                            title = "Bolilla 1",
                            temas = listOf(PackTema(id = "t1", title = "Tema 1", summary = "Síntesis")),
                        ),
                    ),
                ),
            ),
        ),
        material = PackMaterial(
            items = listOf(
                PackMaterialItem(
                    id = "m1",
                    kind = PackMaterialKind.SUMMARY,
                    unitId = "u1",
                    bolillaId = "b1",
                    temaId = "t1",
                    title = "Resumen de la bolilla 1",
                    body = "Texto derivado del material procesado.",
                    source = PackSource(
                        documentName = "guber-rosana-la-etnografia.pdf",
                        page = 12,
                        anchor = "pagina-12",
                        sha256 = "abc123",
                    ),
                ),
            ),
        ),
    )
}
