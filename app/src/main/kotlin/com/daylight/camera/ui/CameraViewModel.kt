package com.daylight.camera.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daylight.camera.R
import com.daylight.camera.camera.CapturedFrame
import com.daylight.camera.capture.BitmapOrientationDecoder
import com.daylight.camera.capture.CameraErrorMapper
import com.daylight.camera.capture.CaptureProcessor
import com.daylight.camera.capture.CaptureQueue
import com.daylight.camera.capture.DaylightCaptureProcessor
import com.daylight.camera.capture.MediaStoreSaver
import com.daylight.camera.capture.ProcessedCapture
import com.daylight.camera.capture.RecentShotRecord
import com.daylight.camera.capture.RecentShotsStore
import com.daylight.camera.capture.RuleReportSidecar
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
import java.io.File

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
    private val recentShotsStore: RecentShotsStore = RecentShotsStore(mediaStoreSaver.originalsDirectory),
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
            val record = buildNewShotRecord(
                saved = saved,
                usedAi = saved.report.usedAiDarkroom,
                hasManualAdjustments = false,
                isImported = false,
            )
            val persistedList = withContext(ioDispatcher) {
                recentShotsStore.upsert(record)
            }
            var previousThumbnail: Bitmap? = null
            _uiState.update { current ->
                previousThumbnail = current.lastThumbnail
                val withShot = CameraStateReducer.upsertRecentShot(
                    state = current.copy(recentShots = persistedList),
                    record = record,
                    selectRecord = true,
                )
                withShot.copy(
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
        hydrateRecentShotsVault(syncExternalDeletes = true)
    }

    /**
     * Hydrates ClickPro's persisted Recent Shots vault on cold start (and silently syncs against
     * external deletions in Google Photos) so the viewfinder bottom-left thumbnail opens Review
     * immediately even after an app restart.
     */
    private fun hydrateRecentShotsVault(syncExternalDeletes: Boolean) {
        viewModelScope.launch {
            val shots = withContext(ioDispatcher) {
                if (syncExternalDeletes) {
                    recentShotsStore.pruneDeletedEntries { uriStr ->
                        runCatching { mediaStoreSaver.uriExists(Uri.parse(uriStr)) }.getOrDefault(false)
                    }
                } else {
                    recentShotsStore.loadAll()
                }
            }
            if (shots.isEmpty()) {
                var recycledThumb: Bitmap? = null
                _uiState.update { current ->
                    recycledThumb = current.lastThumbnail
                    CameraStateReducer.hydrateRecentShots(current, emptyList())
                }
                recycledThumb?.recycle()
                return@launch
            }

            val currentSelectedId = _uiState.value.selectedShotId
            val active = shots.firstOrNull { it.id == currentSelectedId } ?: shots.first()
            val newest = shots.first()

            val activeSidecar = withContext(ioDispatcher) { loadSidecarForRecord(active) }
            val newestThumb = withContext(ioDispatcher) { loadThumbnailForRecord(newest) }
            val activeUri = runCatching { Uri.parse(active.contentUri) }.getOrNull()

            var previousThumb: Bitmap? = null
            _uiState.update { current ->
                // Never clobber a brand-new shot that arrived while IO was in flight.
                val hydrated = CameraStateReducer.hydrateRecentShots(current, shots)
                val keepCurrentThumb = current.lastThumbnail != null && newestThumb == null
                if (!keepCurrentThumb) {
                    previousThumb = current.lastThumbnail
                }
                hydrated.copy(
                    lastPhotoUri = activeUri ?: current.lastPhotoUri,
                    lastThumbnail = if (keepCurrentThumb) current.lastThumbnail else newestThumb,
                    lastReport = activeSidecar?.report ?: current.lastReport,
                    lastAutoControls = activeSidecar?.autoControls ?: current.lastAutoControls,
                )
            }
            if (previousThumb != null && previousThumb !== newestThumb) {
                previousThumb?.recycle()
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
     * Switches the active photo in Review when the user taps a thumbnail in the Recent filmstrip.
     */
    fun onSelectRecentShot(shotId: String) {
        val snapshot = _uiState.value
        val target = snapshot.recentShots.firstOrNull { it.id == shotId } ?: return
        if (target.id == snapshot.selectedShotId && snapshot.lastPhotoUri?.toString() == target.contentUri) {
            return
        }
        val targetUri = runCatching { Uri.parse(target.contentUri) }.getOrNull() ?: return
        _uiState.update { current ->
            CameraStateReducer.selectRecentShot(current, shotId).copy(
                lastPhotoUri = targetUri,
                lastReport = null,
                lastAutoControls = GooglePhotosControls.ZERO,
            )
        }
        viewModelScope.launch {
            val sidecar = withContext(ioDispatcher) { loadSidecarForRecord(target) }
            _uiState.update { current ->
                if (current.selectedShotId != target.id) return@update current
                current.copy(
                    lastReport = sidecar?.report,
                    lastAutoControls = sidecar?.autoControls ?: GooglePhotosControls.ZERO,
                )
            }
        }
    }

    /**
     * On-demand export of the currently viewed shot's clean private original JPEG into
     * `Pictures/ClickPro Originals` (outside `DCIM/Camera` auto-backup).
     */
    fun onSaveOriginalToGallery() {
        val snapshot = _uiState.value
        val origPath = snapshot.lastOriginalSidecarPath ?: return
        if (snapshot.isSavingOriginal) return
        val active = snapshot.activeShot
        val displayName = active?.displayName ?: File(origPath).name
        val timestamp = active?.capturedAtMillis ?: System.currentTimeMillis()

        _uiState.update { it.copy(isSavingOriginal = true, errorMessageRes = null) }
        viewModelScope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    mediaStoreSaver.exportOriginalToGallery(
                        originalSidecarPath = origPath,
                        displayName = displayName,
                        capturedAtMillis = timestamp,
                    )
                }
            }.onSuccess {
                _uiState.update { current ->
                    CameraStateReducer.onStatus(
                        current.copy(isSavingOriginal = false),
                        R.string.status_original_saved,
                    )
                }
            }.onFailure {
                _uiState.update { current ->
                    CameraStateReducer.onError(
                        current.copy(isSavingOriginal = false),
                        R.string.error_save_original_failed,
                    )
                }
            }
        }
    }

    /**
     * Re-renders the active photo non-destructively from its clean private original using either
     * All 57 Deterministic Rules or Gemini Helium Human Darkroom AI, overwriting ClickPro's own
     * `DCIM/Camera` entry in-place (zero duplicate spam in Google Photos).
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

        if (targetMode == ProcessingMode.AI_DARKROOM && !allowOfflinePreview && !snapshot.hasGeminiApiKey) {
            _uiState.update { CameraStateReducer.openAiSetup(it) }
            return
        }

        val willCallGemini = targetMode == ProcessingMode.AI_DARKROOM &&
            !allowOfflinePreview &&
            snapshot.hasGeminiApiKey &&
            (forceRefreshAi || snapshot.lastAiRecipe == null || snapshot.lastAiRecipe.isPreviewFallback)

        val activeShot = snapshot.activeShot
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
                        existingDisplayName = activeShot?.displayName,
                        existingCapturedAtMillis = activeShot?.capturedAtMillis,
                    )
                }
            }.onSuccess { saved ->
                val updatedRecord = buildUpdatedShotRecord(
                    previous = activeShot,
                    saved = saved,
                    usedAi = saved.report.usedAiDarkroom,
                    hasManualAdjustments = activeShot?.hasManualAdjustments ?: false,
                )
                val persistedList = withContext(ioDispatcher) {
                    recentShotsStore.upsert(updatedRecord)
                }
                val isNewestShot = persistedList.firstOrNull()?.id == updatedRecord.id
                var previousThumbnail: Bitmap? = null
                _uiState.update { current ->
                    val withShot = CameraStateReducer.upsertRecentShot(
                        state = current.copy(recentShots = persistedList),
                        record = updatedRecord,
                        selectRecord = true,
                    )
                    val nextThumb = if (isNewestShot) {
                        previousThumbnail = current.lastThumbnail
                        saved.thumbnail
                    } else {
                        if (!saved.thumbnail.isRecycled) saved.thumbnail.recycle()
                        current.lastThumbnail
                    }
                    withShot.copy(
                        isReprocessing = false,
                        reprocessingMessageRes = null,
                        lastPhotoUri = saved.contentUri,
                        lastThumbnail = nextThumb,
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
     * Imports any photo taken outside ClickPro (Photo Picker, Share -> ClickPro, Edit in ClickPro),
     * saves a brand-new ClickPro copy into `DCIM/Camera` (never touching the user's source photo!),
     * persists it into the Recent Shots vault with its pre-edit original, and opens Review.
     */
    fun onImportExternalPhoto(uri: Uri) {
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
                val record = buildNewShotRecord(
                    saved = saved,
                    usedAi = saved.report.usedAiDarkroom,
                    hasManualAdjustments = false,
                    isImported = true,
                )
                val persistedList = withContext(ioDispatcher) {
                    recentShotsStore.upsert(record)
                }
                var previousThumbnail: Bitmap? = null
                _uiState.update { current ->
                    previousThumbnail = current.lastThumbnail
                    val withShot = CameraStateReducer.upsertRecentShot(
                        state = current.copy(recentShots = persistedList),
                        record = record,
                        selectRecord = true,
                    )
                    withShot.copy(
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
        // Silently sync against external deletions in Google Photos whenever Review opens.
        hydrateRecentShotsVault(syncExternalDeletes = true)
    }

    fun onCloseReview() {
        _uiState.update { CameraStateReducer.closeReview(it) }
    }

    /**
     * Renders full-resolution Google Photos-style adjustments via `DaylightEngine.processWithAdjustmentsInPlace`
     * and overwrites the active ClickPro photo in-place inside `DCIM/Camera` (zero duplicate spam).
     */
    fun onSaveAdjustedPhoto(delta: GooglePhotosControls, onSaved: () -> Unit = {}) {
        val snapshot = _uiState.value
        val fallbackUri = snapshot.lastPhotoUri ?: return
        if (snapshot.isSavingAdjustment || delta.isZero()) return
        val activeShot = snapshot.activeShot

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
                        existingDisplayName = activeShot?.displayName,
                        existingCapturedAtMillis = activeShot?.capturedAtMillis,
                    )
                }
            }.onSuccess { saved ->
                val updatedRecord = buildUpdatedShotRecord(
                    previous = activeShot,
                    saved = saved,
                    usedAi = saved.report.usedAiDarkroom || (activeShot?.processingMode == RecentShotRecord.MODE_AI_DARKROOM),
                    hasManualAdjustments = true,
                )
                val persistedList = withContext(ioDispatcher) {
                    recentShotsStore.upsert(updatedRecord)
                }
                val isNewestShot = persistedList.firstOrNull()?.id == updatedRecord.id
                var previousThumbnail: Bitmap? = null
                _uiState.update { current ->
                    val withShot = CameraStateReducer.upsertRecentShot(
                        state = current.copy(recentShots = persistedList),
                        record = updatedRecord,
                        selectRecord = true,
                    )
                    val nextThumb = if (isNewestShot) {
                        previousThumbnail = current.lastThumbnail
                        saved.thumbnail
                    } else {
                        if (!saved.thumbnail.isRecycled) saved.thumbnail.recycle()
                        current.lastThumbnail
                    }
                    withShot.copy(
                        isSavingAdjustment = false,
                        lastPhotoUri = saved.contentUri,
                        lastThumbnail = nextThumb,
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

    /**
     * Deletes the currently viewed shot from MediaStore + private vault + RecentShotsStore,
     * steps smoothly to the adjacent shot in the filmstrip, updates the viewfinder's newest
     * thumbnail, and closes Review ONLY when 0 shots remain.
     */
    fun onDeleteLastPhoto() {
        val snapshot = _uiState.value
        val uri = snapshot.lastPhotoUri ?: return
        val activeShot = snapshot.activeShot
        val targetId = activeShot?.id ?: snapshot.selectedShotId
        viewModelScope.launch {
            val deleted = withContext(ioDispatcher) {
                val removedFromStore = mediaStoreSaver.deletePhoto(
                    contentUri = uri,
                    originalSidecarPath = snapshot.lastOriginalSidecarPath,
                    reportSidecarPath = snapshot.lastReportSidecarPath,
                    thumbnailPath = activeShot?.thumbnailPath,
                )
                if (removedFromStore && targetId != null) {
                    recentShotsStore.remove(targetId, deletePrivateFiles = true)
                }
                removedFromStore
            }
            if (deleted) {
                val nextStatePreview = if (targetId != null) {
                    CameraStateReducer.removeShotAndStepToAdjacent(_uiState.value, targetId)
                } else {
                    CameraStateReducer.clearLastPhoto(_uiState.value)
                }
                val nextActive = nextStatePreview.activeShot
                val nextNewest = nextStatePreview.recentShots.firstOrNull()
                val nextSidecar = nextActive?.let { withContext(ioDispatcher) { loadSidecarForRecord(it) } }
                val nextNewestThumb = nextNewest?.let { withContext(ioDispatcher) { loadThumbnailForRecord(it) } }
                val nextActiveUri = nextActive?.let { runCatching { Uri.parse(it.contentUri) }.getOrNull() }

                var recycledThumb: Bitmap? = null
                _uiState.update { current ->
                    recycledThumb = current.lastThumbnail
                    val stepped = if (targetId != null) {
                        CameraStateReducer.removeShotAndStepToAdjacent(current, targetId)
                    } else {
                        CameraStateReducer.clearLastPhoto(current)
                    }
                    stepped.copy(
                        lastPhotoUri = nextActiveUri,
                        lastThumbnail = nextNewestThumb,
                        lastReport = nextSidecar?.report,
                        lastAutoControls = nextSidecar?.autoControls ?: GooglePhotosControls.ZERO,
                    )
                }
                if (recycledThumb != null && recycledThumb !== nextNewestThumb) {
                    recycledThumb?.recycle()
                }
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

    private fun buildNewShotRecord(
        saved: ProcessedCapture,
        usedAi: Boolean,
        hasManualAdjustments: Boolean,
        isImported: Boolean,
    ): RecentShotRecord {
        return RecentShotRecord(
            id = "${saved.displayName}_${saved.capturedAtMillis}",
            contentUri = saved.contentUri.toString(),
            displayName = saved.displayName,
            capturedAtMillis = saved.capturedAtMillis,
            originalSidecarPath = saved.originalSidecarPath,
            reportSidecarPath = saved.reportSidecarPath,
            thumbnailPath = saved.thumbnailPath,
            processingMode = if (usedAi) RecentShotRecord.MODE_AI_DARKROOM else RecentShotRecord.MODE_RULES_57,
            hasManualAdjustments = hasManualAdjustments,
            isImported = isImported,
            revision = 1L,
        )
    }

    private fun buildUpdatedShotRecord(
        previous: RecentShotRecord?,
        saved: ProcessedCapture,
        usedAi: Boolean,
        hasManualAdjustments: Boolean,
    ): RecentShotRecord {
        return RecentShotRecord(
            id = previous?.id ?: "${saved.displayName}_${saved.capturedAtMillis}",
            contentUri = saved.contentUri.toString(),
            displayName = saved.displayName,
            capturedAtMillis = previous?.capturedAtMillis ?: saved.capturedAtMillis,
            originalSidecarPath = saved.originalSidecarPath ?: previous?.originalSidecarPath,
            reportSidecarPath = saved.reportSidecarPath ?: previous?.reportSidecarPath,
            thumbnailPath = saved.thumbnailPath ?: previous?.thumbnailPath,
            processingMode = if (usedAi) RecentShotRecord.MODE_AI_DARKROOM else RecentShotRecord.MODE_RULES_57,
            hasManualAdjustments = hasManualAdjustments,
            isImported = previous?.isImported ?: false,
            revision = (previous?.revision ?: 0L) + 1L,
        )
    }

    private fun loadSidecarForRecord(record: RecentShotRecord) =
        record.reportSidecarPath?.let { path -> RuleReportSidecar.readWithControls(File(path)) }

    private fun loadThumbnailForRecord(record: RecentShotRecord): Bitmap? {
        record.thumbnailPath?.let { path ->
            val file = File(path)
            if (file.isFile) {
                val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                if (decoded != null) return decoded
            }
        }
        val uri = runCatching { Uri.parse(record.contentUri) }.getOrNull() ?: return null
        return runCatching {
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                val bmp = BitmapOrientationDecoder.decodeUprightArgb8888(
                    jpegBytes = stream.readBytes(),
                    maxPixels = 200_000L,
                )
                try {
                    BitmapOrientationDecoder.createThumbnail(bmp, maxEdgePx = RecentShotsStore.THUMBNAIL_MAX_EDGE_PX)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
        }.getOrNull()
    }
}
