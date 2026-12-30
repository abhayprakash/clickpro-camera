package com.daylight.camera.camera

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.PreviewAnalysis
import com.daylight.colorengine.RgbImage
import kotlin.math.max

/**
 * Pure JVM helper converting CameraX RGBA_8888 plane bytes (with arbitrary row stride)
 * into a compact upright [RgbImage] proxy for [DaylightEngine.analyzePreviewFrame].
 */
object PreviewFrameConverter {

    fun rgbaBytesToRgbImage(
        rgbaBytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int = 4,
        maxEdge: Int = 160,
    ): RgbImage {
        require(width > 0 && height > 0) { "Invalid frame dimensions ${width}x${height}" }
        val step = max(1, max(width, height) / maxEdge.coerceAtLeast(1))
        val outW = max(1, (width + step - 1) / step)
        val outH = max(1, (height + step - 1) / step)
        val argb = IntArray(outW * outH)

        var dstIdx = 0
        for (oy in 0 until outH) {
            val sy = (oy * step).coerceAtMost(height - 1)
            val rowBase = sy * rowStride
            for (ox in 0 until outW) {
                val sx = (ox * step).coerceAtMost(width - 1)
                val offset = rowBase + sx * pixelStride
                if (offset + 2 < rgbaBytes.size) {
                    val r = rgbaBytes[offset].toInt() and 0xFF
                    val g = rgbaBytes[offset + 1].toInt() and 0xFF
                    val b = rgbaBytes[offset + 2].toInt() and 0xFF
                    argb[dstIdx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                } else {
                    argb[dstIdx] = 0xFF000000.toInt()
                }
                dstIdx++
            }
        }
        return RgbImage(width = outW, height = outH, argb = argb)
    }
}

/**
 * Throttled (~6 Hz) CameraX [ImageAnalysis.Analyzer] feeding [DaylightEngine.analyzePreviewFrame]
 * to drive both real-time GL shader uniforms and whisper-quiet live composition/light guidance.
 */
class PreviewAnalyzer(
    private val configProvider: () -> DaylightConfig,
    private val onAnalysis: (PreviewAnalysis) -> Unit,
    private val minIntervalMs: Long = 160L,
) : ImageAnalysis.Analyzer {

    @Volatile
    private var lastAnalyzedAtMs: Long = 0L
    @Volatile
    var paused: Boolean = false
    private var reusableBuffer: ByteArray = ByteArray(0)

    fun requestImmediateNextFrame() {
        lastAnalyzedAtMs = 0L
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (paused) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalyzedAtMs < minIntervalMs) return
            lastAnalyzedAtMs = now

            val plane = image.planes.firstOrNull() ?: return
            val byteBuffer = plane.buffer
            val size = byteBuffer.remaining()
            if (size <= 0) return

            if (reusableBuffer.size < size) {
                reusableBuffer = ByteArray(size)
            }
            byteBuffer.rewind()
            byteBuffer.get(reusableBuffer, 0, size)

            val proxy = PreviewFrameConverter.rgbaBytesToRgbImage(
                rgbaBytes = reusableBuffer,
                width = image.width,
                height = image.height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
            )
            val analysis = DaylightEngine.analyzePreviewFrame(proxy, configProvider())
            onAnalysis(analysis)
        } finally {
            image.close()
        }
    }
}
