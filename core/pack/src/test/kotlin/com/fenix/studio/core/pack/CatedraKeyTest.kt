/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 02:25:00 -03:00
 * ARCHIVO: core/pack/src/test/kotlin/com/fenix/studio/core/pack/CatedraKeyTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.pack

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class CatedraKeyTest {

    private fun descriptor(
        facultad: String = "Facultad de prueba",
        carrera: String = "Carrera de prueba",
        catedra: String = "Cátedra de prueba",
        year: String = "2026",
    ) = CatedraDescriptor(
        universidad = "Universidad de prueba",
        facultad = facultad,
        carrera = carrera,
        catedra = catedra,
        programaYear = year,
    )

    @Test
    fun `identity ignores case accents and repeated whitespace`() {
        val base = descriptor()
        val variant = descriptor(
            facultad = "  FACULTAD   DE PRUEBA ",
            catedra = "CATEDRA DE PRUEBA",
        )

        assertEquals(CatedraKey.compute(base), CatedraKey.compute(variant))
    }

    @Test
    fun `identity changes with faculty year or career`() {
        val base = CatedraKey.compute(descriptor())

        assertNotEquals(base, CatedraKey.compute(descriptor(facultad = "Otra facultad")))
        assertNotEquals(base, CatedraKey.compute(descriptor(year = "2025")))
        assertNotEquals(base, CatedraKey.compute(descriptor(carrera = "Otra carrera")))
    }

    @Test
    fun `content fingerprint changes with program text`() {
        val first = CatedraKey.contentFingerprint("Programa A", listOf("Documento A"))
        val second = CatedraKey.contentFingerprint("Programa B", listOf("Documento A"))

        assertNotEquals(first, second)
    }

    @Test
    fun `content fingerprint does not depend on document order`() {
        val documents = listOf("Documento A", "Documento B", "Documento C")

        val first = CatedraKey.contentFingerprint("Programa", documents)
        val reordered = CatedraKey.contentFingerprint("Programa", documents.reversed())

        assertEquals(first, reordered)
    }

    @Test
    fun `content fingerprint changes when material changes`() {
        val first = CatedraKey.contentFingerprint("Programa", listOf("Documento A"))
        val second = CatedraKey.contentFingerprint("Programa", listOf("Documento A", "Documento B"))
        val third = CatedraKey.contentFingerprint("Programa", listOf("Documento A corregido"))

        assertNotEquals(first, second)
        assertNotEquals(first, third)
    }
}
