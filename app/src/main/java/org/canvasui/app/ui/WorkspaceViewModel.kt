package org.canvasui.app.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.canvasui.app.backend.BackendEvent
import org.canvasui.app.backend.ComfyApiClient
import org.canvasui.app.backend.CustomWorkflowEngine
import org.canvasui.app.backend.DiffusionBackend
import org.canvasui.app.backend.InstallResult
import org.canvasui.app.canvas.AutoSaveStatus
import org.canvasui.app.canvas.CanvasEngine
import org.canvasui.app.canvas.CanvasState
import org.canvasui.app.canvas.ExportFormat
import org.canvasui.app.canvas.ImageIoHelper
import org.canvasui.app.canvas.LayerType
import org.canvasui.app.canvas.NormalizedCropRect
import org.canvasui.app.canvas.OpenRasterCodec
import org.canvasui.app.canvas.ProjectRepository
import org.canvasui.app.canvas.ProjectSummary
import org.canvasui.app.canvas.SessionDirtyTracker
import org.canvasui.app.core.model.BatchChunk
import org.canvasui.app.core.model.BatchChunkPlanner
import org.canvasui.app.core.model.ConnectionStatus
import org.canvasui.app.core.model.ControlLayerConfig
import org.canvasui.app.core.model.ControlMode
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.GeneratedImageResult
import org.canvasui.app.core.model.GenerationJob
import org.canvasui.app.core.model.GenerationMetadata
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.JobStatus
import org.canvasui.app.core.model.ModelDownloadSpec
import org.canvasui.app.core.model.OutpaintPadding
import org.canvasui.app.core.model.RequiredCustomNode
import org.canvasui.app.core.model.ServerDiagnostics
import org.canvasui.app.core.model.ServerDownloadJob
import org.canvasui.app.core.model.ServerProfile
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.StyleReadiness
import org.canvasui.app.core.model.UpscaleConfig
import org.canvasui.app.core.model.UpscaleMode
import org.canvasui.app.core.model.WorkMode
import org.canvasui.app.data.AppSettings
import org.canvasui.app.data.SettingsRepository
import org.canvasui.app.data.StyleRepository
import org.canvasui.app.data.ThemePreference
import org.canvasui.app.service.GenerationForegroundService
import org.canvasui.app.service.GenerationNotificationBridge
import kotlin.random.Random

enum class AppDestination {
    WORKSPACE,
    STYLES,
    SERVER,
    PROJECTS,
    IMPORT_IMAGE
}

data class PendingImageImport(
    val uri: Uri,
    val displayName: String,
    val originalWidth: Int,
    val originalHeight: Int,
    val previewBitmap: Bitmap,
    val asNewLayer: Boolean,
    val detectedMetadata: GenerationMetadata? = null
)

data class MetadataInspectionState(
    val sourceLabel: String,
    val formatLabel: String = "",
    val metadata: GenerationMetadata?,
    val emptyReason: String? = null
)

data class MetadataApplyOptions(
    val applyPrompt: Boolean = true,
    val applyNegativePrompt: Boolean = true,
    val applyStyle: Boolean = true,
    val applySeed: Boolean = true,
    val applyModeAndStrength: Boolean = true
)

data class StudioUiState(
    val destination: AppDestination = AppDestination.WORKSPACE,
    val settings: AppSettings = AppSettings(),
    val diagnostics: ServerDiagnostics = ServerDiagnostics(),
    val styles: List<StylePreset> = emptyList(),
    val activeStyleId: String? = null,
    val workMode: WorkMode = WorkMode.GENERATE,
    val editSubMode: EditSubMode = EditSubMode.INPAINT_FILL,
    val prompt: String = "",
    val negativePrompt: String = "",
    val useCustomNegative: Boolean = false,
    val strength: Float = 1.0f,
    val batchSize: Int = 1,
    val seed: Long = 42L,
    val lockSeed: Boolean = false,
    val outpaintPadding: OutpaintPadding = OutpaintPadding(),
    val controlLayers: List<ControlLayerConfig> = emptyList(),
    val upscaleConfig: UpscaleConfig = UpscaleConfig(),
    val activeJob: GenerationJob? = null,
    val livePreviewBitmap: Bitmap? = null,
    val results: List<GeneratedImageResult> = emptyList(),
    val previewingResultId: String? = null,
    val previewBitmapCache: Map<String, Bitmap> = emptyMap(),
    val savedProjects: List<ProjectSummary> = emptyList(),
    val statusBanner: String? = null,
    val errorDialogMessage: String? = null,
    val installStatusMessage: String? = null,
    val pendingFallbackGuidance: String? = null,
    val pendingFallbackCommands: String? = null,
    val serverDownloads: List<ServerDownloadJob> = emptyList(),
    val pendingImport: PendingImageImport? = null,
    val hasUnsavedChanges: Boolean = false,
    val autoSaveStatus: AutoSaveStatus = AutoSaveStatus.IDLE,
    val unappliedResultIds: Set<String> = emptySet(),
    val isSavingForExit: Boolean = false,
    val inspectedMetadata: MetadataInspectionState? = null,
    val currentImageMetadata: GenerationMetadata? = null,
    val currentImageMetadataSource: String? = null
) {
    val activeStyle: StylePreset?
        get() = styles.firstOrNull { it.id == activeStyleId } ?: styles.firstOrNull()

    val previewingResult: GeneratedImageResult?
        get() = results.firstOrNull { it.id == previewingResultId }

    val hasUnappliedResults: Boolean
        get() = unappliedResultIds.isNotEmpty()

    val shouldWarnOnExit: Boolean
        get() = hasUnsavedChanges || hasUnappliedResults || activeJob != null
}

class WorkspaceViewModel(application: Application) : AndroidViewModel(application) {

    val canvasEngine = CanvasEngine()
    val canvasState: StateFlow<CanvasState> = canvasEngine.state

    private val settingsRepo = SettingsRepository(application)
    val styleRepo = StyleRepository(application)
    private val projectRepo = ProjectRepository(application)
    private val backend: DiffusionBackend = ComfyApiClient(scope = viewModelScope)

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val dirtyTracker = SessionDirtyTracker(initialProjectId = canvasEngine.state.value.projectId)
    private var autoSaveDebounceJob: Job? = null
    @Volatile
    private var suppressAutoSave: Boolean = false
    @Volatile
    private var skipInitialRestore: Boolean = false
    private var isRestoringOrSwitching: Boolean = false
    private var downloadPollJob: Job? = null
    private val pendingBatchQueue = ArrayDeque<Pair<BatchChunk, GenerationRequest>>()
    private var currentBatchTotalImages: Int = 1
    private var currentBatchCompletedImages: Int = 0
    private var currentBatchTotalChunks: Int = 1
    private var currentBatchCompletedChunks: Int = 0
    private var lastNotifiedPercent: Int = -1
    private var lastNotifiedNode: String = ""

