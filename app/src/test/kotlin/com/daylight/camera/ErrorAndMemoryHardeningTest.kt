package com.daylight.camera

import com.daylight.camera.capture.BitmapOrientationDecoder
import com.daylight.camera.capture.CameraErrorMapper
import com.daylight.camera.capture.DaylightCaptureProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ErrorAndMemoryHardeningTest {

    @Test
    fun `camera error mapper translates real world failures into calm jargon free messages`() {
        assertEquals(
            R.string.error_permission_needed,
            CameraErrorMapper.mapBindError(SecurityException("CAMERA permission revoked")),
        )
        assertEquals(
            R.string.error_camera_busy,
            CameraErrorMapper.mapBindError(IllegalStateException("CAMERA_IN_USE by another client")),
        )
        assertEquals(
            R.string.error_camera_unavailable,
            CameraErrorMapper.mapBindError(RuntimeException("unknown hardware error")),
        )
        assertEquals(
            R.string.error_storage_full,
            CameraErrorMapper.mapCaptureOrSaveError(
                IOException("write failed: ENOSPC (No space left on device)"),
                isSaveStage = true,
            ),
        )
        assertEquals(
            R.string.error_memory_low,
            CameraErrorMapper.mapCaptureOrSaveError(OutOfMemoryError("heap exhausted"), isSaveStage = true),
        )
        assertEquals(
            R.string.error_capture_failed,
            CameraErrorMapper.mapCaptureOrSaveError(RuntimeException("timeout"), isSaveStage = false),
        )
        assertEquals(
            R.string.error_save_failed,
            CameraErrorMapper.mapCaptureOrSaveError(IOException("stream closed"), isSaveStage = true),
        )
    }

    @Test
    fun `48MP and higher flagship sensors are automatically downsampled within safe memory budget`() {
        // 12 MP (4000x3000) and Pixel 12.53 MP (4080x3072) -> sample 1 at full largeHeap ceiling
        assertEquals(1, BitmapOrientationDecoder.computeSampleSize(4000, 3000, BitmapOrientationDecoder.DEFAULT_MAX_PIXELS))
        assertEquals(1, BitmapOrientationDecoder.computeSampleSize(4080, 3072, BitmapOrientationDecoder.DEFAULT_MAX_PIXELS))

        // 48 MP (8000x6000) -> sample 2 (12 MP)
        val s48 = BitmapOrientationDecoder.computeSampleSize(8000, 6000, 16_000_000L)
        assertEquals(2, s48)
        assertTrue((8000L / s48) * (6000L / s48) <= BitmapOrientationDecoder.DEFAULT_MAX_PIXELS)

        // 50 MP Pixel (8160x6144) -> sample 2 (12.53 MP, sharp full flagship capture!)
        val s50 = BitmapOrientationDecoder.computeSampleSize(8160, 6144, BitmapOrientationDecoder.DEFAULT_MAX_PIXELS)
        assertEquals(2, s50)
        assertTrue((8160L / s50) * (6144L / s50) <= BitmapOrientationDecoder.DEFAULT_MAX_PIXELS)

        // 108 MP (12000x9000) -> sample 4 (6.75 MP)
        val s108 = BitmapOrientationDecoder.computeSampleSize(12000, 9000, 16_000_000L)
        assertEquals(4, s108)
        assertTrue((12000L / s108) * (9000L / s108) <= BitmapOrientationDecoder.DEFAULT_MAX_PIXELS)

        // 200 MP (16320x12240) -> sample 4 (12.48 MP)
        val s200 = BitmapOrientationDecoder.computeSampleSize(16320, 12240, 16_000_000L)
        assertEquals(4, s200)
        assertTrue((16320L / s200) * (12240L / s200) <= BitmapOrientationDecoder.DEFAULT_MAX_PIXELS)
    }

    @Test
    fun `heap aware pixel budgets scale down cleanly on constrained devices`() {
        val mb = 1024L * 1024L
        assertEquals(13_500_000L, BitmapOrientationDecoder.computeSafeMaxPixels(512L * mb))
        assertEquals(9_000_000L, BitmapOrientationDecoder.computeSafeMaxPixels(256L * mb))
        assertEquals(5_500_000L, BitmapOrientationDecoder.computeSafeMaxPixels(192L * mb))

        assertEquals(
            listOf(13_500_000L, 6_000_000L, 3_200_000L),
            DaylightCaptureProcessor.buildRetryPixelCeilings(512L * mb),
        )
        assertEquals(
            listOf(5_500_000L, 3_200_000L),
            DaylightCaptureProcessor.buildRetryPixelCeilings(192L * mb),
        )
    }

    @Test
    fun `tiered OOM fallback recovers automatically at lower resolution after GC`() {
        val attemptedCeilings = mutableListOf<Long>()
        var gcCalls = 0
        val result = DaylightCaptureProcessor.executeWithOomFallback(
            ceilings = listOf(13_500_000L, 6_000_000L, 3_200_000L),
            onOomBeforeRetry = { gcCalls++ },
        ) { ceiling ->
            attemptedCeilings += ceiling
            if (ceiling > 6_000_000L) {
                throw OutOfMemoryError("Simulated tight heap at $ceiling px")
            }
            "saved-at-$ceiling"
        }

        assertEquals("saved-at-6000000", result)
        assertEquals(listOf(13_500_000L, 6_000_000L), attemptedCeilings)
        assertEquals(1, gcCalls)
    }
}
