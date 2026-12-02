/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-11-15 03:20:00 -03:00
 * ARCHIVO: feature/processor/src/main/kotlin/com/fenix/studio/feature/processor/PreIngestionViewModel.kt
 * ================================================================================
 */

package com.fenix.studio.feature.processor

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fenix.studio.core.database.FenixDatabaseProvider
import com.fenix.studio.core.database.model.ClassroomModality
import com.fenix.studio.core.database.model.MaterialRoleType
import com.fenix.studio.core.document.guardian.DocumentIngestionVerdict
import com.fenix.studio.core.document.ingestion.AcademicDocumentFormat
import com.fenix.studio.core.document.ingestion.CatedraMappingOverrides
import com.fenix.studio.core.document.ingestion.CatedraMaterialDocument
import com.fenix.studio.core.document.ingestion.CatedraProposalBuilder
import com.fenix.studio.core.document.ingestion.CatedraProposalBundle
import com.fenix.studio.core.document.ingestion.DocumentExtractionEngine
import com.fenix.studio.core.document.ingestion.DocumentSource
import com.fenix.studio.core.document.ingestion.ManualPlacement
import com.fenix.studio.core.document.ingestion.MlKitLocalOcrEngine
import com.fenix.studio.core.document.ingestion.PreIngestionEngine
import com.fenix.studio.core.document.ingestion.PreIngestionOutcome
import com.fenix.studio.core.document.persistence.CatedraPersistenceRequest
import com.fenix.studio.core.document.persistence.CatedraPersistenceSummary
import com.fenix.studio.core.document.persistence.CatedraPersistenceUseCase
import com.fenix.studio.core.document.persistence.MaterialPersistenceInput
import com.fenix.studio.core.document.persistence.RoomCatedraPersistenceSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Abre archivos elegidos con el selector del sistema.
 *
 * Es una interfaz para que el `ViewModel` se pueda probar en JVM con archivos sintéticos:
 * la implementación real usa `ContentResolver`, que no existe fuera de Android.
 */
interface DocumentOpener {

    /** Completa nombre, tamaño y tipo a partir del `uri`. `null` si la uri no es válida. */
    fun describe(uri: String): PickedDocument?

    /** Devuelve la fuente en streaming, o `null` si el archivo no se puede abrir. */
    fun open(picked: PickedDocument): DocumentSource?

    /**
     * Toma permiso de lectura persistible sobre la URI elegida en el selector, si el
     * proveedor de contenido lo soporta. No lanza: un `SecurityException` (proveedor que no
     * acepta `takePersistableUriPermission`) se traga en la implementación de producción.
     * Por defecto es no-op para que los tests JVM no necesiten `ContentResolver`.
     */
    fun takePersistablePermission(uri: String) = Unit
}

/**
 * Implementación de producción: las uris del SAF (`OpenMultipleDocuments`) se resuelven
 * contra el `ContentResolver`. El archivo nunca se copia entero: se abre dos veces en
 * streaming (hash y extracción).
 */