    init {
        observeBackendEvents()
        viewModelScope.launch {
            GenerationNotificationBridge.cancelEvents.collect {
                cancelActiveJob()
            }
        }
        viewModelScope.launch {
            styleRepo.loadAll()
            val initialSettings = settingsRepo.settings.first()
            dirtyTracker.setAutoSaveEnabled(initialSettings.autoSaveEnabled)
            val allStyles = styleRepo.styles.value
            val chosenStyle = allStyles.firstOrNull { it.id == initialSettings.activeStyleId }
                ?: allStyles.firstOrNull { it.fileName == "digital-artwork-xl.json" }
                ?: allStyles.firstOrNull()

            _uiState.value = _uiState.value.copy(
                settings = initialSettings,
                styles = allStyles,
                activeStyleId = chosenStyle?.id,
                negativePrompt = chosenStyle?.negativePrompt.orEmpty(),
                savedProjects = projectRepo.listProjects()
            )

            // Restore last auto-save draft or last explicitly saved project if user hasn't started editing
            if (!skipInitialRestore && canvasEngine.state.value.revision == 0L) {
                val hasDraft = projectRepo.hasAutoSaveDraft()
                if (hasDraft) {
                    if (!skipInitialRestore && canvasEngine.state.value.revision == 0L) {
                        isRestoringOrSwitching = true
                        val restoredMeta = try {
                            projectRepo.loadAutoSaveDraftInto(canvasEngine)
                        } finally {
                            isRestoringOrSwitching = false
                        }
                        if (restoredMeta != null) {
                            dirtyTracker.restoreRecoveredDraft(
                                projectId = restoredMeta.id,
                                contentVersion = canvasEngine.state.value.contentVersion
                            )
                            restoredMeta.generationMetadata?.let { gm ->
                                if (gm.hasContent) applyGenerationMetadata(gm, showBanner = false)
                            }
                            syncDirtyUiState()
                            _uiState.value = _uiState.value.copy(
                                statusBanner = "Restored auto-saved work: '${restoredMeta.name}'"
                            )
                        } else {
                            dirtyTracker.resetClean(
                                projectId = canvasEngine.state.value.projectId,
                                contentVersion = canvasEngine.state.value.contentVersion,
                                isSavedProject = false
                            )
                            syncDirtyUiState()
                        }
                    }
                } else if (initialSettings.lastActiveProjectId != null) {
                    val lastId = initialSettings.lastActiveProjectId
                    if (!skipInitialRestore && canvasEngine.state.value.revision == 0L) {
                        isRestoringOrSwitching = true
                        val loadedMeta = try {
                            projectRepo.loadProjectMetaInto(lastId, canvasEngine)
                        } finally {
                            isRestoringOrSwitching = false
                        }
                        if (loadedMeta != null) {
                            dirtyTracker.resetClean(
                                projectId = lastId,
                                contentVersion = canvasEngine.state.value.contentVersion,
                                isSavedProject = true
                            )
                            loadedMeta.generationMetadata?.let { gm ->
                                if (gm.hasContent) applyGenerationMetadata(gm, showBanner = false)
                            }
                        } else {
                            settingsRepo.setLastActiveProjectId(null)
                            dirtyTracker.resetClean(
                                projectId = canvasEngine.state.value.projectId,
                                contentVersion = canvasEngine.state.value.contentVersion,
                                isSavedProject = false
                            )
                        }
                        syncDirtyUiState()
                    }
                } else {
                    dirtyTracker.resetClean(
                        projectId = canvasEngine.state.value.projectId,
                        contentVersion = canvasEngine.state.value.contentVersion,
                        isSavedProject = false
                    )
                    syncDirtyUiState()
                }
            }

            // Observe canvas content changes for dirty tracking and debounced auto-save
            launch {
                canvasEngine.state
                    .map { Triple(it.projectId, it.contentVersion, it.projectName) }
                    .distinctUntilChanged()
                    .collect { (projectId, contentVersion, _) ->
                        if (isRestoringOrSwitching || suppressAutoSave) return@collect
                        dirtyTracker.onContentChanged(projectId, contentVersion)
                        syncDirtyUiState()
                        scheduleDebouncedAutoSave()
                    }
            }

            // Observe future style list updates
            launch {
                styleRepo.styles.collect { list ->
                    _uiState.value = _uiState.value.copy(styles = list)
                }
            }

            // Observe settings changes
            launch {
                settingsRepo.settings.collect { s ->
                    dirtyTracker.setAutoSaveEnabled(s.autoSaveEnabled)
                    _uiState.value = _uiState.value.copy(settings = s)
                    syncDirtyUiState()
                }
            }

            // Auto-connect to active server on launch (quietly handles offline servers)
            initialSettings.activeServer?.let { server ->
                connectToServer(server)
            }
        }
    }

    private fun observeBackendEvents() {
        viewModelScope.launch {
            backend.events.collect { event ->
                when (event) {
                    is BackendEvent.ConnectionChanged -> {
                        _uiState.value = _uiState.value.copy(diagnostics = event.diagnostics)
                    }

                    is BackendEvent.JobStarted -> {
                        val job = _uiState.value.activeJob
                        if (job != null && job.localId == event.localJobId) {
                            _uiState.value = _uiState.value.copy(
                                activeJob = job.copy(promptId = event.promptId, status = JobStatus.RUNNING)
                            )
                        }
                    }

                    is BackendEvent.JobProgress -> {
                        val job = _uiState.value.activeJob
                        if (job != null && job.localId == event.localJobId) {
                            val overallProgress = (
                                (currentBatchCompletedChunks + event.progress.coerceIn(0f, 1f)) /
                                    currentBatchTotalChunks.coerceAtLeast(1)
                                ).coerceIn(0f, 1f)
                            val nodeLabel = if (job.totalChunks > 1) {
                                "Batch ${job.currentChunkIndex}/${job.totalChunks} • ${event.currentNode}"
                            } else {
                                event.currentNode
                            }
                            _uiState.value = _uiState.value.copy(
                                activeJob = job.copy(
                                    progress = overallProgress,
                                    currentNode = nodeLabel,
                                    status = JobStatus.RUNNING
                                )
                            )
                            val pct = (overallProgress * 100f).toInt().coerceIn(0, 100)
                            if (kotlin.math.abs(pct - lastNotifiedPercent) >= 2 || nodeLabel != lastNotifiedNode) {
                                lastNotifiedPercent = pct
                                lastNotifiedNode = nodeLabel
                                val title = if (job.totalImages > 1) {
                                    "Generating ${job.completedImages}/${job.totalImages} images"
                                } else {
                                    "Generating with ${job.styleName}"
                                }
                                GenerationForegroundService.startOrUpdate(
                                    context = getApplication(),
                                    title = title,
                                    detail = "$nodeLabel ($pct%)",
                                    progressPercent = pct
                                )
                            }
                        }
                    }

                    is BackendEvent.JobPreviewFrame -> {
                        val bmp = withContext(Dispatchers.Default) {
                            BitmapFactory.decodeByteArray(event.imageBytes, 0, event.imageBytes.size)
                        }
                        if (bmp != null) {
                            _uiState.value = _uiState.value.copy(livePreviewBitmap = bmp)
                        }
                    }

                    is BackendEvent.JobCompleted -> {
                        val decodedPairs = withContext(Dispatchers.Default) {
                            event.results.mapNotNull { res ->
                                val bmp = BitmapFactory.decodeByteArray(res.imageBytes, 0, res.imageBytes.size)
                                if (bmp != null) res to bmp else null
                            }
                        }
                        val newResults = decodedPairs.map { it.first }
                        val combinedResults = (newResults + _uiState.value.results).take(BatchChunkPlanner.MAX_TOTAL_IMAGES)
                        val keptIds = combinedResults.map { it.id }.toSet()
                        val currentPreviewId = _uiState.value.previewingResultId
                        val newCache = _uiState.value.previewBitmapCache.toMutableMap().apply {
                            decodedPairs.forEach { (r, b) -> put(r.id, b) }
                            val evictedKeys = keys.filter { it !in keptIds && it != currentPreviewId }
                            evictedKeys.forEach { id ->
                                remove(id)?.let { bmp -> if (!bmp.isRecycled) bmp.recycle() }
                            }
                        }
                        currentBatchCompletedChunks += 1
                        currentBatchCompletedImages += newResults.size
                        val nextPreviewId = currentPreviewId ?: newResults.firstOrNull()?.id
                        val hasMoreChunks = pendingBatchQueue.isNotEmpty()
                        _uiState.value = _uiState.value.copy(
                            activeJob = if (hasMoreChunks) {
                                _uiState.value.activeJob?.copy(
                                    completedImages = currentBatchCompletedImages,
                                    progress = (currentBatchCompletedChunks.toFloat() / currentBatchTotalChunks.coerceAtLeast(1)).coerceIn(0f, 1f)
                                )
                            } else null,
                            livePreviewBitmap = null,
                            results = combinedResults,
                            previewingResultId = nextPreviewId,
                            previewBitmapCache = newCache,
                            unappliedResultIds = _uiState.value.unappliedResultIds + newResults.map { it.id },
                            statusBanner = if (hasMoreChunks) null else "Generated $currentBatchCompletedImages image(s) — tap Apply or Discard"
                        )
                        if (hasMoreChunks) {
                            val pct = ((currentBatchCompletedChunks.toFloat() / currentBatchTotalChunks.coerceAtLeast(1)) * 100f).toInt().coerceIn(0, 100)
                            GenerationForegroundService.startOrUpdate(
                                context = getApplication(),
                                title = "Generating $currentBatchCompletedImages/$currentBatchTotalImages images",
                                detail = "Starting next batch chunk...",
                                progressPercent = pct
                            )
                            enqueueNextBatchChunk()
                        } else {
                            GenerationForegroundService.stopAndNotifyComplete(getApplication(), currentBatchCompletedImages)
                        }
                    }

                    is BackendEvent.JobFailed -> {
                        pendingBatchQueue.clear()
                        GenerationForegroundService.stop(getApplication())
                        Log.e("CanvasUI", "Generation failed: ${event.message}")
                        _uiState.value = _uiState.value.copy(
                            activeJob = null,
                            livePreviewBitmap = null,
                            errorDialogMessage = event.message
                        )
                    }
                }
            }
        }
    }

