package com.daylight.camera

import com.daylight.camera.capture.BitmapOrientationDecoder
import com.daylight.camera.capture.CameraErrorMapper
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
        // 12 MP (4000x3000) -> sample 1
        assertEquals(1, BitmapOrientationDecoder.computeSampleSize(4000, 3000, 16_000_000L))

        // 48 MP (8000x6000) -> sample 2 (12 MP <= 12.5 MP ultra-high-res cap)
        val s48 = BitmapOrientationDecoder.computeSampleSize(8000, 6000, 16_000_000L)
        assertEquals(2, s48)
        assertTrue((8000L / s48) * (6000L / s48) <= 12_500_000L)

        // 108 MP (12000x9000) -> sample 4 (6.75 MP)
        val s108 = BitmapOrientationDecoder.computeSampleSize(12000, 9000, 16_000_000L)
        assertEquals(4, s108)
        assertTrue((12000L / s108) * (9000L / s108) <= 12_500_000L)

        // 200 MP (16320x12240) -> sample 4 (12.48 MP)
        val s200 = BitmapOrientationDecoder.computeSampleSize(16320, 12240, 16_000_000L)
        assertEquals(4, s200)
        assertTrue((16320L / s200) * (12240L / s200) <= 12_500_000L)
    }
}
