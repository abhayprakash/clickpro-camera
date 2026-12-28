package com.daylight.colorengine

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Stage 4 (`M5`) — Multi-Scale Halo-Free Local Contrast / Bilateral Clarity (`COLOR_PHYSICS_SPEC.md` §3.4).
 *
 * Uses a 2-scale edge-aware separable bilateral filter (`r1 = max(4, floor(0.025 * min(W, H)))`,
 * `r2 = max(2, floor(0.006 * min(W, H)))`, `sigma_r = 0.075`) plus post-difference range edge-stopping
 * so textures (cobblestones, cliff rock, berries, espresso crema) gain crisp optical micro-contrast
 * while high-contrast silhouettes (`|ΔL| > 0.20`: horizons, rooflines, backlit heads) suffer `< 1%` halo overshoot.
 *
 * **Low-Memory Streaming Path (`prepareStreaming`)**:
 * Stores only a compact half-resolution coarse blur (`1 byte/px` at full res) plus a `(2*step2 + 1)`-row
 * ring buffer (`< 0.6 MB` even on 12.5 MP phone captures), avoiding all full-resolution intermediate
 * `FloatArray` allocations (~200 MB saved on 12 MP captures) while computing the exact same bilateral math.
 */
object LocalClarity : LocalClarityStage {

    override val isEnabled: Boolean = true

    private const val SIGMA_R: Float = 0.075f
    private const val INV_TWO_SIGMA_R_SQ: Float = 1.0f / (2.0f * SIGMA_R * SIGMA_R)

    /** Encodes OKLab `L ∈ [0f, 1.5f]` into an unsigned 16-bit `Short` (`0.000023` precision). */
    internal const val L16_MAX: Float = 1.5f
    internal const val L16_TO_FLOAT: Float = L16_MAX / 65535f
    internal const val FLOAT_TO_L16: Float = 65535f / L16_MAX

    internal fun encodeL16(l: Float): Short {
        val q = (l.coerceIn(0f, L16_MAX) * FLOAT_TO_L16).roundToInt().coerceIn(0, 65535)
        return q.toShort()
    }

    internal fun decodeL16(s: Short): Float = (s.toInt() and 0xFFFF) * L16_TO_FLOAT

