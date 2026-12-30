package com.daylight.camera.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daylight.camera.R
import com.daylight.camera.camera.CapturedFrame
import com.daylight.camera.capture.CameraErrorMapper
import com.daylight.camera.capture.CaptureProcessor
import com.daylight.camera.capture.CaptureQueue
import com.daylight.camera.capture.DaylightCaptureProcessor
import com.daylight.camera.capture.MediaStoreSaver
import com.daylight.camera.data.AiPreferencesStore
import com.daylight.camera.data.CaptureWorkflow
import com.daylight.camera.data.LookStore
import com.daylight.camera.data.PhotosWorkflowStore
import com.daylight.camera.data.SaveFolder
import com.daylight.camera.data.SharedPreferencesAiPreferencesStore
import com.daylight.camera.data.SharedPreferencesLookStore
import com.daylight.camera.data.SharedPreferencesPhotosWorkflowStore
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.Look
import com.daylight.colorengine.ProcessingMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class QueuedCapture(
    val frame: CapturedFrame,
    val config: DaylightConfig,
    val saveFolder: SaveFolder,
    val handoffToGooglePhotos: Boolean,
    val processingMode: ProcessingMode,
    val geminiApiKey: String,
    val geminiModel: String,
)

class CameraViewModel(
    application: Application,
    private val mediaStoreSaver: MediaStoreSaver = MediaStoreSaver(application),
    private val captureProcessor: CaptureProcessor = DaylightCaptureProcessor(application, mediaStoreSaver),
    private val lookStore: LookStore = SharedPreferencesLookStore(application),
    private val workflowStore: PhotosWorkflowStore = SharedPreferencesPhotosWorkflowStore(application),
    private val aiPreferencesStore: AiPreferencesStore = SharedPreferencesAiPreferencesStore(application),
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        mediaStoreSaver = MediaStoreSaver(application),
        lookStore = SharedPreferencesLookStore(application),
        workflowStore = SharedPreferencesPhotosWorkflowStore(application),
        aiPreferencesStore = SharedPreferencesAiPreferencesStore(application),
    )

    private val _uiState = MutableStateFlow(
        CameraUiState(
            selectedLook = lookStore.load(),
            captureWorkflow = workflowStore.loadWorkflow(),
            saveFolder = workflowStore.loadSaveFolder(),
            processingMode = aiPreferencesStore.loadMode(),
            geminiApiKey = aiPreferencesStore.loadApiKey(),
            geminiModel = aiPreferencesStore.loadModel(),
            disabledRules57 = aiPreferencesStore.loadDisabledRules(),
        ),
    )
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val captureQueue = CaptureQueue<QueuedCapture>(
        scope = viewModelScope,
        workerDispatcher = workerDispatcher,
        maxQueued = 4,
        processor = { job ->
            val saved = captureProcessor.processAndSave(
                frame = job.frame,
                config = job.config,
                saveFolder = job.saveFolder,
                processingMode = job.processingMode,
                geminiApiKey = job.geminiApiKey,
                geminiModel = job.geminiModel,
            )
            var previousThumbnail: Bitmap? = null
            _uiState.update { current ->
                previousThumbnail = current.lastThumbnail
                current.copy(
                    lastPhotoUri = saved.contentUri,
                    lastThumbnail = saved.thumbnail,
                    lastReport = saved.report,
                    lastAiRecipe = saved.aiRecipe,
                    aiStrength = 1f,
                    lastAutoControls = saved.autoControls,
                    lastOriginalSidecarPath = saved.originalSidecarPath,
                    lastReportSidecarPath = saved.reportSidecarPath,
                    pendingPhotosHandoffUri = if (job.handoffToGooglePhotos) saved.contentUri else null,
                    errorMessageRes = null,
                    statusMessageText = saved.aiFallbackMessage,
                    statusMessageRes = if (saved.aiFallbackMessage == null && saved.report.usedAiDarkroom) {
                        R.string.status_ai_applied
                    } else {
                        null
                    },
                )
            }
            if (previousThumbnail != null && previousThumbnail !== saved.thumbnail) {
                previousThumbnail?.recycle()
            }
        },
        onFailure = { error ->
            val msgRes = CameraErrorMapper.mapCaptureOrSaveError(error, isSaveStage = true)
            _uiState.update { CameraStateReducer.onError(it, msgRes) }
        },
    )

    init {
        viewModelScope.launch {
            captureQueue.pendingCount.collect { count ->
                _uiState.update { it.copy(pendingCaptures = count) }
            }
        }
    }

    fun onCameraBound(
        canSwitchCamera: Boolean,
        hasFlashUnit: Boolean = true,
        minZoomRatio: Float = 1f,
        maxZoomRatio: Float = 1f,
    ) {
        _uiState.update {
            CameraStateReducer.onCameraBound(
                state = it,
                canSwitch = canSwitchCamera,
                hasFlashUnit = hasFlashUnit,
                minZoomRatio = minZoomRatio,
                maxZoomRatio = maxZoomRatio,
            )
        }
    }

    fun onCycleFlash() {
        _uiState.update { CameraStateReducer.cycleFlash(it) }
    }

    fun onZoomRatioChanged(ratio: Float) {
        _uiState.update { CameraStateReducer.updateZoom(it, ratio) }
    }

    fun onFocusTapped(normalizedX: Float, normalizedY: Float) {
        _uiState.update {
            CameraStateReducer.onFocusTapped(it, normalizedX, normalizedY, System.nanoTime())
        }
    }

    fun onClearFocusReticle() {
        _uiState.update { CameraStateReducer.clearFocusReticle(it) }
    }

    fun onCameraBindFailed(error: Throwable? = null) {
        val msgRes = if (error != null) {
            CameraErrorMapper.mapBindError(error)
        } else {
            R.string.error_camera_unavailable
        }
        _uiState.update { CameraStateReducer.onError(it, msgRes) }
    }

    fun onShutterPressed(captureAction: suspend () -> CapturedFrame) {
        val snapshot = _uiState.value
        val configSnapshot = snapshot.toEngineConfig().copy(aiRecipe = null)
        val folderSnapshot = snapshot.saveFolder
        val handoffSnapshot = snapshot.captureWorkflow == CaptureWorkflow.GOOGLE_PHOTOS_EDIT
        val modeSnapshot = snapshot.processingMode
        val keySnapshot = snapshot.geminiApiKey
        val modelSnapshot = snapshot.geminiModel

        _uiState.update {
            CameraStateReducer.onShutterTriggered(it, System.nanoTime())
        }
        viewModelScope.launch {
            runCatching { captureAction() }
                .onSuccess { frame ->
                    val queued = captureQueue.enqueue(
                        QueuedCapture(
                            frame = frame,
                            config = configSnapshot,
                            saveFolder = folderSnapshot,
                            handoffToGooglePhotos = handoffSnapshot,
                            processingMode = modeSnapshot,
                            geminiApiKey = keySnapshot,
                            geminiModel = modelSnapshot,
                        ),
                    )
                    if (!queued) {
                        _uiState.update { CameraStateReducer.onError(it, R.string.error_capture_failed) }
                    }
                }
                .onFailure { error ->
                    val msgRes = CameraErrorMapper.mapCaptureOrSaveError(error, isSaveStage = false)
                    _uiState.update { CameraStateReducer.onError(it, msgRes) }
                }
        }
    }

    fun onSelectProcessingMode(mode: ProcessingMode) {
        val current = _uiState.value
        if (mode == ProcessingMode.AI_DARKROOM && !current.hasGeminiApiKey) {
            _uiState.update { CameraStateReducer.selectProcessingMode(it, mode) }
            return
        }
        aiPreferencesStore.saveMode(mode)
        _uiState.update { CameraStateReducer.selectProcessingMode(it, mode) }
    }

    fun onOpenAiSetup() {
        _uiState.update { CameraStateReducer.openAiSetup(it) }
    }

    fun onCloseAiSetup() {
        _uiState.update { CameraStateReducer.closeAiSetup(it) }
    }

    fun onSaveAiSettings(apiKey: String, model: String) {
        val cleanKey = apiKey.trim()
        aiPreferencesStore.saveApiKey(cleanKey)
        aiPreferencesStore.saveModel(model)
        if (cleanKey.isNotEmpty()) {
            aiPreferencesStore.saveMode(ProcessingMode.AI_DARKROOM)
        } else {
            aiPreferencesStore.saveMode(ProcessingMode.RULES_57)
        }
        val wasInReview = _uiState.value.isReviewOpen && _uiState.value.lastPhotoUri != null
        _uiState.update { current ->
            val next = CameraStateReducer.saveAiSettings(current, cleanKey, model)
            if (cleanKey.isNotEmpty()) {
                CameraStateReducer.onStatus(next, R.string.status_ai_key_saved)
            } else {
                next
            }
        }
        // If user just pasted their key after tapping "AI" in Review, immediately apply live Gemini AI!
        if (cleanKey.isNotEmpty() && wasInReview) {
            onReprocessLastPhoto(
                targetMode = ProcessingMode.AI_DARKROOM,
                allowOfflinePreview = false,
                forceRefreshAi = true,
            )
        }
    }

    fun onClearAiKey() {
        aiPreferencesStore.saveApiKey("")
        aiPreferencesStore.saveMode(ProcessingMode.RULES_57)
        _uiState.update { CameraStateReducer.clearAiKey(it) }
    }

    fun onToggleRule57(ruleId: String) {
        _uiState.update { current ->
            val next = CameraStateReducer.toggleRule57(current, ruleId)
            aiPreferencesStore.saveDisabledRules(next.disabledRules57)
            next
        }
    }

    fun onSetAllRules57(enabled: Boolean) {
        _uiState.update { current ->
            val next = CameraStateReducer.setAllRules57(current, enabled)
            aiPreferencesStore.saveDisabledRules(next.disabledRules57)
            next
        }
    }

    fun onAiStrengthChanged(strength: Float) {
        _uiState.update { CameraStateReducer.updateAiStrength(it, strength) }
    }

    /**
     * Re-renders the last captured photo non-destructively from its original sidecar using either
     * All 57 Deterministic Rules or Gemini Helium Human Darkroom AI, then saves directly to
     * Google Photos (`DCIM/Camera`). If AI is requested without a saved key, opens AI Setup instead.
     */
    fun onReprocessLastPhoto(
        targetMode: ProcessingMode,
        allowOfflinePreview: Boolean = false,
        forceRefreshAi: Boolean = false,
        onDone: () -> Unit = {},
    ) {
        val snapshot = _uiState.value
        val fallbackUri = snapshot.lastPhotoUri ?: return
        if (snapshot.isReprocessing || snapshot.isSavingAdjustment || snapshot.isImportingPhoto) return

        // Always prompt for Gemini API key if user requested live AI without one!
        if (targetMode == ProcessingMode.AI_DARKROOM && !allowOfflinePreview && !snapshot.hasGeminiApiKey) {
            _uiState.update { CameraStateReducer.openAiSetup(it) }
            return
        }

        val willCallGemini = targetMode == ProcessingMode.AI_DARKROOM &&
            !allowOfflinePreview &&
            snapshot.hasGeminiApiKey &&
            (forceRefreshAi || snapshot.lastAiRecipe == null || snapshot.lastAiRecipe.isPreviewFallback)

        aiPreferencesStore.saveMode(targetMode)
        _uiState.update {
            it.copy(
                processingMode = targetMode,
                isReprocessing = true,
                reprocessingMessageRes = if (willCallGemini) R.string.review_asking_gemini else R.string.review_reprocessing,
                errorMessageRes = null,
                statusMessageRes = null,
                statusMessageText = null,
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(workerDispatcher) {
                    val existingRecipe = if (forceRefreshAi) null else snapshot.lastAiRecipe
                    val engineCfg = snapshot.toEngineConfig().copy(
                        enable57Rules = true,
                        aiRecipe = if (targetMode == ProcessingMode.AI_DARKROOM) existingRecipe else null,
                        aiStrength = snapshot.aiStrength,
                    )
                    captureProcessor.reprocessPhoto(
                        originalSidecarPath = snapshot.lastOriginalSidecarPath,
                        fallbackProcessedUri = fallbackUri,
                        config = engineCfg,
                        processingMode = targetMode,
                        geminiApiKey = snapshot.geminiApiKey,
                        geminiModel = snapshot.geminiModel,
                        existingAiRecipe = existingRecipe,
                        allowOfflinePreview = allowOfflinePreview,
                        saveFolder = snapshot.saveFolder,
                    )
                }
            }.onSuccess { saved ->
                var previousThumbnail: Bitmap? = null
                _uiState.update { current ->
                    previousThumbnail = current.lastThumbnail
                    current.copy(
                        isReprocessing = false,
                        reprocessingMessageRes = null,
                        lastPhotoUri = saved.contentUri,
                        lastThumbnail = saved.thumbnail,
                        lastReport = saved.report,
                        lastAiRecipe = saved.aiRecipe,
                        lastAutoControls = saved.autoControls,
                        lastOriginalSidecarPath = saved.originalSidecarPath,
                        lastReportSidecarPath = saved.reportSidecarPath,
                        statusMessageText = saved.aiFallbackMessage,
                        statusMessageRes = if (saved.aiFallbackMessage == null) {
                            if (saved.report.usedAiDarkroom) R.string.status_ai_applied else R.string.status_rules_applied
                        } else {
                            null
                        },
                    )
                }
                if (previousThumbnail != null && previousThumbnail !== saved.thumbnail) {
                    previousThumbnail?.recycle()
                }
                onDone()
            }.onFailure { error ->
                val msgRes = CameraErrorMapper.mapCaptureOrSaveError(error, isSaveStage = true)
                _uiState.update {
                    CameraStateReducer.onError(
                        it.copy(isReprocessing = false, reprocessingMessageRes = null),
                        msgRes,
                    )
                }
            }
        }
    }

    /**
     * Imports any photo taken outside ClickPro (from Android's permission-free Photo Picker,
     * Google Photos "Share -> ClickPro", or "Edit in ClickPro"), runs ClickPro's 57 photography
     * rules or Gemini Helium Human Darkroom non-destructively, saves a brand-new copy straight
     * into Google Photos (`DCIM/Camera`), and opens the Before/After Review screen.
     */
    fun onImportExternalPhoto(uri: android.net.Uri) {
        val snapshot = _uiState.value
        if (snapshot.isImportingPhoto || snapshot.isReprocessing || snapshot.isSavingAdjustment) return

        _uiState.update { CameraStateReducer.startImportingPhoto(it) }
        viewModelScope.launch {
            runCatching {
                withContext(workerDispatcher) {
                    val engineCfg = snapshot.toEngineConfig().copy(
                        enable57Rules = true,
                        aiRecipe = null,
                    )
                    captureProcessor.importAndProcess(
                        sourceUri = uri,
                        config = engineCfg,
                        saveFolder = snapshot.saveFolder,
                        processingMode = snapshot.processingMode,
                        geminiApiKey = snapshot.geminiApiKey,
                        geminiModel = snapshot.geminiModel,
                    )
                }
            }.onSuccess { saved ->
                var previousThumbnail: Bitmap? = null
                _uiState.update { current ->
                    previousThumbnail = current.lastThumbnail
                    current.copy(
                        isImportingPhoto = false,
                        lastPhotoUri = saved.contentUri,
                        lastThumbnail = saved.thumbnail,
                        lastReport = saved.report,
                        lastAiRecipe = saved.aiRecipe,
                        aiStrength = 1f,
                        lastAutoControls = saved.autoControls,
                        lastOriginalSidecarPath = saved.originalSidecarPath,
                        lastReportSidecarPath = saved.reportSidecarPath,
                        isReviewOpen = true,
                        errorMessageRes = null,
                        statusMessageText = saved.aiFallbackMessage,
                        statusMessageRes = if (saved.aiFallbackMessage == null) {
                            if (saved.report.usedAiDarkroom) R.string.status_ai_applied else R.string.status_rules_applied
                        } else {
                            null
                        },
                    )
                }
                if (previousThumbnail != null && previousThumbnail !== saved.thumbnail) {
                    previousThumbnail?.recycle()
                }
            }.onFailure { error ->
                val msgRes = if (error is OutOfMemoryError) {
                    R.string.error_memory_low
                } else {
                    R.string.error_import_failed
                }
                _uiState.update { CameraStateReducer.finishImportingPhotoError(it, msgRes) }
            }
        }
    }

    fun onToggleCaptureWorkflow() {
        _uiState.update { current ->
            val next = CameraStateReducer.toggleWorkflow(current)
            workflowStore.saveWorkflow(next.captureWorkflow)
            next
        }
    }

    fun onSelectSaveFolder(folder: SaveFolder) {
        workflowStore.saveSaveFolder(folder)
        _uiState.update { CameraStateReducer.setSaveFolder(it, folder) }
    }

    fun onPhotosHandoffConsumed() {
        _uiState.update { CameraStateReducer.consumePhotosHandoff(it) }
    }

    fun onShowStatusMessage(messageRes: Int) {
        _uiState.update { CameraStateReducer.onStatus(it, messageRes) }
    }

    fun onDismissStatusMessage() {
        _uiState.update { CameraStateReducer.clearStatus(it) }
    }

    fun onFlipCamera() {
        _uiState.update { CameraStateReducer.toggleLens(it) }
    }

    fun onSelectLook(look: Look) {
        lookStore.save(look)
        _uiState.update { CameraStateReducer.selectLook(it, look) }
    }

    fun onBrillianceChanged(value: Float) {
        _uiState.update { CameraStateReducer.updateBrilliance(it, value) }
    }

    fun onBrillianceReset() {
        _uiState.update { CameraStateReducer.resetBrilliance(it) }
    }

    fun onOpenReview() {
        _uiState.update { CameraStateReducer.openReview(it) }
    }

    fun onCloseReview() {
        _uiState.update { CameraStateReducer.closeReview(it) }
    }

    /**
     * Renders full-resolution Google Photos-style adjustments via `DaylightEngine.processWithAdjustments`
     * and saves the result directly into the user's Google Photos backed-up roll (`DCIM/Camera`).
     */
    fun onSaveAdjustedPhoto(delta: GooglePhotosControls, onSaved: () -> Unit = {}) {
        val snapshot = _uiState.value
        val fallbackUri = snapshot.lastPhotoUri ?: return
        if (snapshot.isSavingAdjustment || delta.isZero()) return

        _uiState.update { it.copy(isSavingAdjustment = true) }
        viewModelScope.launch {
            runCatching {
                withContext(workerDispatcher) {
                    captureProcessor.saveAdjustedPhoto(
                        originalSidecarPath = snapshot.lastOriginalSidecarPath,
                        fallbackProcessedUri = fallbackUri,
                        config = snapshot.toEngineConfig(),
                        delta = delta,
                        saveFolder = snapshot.saveFolder,
                    )
                }
            }.onSuccess { saved ->
                var previousThumbnail: Bitmap? = null
                _uiState.update { current ->
                    previousThumbnail = current.lastThumbnail
                    current.copy(
                        isSavingAdjustment = false,
                        lastPhotoUri = saved.contentUri,
                        lastThumbnail = saved.thumbnail,
                        lastReport = saved.report,
                        lastAutoControls = saved.autoControls,
                        lastOriginalSidecarPath = saved.originalSidecarPath,
                        lastReportSidecarPath = saved.reportSidecarPath,
                        statusMessageRes = R.string.adjust_saved,
                    )
                }
                if (previousThumbnail != null && previousThumbnail !== saved.thumbnail) {
                    previousThumbnail?.recycle()
                }
                onSaved()
            }.onFailure { error ->
                val msgRes = CameraErrorMapper.mapCaptureOrSaveError(error, isSaveStage = true)
                _uiState.update {
                    CameraStateReducer.onError(it.copy(isSavingAdjustment = false), msgRes)
                }
            }
        }
    }

    fun onDeleteLastPhoto() {
        val snapshot = _uiState.value
        val uri = snapshot.lastPhotoUri ?: return
        viewModelScope.launch {
            val deleted = withContext(ioDispatcher) {
                mediaStoreSaver.deletePhoto(
                    contentUri = uri,
                    originalSidecarPath = snapshot.lastOriginalSidecarPath,
                    reportSidecarPath = snapshot.lastReportSidecarPath,
                )
            }
            if (deleted) {
                var recycledThumb: Bitmap? = null
                _uiState.update { current ->
                    recycledThumb = current.lastThumbnail
                    CameraStateReducer.clearLastPhoto(current)
                }
                recycledThumb?.recycle()
            } else {
                _uiState.update {
                    CameraStateReducer.onError(
                        CameraStateReducer.closeReview(it),
                        R.string.error_delete_failed,
                    )
                }
            }
        }
    }

    fun onDismissError() {
        _uiState.update { CameraStateReducer.clearError(it) }
    }

    override fun onCleared() {
        captureQueue.close()
        _uiState.value.lastThumbnail?.recycle()
        super.onCleared()
    }
}
