package com.daylight.camera

import com.daylight.camera.ui.BrillianceMath
import com.daylight.camera.ui.CameraStateReducer
import com.daylight.camera.ui.CameraUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrillianceControlTest {

    @Test
    fun `upward drag increases brilliance and downward drag decreases brilliance with strict clamping`() {
        // Track height 200px maps full travel to [-1, +1] (span 2.0)
        val brighter = BrillianceMath.applyDragDelta(current = 0f, deltaPx = -50f, trackHeightPx = 200f)
        assertEquals(0.5f, brighter, 1e-5f)

        val darker = BrillianceMath.applyDragDelta(current = 0f, deltaPx = 50f, trackHeightPx = 200f)
        assertEquals(-0.5f, darker, 1e-5f)

        val clampedHigh = BrillianceMath.applyDragDelta(current = 0.8f, deltaPx = -200f, trackHeightPx = 200f)
        assertEquals(1f, clampedHigh, 1e-5f)

        val clampedLow = BrillianceMath.applyDragDelta(current = -0.8f, deltaPx = 200f, trackHeightPx = 200f)
        assertEquals(-1f, clampedLow, 1e-5f)
    }

    @Test
    fun `center snap magnets tiny neutral offsets to exact zero and detects detent crossing`() {
        assertEquals(0f, BrillianceMath.applyCenterSnap(0.02f), 1e-6f)
        assertEquals(0f, BrillianceMath.applyCenterSnap(-0.03f), 1e-6f)
        assertEquals(0.25f, BrillianceMath.applyCenterSnap(0.25f), 1e-6f)

        assertTrue(BrillianceMath.crossedCenterDetent(previous = -0.1f, next = 0f))
        assertTrue(BrillianceMath.crossedCenterDetent(previous = 0.1f, next = 0f))
        assertTrue(BrillianceMath.crossedCenterDetent(previous = -0.05f, next = 0.05f))
        assertFalse(BrillianceMath.crossedCenterDetent(previous = 0.2f, next = 0.4f))
        assertFalse(BrillianceMath.crossedCenterDetent(previous = 0f, next = 0f))
    }

    @Test
    fun `double tap reset returns brilliance state and engine config to neutral zero`() {
        val adjusted = CameraStateReducer.updateBrilliance(CameraUiState(), 0.72f)
        assertEquals(0.72f, adjusted.toEngineConfig().brilliance, 1e-5f)

        val reset = CameraStateReducer.resetBrilliance(adjusted)
        assertEquals(0f, reset.brilliance, 1e-6f)
        assertEquals(0f, reset.toEngineConfig().brilliance, 1e-6f)
    }

    @Test
    fun `exposure compensation mapping stays gently bounded within 0_7 stops and handles unsupported range`() {
        // 1/3-stop hardware steps in [-12, +12]: +/- 1.0 brilliance -> +/- 0.7 stops -> +/- 2 steps
        assertEquals(0, BrillianceMath.mapBrillianceToExposureIndex(0f, -12, 12, 1f / 3f))
        assertEquals(2, BrillianceMath.mapBrillianceToExposureIndex(1f, -12, 12, 1f / 3f))
        assertEquals(-2, BrillianceMath.mapBrillianceToExposureIndex(-1f, -12, 12, 1f / 3f))

        // Narrow hardware range clamps cleanly
        assertEquals(1, BrillianceMath.mapBrillianceToExposureIndex(1f, -1, 1, 1f / 3f))

        // Unsupported / degenerate range returns 0 safely
        assertEquals(0, BrillianceMath.mapBrillianceToExposureIndex(0.8f, 0, 0, 1f / 3f))
        assertEquals(0, BrillianceMath.mapBrillianceToExposureIndex(0.8f, -6, 6, 0f))
    }
}