    fun navigate(destination: AppDestination) {
        _uiState.value = _uiState.value.copy(destination = destination)
        if (destination == AppDestination.PROJECTS) {
            refreshProjectsList()
        }
    }

    fun clearBanner() {
        _uiState.value = _uiState.value.copy(statusBanner = null)
    }

    fun clearErrorDialog() {
        _uiState.value = _uiState.value.copy(errorDialogMessage = null)
    }

    fun clearInstallFeedback() {
        _uiState.value = _uiState.value.copy(
            installStatusMessage = null,
            pendingFallbackGuidance = null,
            pendingFallbackCommands = null
        )
    }

    // --- Prompt / Mode / Sampling Controls ---

    fun setWorkMode(mode: WorkMode) {
        val current = _uiState.value
        val nextStrength = if (mode == WorkMode.REFINE && current.strength >= 0.995f) {
            0.70f
        } else {
            current.strength
        }
        val activeArch = current.activeStyle?.let { evaluateStyleReadiness(it).resolvedArch }
        val nextSubMode = if (mode == WorkMode.EDIT &&
            !canvasEngine.state.value.hasActiveMask &&
            activeArch?.isEditModel == true
        ) {
            EditSubMode.INSTRUCTION_EDIT
        } else {
            current.editSubMode
        }
        _uiState.value = current.copy(
            workMode = mode,
            strength = nextStrength,
            editSubMode = nextSubMode
        )
    }

    fun setEditSubMode(subMode: EditSubMode) {
        _uiState.value = _uiState.value.copy(editSubMode = subMode)
    }

    fun setPrompt(prompt: String) {
        _uiState.value = _uiState.value.copy(prompt = prompt)
    }

    fun setNegativePrompt(neg: String) {
        _uiState.value = _uiState.value.copy(negativePrompt = neg, useCustomNegative = true)
    }

    fun setStrength(strength: Float) {
        _uiState.value = _uiState.value.copy(strength = strength.coerceIn(0.05f, 1.0f))
    }

    fun setBatchSize(count: Int) {
        _uiState.value = _uiState.value.copy(batchSize = count.coerceIn(1, BatchChunkPlanner.MAX_TOTAL_IMAGES))
    }

    fun setSeed(seed: Long, lock: Boolean = true) {
        val current = _uiState.value
        _uiState.value = current.copy(
            seed = seed.coerceAtLeast(0L),
            lockSeed = if (lock) true else current.lockSeed
        )
    }

    fun toggleLockSeed() {
        _uiState.value = _uiState.value.copy(lockSeed = !_uiState.value.lockSeed)
    }

    fun randomizeSeed() {
        _uiState.value = _uiState.value.copy(seed = Random.nextLong(1, 2_147_483_647L))
    }

    fun setOutpaintPadding(padding: OutpaintPadding) {
        _uiState.value = _uiState.value.copy(outpaintPadding = padding)
    }

    // --- Control Layers & Upscale ---

    fun addControlLayer(
        mode: ControlMode,
        sourceLayerId: String? = null,
        sourceName: String = "Canvas Composite",
        imageBytes: ByteArray? = null
    ) {
        val layer = ControlLayerConfig(
            mode = mode,
            sourceLayerId = sourceLayerId,
            sourceName = sourceName,
            imageBytes = imageBytes,
            runPreprocessor = mode.preprocessorNode != null && sourceLayerId == null
        )
        _uiState.value = _uiState.value.copy(controlLayers = _uiState.value.controlLayers + layer)
    }

    fun updateControlLayer(id: String, transform: (ControlLayerConfig) -> ControlLayerConfig) {
        _uiState.value = _uiState.value.copy(
            controlLayers = _uiState.value.controlLayers.map { if (it.id == id) transform(it) else it }
        )
    }

    fun toggleControlLayer(id: String) {
        updateControlLayer(id) { it.copy(enabled = !it.enabled) }
    }

    fun removeControlLayer(id: String) {
        _uiState.value = _uiState.value.copy(
            controlLayers = _uiState.value.controlLayers.filterNot { it.id == id }
        )
    }

    fun updateUpscaleConfig(transform: (UpscaleConfig) -> UpscaleConfig) {
        _uiState.value = _uiState.value.copy(upscaleConfig = transform(_uiState.value.upscaleConfig))
    }

    fun selectStyle(style: StylePreset) {
        val current = _uiState.value
        val resolvedArch = evaluateStyleReadiness(style).resolvedArch
        val nextSubMode = if (current.workMode == WorkMode.EDIT &&
            !canvasEngine.state.value.hasActiveMask &&
            resolvedArch.isEditModel
        ) {
            EditSubMode.INSTRUCTION_EDIT
        } else {
            current.editSubMode
        }
        _uiState.value = current.copy(
            activeStyleId = style.id,
            negativePrompt = if (current.useCustomNegative) current.negativePrompt else style.negativePrompt,
            editSubMode = nextSubMode
        )
        viewModelScope.launch {
            settingsRepo.setActiveStyleId(style.id)
        }
    }

    fun evaluateStyleReadiness(style: StylePreset): StyleReadiness =
        styleRepo.evaluateReadiness(style, _uiState.value.diagnostics)

    // --- Generation Queue ---