    /**
     * Stateful row-streaming bilateral clarity evaluator.
     * Call [prepareRow] sequentially for `y = 0 until height`, then [clarifyPixel] for each `x`.
     */
    internal class StreamingClarityContext(
        private val width: Int,
        private val height: Int,
        private val lBase16: ShortArray,
        private val dw: Int,
        private val dh: Int,
        private val blurredDown: FloatArray,
        private val fineOffsets: IntArray,
        private val fineSpatialW: FloatArray,
    ) {
        private val maxOffset: Int = fineOffsets.last()
        private val ringSize: Int = 2 * maxOffset + 1
        private val horizRing: Array<FloatArray> = Array(ringSize) { FloatArray(width) }
        private val computedRowY: IntArray = IntArray(ringSize) { -1 }

        fun prepareRow(y: Int) {
            val minNeeded = max(0, y - maxOffset)
            val maxNeeded = min(height - 1, y + maxOffset)
            for (ry in minNeeded..maxNeeded) {
                val slot = ry % ringSize
                if (computedRowY[slot] != ry) {
                    computeHorizontalFineRow(ry, horizRing[slot])
                    computedRowY[slot] = ry
                }
            }
        }

        private fun computeHorizontalFineRow(ry: Int, dstRow: FloatArray) {
            val rowOff = ry * width
            val taps = fineOffsets.size
            val lastX = width - 1
            for (x in 0 until width) {
                val center = decodeL16(lBase16[rowOff + x])
                var sumW = 0f
                var sumV = 0f
                for (k in 0 until taps) {
                    var sx = x + fineOffsets[k]
                    if (sx < 0) sx = 0 else if (sx > lastX) sx = lastX
                    val v = decodeL16(lBase16[rowOff + sx])
                    val diff = v - center
                    val wr = exp(-diff * diff * INV_TWO_SIGMA_R_SQ)
                    val w = fineSpatialW[k] * wr
                    sumW += w
                    sumV += w * v
                }
                dstRow[x] = if (sumW > 1e-6f) sumV / sumW else center
            }
        }

        fun clarifyPixel(
            x: Int,
            y: Int,
            lIn: Float,
            lTm: Float,
            skinWeight: Float,
            strength: Float,
        ): Float {
            // 1. Inline 4-tap Joint Bilateral Upsample of half-res coarse blur (zero full-res buffer!)
            val fy = ((y + 0.5f) * dh / height - 0.5f).coerceIn(0f, (dh - 1).toFloat())
            val y0 = fy.toInt().coerceIn(0, dh - 1)
            val y1 = min(dh - 1, y0 + 1)
            val wy = fy - y0
            val fx = ((x + 0.5f) * dw / width - 0.5f).coerceIn(0f, (dw - 1).toFloat())
            val x0 = fx.toInt().coerceIn(0, dw - 1)
            val x1 = min(dw - 1, x0 + 1)
            val wx = fx - x0

            val r0 = y0 * dw
            val r1 = y1 * dw
            val v00 = blurredDown[r0 + x0]
            val v10 = blurredDown[r0 + x1]
            val v01 = blurredDown[r1 + x0]
            val v11 = blurredDown[r1 + x1]

            val d00 = v00 - lIn
            val d10 = v10 - lIn
            val d01 = v01 - lIn
            val d11 = v11 - lIn

            val w00 = (1f - wx) * (1f - wy) * exp(-d00 * d00 * INV_TWO_SIGMA_R_SQ)
            val w10 = wx * (1f - wy) * exp(-d10 * d10 * INV_TWO_SIGMA_R_SQ)
            val w01 = (1f - wx) * wy * exp(-d01 * d01 * INV_TWO_SIGMA_R_SQ)
            val w11 = wx * wy * exp(-d11 * d11 * INV_TWO_SIGMA_R_SQ)
            val wSumCoarse = w00 + w10 + w01 + w11
            val blurCoarse = if (wSumCoarse > 1e-6f) {
                (w00 * v00 + w10 * v10 + w01 * v01 + w11 * v11) / wSumCoarse
            } else {
                lIn
            }

            // 2. Inline 5-tap vertical fine bilateral from the compact ring buffer
            val centerH = horizRing[y % ringSize][x]
            var sumWF = 0f
            var sumVF = 0f
            val lastY = height - 1
            val taps = fineOffsets.size
            for (k in 0 until taps) {
                var sy = y + fineOffsets[k]
                if (sy < 0) sy = 0 else if (sy > lastY) sy = lastY
                val v = horizRing[sy % ringSize][x]
                val diff = v - centerH
                val wr = exp(-diff * diff * INV_TWO_SIGMA_R_SQ)
                val w = fineSpatialW[k] * wr
                sumWF += w
                sumVF += w * v
            }
            val blurFine = if (sumWF > 1e-6f) sumVF / sumWF else centerH

            // 3. Multi-scale edge-stopped clarity blend
            val dCoarse = lIn - blurCoarse
            val dFine = lIn - blurFine
            val deltaMulti = 0.72f * dCoarse + 0.28f * dFine
            val wEdge = exp(-deltaMulti * deltaMulti * INV_TWO_SIGMA_R_SQ)
            val wRange = ColorSpace.smoothstep(0.15f, 0.30f, lTm) *
                (1f - ColorSpace.smoothstep(0.74f, 0.88f, lTm))
            val wSkinAtten = 1f - 0.62f * skinWeight.coerceIn(0f, 1f)

            val delta = strength * wSkinAtten * wRange * deltaMulti * wEdge
            return (lTm + delta).coerceIn(0.032f, 0.988f)
        }
    }

