/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-03 00:00:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/syllabus/TestProgramaRectorMetadatos.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.syllabus

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regresión del caso real "Planificación Economía Política 2026":
 * la portada trae metadatos en MAYÚSCULAS (UNIVERSIDAD, FACULTAD, DEPARTAMENTO,
 * PLANEAMIENTO, ASIGNATURA, AÑO) y las unidades usan la forma "UNIDAD N ° 1".
 * El parser debe reconocer las unidades reales y NO convertir la portada en puntos.
 */
class ProgramaRectorMetadatosTest {

    private val parser = CurricularSyllabusParser()

    private val economiaPolitica = """
        UNIVERSIDAD NACIONAL DE SAN JUAN
        FACULTAD DE CIENCIAS SOCIALES
        DEPARTAMENTO DE TRABAJO SOCIAL
        PLANEAMIENTO DE LA ASIGNATURA
        ECONOMIA POLÍTICA
        AÑO 2026
        UNIVERSIDAD NACIONAL DE SAN JUAN
        FACULTAD DE CIENCIAS SOCIALES
        DEPARTAMENTO DE TRABAJO SOCIAL
        CARRERA: "LICENCIATURA EN TRABAJO SOCIAL"
        NOMBRE DE LA ASIGNATURA: "ECONOMIA POLÍTICA"
        PLAN DE ESTUDIOS: 2003
        CURSO: 3°AÑO
        DESPLIEGUE: ANUAL
        REGIMEN: REGULAR CON EXAMEN FINAL
        AÑO ACADÉMICO: 2026
        EQUIPO CÁTEDRA: Prof. Titular: Lic. Walter Vera
        INTRODUCCIÓN
        ECONOMIA POLITICA es una asignatura de despliegue anual.
        1. OBJETIVOS GENERALES
        OBJETIVOS DE LA CARRERA, EN RELACIÓN CON LA ASIGNATURA
        Obtener conocimientos que permitan comprender el campo profesional.
        2. ORGANIZACIÓN Y SECUENCIA DE LOS CONTENIDOS
        2. A. PROGRAMA ANALITICO
        UNIDAD N ° 1: OBJETO Y CONTENIDO DE LA CIENCIA ECONOMICA
        OBJETIVOS ESPECIFICOS:
        Que el alumno logre conocer los conceptos básicos.
        CONTENIDOS:
        ¿Qué es la economía? Concepto y objeto de la economía política.
        La economía como ciencia de la realidad social.
        Bibliografía especifica
        Haverman, R y Knopf, K.- "El sistema de precios"-Amorrortu Editores.1970
        Bibliografía Complementaria
        Clavel, Américo: "Principios de Economía Política y Finanzas" Ed. UNSJ.2010
        UNIDAD N ° 2: TEORIA DE LOS PRECIOS
        OBJETIVOS ESPECIFICOS:
        Que el alumno conozca los conceptos básicos de la teoría microeconómica.
        CONTENIDOS:
        a.- Demanda, oferta y precio. Teoría de la producción.
        b.- Mercado, concepto. Clasificación de los mercados.
        c.- La competencia pura y perfecta.
    """.trimIndent()

    @Test
    fun `reconoce UNIDAD N grado y no convierte la portada en puntos`() {
        val result = parser.parseSyllabusText(economiaPolitica)
        val units = result.syllabusGraph.units

        // Dos unidades reales, no una unidad implícita con puntos de portada.
        assertEquals(listOf(1, 2), units.map { it.unitNumber })
        assertFalse(units.any { it.isImplicit })

        val allPointTitles = units.flatMap { unit -> unit.points.map { it.officialTitle } }
        val forbidden = listOf(
            "DEPARTAMENTO DE TRABAJO SOCIAL",
            "PLANEAMIENTO DE LA ASIGNATURA",
            "ECONOMIA POLÍTICA",
            "AÑO 2026",
        )
        forbidden.forEach { title ->
            assertFalse(
                allPointTitles.any { it.equals(title, ignoreCase = true) },
                "La portada no debe convertirse en punto: $title",
            )
        }

        assertEquals("OBJETO Y CONTENIDO DE LA CIENCIA ECONOMICA", units[0].unitTitle)
        assertEquals("TEORIA DE LOS PRECIOS", units[1].unitTitle)

        // Los puntos reales salen del bloque CONTENIDOS, no del título de la unidad.
        assertEquals(listOf("1.1", "1.2"), units[0].points.map { it.pointCode })
        assertEquals("¿Qué es la economía?", units[0].points[0].officialTitle)
        assertEquals(
            "La economía como ciencia de la realidad social",
            units[0].points[1].officialTitle,
        )
        // El contenido completo no se recorta al título corto.
        assertEquals(
            "¿Qué es la economía? Concepto y objeto de la economía política.",
            units[0].points[0].declaredContent,
        )
        assertEquals(
            "La economía como ciencia de la realidad social.",
            units[0].points[1].declaredContent,
        )
        assertEquals(listOf("2.a", "2.b", "2.c"), units[1].points.map { it.pointCode })
        assertEquals("Demanda, oferta y precio", units[1].points[0].officialTitle)
        assertEquals("Mercado, concepto", units[1].points[1].officialTitle)
    }

    @Test
    fun `programa sin contenedores sigue usando subtitulos en mayusculas`() {
        val raw = """
            CONCEPTOS FUNDAMENTALES
            Definiciones básicas y propiedades estructurales

            APLICACIONES PRÁCTICAS
            Casos de estudio y ejemplos resueltos
        """.trimIndent()

        val units = parser.parseSyllabusText(raw).syllabusGraph.units

        assertEquals(1, units.size)
        assertTrue(units[0].isImplicit)
        assertEquals(listOf("1.1", "1.2"), units[0].points.map { it.pointCode })
        assertEquals(
            listOf("CONCEPTOS FUNDAMENTALES", "APLICACIONES PRÁCTICAS"),
            units[0].points.map { it.officialTitle },
        )
    }
}
