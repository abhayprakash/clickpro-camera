package com.daylight.colorengine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Standalone, zero-dependency, pure-Kotlin suite of fast mobile-safe on-device image processing
 * algorithms prototyped and benchmarked for ClickPro's default **True Color** mode.
 *
 * Includes:
 * 1. [FastGuidedClarity] — O(N) quarter-resolution Fast Guided Filter (He & Sun, 2015) with
 *    exact sliding-window box sums (zero integral-image cancellation), bilinear `(a, b)` upsample,
 *    and branchless algebraic edge-stopping (zero range-LUT loads, zero ring buffers).
 * 2. [FastAdaptiveExposure] — Single-pass 256-bin histogram adaptive exposure estimator
 *    (shadow-lift + highlight-protection shoulder) compiled to a slope-bounded `[0.35, 1.65]` LUT.
 * 3. [FastWhiteBalance] — Fast Shades-of-Gray (Minkowski `p = 6`, 3 multiplies via `x2*x2*x2`)
 *    and Gray-World (`p = 1`) illuminant estimators with luminance-normalized partial adaptation
 *    and optional highlight/shadow/skin safety gating.
 *
 * Deliberately decoupled from `DaylightEngine`, `LocalClarity`, and `PerceptualColor` so it can
 * be compiled, benchmarked, and promoted independently.
 */
object FastMobileAlgorithms {

    // ============================================================================================
    // 1. Fast Guided Filter Local Contrast (O(N), quarter-res sliding-window box sums)
    // ============================================================================================

    object FastGuidedClarity {

        /** Default regularization matching `LocalClarity.SIGMA_R = 0.075f` (`0.075^2`). */
        const val DEFAULT_EPS: Float = 0.075f * 0.075f

        /** Prepared quarter-resolution guided filter coefficients `(meanA, meanB)`. */
        class GuidedContext(
            val width: Int,
            val height: Int,
            val dw: Int,
            val dh: Int,
            val meanA: FloatArray,
            val meanB: FloatArray,
            val eps: Float,
        )

        /**
         * Exact O(N) separable sliding-window box mean: `src -> scratch -> dst`.
         * Reuses [scratch] with zero per-call heap allocations.
         * Clamped border semantics match standard bilateral/guided filter padding.
         */
        fun boxMeanFast(
            src: FloatArray,
            dst: FloatArray,
            w: Int,
            h: Int,
            radius: Int,
            scratch: FloatArray,
        ) {
            val r = max(1, radius)
            val winSize = 2 * r + 1
            val invWin = (1.0 / winSize.toDouble())
            val lastX = w - 1
            val lastY = h - 1

            // Horizontal pass: src -> scratch
            ParallelRows.forRowStripes(w, h) { _, yStart, yEnd ->
                for (y in yStart until yEnd) {
                    val rowOff = y * w
                    var sum = src[rowOff].toDouble() * (r + 1)
                    var k = 1
                    while (k <= r) {
                        val sx = if (k < w) k else lastX
                        sum += src[rowOff + sx]
                        k++
                    }
                    var x = 0
                    while (x < w) {
                        scratch[rowOff + x] = (sum * invWin).toFloat()
                        val subX = x - r
                        val addX = x + r + 1
                        val vSub = src[rowOff + (if (subX < 0) 0 else subX)]
                        val vAdd = src[rowOff + (if (addX > lastX) lastX else addX)]
                        sum += (vAdd - vSub)
                        x++
                    }
                }
            }

            // Vertical pass: scratch -> dst (column-striped inside each worker via row-friendly tiling?
            // Simpler & L2-friendly: stripe by row chunks or column chunks; row-wise running sum would need a col buffer.
            // Use a thread-local row accumulator so EVERY memory access is strictly contiguous along x!)
            ParallelRows.forRowStripes(w, h) { _, yStart, yEnd ->
                val colSum = DoubleArray(w)
                // Initialize window centered at yStart
                var dy = -r
                while (dy <= r) {
                    val sy = (yStart + dy).coerceIn(0, lastY)
                    val sOff = sy * w
                    var x = 0
                    while (x < w) {
                        colSum[x] += scratch[sOff + x]
                        x++
                    }
                    dy++
                }
                var y = yStart
                while (y < yEnd) {
                    val dOff = y * w
                    var x = 0
                    while (x < w) {
                        dst[dOff + x] = (colSum[x] * invWin).toFloat()
                        x++
                    }
                    if (y + 1 < yEnd) {
                        val subY = (y - r).coerceIn(0, lastY)
                        val addY = (y + r + 1).coerceIn(0, lastY)
                        val subOff = subY * w
                        val addOff = addY * w
                        x = 0
                        while (x < w) {
                            colSum[x] += scratch[addOff + x] - scratch[subOff + x]
                            x++
                        }
                    }
                    y++
                }
            }
        }

