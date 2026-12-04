/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/CatedraPreorderedMapModels.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import androidx.compose.runtime.Immutable
import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.ingestion.CatedraMappingOverrides
import com.fenix.studio.core.document.ingestion.CatedraProposalBundle
import com.fenix.studio.core.document.ingestion.MatchedDocumentAssignment

/**
 * Estado visual de `P-05b` (revisión táctil de la propuesta de mapeo) derivado del
 * [CatedraProposalBundle] real. No inventa datos: si no hay bundle, la pantalla muestra
 * un estado vacío en lugar de llamar a esta función.
 */
@Immutable
data class CatedraPreorderedMapUiState(
    val catedraId: String,
    val subjectTitle: String,
    /** Documento elegido como programa rector (`SYLLABUS_RECTOR`), si existe. */
    val programDocument: CatedraDocumentUi?,
    /** Asignaciones fuertes (no sugerencia) entre todos los puntos. */
    val assignedCount: Int,
    /** Asignaciones a confirmar (`isSuggestion`). */
    val suggestionCount: Int,
    /** Documentos globales / huérfanos (incluye el programa rector). */
    val globalCount: Int,
    val units: List<CatedraUnitUi>,
    /** Documentos globales / huérfanos, excluyendo el programa rector. */
    val globalDocuments: List<CatedraDocumentUi>,
)

@Immutable
data class CatedraUnitUi(
    val unitNumber: Int,
    val unitTitle: String,
    val points: List<CatedraPointUi>,
    /** Asignaciones ancladas a la unidad pero sin punto oficial (`UNIDAD_n`). */
    val unitLevelDocuments: List<CatedraDocumentUi>,
)

@Immutable
data class CatedraPointUi(
    val pointCode: String,
    val pointTitle: String,
    /** Contenido oficial completo del punto; puede coincidir con el título corto. */
    val declaredContent: String = "",
    val documents: List<CatedraDocumentUi>,
)

@Immutable
data class CatedraDocumentUi(
    val sha256Hash: String,
    val fileName: String,
    val title: String,
    val author: String?,
    val totalPages: Int,
    val score: Double,
    val isSuggestion: Boolean,
    /** `true` si la ubicación actual la decidió la persona usuaria en `P-05b`. */
    val isManual: Boolean,
    val roleLabel: String,
) {
    val scorePercent: Int
        get() = (score.coerceIn(0.0, 1.0) * 100.0).toInt()
}

/**
 * Traduce el bundle confirmable a un estado listo para dibujar, **sin** lógica de Compose.
 *
 * Agrupa las asignaciones del grafo curricular por punto oficial (`assignmentsByPointCode`),
 * separa las que solo llegaron a nivel de unidad (`UNIDAD_n`), y deja el programa rector
 * aparte de los huérfanos/globales. Es una función pura: se prueba en JVM sin UI.
 */
fun buildCatedraPreorderedMapUi(bundle: CatedraProposalBundle): CatedraPreorderedMapUiState {
    val byPoint = bundle.proposal.assignmentsByPointCode

    val units = bundle.graph.units.map { unit ->
        val points = unit.points.map { point ->
            CatedraPointUi(
                pointCode = point.pointCode,
                pointTitle = point.officialTitle,
                declaredContent = point.declaredContent,
                documents = byPoint[point.pointCode].orEmpty().map { it.toDocumentUi() },
            )
        }
        CatedraUnitUi(
            unitNumber = unit.unitNumber,
            unitTitle = unit.unitTitle,
            points = points,
            unitLevelDocuments = byPoint["UNIDAD_${unit.unitNumber}"].orEmpty().map { it.toDocumentUi() },
        )
    }

    val allAssigned = byPoint.values.flatten()
    val globalAssignments = bundle.proposal.globalOrUnassignedDocuments
    val rectorAssignment = globalAssignments.firstOrNull {
        it.assignedMaterialType == MaterialRoleType.SYLLABUS_RECTOR
    }
    val programDocument = rectorAssignment?.toDocumentUi()
    val globalDocuments = globalAssignments
        .filterNot { it.sha256Hash == rectorAssignment?.sha256Hash }
        .map { it.toDocumentUi() }

    return CatedraPreorderedMapUiState(
        catedraId = bundle.catedraId,
        subjectTitle = bundle.subjectTitle,
        programDocument = programDocument,
        assignedCount = allAssigned.count { !it.isSuggestion },
        suggestionCount = allAssigned.count { it.isSuggestion },
        globalCount = globalAssignments.size,
        units = units,
        globalDocuments = globalDocuments,
    )
}

private fun MatchedDocumentAssignment.toDocumentUi(): CatedraDocumentUi = CatedraDocumentUi(
    sha256Hash = sha256Hash,
    fileName = originalFileName,
    title = detectedTitle.ifBlank { originalFileName },
    author = detectedAuthorCanonical?.canonicalName,
    totalPages = totalPages,
    score = combinedConfidenceScore,
    isSuggestion = isSuggestion,
    isManual = matchJustification == CatedraMappingOverrides.MANUAL_JUSTIFICATION,
    roleLabel = assignedMaterialType.displayLabel(),
)

/** Etiqueta legible del rol material, siempre con texto además del color. */
internal fun MaterialRoleType.displayLabel(): String = when (this) {
    MaterialRoleType.SYLLABUS_RECTOR -> "Programa rector"
    MaterialRoleType.PRIMARY_DOCTRINE -> "Doctrina principal"
    MaterialRoleType.COMPLEMENTARY_SUPPORT -> "Complementario"
    MaterialRoleType.PRACTICAL_CASUISTRY -> "Casuística práctica"
}
