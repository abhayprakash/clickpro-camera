package com.daylight.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.camera.core.CameraSelector
import com.daylight.camera.camera.CameraControlsMath
import com.daylight.camera.data.CaptureWorkflow
import com.daylight.camera.data.SaveFolder
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.Look
import com.daylight.colorengine.RuleReport

data class FocusReticleState(
    val normalizedX: Float,
    val normalizedY: Float,
    val token: Long,
)

data class CameraUiState(
    val lensFacing: Int = CameraSelector.LENS_FACING_BACK,
    val canSwitchCamera: Boolean = false,
    val hasFlashUnit: Boolean = true,
    val flashOption: FlashOption = FlashOption.OFF,
    val zoomRatio: Float = 1f,
    val minZoomRatio: Float = 1f,
    val maxZoomRatio: Float = 1f,
    val focusReticle: FocusReticleState? = null,
    val selectedLook: Look = Look.TRUE_BRIGHT,
    val brilliance: Float = 0f,
    val captureWorkflow: CaptureWorkflow = CaptureWorkflow.AUTO_SAVE,
    val saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
    val pendingCaptures: Int = 0,
    val shutterFlashToken: Long = 0L,
    val lastPhotoUri: Uri? = null,
    val lastThumbnail: Bitmap? = null,
    val lastReport: RuleReport? = null,
    val lastAutoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
    val lastOriginalSidecarPath: String? = null,
    val lastReportSidecarPath: String? = null,
    val pendingPhotosHandoffUri: Uri? = null,
    val isReviewOpen: Boolean = false,
    val isSavingAdjustment: Boolean = false,
    val errorMessageRes: Int? = null,
    val statusMessageRes: Int? = null,
) {
    fun toEngineConfig(): DaylightConfig = DaylightConfig(
        look = selectedLook,
        brilliance = brilliance.coerceIn(BrillianceMath.MIN_VALUE, BrillianceMath.MAX_VALUE),
        autoLevelHorizon = true,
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
        return state.copy(statusMessageRes = statusMessageRes)
    }

    fun clearStatus(state: CameraUiState): CameraUiState {
        return state.copy(statusMessageRes = null)
    }
}