        /**
         * Prepares quarter-resolution Guided Filter linear coefficients `(meanA, meanB)`.
         * `downStep` defaults to `4` for images with `min(w, h) > 1024`, else `2`.
         */
        fun prepare(
            width: Int,
            height: Int,
            lBase: FloatArray,
            eps: Float = DEFAULT_EPS,
            downStepOverride: Int = 0,
        ): GuidedContext? {
            if (width < 4 || height < 4) return null
            val minDim = min(width, height)
            val rFull = max(4, (0.025f * minDim).toInt())
            val downStep = if (downStepOverride > 0) downStepOverride else if (minDim > 1024) 4 else 2
            val dw = max(2, (width + downStep - 1) / downStep)
            val dh = max(2, (height + downStep - 1) / downStep)
            val dn = dw * dh

            val down = FloatArray(dn)
            val downSq = FloatArray(dn)

            // 1. Downscale luminance + square in one pass
            ParallelRows.forRowStripes(dw, dh) { _, yStart, yEnd ->
                if (downStep == 2) {
                    for (dy in yStart until yEnd) {
                        val y0 = min(height - 1, dy * 2)
                        val y1 = min(height - 1, y0 + 1)
                        val r0 = y0 * width
                        val r1 = y1 * width
                        val dstRow = dy * dw
                        for (dx in 0 until dw) {
                            val x0 = min(width - 1, dx * 2)
                            val x1 = min(width - 1, x0 + 1)
                            val v = 0.25f * (
                                lBase[r0 + x0] + lBase[r0 + x1] +
                                    lBase[r1 + x0] + lBase[r1 + x1]
                                )
                            down[dstRow + dx] = v
                            downSq[dstRow + dx] = v * v
                        }
                    }
                } else {
                    for (dy in yStart until yEnd) {
                        val y0 = min(height - 1, dy * downStep)
                        val y2 = min(height - 1, y0 + (downStep / 2))
                        val r0 = y0 * width
                        val r2Row = y2 * width
                        val dstRow = dy * dw
                        for (dx in 0 until dw) {
                            val x0 = min(width - 1, dx * downStep)
                            val x2 = min(width - 1, x0 + (downStep / 2))
                            val v = 0.25f * (
                                lBase[r0 + x0] + lBase[r0 + x2] +
                                    lBase[r2Row + x0] + lBase[r2Row + x2]
                                )
                            down[dstRow + dx] = v
                            downSq[dstRow + dx] = v * v
                        }
                    }
                }
            }

            val rDown = max(2, (rFull + downStep - 1) / downStep)
            val meanI = FloatArray(dn)
            val meanII = FloatArray(dn)
            val scratch = FloatArray(dn)

            // 2. Box mean of I and I^2
            boxMeanFast(down, meanI, dw, dh, rDown, scratch)
            boxMeanFast(downSq, meanII, dw, dh, rDown, scratch)

            // 3. Linear regression coefficients a, b (reuse down & downSq as a & b!)
            val aBuf = down
            val bBuf = downSq
            var i = 0
            while (i < dn) {
                val m = meanI[i]
                val varI = (meanII[i] - m * m).coerceAtLeast(0f)
                val a = varI / (varI + eps)
                aBuf[i] = a
                bBuf[i] = m - a * m
                i++
            }

            // 4. Smooth a and b to get meanA, meanB (reuse meanI & meanII as outputs!)
            val meanA = meanI
            val meanB = meanII
            boxMeanFast(aBuf, meanA, dw, dh, rDown, scratch)
            boxMeanFast(bBuf, meanB, dw, dh, rDown, scratch)

            return GuidedContext(
                width = width,
                height = height,
                dw = dw,
                dh = dh,
                meanA = meanA,
                meanB = meanB,
                eps = eps,
            )
        }

