package com.daylight.colorengine

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Stage 4 (`M5`) — Multi-Scale Halo-Free Local Contrast / Bilateral Clarity (`COLOR_PHYSICS_SPEC.md` §3.4).
 *
 * Uses a 2-scale edge-aware separable bilateral filter (`r1 = max(4, floor(0.025 * min(W, H)))`,
 * `r2 = max(2, floor(0.006 * min(W, H)))`, `sigma_r = 0.09`) plus post-difference range edge-stopping
 * so textures (cobblestones, cliff rock, berries, espresso crema) gain crisp optical micro-contrast
 * while high-contrast silhouettes (`|ΔL| > 0.20`: horizons, rooflines, backlit heads) suffer `< 1%` halo overshoot.
 */
object LocalClarity : LocalClarityStage {

    override val isEnabled: Boolean = true

    private const val SIGMA_R: Float = 0.075f
    private const val INV_TWO_SIGMA_R_SQ: Float = 1.0f / (2.0f * SIGMA_R * SIGMA_R)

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

        val minDim = min(width, height)
        val r1 = max(4, (0.025f * minDim).toInt())
        val r2 = max(2, (0.006f * minDim).toInt())

        val blurCoarse = computeCoarseBilateral(width, height, lBase, r1)
        val blurFine = computeFineBilateral(width, height, lBase, r2)

        val out = FloatArray(n)
        for (i in 0 until n) {
            val lIn = lBase[i]
            val lTm = lToneMapped[i]
            val dCoarse = lIn - blurCoarse[i]
            val dFine = lIn - blurFine[i]
            val deltaMulti = 0.72f * dCoarse + 0.28f * dFine

            // Post-filter bilateral range edge-stopping guard (COLOR_PHYSICS_SPEC.md §3.4.2)
            val wEdge = exp(-deltaMulti * deltaMulti * INV_TWO_SIGMA_R_SQ)

            // Toe & highlight protection (tapers above 0.74 so bright lanterns/plates/skies never clip 255) + 62% skin attenuation
            val wRange = ColorSpace.smoothstep(0.15f, 0.30f, lTm) *
                (1f - ColorSpace.smoothstep(0.74f, 0.88f, lTm))
            val wSkinAtten = 1f - 0.62f * skinWeights[i].coerceIn(0f, 1f)

            val delta = strength * wSkinAtten * wRange * deltaMulti * wEdge
            out[i] = (lTm + delta).coerceIn(0.032f, 0.988f)
        }
        return out
    }

    private fun computeCoarseBilateral(width: Int, height: Int, src: FloatArray, r1Full: Int): FloatArray {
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
                down[dy * dw + dx] = 0.25f * (src[r0 + x0] + src[r0 + x1] + src[r1 + x0] + src[r1 + x1])
            }
        }

        val radiusHalf = max(2, (r1Full + 1) / 2)
        val blurredDown = separableBilateral9Tap(dw, dh, down, radiusHalf)

        // Joint Bilateral Upsample back to full resolution (prevents 1-2px bilinear step-edge bleed / dark halo!)
        val up = FloatArray(width * height)
        for (y in 0 until height) {
            val fy = ((y + 0.5f) * dh / height - 0.5f).coerceIn(0f, (dh - 1).toFloat())
            val y0 = fy.toInt().coerceIn(0, dh - 1)
            val y1 = min(dh - 1, y0 + 1)
            val wy = fy - y0
            val row0 = y0 * dw
            val row1 = y1 * dw
            val outRow = y * width
            for (x in 0 until width) {
                val center = src[outRow + x]
                val fx = ((x + 0.5f) * dw / width - 0.5f).coerceIn(0f, (dw - 1).toFloat())
                val x0 = fx.toInt().coerceIn(0, dw - 1)
                val x1 = min(dw - 1, x0 + 1)
                val wx = fx - x0

                val v00 = blurredDown[row0 + x0]
                val v10 = blurredDown[row0 + x1]
                val v01 = blurredDown[row1 + x0]
                val v11 = blurredDown[row1 + x1]

                val d00 = v00 - center
                val d10 = v10 - center
                val d01 = v01 - center
                val d11 = v11 - center

                val w00 = (1f - wx) * (1f - wy) * exp(-d00 * d00 * INV_TWO_SIGMA_R_SQ)
                val w10 = wx * (1f - wy) * exp(-d10 * d10 * INV_TWO_SIGMA_R_SQ)
                val w01 = (1f - wx) * wy * exp(-d01 * d01 * INV_TWO_SIGMA_R_SQ)
                val w11 = wx * wy * exp(-d11 * d11 * INV_TWO_SIGMA_R_SQ)

                val wSum = w00 + w10 + w01 + w11
                up[outRow + x] = if (wSum > 1e-6f) {
                    (w00 * v00 + w10 * v10 + w01 * v01 + w11 * v11) / wSum
                } else {
                    center
                }
            }
        }
        return up
    }

    private fun computeFineBilateral(width: Int, height: Int, src: FloatArray, r2: Int): FloatArray {
        val step1 = max(1, r2 / 2)
        val step2 = max(2, r2)
        val offsets = intArrayOf(-step2, -step1, 0, step1, step2)
        val spatialW = floatArrayOf(0.15f, 0.25f, 0.30f, 0.25f, 0.15f)
        return separableSparseBilateral(width, height, src, offsets, spatialW)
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

        val out = FloatArray(w * h)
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
                out[row + x] = if (sumW > 1e-6f) sumV / sumW else center
            }
        }
        return out
    }
}
