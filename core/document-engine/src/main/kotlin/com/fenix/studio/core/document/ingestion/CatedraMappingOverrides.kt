/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 14:00:00 -03:00
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/ingestion/CatedraMappingOverrides.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.ingestion

import com.fenix.studio.core.database.model.MaterialRoleType

/**
 * Decisión manual de la persona usuaria sobre un documento de la propuesta.
 *
 * - `unitNumber == null && pointCode == null`: el documento pasa a globales/huérfanos.
 * - `pointCode == null && unitNumber != null`: queda a nivel de unidad (`UNIDAD_n`).
 * - `pointCode != null`: queda anclado a ese punto oficial.
 */
data class ManualPlacement(
    val sha256Hash: String,
    val unitNumber: Int?,
    val pointCode: String?,
) {
    val isGlobal: Boolean get() = unitNumber == null && pointCode == null
}

/**
 * Aplica las reasignaciones manuales de `P-05b` sobre la propuesta del motor (`P0-7b3`).
 *
 * La propuesta es inmutable: se devuelve una copia con el documento movido de su lugar
 * original al destino elegido, con score 1.0, sin marca de sugerencia y con justificación
 * explícita. El programa rector (`SYLLABUS_RECTOR`) no se puede mover: es la referencia
 * contra la que se mapeó todo lo demás.
 *
 * Al mover se descartan las páginas inferidas para el destino anterior y se asigna el
 * documento completo (`1..totalPages`): la persona usuaria movió el material, no un
 * recorte, y es preferible un rango honesto a uno heredado que ya no corresponde.
 */
object CatedraMappingOverrides {

    const val MANUAL_JUSTIFICATION = "Reasignación manual de la persona usuaria"

    fun apply(
        bundle: CatedraProposalBundle,
        placements: Map<String, ManualPlacement>,
    ): CatedraProposalBundle {
        if (placements.isEmpty()) return bundle
        val proposal = bundle.proposal
        val known = (proposal.assignmentsByPointCode.values.flatten() + proposal.globalOrUnassignedDocuments)
            .distinctBy { it.sha256Hash }
            .associateBy { it.sha256Hash }
        val rectorHash = proposal.globalOrUnassignedDocuments
            .firstOrNull { it.assignedMaterialType == MaterialRoleType.SYLLABUS_RECTOR }
            ?.sha256Hash

        val perPoint = proposal.assignmentsByPointCode
            .mapValues { (_, list) -> list.toMutableList() }
            .toMutableMap()
        val global = proposal.globalOrUnassignedDocuments.toMutableList()

        for ((hash, placement) in placements) {
            if (hash == rectorHash) continue
            val original = known[hash] ?: continue
            perPoint.values.forEach { list -> list.removeAll { it.sha256Hash == hash } }
            global.removeAll { it.sha256Hash == hash }

            if (placement.isGlobal) {
                global += original.copy(
                    assignedUnitNumber = null,
                    assignedPointOfficialCode = null,
                    matchedCitationId = null,
                    targetPhysicalPageStart = null,
                    targetPhysicalPageEnd = null,
                    pageOffsetDelta = 0,
                    isSuggestion = false,
                    combinedConfidenceScore = 1.0,
                    matchJustification = MANUAL_JUSTIFICATION,
                )
            } else {
                val bucket = placement.pointCode ?: "UNIDAD_${placement.unitNumber}"
                val moved = original.copy(
                    assignedUnitNumber = placement.unitNumber,
                    assignedPointOfficialCode = placement.pointCode,
                    matchedCitationId = null,
                    targetPhysicalPageStart = 1,
                    targetPhysicalPageEnd = original.totalPages.coerceAtLeast(1),
                    pageOffsetDelta = 0,
                    isSuggestion = false,
                    combinedConfidenceScore = 1.0,
                    matchJustification = MANUAL_JUSTIFICATION,
                )
                perPoint.getOrPut(bucket) { mutableListOf() } += moved
            }
        }

        return bundle.copy(
            proposal = proposal.copy(
                assignmentsByPointCode = perPoint.filterValues { it.isNotEmpty() },
                globalOrUnassignedDocuments = global,
            ),
        )
    }
}
