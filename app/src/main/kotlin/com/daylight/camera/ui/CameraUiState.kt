package com.daylight.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.camera.core.CameraSelector
import com.daylight.camera.camera.CameraControlsMath
import com.daylight.camera.capture.RecentShotRecord
import com.daylight.camera.data.AiPreferencesCodec
import com.daylight.camera.data.CaptureWorkflow
import com.daylight.camera.data.SaveFolder
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.AiPhotoRecipe
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.Look
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.RuleReport
import com.daylight.colorengine.RulesCatalog57

data class FocusReticleState(
    val normalizedX: Float,
    val normalizedY: Float,
    val token: Long,
)

enum class CaptureMode {
    PHOTO,
    VIDEO,
}

data class CameraUiState(
    val lensFacing: Int = CameraSelector.LENS_FACING_BACK,
    val captureMode: CaptureMode = CaptureMode.PHOTO,
    val isRecordingVideo: Boolean = false,
    val recordingDurationSeconds: Long = 0L,
    val canSwitchCamera: Boolean = false,
    val hasFlashUnit: Boolean = true,
    val flashOption: FlashOption = FlashOption.OFF,
    val zoomRatio: Float = 1f,
    val minZoomRatio: Float = 1f,
    val maxZoomRatio: Float = 1f,
    val focusReticle: FocusReticleState? = null,
    val selectedLook: Look = Look.TRUE_BRIGHT,
    val brilliance: Float = 0f,
    val processingMode: ProcessingMode = ProcessingMode.RULES_57,
    val geminiApiKey: String = "",
    val geminiModel: String = AiDirectorProtocol.DEFAULT_MODEL,
    val disabledRules57: Set<String> = emptySet(),
    val isAiSetupOpen: Boolean = false,
    val aiStrength: Float = 1f,
    val lastAiRecipe: AiPhotoRecipe? = null,
    val isReprocessing: Boolean = false,
    val isShowingOriginal: Boolean = false,
    val reprocessingMessageRes: Int? = null,
    val isImportingPhoto: Boolean = false,
    val captureWorkflow: CaptureWorkflow = CaptureWorkflow.AUTO_SAVE,
    val saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
    val pendingCaptures: Int = 0,
    val shutterFlashToken: Long = 0L,
    val recentShots: List<RecentShotRecord> = emptyList(),
    val selectedShotId: String? = null,
    val photoRevision: Long = 0L,
    val isSavingOriginal: Boolean = false,
    val pendingDeleteShot: RecentShotRecord? = null,
    val lastPhotoUri: Uri? = null,
    val lastThumbnail: Bitmap? = null,
    val lastReport: RuleReport? = null,
    val lastAutoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
    val lastUserAdjustDelta: GooglePhotosControls = GooglePhotosControls.ZERO,
    val lastOriginalSidecarPath: String? = null,
    val lastReportSidecarPath: String? = null,
    val pendingPhotosHandoffUri: Uri? = null,
    val isReviewOpen: Boolean = false,
    val isSavingAdjustment: Boolean = false,
    val errorMessageRes: Int? = null,
    val statusMessageRes: Int? = null,
    val statusMessageText: String? = null,
) {
    val activeShot: RecentShotRecord?
        get() = recentShots.firstOrNull { it.id == selectedShotId } ?: recentShots.firstOrNull()
    val hasGeminiApiKey: Boolean get() = geminiApiKey.isNotBlank()

    fun toEngineConfig(): DaylightConfig = DaylightConfig(
        look = selectedLook,
        brilliance = brilliance.coerceIn(BrillianceMath.MIN_VALUE, BrillianceMath.MAX_VALUE),
        autoLevelHorizon = "C1" !in disabledRules57,
        enable57Rules = true,
        rule57Enabled = AiPreferencesCodec.toRule57EnabledMap(disabledRules57),
        aiRecipe = if (processingMode == ProcessingMode.AI_DARKROOM) lastAiRecipe else null,
        aiStrength = aiStrength.coerceIn(0f, 1f),
    )
}

/**
 * Pure, deterministic UI state transitions for unit testing without Android framework coupling.
 */
object CameraStateReducer {

