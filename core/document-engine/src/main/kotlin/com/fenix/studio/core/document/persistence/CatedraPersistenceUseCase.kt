/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/persistence/CatedraPersistenceUseCase.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.persistence

import com.fenix.studio.core.database.entity.ClassroomEntity
import com.fenix.studio.core.database.entity.MaterialDocumentEntity
import com.fenix.studio.core.database.entity.PointMaterialCrossRef
import com.fenix.studio.core.database.entity.SyllabusPointEntity
import com.fenix.studio.core.database.entity.SyllabusUnitEntity
import com.fenix.studio.core.database.model.ClassroomModality
import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.ingestion.CatedraPreorderedMappingProposal
import com.fenix.studio.core.document.ingestion.MatchedDocumentAssignment
import com.fenix.studio.core.document.ingestion.RawAcademicDocument
import com.fenix.studio.core.document.matching.AcademicTextNormalizer
import com.fenix.studio.domain.protocolv3.curriculum.SyllabusGraph
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

/**
 * Un archivo del lote que se va a persistir, ligado a su URI SAF local.
 *
 * [localUri] se guarda **tal cual** el caller la entrega. El caller es responsable de hacer la
 * URI persistible (`takePersistableUriPermission`) o de copiar el archivo a almacenamiento
 * propio antes de invocar el caso de uso; esta capa no inventa copias.
 *
 * [assignment] es opcional: si se omite, el caso de uso la resuelve desde `proposal` por
 * `sha256Hex`. Útil cuando la UI ya tiene la pareja archivo↔asignación confirmada.
 */
data class MaterialPersistenceInput(
    val localUri: String,
    val document: RawAcademicDocument,
    val assignment: MatchedDocumentAssignment? = null,
)

/** Entrada completa del caso de uso de persistencia de una cátedra mapeada (P0-7a). */
data class CatedraPersistenceRequest(
    val catedraId: String,
    val subjectTitle: String,
    val modality: ClassroomModality,
    val programaYear: Int?,
    val graph: SyllabusGraph,
    val proposal: CatedraPreorderedMappingProposal,
    val materials: List<MaterialPersistenceInput>,
    val instruccionesPrompt: String? = null,
)

/** Resumen de lo persistido, con conteos para la UI y los logs. */
data class CatedraPersistenceSummary(
    val catedraId: String,
    val units: Int,
    val points: Int,
    val syntheticSubpoints: Int,
    val materials: Int,
    val pointCrossRefs: Int,
)

/**
 * Caso de uso que persiste la propuesta de mapeo confirmada de una cátedra (P0-7a, ADR-0017).
 *
 * Convierte el grafo curricular + la propuesta de mapeo + las URIs locales en entidades Room
 * con **IDs estables y deterministas**, y las vuelca a través de un `CatedraPersistenceSink`
 * en una única transacción. No toca parser, mapper ni UI: es el puente entre el HITL
 * confirmado y la cola de procesamiento.
 *
 * IDs estables (claves primarias):
 * - `unitId = "<catedraId>_u<unitNumber>"`
 * - `pointId = "<unitId>_p<pointCode>"`
 * - subpunto `= "<pointId>_s<subpointCode>"` (hijo `isSyntheticDensitySubpoint = true`)
 * - `materialId = <sha256Hex>` (deduplicación física del archivo)
 *
 * Soporta las tres modalidades soberanas (`CATEDRA_PROGRAMA`, `PROYECTO_GUIADO`,
 * `DOCUMENTO_AISLADO`). Para `PROYECTO_GUIADO`, `instruccionesPrompt` debe venir no vacío
 * (invariante RN-20 de `ClassroomEntity`).
 */