    internal fun prepareStreaming(
        width: Int,
        height: Int,
        lBase16: ShortArray,
    ): StreamingClarityContext? {
        if (width < 4 || height < 4) return null
        val minDim = min(width, height)
        val r1Full = max(4, (0.025f * minDim).toInt())
        val r2 = max(2, (0.006f * minDim).toInt())

        val dw = max(2, (width + 1) / 2)
        val dh = max(2, (height + 1) / 2)
        val down = FloatArray(dw * dh)
        for (dy in 0 until dh) {
            val y0 = min(height - 1, dy * 2)
            val y1 = min(height - 1, y0 + 1)
            val r0 = y0 * width
            val r1 = y1 * width
            for (dx in 0 until dw) {
                val x0 = min(width - 1, dx * 2)
                val x1 = min(width - 1, x0 + 1)
                down[dy * dw + dx] = 0.25f * (
                    decodeL16(lBase16[r0 + x0]) +
                        decodeL16(lBase16[r0 + x1]) +
                        decodeL16(lBase16[r1 + x0]) +
                        decodeL16(lBase16[r1 + x1])
                    )
            }
        }

        val radiusHalf = max(2, (r1Full + 1) / 2)
        val blurredDown = separableBilateral9Tap(dw, dh, down, radiusHalf)

        val step1 = max(1, r2 / 2)
        val step2 = max(2, r2)
        val fineOffsets = intArrayOf(-step2, -step1, 0, step1, step2)
        val fineSpatialW = floatArrayOf(0.15f, 0.25f, 0.30f, 0.25f, 0.15f)

        return StreamingClarityContext(
            width = width,
            height = height,
            lBase16 = lBase16,
            dw = dw,
            dh = dh,
            blurredDown = blurredDown,
            fineOffsets = fineOffsets,
            fineSpatialW = fineSpatialW,
        )
    }

    override fun applyClarity(
        width: Int,
        height: Int,
        lBase: FloatArray,
        lToneMapped: FloatArray,
        skinWeights: FloatArray,
        strength: Float,
    ): FloatArray {
        val n = width * height
        if (strength <= 1e-4f || width < 4 || height < 4) {
            return lToneMapped
        }
        val lBase16 = ShortArray(n) { i -> encodeL16(lBase[i]) }
        val ctx = prepareStreaming(width, height, lBase16) ?: return lToneMapped
        val out = FloatArray(n)
        var idx = 0
        for (y in 0 until height) {
            ctx.prepareRow(y)
            for (x in 0 until width) {
                out[idx] = ctx.clarifyPixel(
                    x = x,
                    y = y,
                    lIn = lBase[idx],
                    lTm = lToneMapped[idx],
                    skinWeight = skinWeights[idx],
                    strength = strength,
                )
                idx++
            }
        }
        return out
    }

    private fun separableBilateral9Tap(w: Int, h: Int, src: FloatArray, radius: Int): FloatArray {
        val s1 = max(1, radius / 4)
        val s2 = max(2, radius / 2)
        val s3 = max(3, (radius * 3) / 4)
        val s4 = max(4, radius)
        val offsets = intArrayOf(-s4, -s3, -s2, -s1, 0, s1, s2, s3, s4)
        val sigmaS = radius * 0.55f
        val spatialW = FloatArray(9) { i ->
            val d = offsets[i].toFloat()
            exp(-d * d / (2f * sigmaS * sigmaS))
        }
        return separableSparseBilateral(w, h, src, offsets, spatialW)
    }

    private fun separableSparseBilateral(
        w: Int,
        h: Int,
        src: FloatArray,
        offsets: IntArray,
        spatialW: FloatArray,
    ): FloatArray {
        val taps = offsets.size
        val tmp = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val center = src[row + x]
                var sumW = 0f
                var sumV = 0f
                for (k in 0 until taps) {
                    val sx = (x + offsets[k]).coerceIn(0, w - 1)
                    val v = src[row + sx]
                    val diff = v - center
                    val wr = exp(-diff * diff * INV_TWO_SIGMA_R_SQ)
                    val weight = spatialW[k] * wr
                    sumW += weight
                    sumV += weight * v
                }
                tmp[row + x] = if (sumW > 1e-6f) sumV / sumW else center
            }
        }

        // Reuse `src` as output buffer in vertical pass to avoid allocating a third half-res array!
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val center = tmp[row + x]
                var sumW = 0f
                var sumV = 0f
                for (k in 0 until taps) {
                    val sy = (y + offsets[k]).coerceIn(0, h - 1)
                    val v = tmp[sy * w + x]
                    val diff = v - center
                    val wr = exp(-diff * diff * INV_TWO_SIGMA_R_SQ)
                    val weight = spatialW[k] * wr
                    sumW += weight
                    sumV += weight * v
                }
                src[row + x] = if (sumW > 1e-6f) sumV / sumW else center
            }
        }
        return src
    }
}
