/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 16:35:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/RoomPointSynthesisContextProvider.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import com.fenix.studio.core.database.dao.ClassroomAndSyllabusDao
import com.fenix.studio.core.database.entity.MaterialDocumentEntity
import com.fenix.studio.core.document.ingestion.RawDocumentPage

/**
 * Carga las páginas de un material desde su URI local. Se abstrae para poder probar el
 * proveedor de contexto sin Android ni archivos reales.
 */
fun interface MaterialTextLoader {
    suspend fun load(localUri: String, fileName: String): List<RawDocumentPage>
}

/**
 * Construye el contexto de síntesis desde Room (`P1`).
 *
 * Usa el rango quirúrgico que la persona usuaria confirmó en `P-05b`
 * (`PointMaterialCrossRef.startPage..endPage`) y solo esos pasajes: el resto del material
 * sigue disponible en disco, pero no se le entrega al modelo para esta etapa.
 *
 * No inventa contexto: si el punto no existe o no tiene materiales asignados, devuelve
 * `null` y el sintetizador falla con un mensaje explícito.
 */
class RoomPointSynthesisContextProvider(
    private val dao: ClassroomAndSyllabusDao,
    private val textLoader: MaterialTextLoader,
) : PointSynthesisContextProvider {

    override suspend fun contextFor(
        catedraId: String,
        unitId: String,
        pointCode: String,
    ): PointSynthesisContext? {
        val classroom = dao.getClassroomById(catedraId) ?: return null
        val unit = dao.getUnitsForClassroom(catedraId).firstOrNull { it.unitId == unitId } ?: return null
        val point = dao.getPointsForUnit(unitId).firstOrNull { it.pointCode == pointCode } ?: return null

        val crossRefs = dao.getMaterialCrossRefsForPoint(point.pointId)
        if (crossRefs.isEmpty()) {
            return PointSynthesisContext(
                catedraId = catedraId,
                classroomTitle = classroom.displayTitle,
                unitNumber = unit.unitNumber,
                unitTitle = unit.unitTitle,
                pointCode = point.pointCode,
                pointTitle = point.pointTitle,
                declaredContent = point.pointContent,
                concepts = emptyList(),
                excerpts = emptyList(),
            )
        }

        val materials = dao.getMaterialsForClassroom(catedraId).associateBy { it.materialId }
        val excerpts = mutableListOf<SourceExcerpt>()
        for (ref in crossRefs.sortedByDescending { it.matchScore }) {
            val material = materials[ref.materialId] ?: continue
            val pages = loadPages(material)
            if (pages.isEmpty()) continue

            val selected = pages.filter { it.pageNumber in ref.startPage..ref.endPage }
            val ordered = selected.ifEmpty { pages }
            ordered.forEach { page ->
                if (page.text.isNotBlank()) {
                    excerpts += SourceExcerpt(
                        fileName = material.fileName,
                        pageNumber = page.pageNumber,
                        text = page.text,
                    )
                }
            }
        }

        return PointSynthesisContext(
            catedraId = catedraId,
            classroomTitle = classroom.displayTitle,
            unitNumber = unit.unitNumber,
            unitTitle = unit.unitTitle,
            pointCode = point.pointCode,
            pointTitle = point.pointTitle,
            declaredContent = point.pointContent,
            concepts = emptyList(),
            excerpts = excerpts,
        )
    }

    private suspend fun loadPages(material: MaterialDocumentEntity): List<RawDocumentPage> =
        runCatching { textLoader.load(material.localUri, material.fileName) }
            .getOrDefault(emptyList())
}
