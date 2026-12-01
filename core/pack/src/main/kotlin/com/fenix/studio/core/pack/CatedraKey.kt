/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 02:20:00 -03:00
 * ARCHIVO: core/pack/src/main/kotlin/com/fenix/studio/core/pack/CatedraKey.kt
 * ================================================================================
 */

package com.fenix.studio.core.pack

import java.security.MessageDigest
import java.text.Normalizer

/**
 * Datos que identifican una cátedra de un programa.
 *
 * Ninguno de estos campos se escribe en el código: llegan del archivo del usuario o de
 * la configuración. La app no conoce carreras, cátedras ni facultades.
 */
data class CatedraDescriptor(
    val universidad: String,
    val facultad: String,
    val carrera: String,
    val catedra: String,
    val programaYear: String,
)

/**
 * Identidad determinística de una cátedra y huella de su material.
 *
 * Reglas:
 * - la identidad se calcula sobre datos normalizados (minúsculas, sin acentos, sin
 *   espacios repetidos), así “Cátedra de Prueba” y “catedra de prueba ” dan la misma
 *   clave;
 * - el año y la facultad forman parte de la identidad: dos cátedras homónimas de
 *   facultades distintas no colisionan;
 * - **el texto del programa no forma parte de la identidad**: un cambio de parser o de
 *   extracción no debe generar una cátedra nueva. Va en la huella de contenido;
 * - la huella de contenido incluye el conjunto de documentos **ordenado por hash**, de
 *   modo que el orden de carga no altera el resultado.
 *
 * No se usa el nombre del archivo PDF ni sus bytes: dos descargas del mismo texto
 * pueden diferir en metadatos y no deben generar una cátedra nueva.
 */
object CatedraKey {

    private const val SEPARATOR = "\u001F"

    fun compute(descriptor: CatedraDescriptor): String {
        val canonical = listOf(
            descriptor.universidad,
            descriptor.facultad,
            descriptor.carrera,
            descriptor.catedra,
            descriptor.programaYear,
        ).joinToString(SEPARATOR) { normalize(it) }
        return sha256Hex(canonical)
    }

    /**
     * Huella del material procesado: programa + textos de los documentos.
     *
     * El llamador pasa el texto extraído y normalizado de cada documento, no el archivo
     * binario. Un documento nuevo o modificado cambia la huella; reordenar la carga no.
     */
    fun contentFingerprint(programaTexto: String, documentos: List<String>): String {
        val documentHashes = documentos
            .map { texto -> sha256Hex(normalize(texto)) }
            .sorted()
        val canonical = buildString {
            append(normalize(programaTexto))
            documentHashes.forEach { hash ->
                append(SEPARATOR).append(hash)
            }
        }
        return sha256Hex(canonical)
    }

    internal fun normalize(raw: String): String =
        Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    internal fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }
}