    fun toggleLens(state: CameraUiState): CameraUiState {
        if (!state.canSwitchCamera) return state
        val nextLens = if (state.lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        return state.copy(
            lensFacing = nextLens,
            zoomRatio = 1f,
            focusReticle = null,
            errorMessageRes = null,
        )
    }

    fun cycleFlash(state: CameraUiState): CameraUiState {
        if (!state.hasFlashUnit) return state
        return state.copy(flashOption = CameraControlsMath.nextFlash(state.flashOption))
    }

    fun updateZoom(state: CameraUiState, requestedRatio: Float): CameraUiState {
        val clamped = CameraControlsMath.clampZoom(
            requestedRatio = requestedRatio,
            minRatio = state.minZoomRatio,
            maxRatio = state.maxZoomRatio,
        )
        return state.copy(zoomRatio = clamped)
    }

    fun onFocusTapped(
        state: CameraUiState,
        normalizedX: Float,
        normalizedY: Float,
        token: Long,
    ): CameraUiState {
        return state.copy(
            focusReticle = FocusReticleState(
                normalizedX = CameraControlsMath.clampFocusNormalized(normalizedX),
                normalizedY = CameraControlsMath.clampFocusNormalized(normalizedY),
                token = token,
            ),
        )
    }

    fun clearFocusReticle(state: CameraUiState): CameraUiState {
        return state.copy(focusReticle = null)
    }

    fun selectLook(state: CameraUiState, look: Look): CameraUiState {
        return state.copy(selectedLook = look)
    }

    fun selectProcessingMode(state: CameraUiState, mode: ProcessingMode): CameraUiState {
        if (mode == ProcessingMode.AI_DARKROOM && !state.hasGeminiApiKey) {
            return state.copy(
                processingMode = ProcessingMode.RULES_57,
                isAiSetupOpen = true,
            )
        }
        return state.copy(
            processingMode = mode,
            isAiSetupOpen = state.isAiSetupOpen,
        )
    }

    fun toggleProcessingMode(state: CameraUiState): CameraUiState {
        val next = if (state.processingMode == ProcessingMode.RULES_57) {
            ProcessingMode.AI_DARKROOM
        } else {
            ProcessingMode.RULES_57
        }
        return selectProcessingMode(state, next)
    }

    fun openAiSetup(state: CameraUiState): CameraUiState = state.copy(isAiSetupOpen = true)

    fun closeAiSetup(state: CameraUiState): CameraUiState = state.copy(isAiSetupOpen = false)

    fun saveAiSettings(state: CameraUiState, apiKey: String, model: String): CameraUiState {
        val cleanKey = apiKey.trim()
        val cleanModel = AiPreferencesCodec.decodeModel(model)
        return state.copy(
            geminiApiKey = cleanKey,
            geminiModel = cleanModel,
            processingMode = if (cleanKey.isNotEmpty()) ProcessingMode.AI_DARKROOM else ProcessingMode.RULES_57,
            isAiSetupOpen = false,
        )
    }

    fun clearAiKey(state: CameraUiState): CameraUiState {
        return state.copy(
            geminiApiKey = "",
            processingMode = ProcessingMode.RULES_57,
            lastAiRecipe = null,
        )
    }

    fun toggleRule57(state: CameraUiState, ruleId: String): CameraUiState {
        val next = state.disabledRules57.toMutableSet()
        if (ruleId in next) next.remove(ruleId) else next.add(ruleId)
        return state.copy(disabledRules57 = next)
    }

    fun setAllRules57(state: CameraUiState, enabled: Boolean): CameraUiState {
        val next = if (enabled) emptySet() else RulesCatalog57.RULES_57.filter { it.category != "Story" }.map { it.id }.toSet()
        return state.copy(disabledRules57 = next)
    }

    fun updateAiStrength(state: CameraUiState, strength: Float): CameraUiState {
        return state.copy(aiStrength = strength.coerceIn(0f, 1f))
    }

    fun toggleWorkflow(state: CameraUiState): CameraUiState {
        val next = if (state.captureWorkflow == CaptureWorkflow.AUTO_SAVE) {
            CaptureWorkflow.GOOGLE_PHOTOS_EDIT
        } else {
            CaptureWorkflow.AUTO_SAVE
        }
        return state.copy(captureWorkflow = next)
    }

    fun setWorkflow(state: CameraUiState, workflow: CaptureWorkflow): CameraUiState {
        return state.copy(captureWorkflow = workflow)
    }

    fun setSaveFolder(state: CameraUiState, folder: SaveFolder): CameraUiState {
        return state.copy(saveFolder = folder)
    }

    fun consumePhotosHandoff(state: CameraUiState): CameraUiState {
        return state.copy(pendingPhotosHandoffUri = null)
    }

    fun updateBrilliance(state: CameraUiState, value: Float): CameraUiState {
        return state.copy(
            brilliance = value.coerceIn(BrillianceMath.MIN_VALUE, BrillianceMath.MAX_VALUE),
        )
    }

    fun resetBrilliance(state: CameraUiState): CameraUiState {
        return state.copy(brilliance = 0f)
    }

    fun openReview(state: CameraUiState): CameraUiState {
        if (state.lastPhotoUri == null) return state
        return state.copy(isReviewOpen = true)
    }

    fun closeReview(state: CameraUiState): CameraUiState {
        return state.copy(isReviewOpen = false)
    }

    fun clearLastPhoto(state: CameraUiState): CameraUiState {
        return state.copy(
            lastPhotoUri = null,
            lastThumbnail = null,
            lastReport = null,
            lastAiRecipe = null,
            lastAutoControls = GooglePhotosControls.ZERO,
            lastOriginalSidecarPath = null,
            lastReportSidecarPath = null,
            pendingPhotosHandoffUri = null,
            isReviewOpen = false,
        )
    }

    fun onCameraBound(
        state: CameraUiState,
        canSwitch: Boolean,
        hasFlashUnit: Boolean = true,
        minZoomRatio: Float = 1f,
        maxZoomRatio: Float = 1f,
    ): CameraUiState {
        val clampedZoom = CameraControlsMath.clampZoom(state.zoomRatio, minZoomRatio, maxZoomRatio)
        return state.copy(
            canSwitchCamera = canSwitch,
            hasFlashUnit = hasFlashUnit,
            flashOption = if (hasFlashUnit) state.flashOption else FlashOption.OFF,
            minZoomRatio = minZoomRatio.coerceAtLeast(0.5f),
            maxZoomRatio = maxZoomRatio.coerceAtLeast(minZoomRatio.coerceAtLeast(0.5f)),
            zoomRatio = clampedZoom,
            errorMessageRes = null,
        )
    }

    fun onShutterTriggered(state: CameraUiState, flashToken: Long): CameraUiState {
        return state.copy(shutterFlashToken = flashToken, errorMessageRes = null)
    }

    fun onError(state: CameraUiState, errorMessageRes: Int): CameraUiState {
        return state.copy(errorMessageRes = errorMessageRes)
    }

    fun clearError(state: CameraUiState): CameraUiState {
        return state.copy(errorMessageRes = null)
    }

    fun onStatus(state: CameraUiState, statusMessageRes: Int): CameraUiState {
        return state.copy(statusMessageRes = statusMessageRes, statusMessageText = null)
    }

    fun onStatusText(state: CameraUiState, text: String): CameraUiState {
        return state.copy(statusMessageText = text, statusMessageRes = null)
    }

    fun clearStatus(state: CameraUiState): CameraUiState {
        return state.copy(statusMessageRes = null, statusMessageText = null)
    }

    fun startImportingPhoto(state: CameraUiState): CameraUiState {
        return state.copy(
            isImportingPhoto = true,
            errorMessageRes = null,
            statusMessageRes = null,
            statusMessageText = null,
        )
    }

    fun finishImportingPhotoError(state: CameraUiState, errorMessageRes: Int): CameraUiState {
        return state.copy(
            isImportingPhoto = false,
            errorMessageRes = errorMessageRes,
        )
    }

    /**
     * Hydrates the persisted Recent filmstrip (on cold start or after silent external-delete sync).
     * Preserves the currently selected shot if it still exists; otherwise selects the newest shot
     * (or clears active photo & closes Review if 0 shots remain).
     */
    fun hydrateRecentShots(
        state: CameraUiState,
        shots: List<RecentShotRecord>,
    ): CameraUiState {
        if (shots.isEmpty()) {
            return state.copy(
                recentShots = emptyList(),
                selectedShotId = null,
                photoRevision = 0L,
                lastPhotoUri = null,
                lastThumbnail = null,
                lastReport = null,
                lastAiRecipe = null,
                lastAutoControls = GooglePhotosControls.ZERO,
                lastOriginalSidecarPath = null,
                lastReportSidecarPath = null,
                isReviewOpen = false,
            )
        }
        val active = shots.firstOrNull { it.id == state.selectedShotId } ?: shots.first()
        return state.copy(
            recentShots = shots,
            selectedShotId = active.id,
            photoRevision = active.revision,
            lastOriginalSidecarPath = active.originalSidecarPath,
            lastReportSidecarPath = active.reportSidecarPath,
        )
    }

    /**
     * Inserts a new shot or updates an existing shot in-place (by `id` or `contentUri`) without
     * creating duplicates, keeping newest-first order and bumping `photoRevision` cleanly.
     */
    fun upsertRecentShot(
        state: CameraUiState,
        record: RecentShotRecord,
        selectRecord: Boolean = true,
    ): CameraUiState {
        val mutable = state.recentShots.toMutableList()
        val existingIdx = mutable.indexOfFirst { it.id == record.id || it.contentUri == record.contentUri }
        if (existingIdx >= 0) {
            mutable[existingIdx] = record
        } else {
            mutable.add(0, record)
        }
        val sorted = mutable.sortedByDescending { it.capturedAtMillis }
        return if (selectRecord) {
            state.copy(
                recentShots = sorted,
                selectedShotId = record.id,
                photoRevision = record.revision,
                lastOriginalSidecarPath = record.originalSidecarPath,
                lastReportSidecarPath = record.reportSidecarPath,
            )
        } else {
            state.copy(recentShots = sorted)
        }
    }

    /**
     * Switches the active shot inside Review to [shotId] cleanly (clearing transient AI recipe & banners).
     */
    fun selectRecentShot(state: CameraUiState, shotId: String): CameraUiState {
        val target = state.recentShots.firstOrNull { it.id == shotId } ?: return state
        return state.copy(
            selectedShotId = target.id,
            photoRevision = target.revision,
            lastOriginalSidecarPath = target.originalSidecarPath,
            lastReportSidecarPath = target.reportSidecarPath,
            lastUserAdjustDelta = GooglePhotosControls.ZERO,
            lastAiRecipe = null,
            aiStrength = 1f,
            errorMessageRes = null,
            statusMessageRes = null,
            statusMessageText = null,
        )
    }

    /**
     * Removes [shotId] from the persisted Recent filmstrip and steps smoothly to the adjacent shot
     * (staying inside Review if any shots remain; closing Review ONLY when 0 shots remain).
     */
    fun removeShotAndStepToAdjacent(state: CameraUiState, shotId: String): CameraUiState {
        val currentList = state.recentShots
        val removedIdx = currentList.indexOfFirst { it.id == shotId }
        if (removedIdx < 0) {
            return if (currentList.isEmpty()) clearLastPhoto(state) else state
        }
        val remaining = currentList.filterNot { it.id == shotId }
        if (remaining.isEmpty()) {
            return clearLastPhoto(state).copy(
                recentShots = emptyList(),
                selectedShotId = null,
                photoRevision = 0L,
                lastUserAdjustDelta = GooglePhotosControls.ZERO,
            )
        }
        val nextIdx = removedIdx.coerceAtMost(remaining.lastIndex)
        val nextShot = remaining[nextIdx]
        return state.copy(
            recentShots = remaining,
            selectedShotId = nextShot.id,
            photoRevision = nextShot.revision,
            lastOriginalSidecarPath = nextShot.originalSidecarPath,
            lastReportSidecarPath = nextShot.reportSidecarPath,
            lastUserAdjustDelta = GooglePhotosControls.ZERO,
            lastAiRecipe = null,
            aiStrength = 1f,
            errorMessageRes = null,
            statusMessageRes = null,
            statusMessageText = null,
        )
    }

    /**
     * Stages a shot for 7-second undoable deletion: removes it from the visible filmstrip and
     * steps smoothly to the adjacent shot while preserving [pendingDeleteShot] for instant Undo.
     */
    fun stageDeleteWithUndo(state: CameraUiState, shotId: String): CameraUiState {
        val target = state.recentShots.firstOrNull { it.id == shotId } ?: return state
        return removeShotAndStepToAdjacent(state, shotId).copy(
            pendingDeleteShot = target,
        )
    }

    /**
     * Restores [pendingDeleteShot] back into the filmstrip and re-selects it cleanly.
     */
    fun undoPendingDelete(state: CameraUiState): CameraUiState {
        val pending = state.pendingDeleteShot ?: return state
        return upsertRecentShot(state, pending, selectRecord = true).copy(
            pendingDeleteShot = null,
            isReviewOpen = true,
            errorMessageRes = null,
            statusMessageRes = null,
            statusMessageText = null,
        )
    }

    fun clearPendingDelete(state: CameraUiState): CameraUiState {
        return state.copy(pendingDeleteShot = null)
    }
}
