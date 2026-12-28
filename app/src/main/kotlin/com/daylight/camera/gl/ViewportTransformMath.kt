package com.daylight.camera.gl

import kotlin.math.max

/**
 * Pure math computing center-crop (FILL_CENTER) UV scale/offset factors so CameraX
 * preview textures render edge-to-edge in OpenGL ES 3.0 without stretching or black bars.
 */
object ViewportTransformMath {

    data class CenterCropUv(
        val scaleX: Float,
        val scaleY: Float,
        val offsetX: Float,
        val offsetY: Float,
    )

    /**
     * Given the display-oriented buffer dimensions ([bufferWidth] x [bufferHeight]) and
     * GLSurfaceView viewport dimensions ([viewWidth] x [viewHeight]), returns UV scale
     * and offset in [0, 1] implementing FILL_CENTER center-crop.
     */
    fun computeCenterCrop(
        bufferWidth: Int,
        bufferHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
    ): CenterCropUv {
        if (bufferWidth <= 0 || bufferHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) {
            return CenterCropUv(scaleX = 1f, scaleY = 1f, offsetX = 0f, offsetY = 0f)
        }
        val bufferAspect = bufferWidth.toFloat() / bufferHeight.toFloat()
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()

        return if (bufferAspect > viewAspect) {
            // Source is wider than viewport -> crop horizontally.
            val scaleX = (viewAspect / bufferAspect).coerceIn(0.05f, 1f)
            CenterCropUv(
                scaleX = scaleX,
                scaleY = 1f,
                offsetX = (1f - scaleX) * 0.5f,
                offsetY = 0f,
            )
        } else {
            // Source is taller than viewport -> crop vertically.
            val scaleY = (bufferAspect / viewAspect).coerceIn(0.05f, 1f)
            CenterCropUv(
                scaleX = 1f,
                scaleY = scaleY,
                offsetX = 0f,
                offsetY = (1f - scaleY) * 0.5f,
            )
        }
    }

    /**
     * Computes EMA smoothing coefficient `alpha = 1 - exp(-dtSec / tauSec)` bounded cleanly.
     */
    fun emaAlpha(dtMillis: Long, tauSeconds: Float = 0.25f): Float {
        if (dtMillis <= 0L) return 0f
        val dtSec = (dtMillis / 1000.0).coerceIn(0.0, 2.0)
        val tau = max(0.01, tauSeconds.toDouble())
        return (1.0 - kotlin.math.exp(-dtSec / tau)).toFloat().coerceIn(0f, 1f)
    }

    fun lerp(current: Float, target: Float, alpha: Float): Float {
        return current + (target - current) * alpha
    }
}
