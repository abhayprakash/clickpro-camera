package com.daylight.camera

import com.daylight.camera.camera.PreviewFrameConverter
import com.daylight.camera.gl.UniformSmoother
import com.daylight.colorengine.ShaderUniforms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniformSmootherAndConverterTest {

    @Test
    fun `uniform smoother converges smoothly without flicker and responds immediately to brilliance`() {
        val smoother = UniformSmoother(sceneTauSeconds = 0.25f)
        val day = ShaderUniforms(wbGainR = 1.0f, nightWeight = 0.0f, toneK1 = 0.10f, userBrilliance = 0f)
        val night = ShaderUniforms(wbGainR = 1.08f, nightWeight = 1.0f, toneK1 = 0.06f, userBrilliance = 0f)

        smoother.setTarget(day)
        val initial = smoother.step(1000L)
        assertEquals(0.0f, initial.nightWeight, 1e-5f)

        smoother.setTarget(night)
        // After 16ms (1 frame at 60fps), smoothing should move gradually (< 10% jump, zero flicker)
        val frame1 = smoother.step(1016L)
        assertTrue(frame1.nightWeight in 0.03f..0.10f)
        assertTrue(frame1.wbGainR in 1.002f..1.010f)

        // Immediate brilliance update reflects right away on next frame
        smoother.setUserBrillianceImmediate(0.65f)
        val immediate = smoother.step(1016L)
        assertEquals(0.65f, immediate.userBrilliance, 1e-5f)

        // After 1.5s of 16ms frames, converges closely to night target
        var t = 1016L
        var current = frame1
        repeat(95) {
            t += 16L
            current = smoother.step(t)
        }
        assertEquals(1.0f, current.nightWeight, 0.01f)
        assertEquals(1.08f, current.wbGainR, 0.002f)
        assertEquals(0.06f, current.toneK1, 0.002f)
    }

    @Test
    fun `preview frame converter unpacks padded RGBA_8888 stride into upright ARGB RgbImage`() {
        // 4x2 image with padded rowStride = 20 bytes (4 bytes padding per row)
        val width = 4
        val height = 2
        val rowStride = 20
        val bytes = ByteArray(rowStride * height)

        // Row 0, col 0 = pure red (255, 0, 0, 255)
        bytes[0] = 255.toByte()
        bytes[1] = 0
        bytes[2] = 0
        bytes[3] = 255.toByte()

        // Row 1, col 3 = pure blue (0, 0, 255, 255)
        val row1Col3 = rowStride + 3 * 4
        bytes[row1Col3] = 0
        bytes[row1Col3 + 1] = 0
        bytes[row1Col3 + 2] = 255.toByte()
        bytes[row1Col3 + 3] = 255.toByte()

        val rgb = PreviewFrameConverter.rgbaBytesToRgbImage(
            rgbaBytes = bytes,
            width = width,
            height = height,
            rowStride = rowStride,
            pixelStride = 4,
            maxEdge = 160,
        )

        assertEquals(4, rgb.width)
        assertEquals(2, rgb.height)
        assertEquals(0xFFFF0000.toInt(), rgb.argb[0])
        assertEquals(0xFF0000FF.toInt(), rgb.argb[7])
    }
}