        /**
         * Prepares a quarter-resolution guided filter directly from packed 16-bit OKLab L (`lBase16`),
         * avoiding any extra 50 MB full-res FloatArray copy on 12.5 MP captures.
         */
        fun prepareFromL16(
            width: Int,
            height: Int,
            lBase16: ShortArray,
            eps: Float = DEFAULT_EPS,
            downStepOverride: Int = 0,
        ): GuidedContext? {
            if (width < 4 || height < 4) return null
            val minDim = min(width, height)
            val rFull = max(4, (0.025f * minDim).toInt())
            val downStep = if (downStepOverride > 0) downStepOverride else if (minDim > 1024) 4 else 2
            val dw = max(2, (width + downStep - 1) / downStep)
            val dh = max(2, (height + downStep - 1) / downStep)
            val dn = dw * dh

            val down = FloatArray(dn)
            val downSq = FloatArray(dn)
            val l16Scale = LocalClarity.L16_TO_FLOAT

            ParallelRows.forRowStripes(dw, dh) { _, yStart, yEnd ->
                if (downStep == 2) {
                    for (dy in yStart until yEnd) {
                        val y0 = min(height - 1, dy * 2)
                        val y1 = min(height - 1, y0 + 1)
                        val r0 = y0 * width
                        val r1 = y1 * width
                        val dstRow = dy * dw
                        for (dx in 0 until dw) {
                            val x0 = min(width - 1, dx * 2)
                            val x1 = min(width - 1, x0 + 1)
                            val v = 0.25f * l16Scale * (
                                (lBase16[r0 + x0].toInt() and 0xFFFF) +
                                    (lBase16[r0 + x1].toInt() and 0xFFFF) +
                                    (lBase16[r1 + x0].toInt() and 0xFFFF) +
                                    (lBase16[r1 + x1].toInt() and 0xFFFF)
                                )
                            down[dstRow + dx] = v
                            downSq[dstRow + dx] = v * v
                        }
                    }
                } else {
                    val half = downStep / 2
                    for (dy in yStart until yEnd) {
                        val y0 = min(height - 1, dy * downStep)
                        val y2 = min(height - 1, y0 + half)
                        val r0 = y0 * width
                        val r2Row = y2 * width
                        val dstRow = dy * dw
                        for (dx in 0 until dw) {
                            val x0 = min(width - 1, dx * downStep)
                            val x2 = min(width - 1, x0 + half)
                            val v = 0.25f * l16Scale * (
                                (lBase16[r0 + x0].toInt() and 0xFFFF) +
                                    (lBase16[r0 + x2].toInt() and 0xFFFF) +
                                    (lBase16[r2Row + x0].toInt() and 0xFFFF) +
                                    (lBase16[r2Row + x2].toInt() and 0xFFFF)
                                )
                            down[dstRow + dx] = v
                            downSq[dstRow + dx] = v * v
                        }
                    }
                }
            }

            val rDown = max(2, (rFull + downStep - 1) / downStep)
            val meanI = FloatArray(dn)
            val meanII = FloatArray(dn)
            val scratch = FloatArray(dn)

            boxMeanFast(down, meanI, dw, dh, rDown, scratch)
            boxMeanFast(downSq, meanII, dw, dh, rDown, scratch)

            val aBuf = down
            val bBuf = downSq
            var i = 0
            while (i < dn) {
                val m = meanI[i]
                val varI = (meanII[i] - m * m).coerceAtLeast(0f)
                val a = varI / (varI + eps)
                aBuf[i] = a
                bBuf[i] = m - a * m
                i++
            }

            val meanA = meanI
            val meanB = meanII
            boxMeanFast(aBuf, meanA, dw, dh, rDown, scratch)
            boxMeanFast(bBuf, meanB, dw, dh, rDown, scratch)

            return GuidedContext(
                width = width,
                height = height,
                dw = dw,
                dh = dh,
                meanA = meanA,
                meanB = meanB,
                eps = eps,
            )
        }

