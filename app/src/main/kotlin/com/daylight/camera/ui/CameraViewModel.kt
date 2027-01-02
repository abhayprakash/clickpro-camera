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
import com.daylight.camera.capture.CumulativeAdjustMath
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

private data class QueuedCapture(
    val frame: CapturedFrame,
    val config: DaylightConfig,
    val saveFolder: SaveFolder,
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

    private val vaultMutationEpoch = AtomicLong(0L)
    private val modeWriteEpoch = AtomicLong(0L)
    private var pendingDeleteCommitJob: Job? = null

    private val _uiState = MutableStateFlow(
        CameraUiState(
            selectedLook = lookStore.load(),
            captureWorkflow = workflowStore.loadWorkflow(),
            saveFolder = workflowStore.loadSaveFolder(),
            // Default to 100% offline True Color; optional AI lives strictly in Review.
            processingMode = ProcessingMode.RULES_57,
            geminiApiKey = aiPreferencesStore.loadApiKey(),
            geminiModel = aiPreferencesStore.loadModel(),
            disabledRules57 = aiPreferencesStore.loadDisabledRules(),
        ),
    )
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    // In-memory cache of completed AI recipes keyed by shot ID so switching True Color <-> AI
    // or revisiting a recent photo never re-calls Gemini or burns extra credits.
    private val aiRecipeCache = java.util.concurrent.ConcurrentHashMap<String, com.daylight.colorengine.AiPhotoRecipe>()

    // Instant in-memory mode cache (shotId:mode -> metadata) so toggling True Color <-> AI
    // never retriggers processing or shows a spinner once a mode has already been computed.
    private data class CachedModeResult(
        val contentUri: Uri,
        val thumbnail: Bitmap?,
        val report: com.daylight.colorengine.RuleReport,
        val autoControls: GooglePhotosControls,
        val originalSidecarPath: String?,
        val reportSidecarPath: String?,
        val aiRecipe: com.daylight.colorengine.AiPhotoRecipe?,
    )
    private val modeResultCache = java.util.concurrent.ConcurrentHashMap<String, CachedModeResult>()
    // Tracks which mode's pixels currently live on disk at the shot's single DCIM/Camera contentUri.
    // Because overwriteProcessedPhoto() replaces the file in place, modeResultCache must only
    // short-circuit when the disk file already matches targetMode (otherwise both toggles show the same image!).
    private val lastWrittenModeByShot = java.util.concurrent.ConcurrentHashMap<String, ProcessingMode>()

    private val captureQueue = CaptureQueue<QueuedCapture>(
        scope = viewModelScope,
        workerDispatcher = workerDispatcher,
        maxQueued = 4,
        processor = { job ->
            // Shutter ALWAYS shoots instant, 100% private offline True Color (zero cloud stall).
            val saved = captureProcessor.processAndSave(
                frame = job.frame,
                config = job.config,
                saveFolder = job.saveFolder,
                processingMode = ProcessingMode.RULES_57,
                geminiApiKey = "",
                onPreviewThumbnail = { previewThumb ->
                    _uiState.update { current ->
                        current.copy(lastThumbnail = previewThumb)
                    }
                },
            )
            val record = buildNewShotRecord(
                saved = saved,
                usedAi = false,
                hasManualAdjustments = false,
                isImported = false,
            )
            lastWrittenModeByShot[record.id] = ProcessingMode.RULES_57
            vaultMutationEpoch.incrementAndGet()
            val persistedList = withContext(ioDispatcher) {
                recentShotsStore.upsert(record)
            }
            // NEVER call Bitmap.recycle() synchronously on UI bitmaps exposed to Compose!
            _uiState.update { current ->
                val withShot = CameraStateReducer.upsertRecentShot(
                    state = current.copy(recentShots = persistedList),
                    record = record,
                    selectRecord = true,
                )
                withShot.copy(
                    lastPhotoUri = saved.contentUri,
                    lastThumbnail = saved.thumbnail,
                    lastReport = saved.report,
                    lastAiRecipe = null,
                    aiStrength = 1f,
                    lastAutoControls = saved.autoControls,
                    lastUserAdjustDelta = GooglePhotosControls.ZERO,
                    lastOriginalSidecarPath = saved.originalSidecarPath,
                    lastReportSidecarPath = saved.reportSidecarPath,
                    pendingPhotosHandoffUri = null,
                    errorMessageRes = null,
                    statusMessageText = null,
                    statusMessageRes = null,
                )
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
     * Hydrates ClickPro's persisted Recent Shots vault on cold start (and silently syncs confirmed
     * external deletions in Google Photos) using epoch guarding so in-flight captures/deletes are
     * never clobbered.
     */
    private fun hydrateRecentShotsVault(syncExternalDeletes: Boolean) {
        viewModelScope.launch {
            val epochAtStart = vaultMutationEpoch.get()
            val shots = withContext(ioDispatcher) {
                if (syncExternalDeletes) {
                    recentShotsStore.pruneDeletedEntriesByStatus { uriStr ->
                        mediaStoreSaver.checkUriPresence(Uri.parse(uriStr))
                    }
                } else {
                    recentShotsStore.loadAll()
                }
            }
            // If a capture, import, re-edit, or delete occurred while IO was in flight, abort stale merge.
            if (vaultMutationEpoch.get() != epochAtStart) return@launch

            val pendingDeleteId = _uiState.value.pendingDeleteShot?.id
            val visibleShots = if (pendingDeleteId != null) {
                shots.filterNot { it.id == pendingDeleteId }
            } else {
                shots
            }

            if (visibleShots.isEmpty()) {
                _uiState.update { current ->
                    CameraStateReducer.hydrateRecentShots(current, emptyList())
                }
                return@launch
            }

            val currentSelectedId = _uiState.value.selectedShotId
            val active = visibleShots.firstOrNull { it.id == currentSelectedId } ?: visibleShots.first()
            val newest = visibleShots.first()

            val activeSidecar = withContext(ioDispatcher) { loadSidecarForRecord(active) }
            val newestThumb = withContext(ioDispatcher) { loadThumbnailForRecord(newest) }
            val activeUri = runCatching { Uri.parse(active.contentUri) }.getOrNull()

            if (vaultMutationEpoch.get() != epochAtStart) return@launch

            _uiState.update { current ->
                val hydrated = CameraStateReducer.hydrateRecentShots(current, visibleShots)
                val keepCurrentThumb = current.lastThumbnail != null && newestThumb == null
                hydrated.copy(
                    lastPhotoUri = activeUri ?: current.lastPhotoUri,
                    lastThumbnail = if (keepCurrentThumb) current.lastThumbnail else newestThumb,
                    lastReport = activeSidecar?.report ?: current.lastReport,
                    lastAutoControls = activeSidecar?.autoControls ?: current.lastAutoControls,
                )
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

    fun onSelectRecentShot(shotId: String) {
        val snapshot = _uiState.value
        val target = snapshot.recentShots.firstOrNull { it.id == shotId } ?: return
        if (target.id == snapshot.selectedShotId && snapshot.lastPhotoUri?.toString() == target.contentUri) {
            return
        }
        val targetUri = runCatching { Uri.parse(target.contentUri) }.getOrNull() ?: return
        val cachedAi = aiRecipeCache[target.id]
        _uiState.update { current ->
            CameraStateReducer.selectRecentShot(current, shotId).copy(
                lastPhotoUri = targetUri,
                lastReport = null,
                lastAiRecipe = cachedAi,
                lastAutoControls = GooglePhotosControls.ZERO,
                isShowingOriginal = false,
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
     * Switches the active Review selection to the untouched Original photo and copies its
     * private sidecar bytes into `DCIM/Camera` so Google Photos matches what the user sees.
     */
    fun onShowOriginal() {
        val snapshot = _uiState.value
        val fallbackUri = snapshot.lastPhotoUri ?: return
        val origPath = snapshot.lastOriginalSidecarPath ?: return
        val activeShot = snapshot.activeShot ?: return
        if (snapshot.isSavingAdjustment || snapshot.isImportingPhoto) return

        val reqEpoch = modeWriteEpoch.incrementAndGet()
        _uiState.update {
            it.copy(
                isShowingOriginal = true,
                isReprocessing = false,
                reprocessingMessageRes = null,
                errorMessageRes = null,
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    if (modeWriteEpoch.get() != reqEpoch) return@withContext null
                    captureProcessor.restoreOriginalToGallery(
                        originalSidecarPath = origPath,
                        fallbackProcessedUri = fallbackUri,
                        existingDisplayName = activeShot.displayName,
                        existingCapturedAtMillis = activeShot.capturedAtMillis,
                        saveFolder = snapshot.saveFolder,
                    )
                }
            }.onSuccess { restored ->
                if (modeWriteEpoch.get() != reqEpoch) return@onSuccess
                if (restored != null) {
                    lastWrittenModeByShot.remove(activeShot.id)
                    _uiState.update { current ->
                        if (current.selectedShotId == activeShot.id && current.isShowingOriginal) {
                            current.copy(
                                lastPhotoUri = restored.contentUri,
                                lastThumbnail = if (current.recentShots.firstOrNull()?.id == activeShot.id) restored.thumbnail else current.lastThumbnail,
                            )
                        } else {
                            current
                        }
                    }
                } else {
                    _uiState.update { current ->
                        if (current.selectedShotId == activeShot.id && current.isShowingOriginal) {
                            CameraStateReducer.onError(
                                current.copy(isShowingOriginal = false),
                                R.string.error_save_original_failed,
                            )
                        } else {
                            current
                        }
                    }
                }
            }.onFailure {
                if (modeWriteEpoch.get() != reqEpoch) return@onFailure
                _uiState.update { current ->
                    if (current.selectedShotId == activeShot.id && current.isShowingOriginal) {
                        CameraStateReducer.onError(
                            current.copy(isShowingOriginal = false),
                            R.string.error_save_original_failed,
                        )
                    } else {
                        current
                    }
                }
            }
        }
    }

    /**
     * Re-renders the active photo non-destructively from its private original using either
     * offline True Color or optional AI Second Opinion (including zero-key Offline Preview!),
     * overwriting ClickPro's `DCIM/Camera` entry in-place.
     *
     * When `mode_cache` already holds a rendered JPEG for the target mode, swaps immediately
     * with ZERO Gemini call, ZERO GPU/CPU re-render, and ZERO "Enhancing…" spinner!
     */
    fun onReprocessLastPhoto(
        targetMode: ProcessingMode,
        allowOfflinePreview: Boolean = false,
        forceRefreshAi: Boolean = false,
        onDone: () -> Unit = {},
    ) {
        val snapshot = _uiState.value
        val fallbackUri = snapshot.lastPhotoUri ?: return
        if (snapshot.isSavingAdjustment || snapshot.isImportingPhoto) return
        // Allow instant switch BACK to True Color while async AI Enhance is still running!
        if (snapshot.isReprocessing && targetMode == ProcessingMode.AI_DARKROOM) return

        val reqEpoch = modeWriteEpoch.incrementAndGet()
        val activeShot = snapshot.activeShot
        val knownAiRecipe = if (forceRefreshAi) {
            null
        } else {
            snapshot.lastAiRecipe ?: activeShot?.id?.let { aiRecipeCache[it] }
        }
        val hasDiskModeCache = !allowOfflinePreview &&
            !forceRefreshAi &&
            captureProcessor.hasCachedModeRender(activeShot?.displayName, targetMode) &&
            (targetMode == ProcessingMode.RULES_57 || (knownAiRecipe != null && !knownAiRecipe.isPreviewFallback))

        val willCallGemini = !hasDiskModeCache &&
            targetMode == ProcessingMode.AI_DARKROOM &&
            !allowOfflinePreview &&
            (forceRefreshAi || knownAiRecipe == null || knownAiRecipe.isPreviewFallback)

        val shotCacheKeyBase = activeShot?.id ?: fallbackUri.toString()
        val currentMode = if (snapshot.lastReport?.usedAiDarkroom == true) {
            ProcessingMode.AI_DARKROOM
        } else {
            ProcessingMode.RULES_57
        }
        snapshot.lastReport?.let { curReport ->
            if (!snapshot.isShowingOriginal) {
                modeResultCache.putIfAbsent(
                    "$shotCacheKeyBase:${currentMode.name}",
                    CachedModeResult(
                        contentUri = fallbackUri,
                        thumbnail = snapshot.lastThumbnail,
                        report = curReport,
                        autoControls = snapshot.lastAutoControls,
                        originalSidecarPath = snapshot.lastOriginalSidecarPath,
                        reportSidecarPath = snapshot.lastReportSidecarPath,
                        aiRecipe = snapshot.lastAiRecipe,
                    ),
                )
            }
        }

        // Fast instant swap: ONLY reuse modeResultCache when disk already holds targetMode's pixels
        // (because overwriteProcessedPhoto replaces the single DCIM/Camera file in place!).
        val diskMode = lastWrittenModeByShot[shotCacheKeyBase] ?: currentMode
        if (!allowOfflinePreview && !forceRefreshAi) {
            val cached = modeResultCache["$shotCacheKeyBase:${targetMode.name}"]
            if (cached != null && diskMode == targetMode && !snapshot.isShowingOriginal) {
                _uiState.update { current ->
                    current.copy(
                        processingMode = targetMode,
                        isShowingOriginal = false,
                        isReprocessing = if (targetMode == ProcessingMode.RULES_57) false else current.isReprocessing,
                        reprocessingMessageRes = if (targetMode == ProcessingMode.RULES_57) null else current.reprocessingMessageRes,
                        lastPhotoUri = cached.contentUri,
                        lastThumbnail = cached.thumbnail ?: current.lastThumbnail,
                        lastReport = cached.report,
                        lastAutoControls = cached.autoControls,
                        lastOriginalSidecarPath = cached.originalSidecarPath,
                        lastReportSidecarPath = cached.reportSidecarPath,
                        lastAiRecipe = cached.aiRecipe ?: current.lastAiRecipe,
                        errorMessageRes = null,
                        statusMessageText = null,
                        statusMessageRes = null,
                    )
                }
                onDone()
                return
            }
            // If user tapped True Color while async AI is running and True Color is STILL on disk, drop back cleanly.
            if (snapshot.isReprocessing && targetMode == ProcessingMode.RULES_57 && diskMode == ProcessingMode.RULES_57) {
                _uiState.update { current ->
                    current.copy(
                        processingMode = ProcessingMode.RULES_57,
                        isShowingOriginal = false,
                        isReprocessing = false,
                        reprocessingMessageRes = null,
                    )
                }
                onDone()
                return
            }
        }

        // When switching to an already-rendered cached mode JPEG, update UI AND active report immediately!
        val cachedMeta = if (hasDiskModeCache) modeResultCache["$shotCacheKeyBase:${targetMode.name}"] else null
        val immediateReport = if (hasDiskModeCache) {
            cachedMeta?.report ?: com.daylight.colorengine.RuleReport(
                rules = emptyList(),
                usedAiDarkroom = targetMode == ProcessingMode.AI_DARKROOM,
                aiSummary = if (targetMode == ProcessingMode.AI_DARKROOM) knownAiRecipe?.summary else null,
                aiModel = if (targetMode == ProcessingMode.AI_DARKROOM) knownAiRecipe?.model else null,
            )
        } else {
            null
        }
        _uiState.update { current ->
            current.copy(
                processingMode = targetMode,
                isShowingOriginal = false,
                isReprocessing = !hasDiskModeCache,
                reprocessingMessageRes = if (hasDiskModeCache) {
                    null
                } else if (willCallGemini) {
                    R.string.review_asking_gemini
                } else {
                    R.string.review_reprocessing
                },
                lastReport = immediateReport ?: current.lastReport,
                lastAiRecipe = cachedMeta?.aiRecipe ?: knownAiRecipe ?: current.lastAiRecipe,
                errorMessageRes = null,
                statusMessageRes = null,
                statusMessageText = null,
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(workerDispatcher) {
                    val existingRecipe = knownAiRecipe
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
                val cachedOrNewRecipe = saved.aiRecipe?.takeIf { !it.isPreviewFallback }
                if (cachedOrNewRecipe != null) {
                    val keyId = activeShot?.id ?: saved.displayName
                    aiRecipeCache[keyId] = cachedOrNewRecipe
                }
                // Drop stale gallery update if user already switched to Original / another mode!
                if (modeWriteEpoch.get() != reqEpoch) {
                    return@onSuccess
                }
                val updatedRecord = buildUpdatedShotRecord(
                    previous = activeShot,
                    saved = saved,
                    usedAi = saved.report.usedAiDarkroom,
                    hasManualAdjustments = false,
                )
                vaultMutationEpoch.incrementAndGet()
                val persistedList = withContext(ioDispatcher) {
                    recentShotsStore.upsert(updatedRecord)
                }
                if (cachedOrNewRecipe != null) {
                    aiRecipeCache[updatedRecord.id] = cachedOrNewRecipe
                }
                val resultMode = if (saved.report.usedAiDarkroom) {
                    ProcessingMode.AI_DARKROOM
                } else {
                    ProcessingMode.RULES_57
                }
                // Disk file at updatedRecord.contentUri now holds resultMode's pixels.
                lastWrittenModeByShot[updatedRecord.id] = resultMode
                if (modeResultCache.size > 40) {
                    modeResultCache.clear()
                }
                modeResultCache["${updatedRecord.id}:${resultMode.name}"] = CachedModeResult(
                    contentUri = saved.contentUri,
                    thumbnail = saved.thumbnail,
                    report = saved.report,
                    autoControls = saved.autoControls,
                    originalSidecarPath = saved.originalSidecarPath,
                    reportSidecarPath = saved.reportSidecarPath,
                    aiRecipe = saved.aiRecipe ?: snapshot.lastAiRecipe,
                )
                val isNewestShot = persistedList.firstOrNull()?.id == updatedRecord.id
                _uiState.update { current ->
                    val withShot = CameraStateReducer.upsertRecentShot(
                        state = current.copy(recentShots = persistedList),
                        record = updatedRecord,
                        selectRecord = current.selectedShotId == activeShot?.id || current.selectedShotId == updatedRecord.id,
                    )
                    val stillWantsThisResult = (current.selectedShotId == activeShot?.id || current.selectedShotId == updatedRecord.id) &&
                        !current.isShowingOriginal &&
                        current.processingMode == targetMode
                    if (!stillWantsThisResult) {
                        // Result is safely cached in modeResultCache; don't hijack what the user is viewing!
                        return@update withShot.copy(
                            isReprocessing = false,
                            reprocessingMessageRes = null,
                        )
                    }
                    withShot.copy(
                        isReprocessing = false,
                        isShowingOriginal = false,
                        reprocessingMessageRes = null,
                        lastPhotoUri = saved.contentUri,
                        lastThumbnail = if (isNewestShot) saved.thumbnail else current.lastThumbnail,
                        lastReport = saved.report,
                        lastAiRecipe = saved.aiRecipe ?: current.lastAiRecipe,
                        lastAutoControls = saved.autoControls,
                        lastUserAdjustDelta = GooglePhotosControls.ZERO,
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
                onDone()
            }.onFailure { error ->
                val msgRes = CameraErrorMapper.mapCaptureOrSaveError(error, isSaveStage = true)
                _uiState.update { current ->
                    val stillViewingTarget = (current.selectedShotId == activeShot?.id) && current.processingMode == targetMode
                    if (!stillViewingTarget) {
                        current.copy(isReprocessing = false, reprocessingMessageRes = null)
                    } else {
                        CameraStateReducer.onError(
                            current.copy(isReprocessing = false, reprocessingMessageRes = null),
                            msgRes,
                        )
                    }
                }
            }
        }
    }

    /**
     * Imports any external `content://` photo (Photo Picker, Share -> ClickPro, Edit in ClickPro),
     * enhances it offline in True Color (zero cloud stall!), saves a brand-new ClickPro copy into
     * `DCIM/Camera` (never touching the source photo), persists to vault, and opens Review.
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
                        processingMode = ProcessingMode.RULES_57,
                        geminiApiKey = "",
                    )
                }
            }.onSuccess { saved ->
                val record = buildNewShotRecord(
                    saved = saved,
                    usedAi = false,
                    hasManualAdjustments = false,
                    isImported = true,
                )
                vaultMutationEpoch.incrementAndGet()
                val persistedList = withContext(ioDispatcher) {
                    recentShotsStore.upsert(record)
                }
                _uiState.update { current ->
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
                        lastAiRecipe = null,
                        aiStrength = 1f,
                        lastAutoControls = saved.autoControls,
                        lastUserAdjustDelta = GooglePhotosControls.ZERO,
                        lastOriginalSidecarPath = saved.originalSidecarPath,
                        lastReportSidecarPath = saved.reportSidecarPath,
                        isReviewOpen = true,
                        errorMessageRes = null,
                        statusMessageText = null,
                        statusMessageRes = R.string.status_rules_applied,
                    )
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
        // Only hydrate from disk when vault is empty; external delete pruning runs once on cold start
        // so opening Review stays instant with zero MediaStore stalls.
        if (_uiState.value.recentShots.isEmpty()) {
            hydrateRecentShotsVault(syncExternalDeletes = false)
        }
    }

    fun onCloseReview() {
        commitPendingDeleteImmediately()
        _uiState.update { CameraStateReducer.closeReview(it) }
    }

    /**
     * Renders full-resolution cumulative Google Photos-style adjustments (folding [delta] onto
     * previous manual adjustments so Adjustment #2 never erases Adjustment #1) and overwrites
     * ClickPro's `DCIM/Camera` photo in-place.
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
                        previousControls = snapshot.lastAutoControls,
                        previousUserDelta = snapshot.lastUserAdjustDelta,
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
                vaultMutationEpoch.incrementAndGet()
                val persistedList = withContext(ioDispatcher) {
                    recentShotsStore.upsert(updatedRecord)
                }
                val isNewestShot = persistedList.firstOrNull()?.id == updatedRecord.id
                val nextCumulativeDelta = CumulativeAdjustMath.combine(snapshot.lastUserAdjustDelta, delta)
                _uiState.update { current ->
                    val withShot = CameraStateReducer.upsertRecentShot(
                        state = current.copy(recentShots = persistedList),
                        record = updatedRecord,
                        selectRecord = true,
                    )
                    withShot.copy(
                        isSavingAdjustment = false,
                        lastPhotoUri = saved.contentUri,
                        lastThumbnail = if (isNewestShot) saved.thumbnail else current.lastThumbnail,
                        lastReport = saved.report,
                        lastAutoControls = saved.autoControls,
                        lastUserAdjustDelta = nextCumulativeDelta,
                        lastOriginalSidecarPath = saved.originalSidecarPath,
                        lastReportSidecarPath = saved.reportSidecarPath,
                        statusMessageRes = R.string.adjust_saved,
                    )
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
     * Stages deletion of the currently viewed shot with a 7-second Undo window so an accidental
     * tap right next to Share NEVER permanently destroys a memory.
     */
    fun onDeleteLastPhoto() {
        commitPendingDeleteImmediately()
        val snapshot = _uiState.value
        val activeShot = snapshot.activeShot
        if (activeShot == null) {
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
                    _uiState.update { CameraStateReducer.clearLastPhoto(it) }
                } else {
                    _uiState.update { CameraStateReducer.onError(it, R.string.error_delete_failed) }
                }
            }
            return
        }

        vaultMutationEpoch.incrementAndGet()
        val stagedState = CameraStateReducer.stageDeleteWithUndo(snapshot, activeShot.id)
        val nextActive = stagedState.activeShot
        val nextNewest = stagedState.recentShots.firstOrNull()
        val nextActiveUri = nextActive?.let { runCatching { Uri.parse(it.contentUri) }.getOrNull() }

        _uiState.update { current ->
            CameraStateReducer.stageDeleteWithUndo(current, activeShot.id).copy(
                lastPhotoUri = nextActiveUri,
            )
        }

        viewModelScope.launch {
            val nextSidecar = nextActive?.let { withContext(ioDispatcher) { loadSidecarForRecord(it) } }
            val nextNewestThumb = nextNewest?.let { withContext(ioDispatcher) { loadThumbnailForRecord(it) } }
            _uiState.update { current ->
                if (current.pendingDeleteShot?.id != activeShot.id) return@update current
                current.copy(
                    lastThumbnail = nextNewestThumb,
                    lastReport = nextSidecar?.report,
                    lastAutoControls = nextSidecar?.autoControls ?: GooglePhotosControls.ZERO,
                )
            }
        }

        pendingDeleteCommitJob = viewModelScope.launch {
            delay(DELETE_UNDO_WINDOW_MS)
            executePermanentDelete(activeShot)
        }
    }

    /**
     * Cancels a staged deletion during the 7-second Undo window and restores the shot immediately.
     */
    fun onUndoDelete() {
        pendingDeleteCommitJob?.cancel()
        pendingDeleteCommitJob = null
        val pending = _uiState.value.pendingDeleteShot ?: return
        val restoredUri = runCatching { Uri.parse(pending.contentUri) }.getOrNull()
        vaultMutationEpoch.incrementAndGet()

        _uiState.update { current ->
            CameraStateReducer.undoPendingDelete(current).copy(
                lastPhotoUri = restoredUri ?: current.lastPhotoUri,
            )
        }
        viewModelScope.launch {
            val sidecar = withContext(ioDispatcher) { loadSidecarForRecord(pending) }
            val newest = _uiState.value.recentShots.firstOrNull()
            val newestThumb = newest?.let { withContext(ioDispatcher) { loadThumbnailForRecord(it) } }
            _uiState.update { current ->
                if (current.selectedShotId != pending.id) return@update current
                current.copy(
                    lastThumbnail = newestThumb ?: current.lastThumbnail,
                    lastReport = sidecar?.report,
                    lastAutoControls = sidecar?.autoControls ?: GooglePhotosControls.ZERO,
                )
            }
        }
    }

    private fun commitPendingDeleteImmediately() {
        pendingDeleteCommitJob?.cancel()
        pendingDeleteCommitJob = null
        val pending = _uiState.value.pendingDeleteShot ?: return
        _uiState.update { CameraStateReducer.clearPendingDelete(it) }
        viewModelScope.launch(ioDispatcher) {
            executePermanentDelete(pending)
        }
    }

    private suspend fun executePermanentDelete(shot: RecentShotRecord) {
        val uri = runCatching { Uri.parse(shot.contentUri) }.getOrNull()
        val deleted = withContext(ioDispatcher) {
            val removedFromStore = if (uri != null) {
                mediaStoreSaver.deletePhoto(
                    contentUri = uri,
                    originalSidecarPath = shot.originalSidecarPath,
                    reportSidecarPath = shot.reportSidecarPath,
                    thumbnailPath = shot.thumbnailPath,
                )
            } else {
                true
            }
            if (removedFromStore) {
                recentShotsStore.remove(shot.id, deletePrivateFiles = true)
            }
            removedFromStore
        }
        _uiState.update { current ->
            val cleared = if (current.pendingDeleteShot?.id == shot.id) {
                CameraStateReducer.clearPendingDelete(current)
            } else {
                current
            }
            if (!deleted) {
                CameraStateReducer.onError(cleared, R.string.error_delete_failed)
            } else {
                cleared
            }
        }
    }

    fun onDismissError() {
        _uiState.update { CameraStateReducer.clearError(it) }
    }

    override fun onCleared() {
        // Flush any pending staged deletion cleanly; never recycle UI Bitmaps synchronously!
        pendingDeleteCommitJob?.cancel()
        val pending = _uiState.value.pendingDeleteShot
        if (pending != null) {
            val uri = runCatching { Uri.parse(pending.contentUri) }.getOrNull()
            if (uri != null) {
                runCatching {
                    mediaStoreSaver.deletePhoto(
                        contentUri = uri,
                        originalSidecarPath = pending.originalSidecarPath,
                        reportSidecarPath = pending.reportSidecarPath,
                        thumbnailPath = pending.thumbnailPath,
                    )
                    recentShotsStore.remove(pending.id, deletePrivateFiles = true)
                }
            }
        }
        captureQueue.close()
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
            if (recentShotsStore.isContainedInVault(path) && file.isFile) {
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

    fun onSelectCaptureMode(mode: CaptureMode) {
        _uiState.update { current ->
            if (current.isRecordingVideo) current else current.copy(captureMode = mode, recordingDurationSeconds = 0L)
        }
    }

    fun onVideoRecordingStarted() {
        _uiState.update {
            it.copy(
                isRecordingVideo = true,
                recordingDurationSeconds = 0L,
                errorMessageRes = null,
                statusMessageRes = null,
                statusMessageText = null,
            )
        }
    }

    fun onVideoDurationTick(seconds: Long) {
        _uiState.update { it.copy(recordingDurationSeconds = seconds) }
    }

    fun onVideoRecordingFinalized(result: Result<Uri>) {
        _uiState.update { current ->
            if (result.isSuccess) {
                current.copy(
                    isRecordingVideo = false,
                    recordingDurationSeconds = 0L,
                    statusMessageRes = R.string.status_video_saved,
                    errorMessageRes = null,
                )
            } else {
                current.copy(
                    isRecordingVideo = false,
                    recordingDurationSeconds = 0L,
                    errorMessageRes = R.string.error_video_failed,
                )
            }
        }
    }

    companion object {
        private const val DELETE_UNDO_WINDOW_MS = 7_000L
    }
}