class ContentResolverDocumentOpener(
    private val contentResolver: ContentResolver,
) : DocumentOpener {

    override fun describe(uri: String): PickedDocument? = runCatching {
        val parsed = Uri.parse(uri)
        var displayName: String? = null
        var sizeBytes: Long? = null

        contentResolver.query(
            parsed,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    displayName = cursor.getString(nameIndex)
                }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    sizeBytes = cursor.getLong(sizeIndex).takeIf { it >= 0 }
                }
            }
        }

        PickedDocument(
            uri = uri,
            fileName = displayName?.takeIf { it.isNotBlank() }
                ?: parsed.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "documento",
            sizeBytes = sizeBytes,
            mimeType = contentResolver.getType(parsed),
        )
    }.getOrNull()

    override fun open(picked: PickedDocument): DocumentSource? = runCatching {
        val parsed = Uri.parse(picked.uri)
        DocumentSource(
            fileName = picked.fileName,
            mimeType = picked.mimeType ?: contentResolver.getType(parsed),
            sizeBytes = picked.sizeBytes,
            streamProvider = {
                contentResolver.openInputStream(parsed)
                    ?: throw IOException("El sistema no concedió acceso a '${picked.fileName}'.")
            },
        )
    }.getOrNull()

    /**
     * Persiste el permiso de lectura más allá de la sesión del selector.
     *
     * El contrato `ACTION_OPEN_DOCUMENT` otorga acceso transitorio; `takePersistableUriPermission`
     * lo extiende para que la URI siga siendo legible cuando más tarde se procese la cola.
     * Si el proveedor no soporta persistencia (lanza `SecurityException`), se registra el caso
     * con [describe] sin interrumpir el lote: en ese escenario la URI **puede caducar** y el
     * material tendría que volver a elegirse antes de persistir/encolar.
     */
    override fun takePersistablePermission(uri: String) {
        runCatching {
            val parsed = Uri.parse(uri)
            contentResolver.takePersistableUriPermission(
                parsed,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}

/**
 * ViewModel de `P-05a` (Carga de Material y Pre-ingesta).
 *
 * Reglas que respeta:
 * - Un archivo que ya está en el lote se marca `DUPLICATE_SHA256` por hash, no por nombre.
 * - Un archivo que falla no aborta el lote: se muestra con su veredicto y se sigue.
 * - No escribe nada en Room: la propuesta de mapeo llega recién en `F5b`.
 * - `scan` es `suspend` y recibe documentos ya descritos, para poder probarla en JVM.
 */
class PreIngestionViewModel(
    private val engine: PreIngestionEngine,
    private val opener: DocumentOpener,
    private val ocrEngine: MlKitLocalOcrEngine? = null,
    private val proposalBuilder: CatedraProposalBuilder = CatedraProposalBuilder(),
    private val persistCatedra: (suspend (CatedraPersistenceRequest) -> Result<CatedraPersistenceSummary>)? = null,
    private val buildDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PreIngestionUiState())
    val uiState: StateFlow<PreIngestionUiState> = _uiState.asStateFlow()

    private val _proposalBuild = MutableStateFlow<ProposalBuildState>(ProposalBuildState.Idle)
    val proposalBuild: StateFlow<ProposalBuildState> = _proposalBuild.asStateFlow()

    private val _persistState = MutableStateFlow<PersistState>(PersistState.Idle)
    val persistState: StateFlow<PersistState> = _persistState.asStateFlow()

    /** Reasignaciones manuales de `P-05b`, por hash del documento. */
    private val _mappingOverrides = MutableStateFlow<Map<String, ManualPlacement>>(emptyMap())
    val mappingOverrides: StateFlow<Map<String, ManualPlacement>> = _mappingOverrides.asStateFlow()

    /**
     * Propuesta tal como se muestra y se guarda: la del motor con las reasignaciones
     * manuales ya aplicadas. Es `StateFlow` para que la pantalla se recomponga al mover.
     */
    private val _proposalView = MutableStateFlow<CatedraProposalBundle?>(null)
    val proposalView: StateFlow<CatedraProposalBundle?> = _proposalView.asStateFlow()

    /** Job de la construcción de propuesta en curso, para poder cancelarla. */
    private var proposalJob: Job? = null

    /** Generación monotónica: invalida resultados de builds viejos o cancelados. */
    private var proposalGeneration = 0

    /** Resultados completos (con el texto sanitizado) para la pantalla siguiente. */
    private val outcomesByKey = LinkedHashMap<String, PreIngestionOutcome>()

    /** Archivos elegidos con el selector, por URI. Guarda el `PickedDocument` completo. */
    private val pickedByKey = LinkedHashMap<String, PickedDocument>()

    /** Hashes que ya existían antes de esta sesión (por ejemplo, de una cátedra guardada). */
    private val knownHashes = LinkedHashSet<String>()

    /** Bundle confirmable ya construido; sobrevive al consumo del estado `Ready` (navegación). */
    private var builtBundle: CatedraProposalBundle? = null

    /** Configuración de `P-05` con la que se construyó la propuesta actual. */
    private var pendingModality: ClassroomModality? = null
    private var pendingProgramaYear: Int? = null
    private var pendingInstruccionesPrompt: String? = null

    /** Generación actual de la propuesta (para tests y para el guard del grafo). */
    internal val currentProposalGeneration: Int
        get() = proposalGeneration

    /**
     * Entrada desde el selector del sistema. Describe las uris y lanza el escaneo.
     * Invalida cualquier propuesta en curso o ya construida: el lote cambió.
     */
    fun onDocumentsPicked(uris: List<String>, alreadyIngestedHashes: Set<String> = emptySet()) {
        if (uris.isEmpty()) return
        invalidateProposal()
        viewModelScope.launch {
            uris.forEach { opener.takePersistablePermission(it) }
            val picked = uris.mapNotNull { uri -> runCatching { opener.describe(uri) }.getOrNull() }
            if (picked.isEmpty()) {
                _uiState.update {
                    it.copy(globalError = "No se pudo abrir ninguno de los archivos elegidos.")
                }
                return@launch
            }
            scan(picked, alreadyIngestedHashes)
        }
    }

    /**
     * Procesa los documentos en orden. Es `suspend` y pública para que los tests la
     * invoquen directamente dentro de `runTest`.
     */
    suspend fun scan(
        pickedDocuments: List<PickedDocument>,
        alreadyIngestedHashes: Set<String> = emptySet(),
    ) {
        val batch = pickedDocuments.distinctBy { it.uri }
        if (batch.isEmpty()) return

        batch.forEach { picked -> pickedByKey[picked.uri] = picked }
        knownHashes.addAll(alreadyIngestedHashes)
        _uiState.update {
            it.copy(
                isScanning = true,
                totalToScan = batch.size,
                scannedCount = 0,
                currentFileName = null,
                globalError = null,
            )
        }

        batch.forEachIndexed { index, picked ->
            _uiState.update { it.copy(currentFileName = picked.fileName, scannedCount = index) }

            val outcome = process(picked)

            if (outcome.isReadyForIngestion) {
                outcomesByKey[picked.uri] = outcome
            } else {
                outcomesByKey.remove(picked.uri)
            }

            _uiState.update { state ->
                state.copy(
                    items = state.items.filterNot { it.key == picked.uri } + outcome.toUi(picked),
                    scannedCount = index + 1,
                )
            }
        }

        _uiState.update { it.copy(isScanning = false, currentFileName = null) }
    }

    /** Quita un archivo del lote (no borra nada del almacenamiento). */
    fun onRemove(key: String) {
        outcomesByKey.remove(key)
        pickedByKey.remove(key)
        invalidateProposal()
        _uiState.update { state -> state.copy(items = state.items.filterNot { it.key == key }) }
    }

    /** Vacía el lote para empezar de nuevo. */
    fun onClearAll() {
        invalidateProposal()
        outcomesByKey.clear()
        pickedByKey.clear()
        pendingModality = null
        pendingProgramaYear = null
        pendingInstruccionesPrompt = null
        _persistState.value = PersistState.Idle
        _uiState.update {
            PreIngestionUiState(
                isScanning = false,
                scannedCount = 0,
                totalToScan = 0,
                currentFileName = null,
                globalError = null,
            )
        }
    }

    /** Documentos listos para la etapa siguiente, en el orden en que se cargaron. */
    fun readyDocuments(): List<PreIngestionOutcome> =
        _uiState.value.items.mapNotNull { item -> outcomesByKey[item.key] }

    /** Propuesta lista, si ya se construyó. Sobrevive al consumo del estado `Ready`. */
    val pendingProposal: CatedraProposalBundle?
        get() = _proposalView.value

    /**
     * Mueve un documento a un punto oficial (`unitNumber` + `pointCode`), a nivel de
     * unidad (`pointCode == null`) o a globales/huérfanos (`ambos null`).
     *
     * El programa rector no se mueve: es la referencia del mapeo. La decisión se refleja
     * de inmediato en [proposalView] y es la que se persiste al confirmar.
     */
    fun moveDocument(sha256Hash: String, unitNumber: Int?, pointCode: String?) {
        val bundle = builtBundle ?: return
        val rectorHash = bundle.proposal.globalOrUnassignedDocuments
            .firstOrNull { it.assignedMaterialType == MaterialRoleType.SYLLABUS_RECTOR }
            ?.sha256Hash
        if (sha256Hash == rectorHash) return

        _mappingOverrides.update { current ->
            current + (sha256Hash to ManualPlacement(sha256Hash, unitNumber, pointCode))
        }
        _proposalView.value = CatedraMappingOverrides.apply(bundle, _mappingOverrides.value)
        _persistState.value = PersistState.Idle
    }

    /** Saca un documento de su punto y lo deja como global/huérfano. */
    fun unassignDocument(sha256Hash: String) = moveDocument(sha256Hash, null, null)

    /** Mensaje del último error al construir la propuesta, si lo hubo. */
    val proposalError: String?
        get() = (_proposalBuild.value as? ProposalBuildState.Error)?.message

    /**
     * Construye la propuesta de mapeo real (P0-7b1) a partir de los documentos que ya
     * pasaron la pre-ingesta. Corre en `viewModelScope`; no persiste ni navega.
     *
     * Toma solo los outcomes `isReadyForIngestion` con `document != null`, los convierte
     * en `CatedraMaterialDocument` (con su URI local) y delega en [proposalBuilder].
     * Retiene [modality], [programaYear] e [instruccionesPrompt] para que [confirmProposal]
     * arme el `CatedraPersistenceRequest` completo más adelante.
     */
    fun buildProposal(
        subjectTitle: String,
        modality: ClassroomModality,
        programaYear: Int?,
        instruccionesPrompt: String? = null,
    ) {
        cancelProposalJob()

        val ready = outcomesByKey.mapNotNull { (uri, outcome) ->
            val document = outcome.document
            if (outcome.isReadyForIngestion && document != null) {
                CatedraMaterialDocument(localUri = pickedByKey[uri]?.uri ?: uri, document = document)
            } else {
                null
            }
        }

        if (ready.isEmpty()) {
            builtBundle = null
            _proposalView.value = null
            _proposalBuild.value = ProposalBuildState.Error("No hay documentos listos para construir la propuesta.")
            return
        }

        builtBundle = null
        _proposalView.value = null
        _mappingOverrides.value = emptyMap()
        pendingModality = modality
        pendingProgramaYear = programaYear
        pendingInstruccionesPrompt = instruccionesPrompt
        _persistState.value = PersistState.Idle

        val catedraId = CatedraProposalBuilder.catedraIdFor(subjectTitle, programaYear, modality)
        val generation = proposalGeneration
        _proposalBuild.value = ProposalBuildState.Building
        proposalJob = viewModelScope.launch {
            val result = try {
                withContext(buildDispatcher) {
                    proposalBuilder.build(catedraId, subjectTitle, ready)
                }
            } catch (cancellation: CancellationException) {
                // La cancelación se propaga: una tarea cancelada no publica nada.
                throw cancellation
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            // Un build viejo (cancelado o superado por otro) nunca publica estado.
            if (generation != proposalGeneration) return@launch
            _proposalBuild.value = result.fold(
                onSuccess = {
                    builtBundle = it
                    _proposalView.value = it
                    ProposalBuildState.Ready(it)
                },
                onFailure = { error -> ProposalBuildState.Error(error.message ?: "No se pudo construir la propuesta.") },
            )
        }
    }

    /** Cancela el build en curso y avanza la generación (invalida resultados pendientes). */
    private fun cancelProposalJob() {
        proposalJob?.cancel()
        proposalJob = null
        proposalGeneration++
    }

    /** Descarta la propuesta en curso o ya construida y vuelve a `Idle`. */
    private fun invalidateProposal() {
        cancelProposalJob()
        builtBundle = null
        _proposalView.value = null
        _mappingOverrides.value = emptyMap()
        _proposalBuild.value = ProposalBuildState.Idle
    }

    /**
     * Consume el estado `Ready` una vez que el grafo de navegación ya saltó a `P-05b`.
     *
     * Pasa `_proposalBuild` de `Ready` a `Idle` para que volver atrás no dispare una
     * navegación automática en bucle; el `bundle` construido se conserva en
     * [pendingProposal] para que `P-05b` siga mostrándolo y pueda confirmarlo.
     */
    fun onProposalReviewed() {
        if (_proposalBuild.value is ProposalBuildState.Ready) {
            _proposalBuild.value = ProposalBuildState.Idle
        }
    }

    /**
     * Confirma la propuesta revisada en `P-05b` y la persiste (P0-7a).
     *
     * Construye un [CatedraPersistenceRequest] a partir del `bundle` pendiente + la
     * configuración de `P-05` retenida en [buildProposal]. Los materiales se entregan con
     * `assignment = null` para que `CatedraPersistenceUseCase` resuelva cada rol por
     * `sha256Hex` contra la propuesta; así la UI no duplica la lógica de asignación.
     *
     * Expone [persistState]: `Saving` mientras corre, `Saved` con el resumen, o `Error`.
     * No navega: la confirmación final queda a cargo del grafo de navegación.
     */
    fun confirmProposal() {
        val bundle = pendingProposal
        if (bundle == null) {
            _persistState.value = PersistState.Error("No hay una propuesta lista para guardar.")
            return
        }
        val persist = persistCatedra
        if (persist == null) {
            _persistState.value = PersistState.Error("La persistencia no está disponible en esta configuración.")
            return
        }
        // Sin modalidad no se guarda: inventar `CATEDRA_PROGRAMA` etiquetaría mal un
        // proyecto guiado. La modalidad siempre se fija en `buildProposal` antes del `Ready`.
        val modality = pendingModality
        if (modality == null) {
            _persistState.value = PersistState.Error(
                "Falta la modalidad con la que se construyó la propuesta. Volvé a P-05 y continuá de nuevo.",
            )
            return
        }
        val request = CatedraPersistenceRequest(
            catedraId = bundle.catedraId,
            subjectTitle = bundle.subjectTitle,
            modality = modality,
            programaYear = pendingProgramaYear,
            graph = bundle.graph,
            proposal = bundle.proposal,
            materials = bundle.materials.map { material ->
                MaterialPersistenceInput(
                    localUri = material.localUri,
                    document = material.document,
                    assignment = null,
                )
            },
            instruccionesPrompt = pendingInstruccionesPrompt,
        )
        _persistState.value = PersistState.Saving
        viewModelScope.launch {
            val result = persist(request)
            _persistState.value = result.fold(
                onSuccess = { PersistState.Saved(it) },
                onFailure = { error -> PersistState.Error(error.message ?: "No se pudo guardar la cátedra.") },
            )
        }
    }

    private suspend fun process(picked: PickedDocument): PreIngestionOutcome {
        val source = runCatching { opener.open(picked) }.getOrNull()
            ?: return failedOutcome(
                picked = picked,
                message = "No se pudo abrir '${picked.fileName}'. Revisá que el archivo siga disponible.",
            )

        return runCatching { engine.prepare(source, knownHashes + outcomesByKey.values.map { it.sha256Hex }) }
            .getOrElse { error ->
                failedOutcome(
                    picked = picked,
                    message = "No se pudo procesar '${picked.fileName}': " +
                        (error.message ?: "error inesperado") + ".",
                )
            }
    }

    private fun failedOutcome(picked: PickedDocument, message: String): PreIngestionOutcome =
        PreIngestionOutcome(
            fileName = picked.fileName,
            format = AcademicDocumentFormat.fromExtension(picked.fileName),
            sha256Hex = "",
            verdict = DocumentIngestionVerdict.CORRUPT_OR_EMPTY,
            warningMessage = message,
            totalPages = 0,
            characterDensityPerPage = 0.0,
            tocEntries = emptyList(),
            sanitizationFindings = emptyList(),
            document = null,
            passivePreamble = "",
        )

    override fun onCleared() {
        ocrEngine?.close()
        super.onCleared()
    }

    companion object {
        /** Instancia de producción: OCR local empaquetado, acceso real al SAF y persistencia Room. */
        fun persistent(context: Context): PreIngestionViewModel {
            val ocr = MlKitLocalOcrEngine()
            val database = FenixDatabaseProvider.get(context)
            val useCase = CatedraPersistenceUseCase(
                sink = RoomCatedraPersistenceSink(database.classroomAndSyllabusDao()),
            )
            return PreIngestionViewModel(
                engine = PreIngestionEngine(
                    extractionEngine = DocumentExtractionEngine.withLocalOcr(ocr),
                ),
                opener = ContentResolverDocumentOpener(context.applicationContext.contentResolver),
                ocrEngine = ocr,
                persistCatedra = { request -> useCase(request) },
            )
        }
    }
}

/** Estado de la construcción de la propuesta de mapeo (P0-7b1). */
sealed interface ProposalBuildState {
    /** Todavía no se pidió construir nada. */
    data object Idle : ProposalBuildState

    /** Construcción en curso (corre en `viewModelScope`). */
    data object Building : ProposalBuildState

    /** Propuesta lista para revisión; no se persiste ni se navega acá. */
    data class Ready(val bundle: CatedraProposalBundle) : ProposalBuildState

    /** No se pudo construir (p. ej. sin programa analítico legible). */
    data class Error(val message: String) : ProposalBuildState
}

/** Estado de la persistencia de la propuesta confirmada en `P-05b` (P0-7a). */
sealed interface PersistState {
    /** Todavía no se pidió guardar nada. */
    data object Idle : PersistState

    /** Guardado en curso (corre en `viewModelScope`). */
    data object Saving : PersistState

    /** Guardado exitoso, con el resumen de lo persistido. */
    data class Saved(val summary: CatedraPersistenceSummary) : PersistState

    /** No se pudo guardar. */
    data class Error(val message: String) : PersistState
}