        /**
         * Zero-ring-buffer thread-private streaming cursor for fused Pass 2 clarity evaluation
         * using bilinearly upsampled `(meanA, meanB)` + lightweight 3-tap micro-detail.
         */
        class GuidedStripeCursor(
            private val ctx: GuidedContext,
            private val lBase16: ShortArray,
        ) {
            private val width = ctx.width
            private val height = ctx.height
            private val dw = ctx.dw
            private val dh = ctx.dh
            private val meanA = ctx.meanA
            private val meanB = ctx.meanB
            private val eps = ctx.eps
            private val scaleYToDown = dh.toFloat() / height.toFloat()
            private val maxDhF = (dh - 1).toFloat()
            private val lastDh = dh - 1
            private val fineStep = max(2, (0.006f * min(width, height)).toInt() / 2)
            private val lastX = width - 1
            private val l16Scale = LocalClarity.L16_TO_FLOAT

            private val colX0 = IntArray(width)
            private val colX1 = IntArray(width)
            private val colWx = FloatArray(width)

            init {
                val scaleXToDown = dw.toFloat() / width.toFloat()
                val maxDwF = (dw - 1).toFloat()
                val lastDw = dw - 1
                for (x in 0 until width) {
                    val fx = ((x + 0.5f) * scaleXToDown - 0.5f).coerceIn(0f, maxDwF)
                    val x0 = fx.toInt().coerceIn(0, lastDw)
                    colX0[x] = x0
                    colX1[x] = if (x0 + 1 < dw) x0 + 1 else x0
                    colWx[x] = fx - x0
                }
            }

            private var curR0 = 0
            private var curR1 = 0
            private var curWy = 0f
            private var curOmWy = 1f
            private var curRowOff = 0
            private var curRowUpOff = 0
            private var curRowDnOff = 0

            fun prepareRow(y: Int) {
                val fy = ((y + 0.5f) * scaleYToDown - 0.5f).coerceIn(0f, maxDhF)
                val y0 = fy.toInt().coerceIn(0, lastDh)
                val y1 = if (y0 + 1 < dh) y0 + 1 else y0
                curWy = fy - y0
                curOmWy = 1f - curWy
                curR0 = y0 * dw
                curR1 = y1 * dw
                curRowOff = y * width
                curRowUpOff = max(0, y - fineStep) * width
                curRowDnOff = min(height - 1, y + fineStep) * width
            }

            fun clarifyPixel(
                x: Int,
                lIn: Float,
                lTm: Float,
                skinWeight: Float,
                strength: Float,
            ): Float {
                val x0 = colX0[x]
                val x1 = colX1[x]
                val wx = colWx[x]
                val omWx = 1f - wx
                val wy = curWy
                val omWy = curOmWy
                val w00 = omWx * omWy
                val w10 = wx * omWy
                val w01 = omWx * wy
                val w11 = wx * wy

                val i00 = curR0 + x0
                val i10 = curR0 + x1
                val i01 = curR1 + x0
                val i11 = curR1 + x1

                val a = w00 * meanA[i00] + w10 * meanA[i10] + w01 * meanA[i01] + w11 * meanA[i11]
                val b = w00 * meanB[i00] + w10 * meanB[i10] + w01 * meanB[i01] + w11 * meanB[i11]
                val blurCoarse = a * lIn + b
                val rawDCoarse = lIn - blurCoarse
                val dCoarse = rawDCoarse * LocalClarity.fastRangeWeight(rawDCoarse)

                val xL = if (x > fineStep) x - fineStep else 0
                val xR = if (x + fineStep < lastX) x + fineStep else lastX
                val fL = (lBase16[curRowOff + xL].toInt() and 0xFFFF) * l16Scale
                val fR = (lBase16[curRowOff + xR].toInt() and 0xFFFF) * l16Scale
                val fU = (lBase16[curRowUpOff + x].toInt() and 0xFFFF) * l16Scale
                val fD = (lBase16[curRowDnOff + x].toInt() and 0xFFFF) * l16Scale
                val wfL = LocalClarity.fastRangeWeight(fL - lIn)
                val wfR = LocalClarity.fastRangeWeight(fR - lIn)
                val wfU = LocalClarity.fastRangeWeight(fU - lIn)
                val wfD = LocalClarity.fastRangeWeight(fD - lIn)
                val wfSum = 1f + wfL + wfR + wfU + wfD
                val blurFine = (lIn + wfL * fL + wfR * fR + wfU * fU + wfD * fD) / wfSum
                val dFine = lIn - blurFine
                val deltaMulti = 0.72f * dCoarse + 0.28f * dFine

                val wEdge = LocalClarity.fastRangeWeight(deltaMulti)
                val wRange = ColorSpace.smoothstep(0.15f, 0.30f, lTm) *
                    (1f - ColorSpace.smoothstep(0.74f, 0.88f, lTm))
                val wSkinAtten = 1f - 0.62f * skinWeight.coerceIn(0f, 1f)
                val delta = strength * wSkinAtten * wRange * deltaMulti * wEdge
                return (lTm + delta).coerceIn(0.032f, 0.988f)
            }
        }