    fun runGeneration() {
        val state = _uiState.value
        val isSimpleUpscale = state.workMode == WorkMode.UPSCALE && state.upscaleConfig.mode == UpscaleMode.SIMPLE
        val style = state.activeStyle ?: if (isSimpleUpscale) StylePreset(name = "Simple Upscale") else run {
            _uiState.value = state.copy(statusBanner = "Please select a style first.")
            return
        }
        if (state.diagnostics.status != ConnectionStatus.CONNECTED) {
            _uiState.value = state.copy(
                statusBanner = "Not connected to a ComfyUI server. Configure one in Server Settings."
            )
            return
        }
        if (!isSimpleUpscale) {
            val readiness = evaluateStyleReadiness(style)
            if (readiness.status != org.canvasui.app.core.model.StyleReadinessStatus.READY) {
                _uiState.value = state.copy(
                    statusBanner = "Style '${style.name}' is missing required models on your server. Open Styles to download."
                )
                return
            }
        }

        val cState = canvasEngine.state.value
        if (state.workMode == WorkMode.EDIT &&
            (state.editSubMode == EditSubMode.INPAINT_FILL || state.editSubMode == EditSubMode.INPAINT_REMOVE) &&
            !cState.hasActiveMask
        ) {
            _uiState.value = state.copy(
                statusBanner = "Inpaint/Remove needs a painted mask (use AI Mark/Box Sel) — or switch to Refine / Instruction Edit for whole-image edits without a mask."
            )
            return
        }

        val usedSeed = if (state.lockSeed) state.seed else Random.nextLong(1, 2_147_483_647L)
        if (!state.lockSeed) {
            _uiState.value = state.copy(seed = usedSeed)
        }

        val samplerPreset = styleRepo.resolveSampler(style.sampler)
        val effectiveNeg = if (state.useCustomNegative) state.negativePrompt else style.negativePrompt

        viewModelScope.launch {
            val needsCanvasInput = style.isCustomWorkflow ||
                state.workMode != WorkMode.GENERATE ||
                state.strength < 0.995f
            val inputPng = if (!needsCanvasInput) null else {
                withContext(Dispatchers.Default) { canvasEngine.exportCompositePng() }
            }
            val maskPng = if (state.workMode == WorkMode.EDIT &&
                (state.editSubMode == EditSubMode.INPAINT_FILL || state.editSubMode == EditSubMode.INPAINT_REMOVE)
            ) {
                withContext(Dispatchers.Default) { canvasEngine.exportMaskPng() }
            } else null

            val resolvedControls = if (isSimpleUpscale) emptyList() else {
                withContext(Dispatchers.Default) {
                    state.controlLayers.map { ctrl ->
                        if (!ctrl.enabled) return@map ctrl
                        val bytes = when {
                            ctrl.imageBytes != null -> ctrl.imageBytes
                            ctrl.sourceLayerId != null -> {
                                val layer = cState.layers.firstOrNull { it.id == ctrl.sourceLayerId }
                                layer?.let {
                                    java.io.ByteArrayOutputStream().also { out ->
                                        it.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                                    }.toByteArray()
                                }
                            }
                            else -> inputPng ?: canvasEngine.exportCompositePng()
                        }
                        ctrl.copy(imageBytes = bytes)
                    }
                }
            }

            val effectiveTotalImages = if (isSimpleUpscale) 1 else state.batchSize
            val batchPlan = BatchChunkPlanner.plan(
                totalImages = effectiveTotalImages,
                width = cState.width,
                height = cState.height,
                mode = state.workMode,
                baseSeed = usedSeed
            )

            val baseRequest = GenerationRequest(
                mode = state.workMode,
                editSubMode = state.editSubMode,
                prompt = state.prompt,
                negativePrompt = effectiveNeg,
                style = style,
                samplerPreset = samplerPreset,
                width = cState.width,
                height = cState.height,
                strength = state.strength,
                batchSize = 1,
                seed = usedSeed,
                outpaintPadding = state.outpaintPadding,
                inputImageBytes = inputPng,
                maskImageBytes = maskPng,
                controlLayers = resolvedControls,
                upscaleConfig = state.upscaleConfig
            )

            pendingBatchQueue.clear()
            batchPlan.chunks.forEach { chunk ->
                pendingBatchQueue.addLast(chunk to baseRequest.copy(batchSize = chunk.count, seed = chunk.seed))
            }
            currentBatchTotalImages = batchPlan.totalImages
            currentBatchCompletedImages = 0
            currentBatchTotalChunks = batchPlan.chunks.size
            currentBatchCompletedChunks = 0
            lastNotifiedPercent = -1
            lastNotifiedNode = ""

            val histEntry = currentGenerationMetadata().copy(
                seed = usedSeed,
                batchSize = batchPlan.totalImages,
                createdAtMs = System.currentTimeMillis()
            )
            viewModelScope.launch {
                settingsRepo.addPromptHistory(histEntry)
            }

            GenerationForegroundService.startOrUpdate(
                context = getApplication(),
                title = if (batchPlan.totalImages > 1) "Generating 0/${batchPlan.totalImages} images" else "Generating with ${style.name}",
                detail = "Uploading to ComfyUI...",
                progressPercent = 0,
                indeterminate = true
            )

            enqueueNextBatchChunk()
        }
    }

    private fun enqueueNextBatchChunk() {
        val next = pendingBatchQueue.removeFirstOrNull() ?: return
        val (chunk, request) = next
        val placeholderJob = GenerationJob(
            localId = "pending",
            mode = request.mode,
            prompt = request.prompt,
            styleName = request.style.name,
            seed = request.seed,
            status = JobStatus.QUEUED,
            progress = (currentBatchCompletedChunks.toFloat() / currentBatchTotalChunks.coerceAtLeast(1)).coerceIn(0f, 1f),
            currentNode = if (chunk.totalChunks > 1) "Batch ${chunk.index + 1}/${chunk.totalChunks} • Uploading..." else "Uploading...",
            completedImages = currentBatchCompletedImages,
            totalImages = currentBatchTotalImages,
            currentChunkIndex = chunk.index + 1,
            totalChunks = chunk.totalChunks
        )
        _uiState.value = _uiState.value.copy(
            activeJob = placeholderJob,
            livePreviewBitmap = null,
            previewingResultId = if (chunk.index == 0) null else _uiState.value.previewingResultId
        )

        viewModelScope.launch {
            runCatching { backend.enqueue(request) }
                .onSuccess { realLocalId ->
                    val current = _uiState.value.activeJob
                    if (current != null && current.localId == "pending") {
                        _uiState.value = _uiState.value.copy(
                            activeJob = current.copy(localId = realLocalId)
                        )
                    }
                }
                .onFailure { err ->
                    pendingBatchQueue.clear()
                    GenerationForegroundService.stop(getApplication())
                    Log.e("CanvasUI", "Generation failed: ${err.message}", err)
                    _uiState.value = _uiState.value.copy(
                        activeJob = null,
                        livePreviewBitmap = null,
                        errorDialogMessage = err.message ?: "Generation failed"
                    )
                }
        }
    }

    fun cancelActiveJob() {
        pendingBatchQueue.clear()
        GenerationForegroundService.stop(getApplication())
        val job = _uiState.value.activeJob ?: return
        val keptCount = currentBatchCompletedImages
        viewModelScope.launch {
            backend.cancelJob(job.localId, job.promptId)
            _uiState.value = _uiState.value.copy(
                activeJob = null,
                livePreviewBitmap = null,
                statusBanner = if (keptCount > 0) "Cancelled — kept $keptCount completed image(s)" else "Generation cancelled"
            )
        }
    }

    override fun onCleared() {
        GenerationForegroundService.stop(getApplication())
        super.onCleared()
    }

    fun previewResult(resultId: String?) {
        _uiState.value = _uiState.value.copy(previewingResultId = resultId)
    }

    fun applyPreviewingResult(asNewLayer: Boolean) {
        val result = _uiState.value.previewingResult ?: return
        val bmp = _uiState.value.previewBitmapCache[result.id] ?: return
        canvasEngine.applyGeneratedResult(
            resultBitmap = bmp,
            asNewLayer = asNewLayer,
            isOutpaint = result.isResizedResult,
            label = "${result.mode.label} (${result.styleName.take(16)})"
        )
        _uiState.value = _uiState.value.copy(
            previewingResultId = null,
            unappliedResultIds = emptySet(),
            statusBanner = if (asNewLayer) "Applied as new layer" else "Replaced active layer"
        )
    }

    fun discardResult(resultId: String) {
        val updatedResults = _uiState.value.results.filterNot { it.id == resultId }
        val updatedCache = _uiState.value.previewBitmapCache.toMutableMap().apply { remove(resultId) }
        val newPreview = if (_uiState.value.previewingResultId == resultId) null else _uiState.value.previewingResultId
        _uiState.value = _uiState.value.copy(
            results = updatedResults,
            previewBitmapCache = updatedCache,
            previewingResultId = newPreview,
            unappliedResultIds = _uiState.value.unappliedResultIds - resultId
        )
    }

    // --- Server Management ---

    fun connectToServer(profile: ServerProfile) {
        viewModelScope.launch {
            settingsRepo.setActiveServer(profile.id)
            backend.connect(profile)
        }
    }

    fun refreshServerDiagnostics() {
        viewModelScope.launch {
            backend.refreshDiagnostics()
        }
    }

    fun saveServerProfile(profile: ServerProfile, setActive: Boolean = true) {
        viewModelScope.launch {
            val current = _uiState.value.settings.servers.toMutableList()
            val idx = current.indexOfFirst { it.id == profile.id }
            if (idx >= 0) current[idx] = profile else current.add(profile)
            val activeId = if (setActive) profile.id else _uiState.value.settings.activeServerId
            settingsRepo.saveServers(current, activeId)
            if (setActive) {
                backend.connect(profile)
            }
        }
    }

    fun deleteServerProfile(profileId: String) {
        viewModelScope.launch {
            val remaining = _uiState.value.settings.servers.filterNot { it.id == profileId }
            val nextList = remaining.ifEmpty { listOf(AppSettings.defaultServer()) }
            val nextActive = if (_uiState.value.settings.activeServerId == profileId) {
                nextList.first().id
            } else {
                _uiState.value.settings.activeServerId
            }
            settingsRepo.saveServers(nextList, nextActive)
            nextList.firstOrNull { it.id == nextActive }?.let { backend.connect(it) }
        }
    }

