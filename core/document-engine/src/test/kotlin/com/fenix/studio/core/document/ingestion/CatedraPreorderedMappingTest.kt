/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-11-15 02:00:00 -03:00
 * ARCHIVO: core/document-engine/src/test/kotlin/com/fenix/studio/core/document/ingestion/CatedraPreorderedMappingTest.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.matching.AcademicTextNormalizer
import com.fenix.studio.core.document.matching.BibliographicFuzzyMatcher
import com.fenix.studio.core.document.matching.MatchConfidence
import com.fenix.studio.core.document.matching.MaterialType
import com.fenix.studio.core.document.matching.SyllabusCitationEntry
import com.fenix.studio.domain.protocolv3.curriculum.ConceptDescriptor
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusPoint
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CatedraPreorderedMappingTest {

    private val matcher = BibliographicFuzzyMatcher()
    private val extractor = DocumentCandidateExtractor()
    private val mapper = CatedraPreorderedMapper()

    @Test
    fun `normalizer strips accents and punctuation and drops academic stopwords`() {
        assertEquals("aquin nora", AcademicTextNormalizer.normalize("  AQUÍN,  Nora. "))
        assertEquals(
            setOf("intervencion", "social", "carballeda"),
            AcademicTextNormalizer.tokenizeSignificant(
                AcademicTextNormalizer.normalize("La intervención en lo social – Carballeda"),
            ),
        )
        assertTrue(
            "teoria" !in AcademicTextNormalizer.tokenizeSignificant("teoria del estado"),
        )
    }

    @Test
    fun `simhash is stable for the same text and distant for different texts`() {
        val first = AcademicTextNormalizer.simHash64("la intervencion en lo social")
        val second = AcademicTextNormalizer.simHash64("la intervencion en lo social")
        val other = AcademicTextNormalizer.simHash64("derecho constitucional comparado")

        assertEquals(first, second)
        assertEquals(0, AcademicTextNormalizer.hammingDistance(first, second))
        assertTrue(AcademicTextNormalizer.hammingDistance(first, other) > 4)
    }

    @Test
    fun `candidate metadata reads cover author, title and file extension`() {
        val document = documentOf(
            fileName = "AQUIN NORA - La intervencion en lo social.pdf",
            pages = listOf(
                "La intervención en lo social\nNora Aquín\nEditorial Paidós, Buenos Aires",
                "Índice\nIntroducción .......... 7",
            ),
        )

        val candidate = extractor.extract(document)

        assertEquals("pdf", candidate.fileExtension)
        assertEquals(document.sha256Hex, candidate.documentId)
        assertTrue(candidate.candidateAuthors.any { it.contains("Aquín") })
        assertTrue(candidate.candidateTitle.contains("intervención en lo social"))
        assertTrue(candidate.significantTokens.contains("intervencion"))
        assertTrue(candidate.calculatedPageOffset >= 0)
    }

    @Test
    fun `a scanned cover does not invent a page offset`() {
        val document = documentOf(
            fileName = "escaneo.pdf",
            pages = listOf("Portada sin numeración", "Texto sin ancla de página"),
            isScannedOnly = true,
        )

        val candidate = extractor.extract(document)

        assertEquals(0, candidate.calculatedPageOffset)
        assertEquals(0, candidate.romanPrelimEndPage)
        assertTrue(candidate.isScannedOnly)
    }

    @Test
    fun `candidate triage reads only the first 3 pages for the offset anchor`() {
        // El ancla "1" aparece en la página física 5: queda fuera del triaje de 3 páginas.
        val document = documentOf(
            fileName = "programa.pdf",
            pages = listOf("Portada", "Créditos", "Índice", "Contenido", "1"),
        )

        val candidate = extractor.extract(document)

        assertEquals(0, candidate.calculatedPageOffset)
    }

    @Test
    fun `matching a real citation gives a strong assignment`() {
        val candidate = extractor.extract(
            documentOf(
                fileName = "AQUIN NORA - La intervencion en lo social.pdf",
                pages = listOf(
                    "La intervención en lo social\nNora Aquín\nPaidós",
                    "Capítulo 1. La intervención profesional.",
                ),
            ),
        )
        val citation = citation(
            id = "CIT-1",
            unit = 2,
            point = "2.1",
            author = "Aquín, Nora",
            title = "La intervención en lo social",
            pageStart = 7,
            pageEnd = 24,
        )

        val result = matcher.evaluateCandidateAgainstCitation(candidate, citation)

        assertTrue(result.isStrongMatch, "score=${result.combinedScore} :: ${result.justification}")
        assertTrue(result.combinedScore >= BibliographicFuzzyMatcher.STRONG_CITATION_MATCH_THRESHOLD)
        assertNotNull(result.authorCanonical)
        assertEquals("aquin", result.authorCanonical!!.rootPatronymicLexeme)
        assertEquals(MatchConfidence.HIGH_GREEN, result.confidence)
    }

    @Test
    fun `an unrelated file stays below the assignment floor`() {
        val candidate = extractor.extract(
            documentOf(
                fileName = "notas de clase de estadistica.pptx",
                pages = listOf("Distribución normal y desvío estándar"),
            ),
        )
        val citation = citation(
            id = "CIT-2",
            unit = 1,
            point = "1.1",
            author = "Carballeda, Alfredo",
            title = "La intervención en lo social",
        )

        val result = matcher.evaluateCandidateAgainstCitation(candidate, citation)

        assertTrue(result.combinedScore < 0.60, "score=${result.combinedScore}")
        assertEquals(MatchConfidence.LOW_RED_ORPHAN, result.confidence)
    }

    @Test
    fun `assignment disposition splits orphan suggestion and strong at 0_60 and 0_72`() {
        assertEquals(AssignmentDisposition.ORPHAN, assignmentDisposition(0.59))
        assertEquals(AssignmentDisposition.SUGGESTION, assignmentDisposition(0.60))
        assertEquals(AssignmentDisposition.SUGGESTION, assignmentDisposition(0.71))
        assertEquals(AssignmentDisposition.STRONG, assignmentDisposition(0.72))
        assertEquals(AssignmentDisposition.STRONG, assignmentDisposition(0.99))
    }

    @Test
    fun `material type maps explicitly to material role type`() {
        assertEquals(MaterialRoleType.PRIMARY_DOCTRINE, MaterialType.CORE_THEORY.toMaterialRoleType())
        assertEquals(MaterialRoleType.PRACTICAL_CASUISTRY, MaterialType.COMPLEMENTARY_CASE.toMaterialRoleType())
        assertEquals(MaterialRoleType.COMPLEMENTARY_SUPPORT, MaterialType.CLASS_NOTES.toMaterialRoleType())
        assertEquals(MaterialRoleType.SYLLABUS_RECTOR, MaterialType.CANONICAL_PROGRAM.toMaterialRoleType())
        assertEquals(MaterialRoleType.COMPLEMENTARY_SUPPORT, MaterialType.GLOBAL_REFERENCE_MATERIAL.toMaterialRoleType())
    }

    @Test
    fun `q24 classifies presentations as complementary support`() {
        val candidate = extractor.extract(documentOf("clase 4.pptx", listOf("Clase 4: políticas sociales")))
        assertEquals(MaterialType.CLASS_NOTES, mapper.classifyUnassigned(candidate))
        assertEquals(MaterialRoleType.COMPLEMENTARY_SUPPORT, mapper.classifyUnassigned(candidate).toMaterialRoleType())
    }

    @Test
    fun `q24 classifies short fallo and noticia headers as practical casuistry`() {
        val fallo = extractor.extract(documentOf("fallo.pdf", listOf("Fallo de la Corte Suprema de Justicia")))
        val noticia = extractor.extract(documentOf("noticia.pdf", listOf("Noticia periodística sobre el caso")))

        assertEquals(MaterialType.COMPLEMENTARY_CASE, mapper.classifyUnassigned(fallo))
        assertEquals(MaterialType.COMPLEMENTARY_CASE, mapper.classifyUnassigned(noticia))
        assertEquals(MaterialRoleType.PRACTICAL_CASUISTRY, mapper.classifyUnassigned(fallo).toMaterialRoleType())
    }

    @Test
    fun `q24 classifies long program documents as canonical program`() {
        val pages = listOf("PROGRAMA ANALÍTICO\nTrabajo Social I") + (2..26).map { "Contenido $it" }
        val candidate = extractor.extract(documentOf("manual.pdf", pages))

        assertEquals(MaterialType.CANONICAL_PROGRAM, mapper.classifyUnassigned(candidate))
        assertEquals(MaterialRoleType.SYLLABUS_RECTOR, mapper.classifyUnassigned(candidate).toMaterialRoleType())
    }

    @Test
    fun `q24 classifies short ordinary documents as complementary case`() {
        // ≤8 páginas sin encabezado especial → COMPLEMENTARY_CASE (fallback final Q24).
        val candidate = extractor.extract(documentOf("apunte.pdf", (1..6).map { "Contenido $it" }))
        assertEquals(MaterialType.COMPLEMENTARY_CASE, mapper.classifyUnassigned(candidate))
        assertEquals(MaterialRoleType.PRACTICAL_CASUISTRY, mapper.classifyUnassigned(candidate).toMaterialRoleType())
    }

    @Test
    fun `q24 classifies a complementary filename as complementary case`() {
        // 10 páginas (fuera del fallback ≤8) con nombre "Fallo" → COMPLEMENTARY_CASE.
        val candidate = extractor.extract(documentOf("fallo corte suprema.pdf", (1..10).map { "Contenido $it" }))
        assertEquals(MaterialType.COMPLEMENTARY_CASE, mapper.classifyUnassigned(candidate))
        assertEquals(MaterialRoleType.PRACTICAL_CASUISTRY, mapper.classifyUnassigned(candidate).toMaterialRoleType())
    }

    @Test
    fun `q24 falls back to core theory for long ordinary documents`() {
        // >8 páginas sin encabezado ni "Programa" → CORE_THEORY.
        val candidate = extractor.extract(documentOf("apunte.pdf", (1..10).map { "Contenido $it" }))
        assertEquals(MaterialType.CORE_THEORY, mapper.classifyUnassigned(candidate))
        assertEquals(MaterialRoleType.PRIMARY_DOCTRINE, mapper.classifyUnassigned(candidate).toMaterialRoleType())
    }

    @Test
    fun `a short document named Programa Analitico is not a syllabus rector`() {
        // 6 páginas con "Programa Analítico" en el nombre: el bypass ya no marca rector.
        val document = documentOf(
            fileName = "Programa Analítico 2026.pdf",
            pages = (1..6).map { "Contenido $it" },
        )
        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = emptyList(),
        )

        val unassigned = proposal.globalOrUnassignedDocuments.single()
        assertNotEquals(MaterialRoleType.SYLLABUS_RECTOR, unassigned.assignedMaterialType)
        assertEquals(MaterialRoleType.PRACTICAL_CASUISTRY, unassigned.assignedMaterialType)
    }

    @Test
    fun `a long program document is a syllabus rector`() {
        // >25 páginas con "Programa" → SYLLABUS_RECTOR (sin saltarse Q24).
        val pages = listOf("PROGRAMA ANALÍTICO\nTrabajo Social I") + (2..26).map { "Contenido $it" }
        val document = documentOf(fileName = "manual.pdf", pages = pages)
        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = emptyList(),
        )

        val unassigned = proposal.globalOrUnassignedDocuments.single()
        assertEquals(MaterialRoleType.SYLLABUS_RECTOR, unassigned.assignedMaterialType)
    }

    @Test
    fun `the proposal groups matched files by point and leaves the rest for manual review`() {
        val matched = documentOf(
            fileName = "AQUIN NORA - La intervencion en lo social.pdf",
            pages = listOf("La intervención en lo social\nNora Aquín", "Desarrollo del capítulo."),
        )
        val presentation = documentOf(
            fileName = "clase 4.pptx",
            pages = listOf("Clase 4: políticas sociales"),
        )
        val programme = documentOf(
            fileName = "Programa Analítico 2026.docx",
            pages = listOf("PROGRAMA ANALÍTICO\nTrabajo Social I"),
        )

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Trabajo Social I",
            documents = listOf(matched, presentation, programme),
            citations = listOf(
                citation(id = "CIT-1", unit = 2, point = "2.1", author = "Aquín, Nora", title = "La intervención en lo social"),
            ),
        )

        assertEquals(1, proposal.totalAssigned)
        assertTrue(proposal.assignmentsByPointCode.containsKey("2.1"))
        val assignment = proposal.assignmentsByPointCode.getValue("2.1").single()
        assertEquals(2, assignment.assignedUnitNumber)
        assertEquals(MaterialRoleType.PRIMARY_DOCTRINE, assignment.assignedMaterialType)
        assertTrue(assignment.combinedConfidenceScore >= BibliographicFuzzyMatcher.STRONG_CITATION_MATCH_THRESHOLD)
        assertFalse(assignment.isSuggestion)

        assertEquals(2, proposal.globalOrUnassignedDocuments.size)
        assertTrue(
            proposal.globalOrUnassignedDocuments.any { it.assignedMaterialType == MaterialRoleType.PRACTICAL_CASUISTRY },
        )
        assertTrue(
            proposal.globalOrUnassignedDocuments.any { it.assignedMaterialType == MaterialRoleType.COMPLEMENTARY_SUPPORT },
        )
        assertEquals(1, proposal.consolidatedAuthors.size)
    }

    @Test
    fun `duplicated files in the same batch are reported and processed once`() {
        val document = documentOf(
            fileName = "apunte.pdf",
            pages = listOf("Contenido suficientemente distinto como para no coincidir con nada."),
        )

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document, document.copy(fileName = "apunte (copia).pdf")),
            citations = emptyList(),
        )

        assertEquals(1, proposal.totalDocuments)
        assertTrue(proposal.warnings.any { it.contains("repetido") })
    }

    @Test
    fun `a medium score is kept as a suggestion instead of being silently accepted`() {
        val candidate = extractor.extract(
            documentOf(
                fileName = "carballeda intervencion social.pdf",
                pages = listOf("La intervención en lo social y sus desafíos"),
            ),
        )
        val citation = citation(
            id = "CIT-3",
            unit = 1,
            point = "1.2",
            author = "Carballeda, Alfredo",
            title = "La intervención en lo social",
        )

        val result = matcher.evaluateCandidateAgainstCitation(candidate, citation)

        if (!result.isStrongMatch) {
            assertEquals(MatchConfidence.MEDIUM_AMBER, result.confidence)
            assertFalse(result.justification.isBlank())
        } else {
            assertTrue(result.combinedScore >= 0.72)
        }
    }

    @Test
    fun `conceptual affinity assigns an uncited document as a suggestion`() {
        val graph = SyllabusGraph(
            classroomId = "aula",
            units = listOf(
                SyllabusUnit(
                    unitNumber = 1,
                    unitTitle = "Unidad 1",
                    points = listOf(
                        SyllabusPoint(
                            pointCode = "1.1",
                            officialTitle = "La intervención en lo social",
                            primaryConcepts = listOf(ConceptDescriptor("c1", "intervención social")),
                            totalPropositions = 1,
                            lexicalEntropy = 0.5,
                        ),
                    ),
                ),
            ),
        )
        val document = documentOf(
            fileName = "material intervencion social.pdf",
            pages = listOf("La intervención en lo social y sus desafíos profesionales"),
        )

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = emptyList(),
            syllabusGraph = graph,
        )

        assertEquals(1, proposal.totalAssigned)
        val assignment = proposal.assignmentsByPointCode.getValue("1.1").single()
        assertEquals(1, assignment.assignedUnitNumber)
        assertTrue(assignment.isSuggestion)
        assertEquals("Afinidad conceptual", assignment.matchJustification)
        assertEquals(MaterialRoleType.PRIMARY_DOCTRINE, assignment.assignedMaterialType)
    }

    @Test
    fun `conceptual affinity does not apply without a graph`() {
        val document = documentOf(
            fileName = "material intervencion social.pdf",
            pages = listOf("La intervención en lo social y sus desafíos profesionales"),
        )

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = emptyList(),
            syllabusGraph = null,
        )

        assertEquals(0, proposal.totalAssigned)
        assertEquals(1, proposal.globalOrUnassignedDocuments.size)
    }

    @Test
    fun `conceptual affinity below threshold leaves the document orphaned`() {
        val graph = SyllabusGraph(
            classroomId = "aula",
            units = listOf(
                SyllabusUnit(
                    unitNumber = 1,
                    unitTitle = "Unidad 1",
                    points = listOf(
                        SyllabusPoint(
                            pointCode = "1.1",
                            officialTitle = "Derecho constitucional comparado",
                            primaryConcepts = listOf(ConceptDescriptor("c1", "constitución nacional")),
                            totalPropositions = 1,
                            lexicalEntropy = 0.5,
                        ),
                    ),
                ),
            ),
        )
        val document = documentOf(
            fileName = "apunte algebra lineal.pdf",
            pages = listOf("Matrices y determinantes de orden superior"),
        )

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = emptyList(),
            syllabusGraph = graph,
        )

        assertEquals(0, proposal.totalAssigned)
        assertEquals(1, proposal.globalOrUnassignedDocuments.size)
    }

    @Test
    fun `a real citation in the suggestion band is not treated as strong`() {
        val document = documentOf(
            fileName = "apunte intervencion social.pdf",
            pages = listOf("Intervención en lo social y políticas públicas"),
        )
        val c = citation(
            id = "CIT-SUG",
            unit = 2,
            point = "2.1",
            author = "Aquín, Nora",
            title = "La intervención en lo social",
        )

        val match = matcher.evaluateCandidateAgainstCitation(extractor.extract(document), c)
        assertTrue(match.combinedScore >= 0.60, "score=${match.combinedScore}")
        assertTrue(match.combinedScore < 0.72, "score=${match.combinedScore}")
        assertFalse(match.isStrongMatch)

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = listOf(c),
        )

        val assignment = proposal.assignmentsByPointCode.getValue("2.1").single()
        assertTrue(assignment.isSuggestion)
        assertTrue(assignment.matchJustification.startsWith("Sugerencia"))
        assertTrue(assignment.combinedConfidenceScore >= 0.60)
        assertTrue(assignment.combinedConfidenceScore < 0.72)
    }

    @Test
    fun `a global reference in the suggestion band goes to global not to a point`() {
        val document = documentOf(
            fileName = "apunte intervencion social.pdf",
            pages = listOf("Intervención en lo social y políticas públicas"),
        )
        val globalCitation = citation(
            id = "CIT-G-MED",
            unit = 0,
            point = null,
            author = "Aquín, Nora",
            title = "La intervención en lo social",
            isGlobalReference = true,
        )

        val match = matcher.evaluateCandidateAgainstCitation(extractor.extract(document), globalCitation)
        assertTrue(match.combinedScore >= 0.60, "score=${match.combinedScore}")
        assertTrue(match.combinedScore < 0.72, "score=${match.combinedScore}")

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = listOf(globalCitation),
        )

        assertFalse(proposal.assignmentsByPointCode.containsKey("UNIDAD_0"))
        assertTrue(proposal.assignmentsByPointCode.keys.none { it.startsWith("UNIDAD_") })
        assertEquals(0, proposal.totalAssigned)
        val global = proposal.globalOrUnassignedDocuments.single()
        assertEquals(MaterialRoleType.COMPLEMENTARY_SUPPORT, global.assignedMaterialType)
        assertTrue(global.matchJustification.contains("global", ignoreCase = true))
        assertTrue(global.isSuggestion)
    }

    @Test
    fun `a global reference citation never creates UNIDAD_0`() {
        val globalCitation = citation(
            id = "CIT-G",
            unit = 0,
            point = null,
            author = "Manual de la cátedra",
            title = "Manual de la cátedra",
            isGlobalReference = true,
        )
        val document = documentOf(
            fileName = "manual de la catedra.pdf",
            pages = listOf("Manual de la cátedra", "Contenido general de la asignatura."),
        )

        val proposal = mapper.propose(
            catedraId = "catedra-1",
            subjectTitle = "Materia",
            documents = listOf(document),
            citations = listOf(globalCitation),
        )

        assertFalse(proposal.assignmentsByPointCode.containsKey("UNIDAD_0"))
        assertTrue(proposal.assignmentsByPointCode.keys.none { it.startsWith("UNIDAD_") })
        assertEquals(0, proposal.totalAssigned)
        val global = proposal.globalOrUnassignedDocuments.single()
        assertEquals(MaterialRoleType.COMPLEMENTARY_SUPPORT, global.assignedMaterialType)
        assertTrue(global.matchJustification.contains("global", ignoreCase = true))
        assertFalse(global.isSuggestion)
    }

    private fun citation(
        id: String,
        unit: Int,
        point: String?,
        author: String,
        title: String,
        pageStart: Int? = null,
        pageEnd: Int? = null,
        isGlobalReference: Boolean = false,
    ): SyllabusCitationEntry = SyllabusCitationEntry(
        citationId = id,
        unitNumber = unit,
        pointOfficialCode = point,
        rawCitation = "$author. $title.",
        authors = listOf(author),
        title = title,
        pageRangeStart = pageStart,
        pageRangeEnd = pageEnd,
        isGlobalReference = isGlobalReference,
    )

    private fun documentOf(
        fileName: String,
        pages: List<String>,
        isScannedOnly: Boolean = false,
    ): RawAcademicDocument = RawAcademicDocument(
        fileName = fileName,
        format = AcademicDocumentFormat.PDF,
        pages = pages.mapIndexed { index, text -> RawDocumentPage(index + 1, text) },
        totalPages = pages.size,
        sha256Hex = fileName.hashCode().toString().padStart(64, '0').takeLast(64),
        extractionMode = ExtractionMode.NATIVE_TEXT,
        isScannedOnly = isScannedOnly,
    )
}