        /**
         * Applies Fast Guided Filter local clarity at full resolution using bilinearly upsampled
         * `(meanA, meanB)` and branchless algebraic edge-stopping (`eps / (eps + d^2)`).
         *
         * Optional [includeMicroDetail] adds a lightweight 3-tap unrolled fine local contrast term
         * (`0.72 * dCoarse + 0.28 * dFine`) without any ring buffer or LUT lookup.
         */
        fun applyClarity(
            width: Int,
            height: Int,
            lBase: FloatArray,
            lToneMapped: FloatArray,
            skinWeights: FloatArray,
            strength: Float,
            eps: Float = DEFAULT_EPS,
            includeMicroDetail: Boolean = false,
            downStepOverride: Int = 0,
        ): FloatArray {
            if (strength <= 1e-4f || width < 4 || height < 4) return lToneMapped
            val ctx = prepare(width, height, lBase, eps, downStepOverride) ?: return lToneMapped
            return applyWithContext(ctx, lBase, lToneMapped, skinWeights, strength, includeMicroDetail)
        }

        fun applyWithContext(
            ctx: GuidedContext,
            lBase: FloatArray,
            lToneMapped: FloatArray,
            skinWeights: FloatArray,
            strength: Float,
            includeMicroDetail: Boolean = false,
        ): FloatArray {
            val width = ctx.width
            val height = ctx.height
            val dw = ctx.dw
            val dh = ctx.dh
            val meanA = ctx.meanA
            val meanB = ctx.meanB
            val eps = ctx.eps
            val out = FloatArray(width * height)

            // Precompute horizontal bilinear interpolation tables once
            val colX0 = IntArray(width)
            val colX1 = IntArray(width)
            val colWx = FloatArray(width)
            val scaleXToDown = dw.toFloat() / width.toFloat()
            val maxDwF = (dw - 1).toFloat()
            val lastDw = dw - 1
            for (x in 0 until width) {
                val fx = ((x + 0.5f) * scaleXToDown - 0.5f).coerceIn(0f, maxDwF)
                val x0 = fx.toInt().coerceIn(0, lastDw)
                colX0[x] = x0
                colX1[x] = if (x0 + 1 < dw) x0 + 1 else x0
                colWx[x] = fx - x0
            }

            val scaleYToDown = dh.toFloat() / height.toFloat()
            val maxDhF = (dh - 1).toFloat()
            val lastDh = dh - 1
            val fineStep = max(2, (0.006f * min(width, height)).toInt() / 2)

            ParallelRows.forRowStripes(width, height) { _, yStart, yEnd ->
                for (y in yStart until yEnd) {
                    val fy = ((y + 0.5f) * scaleYToDown - 0.5f).coerceIn(0f, maxDhF)
                    val y0 = fy.toInt().coerceIn(0, lastDh)
                    val y1 = if (y0 + 1 < dh) y0 + 1 else y0
                    val wy = fy - y0
                    val omWy = 1f - wy
                    val r0 = y0 * dw
                    val r1 = y1 * dw

                    val rowOff = y * width
                    val rowUpOff = max(0, y - fineStep) * width
                    val rowDnOff = min(height - 1, y + fineStep) * width

                    var x = 0
                    while (x < width) {
                        val idx = rowOff + x
                        val lIn = lBase[idx]
                        val lTm = lToneMapped[idx]

                        val x0 = colX0[x]
                        val x1 = colX1[x]
                        val wx = colWx[x]
                        val omWx = 1f - wx

                        val w00 = omWx * omWy
                        val w10 = wx * omWy
                        val w01 = omWx * wy
                        val w11 = wx * wy

                        val a = w00 * meanA[r0 + x0] + w10 * meanA[r0 + x1] +
                            w01 * meanA[r1 + x0] + w11 * meanA[r1 + x1]
                        val b = w00 * meanB[r0 + x0] + w10 * meanB[r0 + x1] +
                            w01 * meanB[r1 + x0] + w11 * meanB[r1 + x1]

                        val base = a * lIn + b
                        val dCoarse = lIn - base

                        val deltaMulti = if (includeMicroDetail) {
                            val xl = if (x >= fineStep) x - fineStep else 0
                            val xr = if (x + fineStep < width) x + fineStep else width - 1
                            val fineMean = 0.25f * (lBase[rowOff + xl] + lBase[rowOff + xr] + lBase[rowUpOff + x] + lBase[rowDnOff + x])
                            val dFine = lIn - fineMean
                            0.72f * dCoarse + 0.28f * dFine
                        } else {
                            dCoarse
                        }

                        // Branchless algebraic edge-stopping (matches Gaussian rolloff without LUT)
                        val wEdge = eps / (eps + deltaMulti * deltaMulti)

                        // Same tonal & skin attenuation envelope as LocalClarity
                        val wRange = smoothstepFast(0.15f, 0.30f, lTm) *
                            (1f - smoothstepFast(0.74f, 0.88f, lTm))
                        val sw = skinWeights[idx]
                        val wSkinAtten = 1f - 0.62f * (if (sw < 0f) 0f else if (sw > 1f) 1f else sw)

                        val delta = strength * wSkinAtten * wRange * deltaMulti * wEdge
                        val v = lTm + delta
                        out[idx] = if (v < 0.032f) 0.032f else if (v > 0.988f) 0.988f else v
                        x++
                    }
                }
            }

            return out
        }

