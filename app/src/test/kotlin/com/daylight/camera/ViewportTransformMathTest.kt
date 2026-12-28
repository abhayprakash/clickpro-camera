package com.daylight.camera

import com.daylight.camera.gl.ViewportTransformMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTransformMathTest {

    @Test
    fun `center crop matches aspect ratios without distortion`() {
        // 4:3 buffer (1440x1080 -> rotated portrait 1080x1440, aspect 0.75) in 9:19.5 screen (1080x2340, aspect 0.4615)
        val portraitCrop = ViewportTransformMath.computeCenterCrop(
            bufferWidth = 1080,
            bufferHeight = 1440,
            viewWidth = 1080,
            viewHeight = 2340,
        )
        assertEquals(1f, portraitCrop.scaleY, 1e-5f)
        assertTrue(portraitCrop.scaleX < 1f)
        assertEquals((1f - portraitCrop.scaleX) * 0.5f, portraitCrop.offsetX, 1e-5f)
        assertEquals(0f, portraitCrop.offsetY, 1e-5f)

        // Identical aspect ratios -> identity UV
        val identity = ViewportTransformMath.computeCenterCrop(1080, 1440, 540, 720)
        assertEquals(1f, identity.scaleX, 1e-5f)
        assertEquals(1f, identity.scaleY, 1e-5f)
        assertEquals(0f, identity.offsetX, 1e-5f)
        assertEquals(0f, identity.offsetY, 1e-5f)

        // Zero/degenerate viewport -> safe identity
        val safe = ViewportTransformMath.computeCenterCrop(0, 1080, 1080, 1920)
        assertEquals(1f, safe.scaleX, 1e-5f)
        assertEquals(1f, safe.scaleY, 1e-5f)
    }

    @Test
    fun `ema alpha matches tau 0_25s smoothing curve and converges smoothly`() {
        assertEquals(0f, ViewportTransformMath.emaAlpha(0L), 1e-6f)
        // At dt = tau (250ms), alpha = 1 - 1/e ≈ 0.6321
        assertEquals(0.63212f, ViewportTransformMath.emaAlpha(250L, 0.25f), 1e-3f)
        // At ~6 Hz (166ms), alpha ≈ 0.485 (smooth, responsive, zero flicker)
        val alpha6Hz = ViewportTransformMath.emaAlpha(166L, 0.25f)
        assertTrue(alpha6Hz in 0.45f..0.52f)

        var smoothed = 0f
        repeat(20) {
            smoothed = ViewportTransformMath.lerp(smoothed, 1f, alpha6Hz)
        }
        assertEquals(1f, smoothed, 1e-4f)
    }
}
