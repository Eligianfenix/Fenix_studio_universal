/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:00:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/syllabus/CurricularSyllabusParserTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.syllabus

import com.fenix.studio.core.document.matching.BibliographyScopeOrigin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CurricularSyllabusParserTest {

    private val parser = CurricularSyllabusParser()

    @Test
    fun `parses varied containers preserving decimal and letter point codes`() {
        val raw = """
            UNIDAD I: Conceptos Fundamentales
            1.1 Definición y propiedades
            1.2 Clasificación estructural
            a) Subclase alfa
            b) Subclase beta

            BOLILLA IV: Metodología de Análisis
            4.1 Métodos de observación
            4.1.1 Técnica cuantitativa

            MÓDULO 3: Contexto
            3.1 Evolución y genealogía

            EJE TEMÁTICO 5: Dimensiones
            5.1 Dimensión institucional

            BLOQUE 6: Síntesis
            6.1 Integración

            GUÍA DE APRENDIZAJE 7: Aplicación
            7.1 Ejercicios

            PARTE II: Segunda sección
            2.1 Contenido

            CAPÍTULO 8: Cierre
            8.1 Conclusiones
        """.trimIndent()

        val units = parser.parseSyllabusText(raw).syllabusGraph.units

        assertEquals(8, units.size)
        assertEquals(listOf(1, 4, 3, 5, 6, 7, 2, 8), units.map { it.unitNumber })

        // Unidad I: puntos decimales y subpuntos alfabéticos exactos (RN-03).
        assertEquals(listOf("1.1", "1.2"), units[0].points.map { it.pointCode })
        assertEquals(
            listOf("1.2.a", "1.2.b"),
            units[0].points[1].syntheticSubpoints.map { it.subpointCode },
        )

        // Bolilla IV: el punto "4.1.1" queda como subpunto de "4.1".
        assertEquals(4, units[1].unitNumber)
        assertEquals(listOf("4.1"), units[1].points.map { it.pointCode })
        assertEquals("4.1.1", units[1].points[0].syntheticSubpoints.single().subpointCode)

        assertEquals("CAPÍTULO", parser.parseSyllabusText(raw).detectedHierarchyStyle)
    }

    @Test
    fun `parses roman and Spanish ordinal container numbering`() {
        val raw = """
            UNIDAD PRIMERA: Conceptos iniciales
            1.1 Primer punto

            UNIDAD SEGUNDA: Conceptos medios
            2.1 Segundo punto

            BOLILLA X: Décima bolilla
            10.1 Punto diez

            UNIDAD IV: Cuarta unidad
            4.1 Punto cuatro
        """.trimIndent()

        val units = parser.parseSyllabusText(raw).syllabusGraph.units

        assertEquals(listOf(1, 2, 10, 4), units.map { it.unitNumber })
        assertEquals("Conceptos iniciales", units[0].unitTitle)
        assertEquals("Décima bolilla", units[2].unitTitle)
    }

    @Test
    fun `extracts inline unit and general bibliography into the inventory with pages and years`() {
        val raw = """
            UNIDAD 1: Intervención Social
            1.1 La intervención profesional
            Carballeda, A. (2010). La intervención en lo social.
            1.2 Diagnóstico comunitario
            Bibliografía de la unidad:
            - Carballeda, A. (2010). La intervención en lo social. págs. 7-24
            - Beta, B. (2015). Diagnóstico participativo.

            UNIDAD 2: Políticas Públicas
            2.1 Marco normativo
            Bibliografía:
            - Gamma, G. (2011). Políticas sociales comparadas.

            BIBLIOGRAFÍA GENERAL
            - Alfa, A. (2019). La intervención profesional en lo social.
            - Omega, O. (2002). Termodinámica de fluidos compresibles.
        """.trimIndent()

        val result = parser.parseSyllabusText(raw, classroomId = "catedra-1")
        val citations = result.citationsInventory

        assertEquals("catedra-1", result.syllabusGraph.classroomId)
        assertEquals(6, citations.size)

        val inline = citations.first { it.scopeOrigin == BibliographyScopeOrigin.INLINE }
        assertEquals(1, inline.unitNumber)
        assertEquals("1.1", inline.pointOfficialCode)
        assertEquals(2010, inline.publicationYear)
        assertTrue(inline.authors.first().startsWith("Carballeda"))

        val unitBibWithPages = citations.first {
            it.scopeOrigin == BibliographyScopeOrigin.UNIT && it.pageRangeStart == 7
        }
        assertEquals(24, unitBibWithPages.pageRangeEnd)
        assertEquals("1.1", unitBibWithPages.pointOfficialCode)

        val gamma = citations.first { it.authors.first().startsWith("Gamma") }
        assertEquals(2, gamma.unitNumber)
        assertEquals("2.1", gamma.pointOfficialCode)

        val omega = citations.first { it.authors.first().startsWith("Omega") }
        assertEquals(BibliographyScopeOrigin.GENERAL, omega.scopeOrigin)
        assertTrue(omega.isGlobalReference)
        assertEquals(null, omega.pointOfficialCode)

        assertTrue(result.hasGeneralUnlinkedBibliography)
    }

    @Test
    fun `reconciles a unit bibliography citation by explicit surname mention`() {
        val raw = """
            UNIDAD 1: Teoría General
            1.1 El pensamiento de Carballeda
            Bibliografía:
            - Carballeda, A. (2010). La intervención en lo social.
        """.trimIndent()

        val result = parser.parseSyllabusText(raw)
        val citation = result.citationsInventory.single()

        assertEquals("1.1", citation.pointOfficialCode)
        assertFalse(citation.isGlobalReference)
        assertNotNull(citation.citationId)
        assertTrue(citation.citationId.startsWith("CIT-"))
    }

    @Test
    fun `marks an unrelated general citation as a global reference flag`() {
        val raw = """
            UNIDAD 1: Álgebra Lineal
            1.1 Espacios vectoriales

            BIBLIOGRAFÍA GENERAL
            - Omega, O. (1998). Poesía del siglo de oro.
        """.trimIndent()

        val result = parser.parseSyllabusText(raw)
        val citation = result.citationsInventory.single()

        assertEquals(BibliographyScopeOrigin.GENERAL, citation.scopeOrigin)
        assertTrue(citation.isGlobalReference)
        assertTrue(result.hasGeneralUnlinkedBibliography)
    }

    @Test
    fun `does not depend on any discipline or institution`() {
        val raw = """
            MÓDULO A: Fundamentos abstractos
            1.1 Nociones básicas y definiciones
            1.2 Estructuras y relaciones

            MÓDULO B: Formalización
            2.1 Modelos y axiomas
        """.trimIndent()

        val result = parser.parseSyllabusText(raw)
        val units = result.syllabusGraph.units

        assertEquals(2, units.size)
        assertEquals(listOf(1, 2), units.map { it.unitNumber })
        assertEquals(listOf("1.1", "1.2"), units[0].points.map { it.pointCode })
        assertTrue(units[0].points.all { it.lexicalEntropy > 0.0 })
        assertTrue(units[0].points.all { it.totalPropositions >= 1 })
        assertTrue(units[0].points.all { it.primaryConcepts.isNotEmpty() })
    }

    @Test
    fun `parses a containerless program via uppercase thematic subtitles into an implicit unit`() {
        val raw = """
            CONCEPTOS FUNDAMENTALES
            Definiciones básicas y propiedades estructurales

            APLICACIONES PRÁCTICAS
            Casos de estudio y ejemplos resueltos

            MÉTODOS DE ANÁLISIS
            Técnicas cuantitativas y cualitativas
        """.trimIndent()

        val result = parser.parseSyllabusText(raw)
        val units = result.syllabusGraph.units

        assertEquals(1, units.size)
        assertEquals(1, units[0].unitNumber)
        assertEquals(
            listOf("CONCEPTOS FUNDAMENTALES", "APLICACIONES PRÁCTICAS", "MÉTODOS DE ANÁLISIS"),
            units[0].points.map { it.officialTitle },
        )
        assertEquals(listOf("1.1", "1.2", "1.3"), units[0].points.map { it.pointCode })
        // El contenido debajo de cada subtítulo se conserva como concepto del punto.
        assertTrue(units[0].points[0].primaryConcepts.any { it.canonicalName.contains("Definiciones") })
    }

    @Test
    fun `parses masculine ordinal container numbering`() {
        val raw = """
            MÓDULO PRIMERO: Conceptos iniciales
            1.1 Primer punto

            MÓDULO SEGUNDO: Conceptos avanzados
            2.1 Segundo punto
        """.trimIndent()

        val units = parser.parseSyllabusText(raw).syllabusGraph.units

        assertEquals(listOf(1, 2), units.map { it.unitNumber })
        assertEquals("Conceptos iniciales", units[0].unitTitle)
        assertEquals("Conceptos avanzados", units[1].unitTitle)
    }

    @Test
    fun `container followed by an uppercase subtitle still parses without breaking`() {
        val raw = """
            UNIDAD 1: Conceptos generales
            1.1 Introducción

            SÍNTESIS INTEGRADORA
            Resumen de los conceptos clave
        """.trimIndent()

        val units = parser.parseSyllabusText(raw).syllabusGraph.units

        assertEquals(1, units.size)
        assertEquals(listOf("1.1", "1.2"), units[0].points.map { it.pointCode })
        assertEquals("SÍNTESIS INTEGRADORA", units[0].points[1].officialTitle)
    }
}