    fun setThemePreference(theme: ThemePreference) {
        viewModelScope.launch {
            settingsRepo.setThemePreference(theme)
        }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setKeepScreenOn(enabled)
        }
    }

    fun setAutoSaveEnabled(enabled: Boolean) {
        dirtyTracker.setAutoSaveEnabled(enabled)
        syncDirtyUiState()
        viewModelScope.launch {
            settingsRepo.setAutoSaveEnabled(enabled)
        }
        if (enabled && dirtyTracker.needsAutoSave) {
            scheduleDebouncedAutoSave()
        } else if (!enabled) {
            autoSaveDebounceJob?.cancel()
        }
    }

    // --- ComfyUI-Manager Installs ---

    fun installModelOnServer(spec: ModelDownloadSpec) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(installStatusMessage = "Requesting download for ${spec.filename}...")
            when (val res = backend.installModel(spec)) {
                is InstallResult.Started -> {
                    _uiState.value = _uiState.value.copy(
                        installStatusMessage = res.message,
                        pendingFallbackGuidance = null,
                        pendingFallbackCommands = null
                    )
                    startDownloadPolling()
                }
                is InstallResult.Queued -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = res.message,
                    pendingFallbackGuidance = null,
                    pendingFallbackCommands = null
                )
                is InstallResult.Forbidden -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = "Permission denied (HTTP 403)",
                    pendingFallbackGuidance = res.guidance,
                    pendingFallbackCommands = org.canvasui.app.backend.ComfyManagerClient.buildModelFallbackCommands(listOf(spec))
                )
                is InstallResult.Unavailable -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = res.reason,
                    pendingFallbackGuidance = res.reason,
                    pendingFallbackCommands = org.canvasui.app.backend.ComfyManagerClient.buildModelFallbackCommands(listOf(spec))
                )
                is InstallResult.Failed -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = "Download failed: ${res.error}",
                    pendingFallbackCommands = org.canvasui.app.backend.ComfyManagerClient.buildModelFallbackCommands(listOf(spec))
                )
            }
        }
    }

    fun installCustomNodeOnServer(node: RequiredCustomNode) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(installStatusMessage = "Requesting install for ${node.name}...")
            when (val res = backend.installCustomNode(node)) {
                is InstallResult.Started -> {
                    _uiState.value = _uiState.value.copy(
                        installStatusMessage = res.message,
                        pendingFallbackGuidance = null,
                        pendingFallbackCommands = null
                    )
                    startDownloadPolling()
                }
                is InstallResult.Queued -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = res.message,
                    pendingFallbackGuidance = null,
                    pendingFallbackCommands = null
                )
                is InstallResult.Forbidden -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = "Permission denied (HTTP 403)",
                    pendingFallbackGuidance = res.guidance,
                    pendingFallbackCommands = org.canvasui.app.backend.ComfyManagerClient.buildCustomNodeFallbackCommands(listOf(node))
                )
                is InstallResult.Unavailable -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = res.reason,
                    pendingFallbackGuidance = res.reason,
                    pendingFallbackCommands = org.canvasui.app.backend.ComfyManagerClient.buildCustomNodeFallbackCommands(listOf(node))
                )
                is InstallResult.Failed -> _uiState.value = _uiState.value.copy(
                    installStatusMessage = "Install failed: ${res.error}",
                    pendingFallbackCommands = org.canvasui.app.backend.ComfyManagerClient.buildCustomNodeFallbackCommands(listOf(node))
                )
            }
        }
    }

    fun cancelServerDownload(jobId: String) {
        viewModelScope.launch {
            backend.cancelServerDownload(jobId)
            val jobs = backend.fetchServerDownloads()
            _uiState.value = _uiState.value.copy(serverDownloads = jobs)
        }
    }

    private fun startDownloadPolling() {
        if (downloadPollJob?.isActive == true) return
        downloadPollJob = viewModelScope.launch {
            var completedCount = _uiState.value.serverDownloads.count { it.status == "completed" }
            while (true) {
                val jobs = backend.fetchServerDownloads()
                _uiState.value = _uiState.value.copy(serverDownloads = jobs)
                val nowCompleted = jobs.count { it.status == "completed" }
                if (nowCompleted > completedCount) {
                    completedCount = nowCompleted
                    backend.refreshDiagnostics()
                }
                val anyActive = jobs.any { it.status == "queued" || it.status == "downloading" }
                if (!anyActive) break
                delay(1000L)
            }
        }
    }

    // --- Style CRUD & Import/Export ---

    fun saveUserStyle(style: StylePreset) {
        viewModelScope.launch {
            val saved = styleRepo.saveUserStyle(style)
            selectStyle(saved)
            _uiState.value = _uiState.value.copy(statusBanner = "Saved style '${saved.name}'")
        }
    }

    fun deleteUserStyle(style: StylePreset) {
        viewModelScope.launch {
            styleRepo.deleteUserStyle(style)
            _uiState.value = _uiState.value.copy(statusBanner = "Deleted style '${style.name}'")
        }
    }

    fun importStyleFromUri(uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val raw = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }
            if (raw.isNullOrBlank()) {
                _uiState.value = _uiState.value.copy(statusBanner = "Could not read style file.")
                return@launch
            }
            runCatching { styleRepo.importStyleJson(raw, uri.lastPathSegment) }
                .onSuccess { imported ->
                    selectStyle(imported)
                    _uiState.value = _uiState.value.copy(statusBanner = "Imported style '${imported.name}'")
                }
                .onFailure { err ->
                    _uiState.value = _uiState.value.copy(statusBanner = "Invalid style JSON: ${err.message}")
                }
        }
    }

    fun exportStyleToUri(style: StylePreset, uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val encoded = styleRepo.exportStyleJson(style)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(encoded)
                    }
                    true
                }.getOrDefault(false)
            }
            _uiState.value = _uiState.value.copy(
                statusBanner = if (ok) "Exported '${style.name}.json'" else "Failed to export style"
            )
        }
    }

    fun importCustomWorkflowFromUri(uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val raw = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }
            if (raw.isNullOrBlank()) {
                _uiState.value = _uiState.value.copy(statusBanner = "Could not read workflow file.")
                return@launch
            }
            val inspection = CustomWorkflowEngine.inspect(raw)
            if (!inspection.isValid) {
                _uiState.value = _uiState.value.copy(statusBanner = inspection.error ?: "Invalid ComfyUI API workflow JSON.")
                return@launch
            }
            val displayName = resolveDisplayName(context, uri).removeSuffix(".json").ifBlank { "Custom Workflow" }
            val style = StylePreset(
                name = displayName,
                checkpoints = emptyList(),
                stylePrompt = "",
                negativePrompt = "",
                customWorkflowJson = raw,
                isBuiltIn = false
            )
            val saved = styleRepo.saveUserStyle(style)
            selectStyle(saved)
            _uiState.value = _uiState.value.copy(
                statusBanner = "Imported workflow '${saved.name}' (${inspection.nodeCount} nodes)"
            )
        }
    }

    fun exportOraToUri(uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val snapshot = canvasEngine.capturePersistableSnapshot()
            val metadata = currentGenerationMetadata()
            val ok = try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        OpenRasterCodec.exportOra(snapshot.state, snapshot.compositeBitmap, out, metadata)
                    } ?: false
                }
            } finally {
                snapshot.recycle()
            }
            if (ok) {
                dirtyTracker.onExplicitSaveOrExport(snapshot.state.projectId, snapshot.state.contentVersion)
                if (_uiState.value.settings.autoSaveEnabled) {
                    saveActiveProjectSuspending(showBanner = false)
                } else {
                    syncDirtyUiState()
                }
            }
            _uiState.value = _uiState.value.copy(
                statusBanner = if (ok) "Exported Krita .ora project" else "Failed to export .ora file"
            )
        }
    }

    fun importOraFromUri(uri: Uri) {
        skipInitialRestore = true
        viewModelScope.launch {
            val context = getApplication<Application>()
            val fallbackName = resolveDisplayName(context, uri)
            val imported = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    OpenRasterCodec.importOra(input, fallbackName)
                }
            }
            if (imported == null || imported.layersBottomToTop.isEmpty()) {
                _uiState.value = _uiState.value.copy(statusBanner = "Could not import .ora file.")
                return@launch
            }
            if (dirtyTracker.hasUnsavedChanges && _uiState.value.settings.autoSaveEnabled) {
                saveActiveProjectSuspending(showBanner = false)
            }
            autoSaveDebounceJob?.cancel()
            isRestoringOrSwitching = true
            try {
                canvasEngine.loadProject(
                    projectId = java.util.UUID.randomUUID().toString(),
                    projectName = imported.name,
                    width = imported.width,
                    height = imported.height,
                    layers = imported.layersBottomToTop,
                    activeLayerId = imported.layersBottomToTop.last().id,
                    maskBitmap = imported.maskBitmap,
                    hasActiveMask = imported.hasActiveMask
                )
            } finally {
                isRestoringOrSwitching = false
            }
            val meta = imported.metadata?.takeIf { it.hasContent }
            if (meta != null) {
                applyGenerationMetadata(meta, showBanner = false)
                _uiState.value = _uiState.value.copy(
                    currentImageMetadata = meta,
                    currentImageMetadataSource = imported.name
                )
            } else {
                val cur = _uiState.value
                _uiState.value = cur.copy(
                    prompt = "",
                    useCustomNegative = false,
                    negativePrompt = cur.activeStyle?.negativePrompt.orEmpty(),
                    controlLayers = emptyList(),
                    currentImageMetadata = null,
                    currentImageMetadataSource = null
                )
            }
            _uiState.value = _uiState.value.copy(
                destination = AppDestination.WORKSPACE,
                previewingResultId = null,
                unappliedResultIds = emptySet(),
                statusBanner = "Opened '${imported.name}' (${imported.layersBottomToTop.size} layers)"
            )
            saveActiveProjectSuspending(showBanner = false)
        }
    }

    // --- Generation Metadata & Prompt Recovery ---

    fun currentGenerationMetadata(): GenerationMetadata {
        val state = _uiState.value
        val cState = canvasEngine.state.value
        val style = state.activeStyle
        val readiness = style?.let { evaluateStyleReadiness(it) }
        val samplerPreset = style?.let { styleRepo.resolveSampler(it.sampler) }
        return GenerationMetadata(
            prompt = state.prompt,
            negativePrompt = if (state.useCustomNegative) state.negativePrompt else style?.negativePrompt.orEmpty(),
            styleId = style?.id,
            styleName = style?.name.orEmpty(),
            modelFilename = readiness?.matchedModel?.filename.orEmpty(),
            architecture = readiness?.resolvedArch?.key.orEmpty(),
            workMode = state.workMode.name,
            editSubMode = state.editSubMode.name,
            strength = state.strength,
            seed = state.seed,
            steps = style?.samplerSteps ?: 20,
            cfgScale = style?.cfgScale ?: 7.0f,
            sampler = samplerPreset?.sampler.orEmpty(),
            scheduler = samplerPreset?.scheduler.orEmpty(),
            width = cState.width,
            height = cState.height,
            batchSize = state.batchSize
        )
    }

    fun applyGenerationMetadata(
        metadata: GenerationMetadata,
        options: MetadataApplyOptions = MetadataApplyOptions(),
        showBanner: Boolean = true
    ) {
        val current = _uiState.value
        val matchedStyle = if (options.applyStyle) {
            current.styles.firstOrNull { !metadata.styleId.isNullOrBlank() && it.id == metadata.styleId }
                ?: current.styles.firstOrNull { metadata.styleName.isNotBlank() && it.name.equals(metadata.styleName, ignoreCase = true) }
                ?: current.styles.firstOrNull { style ->
                    metadata.modelFilename.isNotBlank() && style.checkpoints.any { cp ->
                        cp.equals(metadata.modelFilename, ignoreCase = true) ||
                            metadata.modelFilename.contains(cp.substringBeforeLast('.'), ignoreCase = true)
                    }
                }
        } else null
        val parsedWorkMode = if (options.applyModeAndStrength) {
            runCatching { WorkMode.valueOf(metadata.workMode) }.getOrNull() ?: current.workMode
        } else current.workMode
        val parsedEditSub = if (options.applyModeAndStrength) {
            runCatching { EditSubMode.valueOf(metadata.editSubMode) }.getOrNull() ?: current.editSubMode
        } else current.editSubMode

        val nextPrompt = if (options.applyPrompt) metadata.prompt else current.prompt
        val nextNegative = if (options.applyNegativePrompt) {
            metadata.negativePrompt.ifBlank { matchedStyle?.negativePrompt ?: current.negativePrompt }
        } else current.negativePrompt
        val nextUseCustomNeg = if (options.applyNegativePrompt) {
            metadata.negativePrompt.isNotBlank()
        } else current.useCustomNegative
        val nextStyleId = if (options.applyStyle) (matchedStyle?.id ?: current.activeStyleId) else current.activeStyleId
        val nextStrength = if (options.applyModeAndStrength) metadata.strength.coerceIn(0.05f, 1.0f) else current.strength
        val nextSeed = if (options.applySeed && metadata.seed > 0L) metadata.seed else current.seed
        val nextLockSeed = if (options.applySeed && metadata.seed > 0L) true else current.lockSeed
        val nextBatch = if (options.applyModeAndStrength) {
            metadata.batchSize.coerceIn(1, BatchChunkPlanner.MAX_TOTAL_IMAGES)
        } else current.batchSize

        _uiState.value = current.copy(
            prompt = nextPrompt,
            negativePrompt = nextNegative,
            useCustomNegative = nextUseCustomNeg,
            activeStyleId = nextStyleId,
            workMode = parsedWorkMode,
            editSubMode = parsedEditSub,
            strength = nextStrength,
            seed = nextSeed,
            lockSeed = nextLockSeed,
            batchSize = nextBatch,
            inspectedMetadata = null,
            statusBanner = if (showBanner) {
                val seedNote = if (options.applySeed && metadata.seed > 0L) " (seed ${metadata.seed})" else ""
                "Recovered selected metadata$seedNote"
            } else current.statusBanner
        )
    }

    fun loadMetadataFromUri(uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val displayName = resolveDisplayName(context, uri)
            val detailed = ImageIoHelper.readGenerationMetadataDetailed(context, uri)
            _uiState.value = _uiState.value.copy(
                inspectedMetadata = MetadataInspectionState(
                    sourceLabel = displayName,
                    formatLabel = detailed?.sourceFormat.orEmpty(),
                    metadata = detailed?.metadata?.takeIf { it.hasContent },
                    emptyReason = if (detailed == null || !detailed.metadata.hasContent) {
                        "No CanvasUI, ComfyUI, or Automatic1111 generation metadata was found in '$displayName'."
                    } else null
                )
            )
        }
    }

    fun inspectResultMetadata(resultId: String) {
        val res = _uiState.value.results.firstOrNull { it.id == resultId } ?: return
        val meta = res.metadata ?: GenerationMetadata(
            prompt = res.prompt,
            styleName = res.styleName,
            workMode = res.mode.name,
            seed = res.seed
        )
        _uiState.value = _uiState.value.copy(
            inspectedMetadata = MetadataInspectionState(
                sourceLabel = "${res.mode.label} • ${res.styleName}",
                formatLabel = "Generated Result",
                metadata = meta
            )
        )
    }

    fun inspectCurrentCanvasMetadata() {
        val cur = _uiState.value
        val imgMeta = cur.currentImageMetadata?.takeIf { it.hasContent }
        if (imgMeta != null) {
            _uiState.value = cur.copy(
                inspectedMetadata = MetadataInspectionState(
                    sourceLabel = cur.currentImageMetadataSource ?: canvasEngine.state.value.projectName,
                    formatLabel = "Opened Image",
                    metadata = imgMeta
                )
            )
        } else {
            val meta = currentGenerationMetadata()
            _uiState.value = cur.copy(
                inspectedMetadata = MetadataInspectionState(
                    sourceLabel = canvasEngine.state.value.projectName,
                    formatLabel = "Current Canvas",
                    metadata = meta.takeIf { it.hasContent },
                    emptyReason = if (!meta.hasContent) "No prompt or generation metadata on the current canvas yet." else null
                )
            )
        }
    }

    fun dismissMetadataInspector() {
        _uiState.value = _uiState.value.copy(inspectedMetadata = null)
    }

    fun applyResultMetadata(resultId: String) {
        inspectResultMetadata(resultId)
    }

    fun clearPromptHistory() {
        viewModelScope.launch {
            settingsRepo.clearPromptHistory()
            _uiState.value = _uiState.value.copy(statusBanner = "Cleared prompt history")
        }
    }

    // --- Projects & Auto-Save / Exit Lifecycle ---

    private fun syncDirtyUiState() {
        val current = _uiState.value
        val dirty = dirtyTracker.hasUnsavedChanges
        val status = dirtyTracker.autoSaveStatus
        if (current.hasUnsavedChanges != dirty || current.autoSaveStatus != status) {
            _uiState.value = current.copy(
                hasUnsavedChanges = dirty,
                autoSaveStatus = status
            )
        }
    }

    private fun scheduleDebouncedAutoSave() {
        autoSaveDebounceJob?.cancel()
        if (suppressAutoSave) return
        if (dirtyTracker.shouldClearAutoSaveDraft) {
            viewModelScope.launch {
                withContext(NonCancellable) {
                    projectRepo.clearAutoSaveDraft()
                }
                dirtyTracker.onAutoSaveCleared()
                syncDirtyUiState()
            }
            return
        }
        if (!_uiState.value.settings.autoSaveEnabled || !dirtyTracker.needsAutoSave) return
        autoSaveDebounceJob = viewModelScope.launch {
            delay(1500L)
            while (canvasEngine.isStrokeInProgress) {
                delay(250L)
            }
            performAutoSaveDraft()
        }
    }

    private suspend fun performAutoSaveDraft() {
        if (suppressAutoSave || !_uiState.value.settings.autoSaveEnabled || !dirtyTracker.needsAutoSave) return
        val snapshot = canvasEngine.capturePersistableSnapshot()
        val projectId = snapshot.state.projectId
        val version = snapshot.state.contentVersion
        dirtyTracker.onAutoSaveStarted()
        syncDirtyUiState()
        val ok = try {
            withContext(NonCancellable) {
                projectRepo.saveAutoSaveDraft(snapshot.state, snapshot.compositeBitmap, currentGenerationMetadata())
            }
            true
        } catch (t: Throwable) {
            Log.e("CanvasUI", "Auto-save draft failed: ${t.message}", t)
            false
        } finally {
            snapshot.recycle()
        }
        if (ok) {
            dirtyTracker.onAutoSaveCompleted(projectId, version)
        } else {
            dirtyTracker.onAutoSaveFailed()
        }
        syncDirtyUiState()
    }

    fun onCanvasInteractionEnded() {
        if (autoSaveDebounceJob?.isActive != true &&
            _uiState.value.settings.autoSaveEnabled &&
            dirtyTracker.needsAutoSave
        ) {
            scheduleDebouncedAutoSave()
        }
    }

    fun flushAutoSaveOnBackground() {
        if (suppressAutoSave || !_uiState.value.settings.autoSaveEnabled || !dirtyTracker.needsAutoSave) return
        autoSaveDebounceJob?.cancel()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            performAutoSaveDraft()
        }
    }

    fun saveActiveProject(showBanner: Boolean = true): Job = viewModelScope.launch {
        saveActiveProjectSuspending(showBanner)
    }

    private suspend fun saveActiveProjectSuspending(showBanner: Boolean) {
        autoSaveDebounceJob?.cancel()
        val snapshot = canvasEngine.capturePersistableSnapshot()
        val projectId = snapshot.state.projectId
        val projectName = snapshot.state.projectName
        val version = snapshot.state.contentVersion
        dirtyTracker.onAutoSaveStarted()
        syncDirtyUiState()
        val savedProjects = try {
            withContext(NonCancellable) {
                projectRepo.saveProject(snapshot.state, snapshot.compositeBitmap, currentGenerationMetadata())
                projectRepo.clearAutoSaveDraft()
                settingsRepo.setLastActiveProjectId(projectId)
                projectRepo.listProjects()
            }
        } catch (t: Throwable) {
            Log.e("CanvasUI", "Save project failed: ${t.message}", t)
            dirtyTracker.onAutoSaveFailed()
            syncDirtyUiState()
            if (showBanner) {
                _uiState.value = _uiState.value.copy(statusBanner = "Failed to save project")
            }
            return
        } finally {
            snapshot.recycle()
        }
        dirtyTracker.onExplicitSaveOrExport(projectId, version)
        _uiState.value = _uiState.value.copy(
            savedProjects = savedProjects,
            hasUnsavedChanges = dirtyTracker.hasUnsavedChanges,
            autoSaveStatus = dirtyTracker.autoSaveStatus,
            statusBanner = if (showBanner) "Saved '$projectName'" else _uiState.value.statusBanner
        )
    }

    fun saveAndExit(onFinished: () -> Unit) {
        suppressAutoSave = true
        _uiState.value = _uiState.value.copy(isSavingForExit = true)
        viewModelScope.launch {
            autoSaveDebounceJob?.cancel()
            val activeJob = _uiState.value.activeJob
            if (activeJob != null) {
                runCatching { backend.cancelJob(activeJob.localId, activeJob.promptId) }
            }
            saveActiveProjectSuspending(showBanner = false)
            _uiState.value = _uiState.value.copy(isSavingForExit = false)
            onFinished()
        }
    }

    fun discardAndExit(onFinished: () -> Unit) {
        suppressAutoSave = true
        _uiState.value = _uiState.value.copy(isSavingForExit = true)
        viewModelScope.launch {
            autoSaveDebounceJob?.cancel()
            val activeJob = _uiState.value.activeJob
            if (activeJob != null) {
                runCatching { backend.cancelJob(activeJob.localId, activeJob.promptId) }
            }
            withContext(NonCancellable) {
                projectRepo.clearAutoSaveDraft()
            }
            _uiState.value = _uiState.value.copy(isSavingForExit = false)
            onFinished()
        }
    }

    fun refreshProjectsList() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(savedProjects = projectRepo.listProjects())
        }
    }

    fun createNewCanvas(
        width: Int,
        height: Int,
        name: String,
        backgroundColorArgb: Int = android.graphics.Color.WHITE
    ) {
        skipInitialRestore = true
        viewModelScope.launch {
            if (dirtyTracker.hasUnsavedChanges && _uiState.value.settings.autoSaveEnabled) {
                saveActiveProjectSuspending(showBanner = false)
            }
            autoSaveDebounceJob?.cancel()
            isRestoringOrSwitching = true
            try {
                canvasEngine.newCanvas(width, height, name, backgroundColorArgb)
            } finally {
                isRestoringOrSwitching = false
            }
            val newId = canvasEngine.state.value.projectId
            dirtyTracker.resetClean(newId, 0L, isSavedProject = false)
            withContext(NonCancellable) {
                projectRepo.clearAutoSaveDraft()
                settingsRepo.setLastActiveProjectId(null)
            }
            val cur = _uiState.value
            _uiState.value = cur.copy(
                prompt = "",
                useCustomNegative = false,
                negativePrompt = cur.activeStyle?.negativePrompt.orEmpty(),
                controlLayers = emptyList(),
                currentImageMetadata = null,
                currentImageMetadataSource = null,
                previewingResultId = null,
                unappliedResultIds = emptySet(),
                destination = AppDestination.WORKSPACE,
                hasUnsavedChanges = dirtyTracker.hasUnsavedChanges,
                autoSaveStatus = dirtyTracker.autoSaveStatus,
                statusBanner = "Created ${width}×${height} canvas"
            )
        }
    }

    fun openProject(projectId: String) {
        skipInitialRestore = true
        viewModelScope.launch {
            if (dirtyTracker.hasUnsavedChanges && _uiState.value.settings.autoSaveEnabled) {
                saveActiveProjectSuspending(showBanner = false)
            }
            autoSaveDebounceJob?.cancel()
            isRestoringOrSwitching = true
            val loadedMeta = try {
                projectRepo.loadProjectMetaInto(projectId, canvasEngine)
            } finally {
                isRestoringOrSwitching = false
            }
            val ok = loadedMeta != null
            if (ok) {
                dirtyTracker.resetClean(projectId, 0L, isSavedProject = true)
                val loadedGenMeta = loadedMeta?.generationMetadata?.takeIf { it.hasContent }
                if (loadedGenMeta != null) {
                    applyGenerationMetadata(loadedGenMeta, showBanner = false)
                    _uiState.value = _uiState.value.copy(
                        currentImageMetadata = loadedGenMeta,
                        currentImageMetadataSource = loadedMeta.name
                    )
                } else {
                    val cur = _uiState.value
                    _uiState.value = cur.copy(
                        prompt = "",
                        useCustomNegative = false,
                        negativePrompt = cur.activeStyle?.negativePrompt.orEmpty(),
                        controlLayers = emptyList(),
                        currentImageMetadata = null,
                        currentImageMetadataSource = null
                    )
                }
                withContext(NonCancellable) {
                    projectRepo.clearAutoSaveDraft()
                    settingsRepo.setLastActiveProjectId(projectId)
                }
            }
            _uiState.value = _uiState.value.copy(
                destination = if (ok) AppDestination.WORKSPACE else _uiState.value.destination,
                previewingResultId = null,
                unappliedResultIds = emptySet(),
                hasUnsavedChanges = dirtyTracker.hasUnsavedChanges,
                autoSaveStatus = dirtyTracker.autoSaveStatus,
                statusBanner = if (ok) "Opened project" else "Failed to open project"
            )
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            projectRepo.deleteProject(projectId)
            if (_uiState.value.settings.lastActiveProjectId == projectId) {
                settingsRepo.setLastActiveProjectId(null)
            }
            if (canvasEngine.state.value.projectId == projectId) {
                dirtyTracker.markCurrentProjectDeleted()
                syncDirtyUiState()
            }
            refreshProjectsList()
        }
    }

    fun importImageUri(uri: Uri, asNewLayer: Boolean) {
        stageImageImport(uri, asNewLayer)
    }

    fun stageImageImport(uri: Uri, asNewLayer: Boolean) {
        if (!asNewLayer) {
            skipInitialRestore = true
        }
        viewModelScope.launch {
            val context = getApplication<Application>()
            val meta = ImageIoHelper.inspectUriMetadata(context, uri)
            val preview = ImageIoHelper.decodePreview(context, uri, maxEdge = 1600)
            val detectedMeta = ImageIoHelper.readGenerationMetadata(context, uri)
            if (meta == null || preview == null) {
                preview?.recycle()
                _uiState.value = _uiState.value.copy(statusBanner = "Could not load selected image.")
                return@launch
            }
            val displayName = resolveDisplayName(context, uri)
            val previousPreview = _uiState.value.pendingImport?.previewBitmap
            if (previousPreview != null && previousPreview !== preview && !previousPreview.isRecycled) {
                previousPreview.recycle()
            }
            _uiState.value = _uiState.value.copy(
                pendingImport = PendingImageImport(
                    uri = uri,
                    displayName = displayName,
                    originalWidth = meta.width,
                    originalHeight = meta.height,
                    previewBitmap = preview,
                    asNewLayer = asNewLayer,
                    detectedMetadata = detectedMeta
                ),
                destination = AppDestination.IMPORT_IMAGE
            )
        }
    }

    fun confirmImageImport(
        crop: NormalizedCropRect,
        targetWidth: Int?,
        targetHeight: Int?,
        applyMetadata: Boolean = false
    ) {
        val pending = _uiState.value.pendingImport ?: return
        viewModelScope.launch {
            val context = getApplication<Application>()
            val bmp = ImageIoHelper.decodeCropAndScale(
                context = context,
                uri = pending.uri,
                crop = crop,
                targetWidth = targetWidth,
                targetHeight = targetHeight
            )
            if (bmp == null) {
                _uiState.value = _uiState.value.copy(statusBanner = "Failed to decode image for import.")
                return@launch
            }
            val outW = bmp.width
            val outH = bmp.height
            if (pending.asNewLayer) {
                canvasEngine.addLayer(name = pending.displayName, type = LayerType.IMAGE, bitmap = bmp)
            } else {
                skipInitialRestore = true
                if (dirtyTracker.hasUnsavedChanges && _uiState.value.settings.autoSaveEnabled) {
                    saveActiveProjectSuspending(showBanner = false)
                }
                autoSaveDebounceJob?.cancel()
                isRestoringOrSwitching = true
                try {
                    canvasEngine.openImageAsProject(bmp, name = pending.displayName)
                } finally {
                    isRestoringOrSwitching = false
                }
            }
            bmp.recycle()
            if (!pending.previewBitmap.isRecycled) {
                pending.previewBitmap.recycle()
            }
            val nextMode = if (!pending.asNewLayer && _uiState.value.workMode == WorkMode.GENERATE) {
                WorkMode.EDIT
            } else {
                _uiState.value.workMode
            }
            if (!pending.asNewLayer) {
                val detected = pending.detectedMetadata?.takeIf { it.hasContent }
                if (applyMetadata && detected != null) {
                    applyGenerationMetadata(detected, showBanner = false)
                } else {
                    val cur = _uiState.value
                    _uiState.value = cur.copy(
                        prompt = "",
                        useCustomNegative = false,
                        negativePrompt = cur.activeStyle?.negativePrompt.orEmpty(),
                        controlLayers = emptyList()
                    )
                }
                _uiState.value = _uiState.value.copy(
                    currentImageMetadata = detected,
                    currentImageMetadataSource = if (detected != null) pending.displayName else null
                )
            } else if (applyMetadata) {
                pending.detectedMetadata?.let { gm ->
                    if (gm.hasContent) applyGenerationMetadata(gm, showBanner = false)
                }
            }
            _uiState.value = _uiState.value.copy(
                pendingImport = null,
                destination = AppDestination.WORKSPACE,
                previewingResultId = null,
                unappliedResultIds = if (pending.asNewLayer) _uiState.value.unappliedResultIds else emptySet(),
                workMode = nextMode,
                statusBanner = if (pending.asNewLayer) {
                    "Imported layer (${outW}×${outH})"
                } else {
                    "Opened ${outW}×${outH}"
                }
            )
            if (!pending.asNewLayer) {
                saveActiveProjectSuspending(showBanner = false)
            }
        }
    }

    fun importPendingFullResolution(applyMetadata: Boolean = false) {
        confirmImageImport(NormalizedCropRect(), targetWidth = null, targetHeight = null, applyMetadata = applyMetadata)
    }

    fun cancelImageImport() {
        val prev = _uiState.value.pendingImport
        if (prev != null && !prev.previewBitmap.isRecycled) {
            prev.previewBitmap.recycle()
        }
        _uiState.value = _uiState.value.copy(
            pendingImport = null,
            destination = AppDestination.WORKSPACE
        )
    }

    private fun resolveDisplayName(context: Application, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Imported Image"
    }

    fun exportCanvasToUri(uri: Uri, format: ExportFormat) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val snapshot = canvasEngine.capturePersistableSnapshot()
            val metadata = currentGenerationMetadata()
            val ok = try {
                ImageIoHelper.writeToUri(context, snapshot.compositeBitmap, uri, format, metadata)
            } finally {
                snapshot.recycle()
            }
            if (ok) {
                dirtyTracker.onExplicitSaveOrExport(snapshot.state.projectId, snapshot.state.contentVersion)
                if (_uiState.value.settings.autoSaveEnabled) {
                    saveActiveProjectSuspending(showBanner = false)
                } else {
                    syncDirtyUiState()
                }
            }
            _uiState.value = _uiState.value.copy(
                statusBanner = if (ok) "Exported ${format.label}" else "Export failed"
            )
        }
    }

    fun shareCurrentCanvas(onIntentReady: (Intent) -> Unit) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val snapshot = canvasEngine.capturePersistableSnapshot()
            val metadata = currentGenerationMetadata()
            val intent = try {
                ImageIoHelper.createShareIntent(
                    context = context,
                    bitmap = snapshot.compositeBitmap,
                    name = snapshot.state.projectName,
                    metadata = metadata
                )
            } finally {
                snapshot.recycle()
            }
            if (intent != null) {
                onIntentReady(intent)
            } else {
                _uiState.value = _uiState.value.copy(statusBanner = "Failed to prepare share image")
            }
        }
    }
}
