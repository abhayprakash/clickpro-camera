package com.daylight.camera

import androidx.camera.core.CameraSelector
import com.daylight.camera.capture.BitmapOrientationDecoder
import com.daylight.camera.ui.CameraStateReducer
import com.daylight.camera.ui.CameraUiState
import com.daylight.colorengine.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraUiStateTest {

    @Test
    fun `default state starts on back camera with True Bright look and zero brilliance`() {
        val state = CameraUiState()
        assertEquals(CameraSelector.LENS_FACING_BACK, state.lensFacing)
        assertEquals(Look.TRUE_BRIGHT, state.selectedLook)
        assertEquals(0f, state.brilliance, 1e-6f)
        assertEquals(0, state.pendingCaptures)
        assertNull(state.errorMessageRes)

        val config = state.toEngineConfig()
        assertEquals(Look.TRUE_BRIGHT, config.look)
        assertEquals(0f, config.brilliance, 1e-6f)
        assertEquals(true, config.autoLevelHorizon)
    }

    @Test
    fun `toggle lens switches between back and front only when second camera exists`() {
        val singleCamera = CameraUiState(canSwitchCamera = false)
        assertEquals(
            CameraSelector.LENS_FACING_BACK,
            CameraStateReducer.toggleLens(singleCamera).lensFacing,
        )

        val dualCamera = CameraStateReducer.onCameraBound(singleCamera, canSwitch = true)
        val flippedToFront = CameraStateReducer.toggleLens(dualCamera)
        assertEquals(CameraSelector.LENS_FACING_FRONT, flippedToFront.lensFacing)

        val flippedBack = CameraStateReducer.toggleLens(flippedToFront)
        assertEquals(CameraSelector.LENS_FACING_BACK, flippedBack.lensFacing)
    }

    @Test
    fun `brilliance clamps to valid unitless range and resets cleanly`() {
        val base = CameraUiState()
        assertEquals(1f, CameraStateReducer.updateBrilliance(base, 3.5f).brilliance, 1e-6f)
        assertEquals(-1f, CameraStateReducer.updateBrilliance(base, -2.1f).brilliance, 1e-6f)

        val adjusted = CameraStateReducer.updateBrilliance(base, 0.45f)
        assertEquals(0f, CameraStateReducer.resetBrilliance(adjusted).brilliance, 1e-6f)
    }

    @Test
    fun `look selection updates engine config faithfully`() {
        val golden = CameraStateReducer.selectLook(CameraUiState(), Look.GOLDEN)
        assertEquals(Look.GOLDEN, golden.toEngineConfig().look)

        val crisp = CameraStateReducer.selectLook(golden, Look.CRISP)
        assertEquals(Look.CRISP, crisp.toEngineConfig().look)
    }

    @Test
    fun `shutter trigger clears prior errors and advances flash token`() {
        val withError = CameraStateReducer.onError(CameraUiState(), R.string.error_capture_failed)
        assertEquals(R.string.error_capture_failed, withError.errorMessageRes)

        val triggered = CameraStateReducer.onShutterTriggered(withError, flashToken = 42L)
        assertEquals(42L, triggered.shutterFlashToken)
        assertNull(triggered.errorMessageRes)
    }

    @Test
    fun `oom decoder sample size keeps extreme megapixel sensors within memory budget`() {
        // 12 MP -> sample 1
        assertEquals(1, BitmapOrientationDecoder.computeSampleSize(4000, 3000, 16_000_000L))
        // 50 MP (8160 x 6120 = 49.9 MP) -> sample 2 (12.5 MP)
        assertEquals(2, BitmapOrientationDecoder.computeSampleSize(8160, 6120, 16_000_000L))
        // 200 MP (16320 x 12240) -> sample 4 (12.5 MP)
        assertEquals(4, BitmapOrientationDecoder.computeSampleSize(16320, 12240, 16_000_000L))
    }

    @Test
    fun `review stays closed without a saved photo and clears cleanly on delete`() {
        val empty = CameraUiState()
        assertEquals(false, CameraStateReducer.openReview(empty).isReviewOpen)

        val withReviewOpen = empty.copy(
            isReviewOpen = true,
            lastOriginalSidecarPath = "/tmp/orig.jpg",
            lastReportSidecarPath = "/tmp/orig.jpg.report.json",
        )
        val closed = CameraStateReducer.closeReview(withReviewOpen)
        assertEquals(false, closed.isReviewOpen)

        val cleared = CameraStateReducer.clearLastPhoto(withReviewOpen)
        assertEquals(false, cleared.isReviewOpen)
        assertNull(cleared.lastPhotoUri)
        assertNull(cleared.lastReport)
        assertNull(cleared.lastOriginalSidecarPath)
        assertNull(cleared.lastReportSidecarPath)
    }
}