        private fun smoothstepFast(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).let { if (it <= 0f) 0f else if (it >= 1f) 1f else it }
            return t * t * (3f - 2f * t)
        }
    }

    // ============================================================================================
    // 2. Fast Adaptive Auto-Exposure (1-pass 256-bin histogram on 160px proxy -> LUT)
    // ============================================================================================

    object FastAdaptiveExposure {

        data class ExposureStats(
            val p1: Float,
            val p5: Float,
            val p25: Float,
            val p50: Float,
            val p75: Float,
            val p95: Float,
            val p99: Float,
            val shadowLift: Float,
            val highlightKnee: Float,
            val highlightCeiling: Float,
            val gamma: Float,
            val isApplied: Boolean,
        )

        /**
         * Compiled 256-entry luminance tone LUT + metadata.
         * Guaranteed monotonic, slope-bounded near `[0.35, 1.65]` on `[0.03, 0.96]`,
         * with highlight rolloff capped at `<= 0.992f` so `clipHi` stays at 0%.
         */
        class ExposureLut(
            val lut: FloatArray,
            val stats: ExposureStats,
        ) {
            fun evaluate(l: Float): Float {
                val clamped = if (l <= 0f) 0f else if (l >= 1f) 1f else l
                val pos = clamped * 255f
                val i0 = pos.toInt().coerceIn(0, 254)
                val f = pos - i0
                return lut[i0] * (1f - f) + lut[i0 + 1] * f
            }
        }

        /**
         * Computes exposure stats and compiles the 256-entry tone LUT in a single pass
         * over a proxy luminance buffer (e.g. `160px` wide).
         *
         * Designed specifically to lift genuinely dull/underexposed images while leaving
         * well-exposed photos, intentional night scenes (`p50 < 0.16 && p95 < 0.55`),
         * and crisp high-key scenes virtually untouched.
         */
        fun analyzeAndBuildLut(
            lProxy: FloatArray,
            maxShadowLift: Float = 0.34f,
            targetMidtone: Float = 0.48f,
        ): ExposureLut {
            val n = lProxy.size
            if (n == 0) {
                val identity = FloatArray(256) { it / 255f }
                return ExposureLut(
                    identity,
                    ExposureStats(0f, 0f, 0f, 0.5f, 0.5f, 1f, 1f, 0f, 0.85f, 0.992f, 1f, false),
                )
            }

            // 1. Single-pass 256-bin histogram
            val hist = IntArray(256)
            var i = 0
            while (i < n) {
                val v = lProxy[i]
                val bin = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
                hist[bin]++
                i++
            }

            fun percentile(q: Float): Float {
                val target = (n * q).toInt().coerceIn(0, n - 1)
                var acc = 0
                var b = 0
                while (b < 256) {
                    acc += hist[b]
                    if (acc > target) return b / 255f
                    b++
                }
                return 1f
            }

            val p1 = percentile(0.01f)
            val p5 = percentile(0.05f)
            val p25 = percentile(0.25f)
            val p50 = percentile(0.50f)
            val p75 = percentile(0.75f)
            val p95 = percentile(0.95f)
            val p99 = percentile(0.99f)

            // Detect intentional low-key / night scenes so we don't blow out night atmosphere
            val nightGate = if (p50 < 0.24f && p75 < 0.42f) {
                smoothstep(0.14f, 0.24f, p50)
            } else {
                1f
            }

            // 2. Shadow-lift strength: only fires when midtones are genuinely dark/dull
            val deficit = (targetMidtone - p50).coerceAtLeast(0f)
            val drSpread = smoothstep(0.06f, 0.22f, p95 - p5)
            // Keep lifted shadows conservative when highlights are already bright so contrast stays natural
            val rawLift = (deficit * 1.15f).coerceIn(0f, maxShadowLift) * drSpread * nightGate

            // Mild gamma derived from shadow lift (1.0 = identity, < 1.0 lifts shadows & midtones)
            val gamma = (1.0f - rawLift * 0.78f).coerceIn(0.68f, 1.0f)

            // 3. Highlight protection knee (always starts gently before clipping)
            val hiKnee = p95.coerceIn(0.74f, 0.88f)
            val hiCeiling = 0.992f // hard cap so clipHi stays 0%

            val lut = FloatArray(256)
            val isApplied = rawLift > 0.005f || p99 > 0.94f

            // Build raw curve
            for (b in 0..255) {
                val x = b / 255f
                if (!isApplied) {
                    lut[b] = x
                    continue
                }

                // Anchor true black toe smoothly so blacks are never milky or crushed
                val blackMask = smoothstep(p1 * 0.5f, max(p1 + 0.08f, 0.16f), x)
                val lifted = x.toDouble().pow(gamma.toDouble()).toFloat()
                // Blend lifted curve with identity using black-anchor mask and highlight taper
                val hiTaper = 1f - smoothstep(0.62f, 0.92f, x)
                var y = x + (lifted - x) * blackMask * (0.28f + 0.72f * hiTaper)

                // Smooth C1 highlight shoulder protecting [hiKnee, 1.0] -> [hiKnee, hiCeiling]
                if (y > hiKnee) {
                    val span = (1f - hiKnee).coerceAtLeast(1e-4f)
                    val outSpan = (hiCeiling - hiKnee).coerceAtLeast(1e-4f)
                    val t = ((y - hiKnee) / span).coerceIn(0f, 1.5f)
                    // Soft rational shoulder: t / (1 + k * t) scaled cleanly
                    val k = 0.55f
                    val compressed = (t / (1f + k * t)) * (1f + k)
                    y = hiKnee + outSpan * compressed.coerceIn(0f, 1f)
                }

                lut[b] = y.coerceIn(0f, hiCeiling)
            }

            // 4. Enforce monotonicity & bounded slope [0.35, 1.65] (forward + backward clamp)
            val dx = 1f / 255f
            val minStep = 0.35f * dx
            val maxStep = 1.65f * dx
            lut[0] = lut[0].coerceIn(0f, 0.04f)
            for (b in 1..255) {
                val lo = lut[b - 1] + minStep
                val hi = min(hiCeiling, lut[b - 1] + maxStep)
                lut[b] = lut[b].coerceIn(lo, max(lo, hi))
            }
            // Gently pin endpoint <= hiCeiling
            if (lut[255] > hiCeiling) {
                val scale = hiCeiling / lut[255]
                for (b in 0..255) lut[b] *= scale
            }

            return ExposureLut(
                lut = lut,
                stats = ExposureStats(
                    p1 = p1,
                    p5 = p5,
                    p25 = p25,
                    p50 = p50,
                    p75 = p75,
                    p95 = p95,
                    p99 = p99,
                    shadowLift = rawLift,
                    highlightKnee = hiKnee,
                    highlightCeiling = hiCeiling,
                    gamma = gamma,
                    isApplied = isApplied,
                ),
            )
        }

        /**
         * Applies [lut] in-place to linear/gamma luminance or per-pixel OKLab `L` array.
         */
        fun applyToLuminance(lBuf: FloatArray, lut: ExposureLut): FloatArray {
            val table = lut.lut
            val out = FloatArray(lBuf.size)
            var i = 0
            while (i < lBuf.size) {
                val v = lBuf[i]
                val clamped = if (v <= 0f) 0f else if (v >= 1f) 1f else v
                val pos = clamped * 255f
                val i0 = pos.toInt().let { if (it > 254) 254 else it }
                val f = pos - i0
                out[i] = table[i0] * (1f - f) + table[i0 + 1] * f
                i++
            }
            return out
        }

        private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
    }

    // ============================================================================================
    // 3. Shades-of-Gray (Minkowski p=6) vs Gray-World (p=1) White Balance
    // ============================================================================================

    object FastWhiteBalance {

        data class WbEstimate(
            val rGain: Float,
            val gGain: Float,
            val bGain: Float,
            val illuminantR: Float,
            val illuminantG: Float,
            val illuminantB: Float,
            val sampleCount: Int,
            val adaptationStrength: Float,
        )

        /**
         * Estimates scene illuminant and luminance-normalized linear-RGB gains using either:
         * - Gray-World (`useMinkowskiP6 = false`, `p = 1`)
         * - Shades-of-Gray (`useMinkowskiP6 = true`, `p = 6`, computed with 3 multiplies: `x2*x2*x2`)
         *
         * Automatically masks clipped highlights (`max > 0.98`), deep shadow noise (`max < 0.03`),
         * and (optionally) high-chroma skin-like hues so large portraits don't drift cool/green.
         *
         * All gains are strictly luminance-normalized (`Rec.709 Y == 1.0`) and clamped to
         * `[minGain, maxGain]` with partial chromatic adaptation `[0..1]`.
         */
        fun estimateGains(
            linearR: FloatArray,
            linearG: FloatArray,
            linearB: FloatArray,
            useMinkowskiP6: Boolean,
            adaptationStrength: Float = 0.50f,
            maskSkinAndExtremes: Boolean = true,
            minGain: Float = 0.88f,
            maxGain: Float = 1.14f,
        ): WbEstimate {
            val n = min(linearR.size, min(linearG.size, linearB.size))
            if (n == 0) {
                return WbEstimate(1f, 1f, 1f, 1f, 1f, 1f, 0, adaptationStrength)
            }

            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var count = 0

            var i = 0
            while (i < n) {
                val r = linearR[i]
                val g = linearG[i]
                val b = linearB[i]
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))

                if (mx in 0.03f..0.98f) {
                    var accept = true
                    if (maskSkinAndExtremes) {
                        // Exclude ultra-saturated single-channel dominance & warm skin cluster
                        val sat = if (mx > 1e-4f) (mx - mn) / mx else 0f
                        if (sat > 0.78f) {
                            accept = false
                        } else if (r > g && g > b && (r - b) > 0.08f && (r - g) > 0.02f && sat in 0.16f..0.60f) {
                            // Likely skin/terracotta tone — skip so WB doesn't cancel natural warmth
                            accept = false
                        }
                    }

                    if (accept) {
                        if (useMinkowskiP6) {
                            // Exact x^6 with zero pow() overhead: (x^2)^3
                            val r2 = (r * r).toDouble()
                            val g2 = (g * g).toDouble()
                            val b2 = (b * b).toDouble()
                            sumR += r2 * r2 * r2
                            sumG += g2 * g2 * g2
                            sumB += b2 * b2 * b2
                        } else {
                            sumR += r.toDouble()
                            sumG += g.toDouble()
                            sumB += b.toDouble()
                        }
                        count++
                    }
                }
                i++
            }

            if (count < max(8, n / 50)) {
                // Fallback: insufficient unmasked pixels -> neutral identity
                return WbEstimate(1f, 1f, 1f, 1f, 1f, 1f, count, adaptationStrength)
            }

            val eR: Double
            val eG: Double
            val eB: Double
            if (useMinkowskiP6) {
                val inv6 = 1.0 / 6.0
                eR = (sumR / count).pow(inv6)
                eG = (sumG / count).pow(inv6)
                eB = (sumB / count).pow(inv6)
            } else {
                eR = sumR / count
                eG = sumG / count
                eB = sumB / count
            }

            val eps = 1e-6
            val eAvg = max(eps, (eR + eG + eB) / 3.0)
            val fullR = (eAvg / max(eps, eR)).toFloat()
            val fullG = (eAvg / max(eps, eG)).toFloat()
            val fullB = (eAvg / max(eps, eB)).toFloat()

            val alpha = adaptationStrength.coerceIn(0f, 1f)
            val rawR = (1f + alpha * (fullR - 1f)).coerceIn(minGain, maxGain)
            val rawG = (1f + alpha * (fullG - 1f)).coerceIn(minGain, maxGain)
            val rawB = (1f + alpha * (fullB - 1f)).coerceIn(minGain, maxGain)

            // Strictly preserve Rec.709 neutral luminance
            val yNorm = max(
                1e-5f,
                ColorSpace.REC709_R * rawR + ColorSpace.REC709_G * rawG + ColorSpace.REC709_B * rawB,
            )

            return WbEstimate(
                rGain = rawR / yNorm,
                gGain = rawG / yNorm,
                bGain = rawB / yNorm,
                illuminantR = eR.toFloat(),
                illuminantG = eG.toFloat(),
                illuminantB = eB.toFloat(),
                sampleCount = count,
                adaptationStrength = alpha,
            )
        }
    }
}
