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
import com.daylight.camera.data.CaptureWorkflow
import com.daylight.camera.data.LookStore
import com.daylight.camera.data.PhotosWorkflowStore
import com.daylight.camera.data.SaveFolder
import com.daylight.camera.data.SharedPreferencesLookStore
import com.daylight.camera.data.SharedPreferencesPhotosWorkflowStore
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.Look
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
)

class CameraViewModel(
    application: Application,
    private val mediaStoreSaver: MediaStoreSaver = MediaStoreSaver(application),
    private val captureProcessor: CaptureProcessor = DaylightCaptureProcessor(application, mediaStoreSaver),
    private val lookStore: LookStore = SharedPreferencesLookStore(application),
    private val workflowStore: PhotosWorkflowStore = SharedPreferencesPhotosWorkflowStore(application),
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        mediaStoreSaver = MediaStoreSaver(application),
        lookStore = SharedPreferencesLookStore(application),
        workflowStore = SharedPreferencesPhotosWorkflowStore(application),
    )

    private val _uiState = MutableStateFlow(
        CameraUiState(
            selectedLook = lookStore.load(),
            captureWorkflow = workflowStore.loadWorkflow(),
            saveFolder = workflowStore.loadSaveFolder(),
        ),
    )
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val captureQueue = CaptureQueue<QueuedCapture>(
        scope = viewModelScope,
        workerDispatcher = workerDispatcher,
        maxQueued = 4,
        processor = { job ->
            val saved = captureProcessor.processAndSave(job.frame, job.config, job.saveFolder)
            var previousThumbnail: Bitmap? = null
            _uiState.update { current ->
                previousThumbnail = current.lastThumbnail
                current.copy(
                    lastPhotoUri = saved.contentUri,
                    lastThumbnail = saved.thumbnail,
                    lastReport = saved.report,
                    lastAutoControls = saved.autoControls,
                    lastOriginalSidecarPath = saved.originalSidecarPath,
                    lastReportSidecarPath = saved.reportSidecarPath,
                    pendingPhotosHandoffUri = if (job.handoffToGooglePhotos) saved.contentUri else null,
                    errorMessageRes = null,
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
        val configSnapshot = snapshot.toEngineConfig()
        val folderSnapshot = snapshot.saveFolder
        val handoffSnapshot = snapshot.captureWorkflow == CaptureWorkflow.GOOGLE_PHOTOS_EDIT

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