class CatedraPersistenceUseCase @Inject constructor(
    private val sink: CatedraPersistenceSink,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    suspend operator fun invoke(
        request: CatedraPersistenceRequest,
    ): Result<CatedraPersistenceSummary> = try {
        val command = buildCommand(request)
        sink.persist(command)
        Result.success(summarize(request.catedraId, command))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    internal fun buildCommand(request: CatedraPersistenceRequest): CatedraPersistenceCommand {
        val now = clock()
        val deduped = dedupeByHash(request.materials)
        val assignmentByHash = assignmentByHash(request.proposal)
        return CatedraPersistenceCommand(
            classroom = buildClassroom(request, now),
            units = buildUnits(request.catedraId, request.graph),
            points = buildPoints(request.catedraId, request.graph),
            materials = buildMaterials(request.catedraId, deduped, assignmentByHash, now),
            pointCrossRefs = buildPointCrossRefs(request.catedraId, request.graph, deduped, assignmentByHash),
        )
    }

    private fun buildClassroom(request: CatedraPersistenceRequest, now: Long): ClassroomEntity {
        val normalizedTitle = AcademicTextNormalizer.normalize(request.subjectTitle)
        return ClassroomEntity(
            catedraId = request.catedraId,
            displayTitle = request.subjectTitle,
            normalizedTitle = normalizedTitle,
            modality = request.modality,
            programaYear = request.programaYear,
            isStandaloneDocument = request.modality == ClassroomModality.DOCUMENTO_AISLADO,
            instruccionesPrompt = request.instruccionesPrompt,
            dominantProfileCode = "P1-HERM",
            profileWeightsJson = "{}",
            simHash64 = AcademicTextNormalizer.simHash64(normalizedTitle),
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
    }

    private fun buildUnits(catedraId: String, graph: SyllabusGraph): List<SyllabusUnitEntity> =
        graph.units.map { unit ->
            SyllabusUnitEntity(
                unitId = unitIdFor(catedraId, unit.unitNumber),
                catedraId = catedraId,
                unitNumber = unit.unitNumber,
                unitTitle = unit.unitTitle,
            )
        }

    private fun buildPoints(catedraId: String, graph: SyllabusGraph): List<SyllabusPointEntity> {
        val points = mutableListOf<SyllabusPointEntity>()
        for (unit in graph.units) {
            val unitId = unitIdFor(catedraId, unit.unitNumber)
            var sequence = 1
            for (point in unit.points) {
                val parentPointId = pointIdFor(unitId, point.pointCode)
                points += SyllabusPointEntity(
                    pointId = parentPointId,
                    unitId = unitId,
                    catedraId = catedraId,
                    pointCode = point.pointCode,
                    pointTitle = point.officialTitle,
                    pointContent = point.declaredContent.ifBlank { point.officialTitle },
                    sequenceOrder = sequence++,
                )
                for (subpoint in point.syntheticSubpoints) {
                    points += SyllabusPointEntity(
                        pointId = subpointIdFor(parentPointId, subpoint.subpointCode),
                        unitId = unitId,
                        catedraId = catedraId,
                        pointCode = subpoint.subpointCode,
                        pointTitle = subpoint.title,
                        pointContent = subpoint.title,
                        sequenceOrder = sequence++,
                        isSyntheticDensitySubpoint = true,
                        parentPointId = parentPointId,
                    )
                }
            }
        }
        return points
    }

    private fun buildMaterials(
        catedraId: String,
        inputs: List<MaterialPersistenceInput>,
        assignmentByHash: Map<String, MatchedDocumentAssignment>,
        now: Long,
    ): List<MaterialDocumentEntity> = inputs.map { input ->
        require(input.document.sha256Hex.isNotBlank()) {
            "El documento '${input.document.fileName}' no tiene sha256Hex: no se puede deduplicar."
        }
        if (input.localUri.isBlank()) {
            throw BlankMaterialUriException(input.document.fileName)
        }
        val assignment = resolveAssignment(input, assignmentByHash)
        val role = assignment?.assignedMaterialType ?: MaterialRoleType.PRIMARY_DOCTRINE
        MaterialDocumentEntity(
            materialId = input.document.sha256Hex,
            catedraId = catedraId,
            fileName = input.document.fileName,
            localUri = input.localUri,
            sha256Hash = input.document.sha256Hex,
            roleType = role,
            totalPages = input.document.totalPages.coerceAtLeast(1),
            pageOffsetDelta = assignment?.pageOffsetDelta ?: 0,
            isScannedOnly = input.document.isScannedOnly,
            extractedAuthors = assignment?.detectedAuthorCanonical?.canonicalName.orEmpty(),
            addedAtEpochMs = now,
        )
    }

    private fun buildPointCrossRefs(
        catedraId: String,
        graph: SyllabusGraph,
        inputs: List<MaterialPersistenceInput>,
        assignmentByHash: Map<String, MatchedDocumentAssignment>,
    ): List<PointMaterialCrossRef> {
        val pointIdByUnitAndCode = pointIdLookup(catedraId, graph)
        val crossRefs = mutableListOf<PointMaterialCrossRef>()
        for (input in inputs) {
            val assignment = resolveAssignment(input, assignmentByHash) ?: continue
            val unitNumber = assignment.assignedUnitNumber ?: continue
            val pointCode = assignment.assignedPointOfficialCode ?: continue
            val pointId = pointIdByUnitAndCode[unitNumber to pointCode] ?: continue
            val startPage = (assignment.targetPhysicalPageStart ?: 1).coerceAtLeast(1)
            val endPage = (assignment.targetPhysicalPageEnd ?: startPage).coerceAtLeast(startPage)
            crossRefs += PointMaterialCrossRef(
                pointId = pointId,
                materialId = input.document.sha256Hex,
                startPage = startPage,
                endPage = endPage,
                matchScore = assignment.combinedConfidenceScore
                    .coerceIn(0.0, 1.0)
                    .toFloat(),
            )
        }
        return crossRefs
    }

    private fun pointIdLookup(
        catedraId: String,
        graph: SyllabusGraph,
    ): Map<Pair<Int, String>, String> {
        val lookup = mutableMapOf<Pair<Int, String>, String>()
        for (unit in graph.units) {
            val unitId = unitIdFor(catedraId, unit.unitNumber)
            for (point in unit.points) {
                lookup[unit.unitNumber to point.pointCode] = pointIdFor(unitId, point.pointCode)
            }
        }
        return lookup
    }

    private fun assignmentByHash(
        proposal: CatedraPreorderedMappingProposal,
    ): Map<String, MatchedDocumentAssignment> {
        val byHash = linkedMapOf<String, MatchedDocumentAssignment>()
        proposal.assignmentsByPointCode.values.flatten().forEach { byHash[it.sha256Hash] = it }
        proposal.globalOrUnassignedDocuments.forEach { byHash[it.sha256Hash] = it }
        return byHash
    }

    private fun resolveAssignment(
        input: MaterialPersistenceInput,
        assignmentByHash: Map<String, MatchedDocumentAssignment>,
    ): MatchedDocumentAssignment? = input.assignment ?: assignmentByHash[input.document.sha256Hex]

    private fun dedupeByHash(
        inputs: List<MaterialPersistenceInput>,
    ): List<MaterialPersistenceInput> {
        val seen = mutableSetOf<String>()
        return inputs.filter { seen.add(it.document.sha256Hex) }
    }

    private fun summarize(
        catedraId: String,
        command: CatedraPersistenceCommand,
    ): CatedraPersistenceSummary = CatedraPersistenceSummary(
        catedraId = catedraId,
        units = command.units.size,
        points = command.points.count { !it.isSyntheticDensitySubpoint },
        syntheticSubpoints = command.points.count { it.isSyntheticDensitySubpoint },
        materials = command.materials.size,
        pointCrossRefs = command.pointCrossRefs.size,
    )
}

/** ID estable de unidad: `<catedraId>_u<unitNumber>`. */
internal fun unitIdFor(catedraId: String, unitNumber: Int): String = "${catedraId}_u$unitNumber"

/** ID estable de punto: `<unitId>_p<pointCode>`. */
internal fun pointIdFor(unitId: String, pointCode: String): String = "${unitId}_p$pointCode"

/** ID estable de subpunto sintético: `<pointId>_s<subpointCode>`. */
internal fun subpointIdFor(pointId: String, subpointCode: String): String = "${pointId}_s$subpointCode"

/**
 * Fallo tipado cuando un material llega sin URI local persistible (P0-7a).
 *
 * El caller es responsable de tomar permiso persistible (`takePersistableUriPermission`) o de
 * copiar el archivo a almacenamiento propio antes de invocar el caso de uso; si entrega una
 * `localUri` en blanco, el material no se persiste y `CatedraPersistenceUseCase.invoke`
 * devuelve `Result.failure` con este error y el nombre del archivo.
 */
class BlankMaterialUriException(fileName: String) :
    IllegalArgumentException(
        "No se puede persistir el material '$fileName': localUri está vacía. " +
            "Tomá permiso persistible (takePersistableUriPermission) o copiá el archivo " +
            "a almacenamiento propio antes de persistir.",
    )
