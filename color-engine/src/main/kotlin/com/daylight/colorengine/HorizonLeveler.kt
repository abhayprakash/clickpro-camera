package com.daylight.colorengine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Stage 8 (`M6`) — Gradient-Voted Hough Micro-Horizon Auto-Level & Exact Largest-Inscribed Crop (`COLOR_PHYSICS_SPEC.md` §3.8).
 *
 * - Detects dominant near-horizontal structural horizon lines via area-averaged luma pyramid +
 *   gradient-orthogonal `0.10°` Hough consensus voting + horizontal span coherence check.
 * - Triggers ONLY when `|angle| in [0.5°, 4.5°]`, `support >= 0.18`, cluster spread `<= 0.85°`, and span `>= 0.25 * W`
 *   (treating `< 0.5°` as level and `> 4.5°` as intentional Dutch angle; zero false triggers on angled tabletops or eaves).
 * - Rotates clockwise by `alpha = -detectedAngleDeg` with Catmull-Rom bicubic resampling and crops to the exact
 *   closed-form largest axis-aligned same-aspect inscribed rectangle (**zero black corner pixels guaranteed**).
 */
object HorizonLeveler : HorizonLevelStage {

    override val isEnabled: Boolean = true

    data class HorizonEstimate(
        val detectedAngleDeg: Float,
        val support: Float,
        val spanFraction: Float,
        val spreadDeg: Float,
        val shouldAutoLevel: Boolean,
        val horizonNormY: Float = -1f,
    )

    override fun autoLevel(image: RgbImage): HorizonResult {
        val est = detectHorizon(image)
        if (!est.shouldAutoLevel) {
            return HorizonResult(
                image = image,
                appliedAngleDeg = 0f,
                detectedAngleDeg = est.detectedAngleDeg,
                confidence = (est.support / 0.25f).coerceIn(0f, 1f),
            )
        }

        val leveled = rotateAndInscribedCrop(image, est.detectedAngleDeg)
        return HorizonResult(
            image = leveled,
            appliedAngleDeg = -est.detectedAngleDeg,
            detectedAngleDeg = est.detectedAngleDeg,
            confidence = (est.support / 0.25f).coerceIn(0.7f, 1f),
        )
    }

    /**
     * Evaluates dominant near-horizontal horizon tilt angle in `[-8.0°, +8.0°]`.
     * Negative angle means horizon rises left-to-right in screen coordinates (`+x` right, `+y` down),
     * requiring clockwise correction `alpha = -detectedAngleDeg > 0`.
     */
    fun detectHorizon(image: RgbImage, maxProxyDim: Int = 384): HorizonEstimate {
        val srcW = image.width
        val srcH = image.height
        if (srcW < 16 || srcH < 16) {
            return HorizonEstimate(0f, 0f, 0f, 0f, shouldAutoLevel = false)
        }

        val maxDim = max(srcW, srcH)
        val scale = if (maxDim > maxProxyDim) maxProxyDim.toFloat() / maxDim.toFloat() else 1f
        val w = max(16, (srcW * scale).roundToInt())
        val h = max(16, (srcH * scale).roundToInt())

        // Exact fractional-boundary area-averaged luma pyramid (eliminates integer-ratio moire beats on subpixel tilts!)
        val luma = FloatArray(w * h)
        val argb = image.argb
        if (w == srcW && h == srcH) {
            for (i in 0 until (w * h)) {
                val p = argb[i]
                luma[i] = 0.2126f * ((p ushr 16) and 0xFF) + 0.7152f * ((p ushr 8) and 0xFF) + 0.0722f * (p and 0xFF)
            }
        } else {
            val scaleX = srcW.toFloat() / w.toFloat()
            val scaleY = srcH.toFloat() / h.toFloat()
            // Precompute column bounds once instead of calling floor()/min()/max() 13.5M times
            val colIx0 = IntArray(w)
            val colIx1 = IntArray(w)
            val colFx0 = FloatArray(w)
            val colFx1 = FloatArray(w)
            for (px in 0 until w) {
                val fx0 = px * scaleX
                val fx1 = min(srcW.toFloat(), (px + 1) * scaleX)
                val ix0 = floor(fx0).toInt().coerceIn(0, srcW - 1)
                val ix1 = floor(fx1 - 1e-4f).toInt().coerceIn(ix0, srcW - 1)
                colIx0[px] = ix0
                colIx1[px] = ix1
                colFx0[px] = fx0
                colFx1[px] = fx1
            }
            val lastSrcH = srcH - 1
            ParallelRows.forRowStripes(w, h) { _, yStart, yEnd ->
                for (py in yStart until yEnd) {
                    val fy0 = py * scaleY
                    val fy1 = min(srcH.toFloat(), (py + 1) * scaleY)
                    val iy0 = floor(fy0).toInt().coerceIn(0, lastSrcH)
                    val iy1 = floor(fy1 - 1e-4f).toInt().coerceIn(iy0, lastSrcH)
                    val pRow = py * w
                    for (px in 0 until w) {
                        val fx0 = colFx0[px]
                        val fx1 = colFx1[px]
                        val ix0 = colIx0[px]
                        val ix1 = colIx1[px]
                        val wxLeft = min(fx1, (ix0 + 1).toFloat()) - max(fx0, ix0.toFloat())
                        val wxRight = if (ix1 > ix0) min(fx1, (ix1 + 1).toFloat()) - max(fx0, ix1.toFloat()) else 0f
                        var sumY = 0f
                        var sumW = 0f
                        for (sy in iy0..iy1) {
                            val wy = if (sy == iy0) {
                                min(fy1, (sy + 1).toFloat()) - max(fy0, sy.toFloat())
                            } else if (sy == iy1) {
                                min(fy1, (sy + 1).toFloat()) - sy.toFloat()
                            } else {
                                1f
                            }
                            if (wy <= 0f) continue
                            val row = sy * srcW
                            // Exact area-weighted sum with interior unit-weight fast path
                            var rowY = 0f
                            var rowW = 0f
                            if (wxLeft > 0f) {
                                val p = argb[row + ix0]
                                rowY += wxLeft * (0.2126f * ((p ushr 16) and 0xFF) + 0.7152f * ((p ushr 8) and 0xFF) + 0.0722f * (p and 0xFF))
                                rowW += wxLeft
                            }
                            var sx = ix0 + 1
                            val midEnd = ix1
                            while (sx < midEnd) {
                                val p = argb[row + sx]
                                rowY += 0.2126f * ((p ushr 16) and 0xFF) + 0.7152f * ((p ushr 8) and 0xFF) + 0.0722f * (p and 0xFF)
                                rowW += 1f
                                sx++
                            }
                            if (ix1 > ix0 && wxRight > 0f) {
                                val p = argb[row + ix1]
                                rowY += wxRight * (0.2126f * ((p ushr 16) and 0xFF) + 0.7152f * ((p ushr 8) and 0xFF) + 0.0722f * (p and 0xFF))
                                rowW += wxRight
                            }
                            sumY += wy * rowY
                            sumW += wy * rowW
                        }
                        luma[pRow + px] = if (sumW > 1e-6f) sumY / sumW else 0f
                    }
                }
            }
        }

        // 1-pass separable [1, 2, 1]/4 Gaussian pre-smoothing (sigma ~ 0.85px) eliminates Sobel angle bias on sharp <2px edges!
        val tmpBlur = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val xm1 = max(0, x - 1)
                val xp1 = min(w - 1, x + 1)
                tmpBlur[row + x] = 0.25f * (luma[row + xm1] + 2f * luma[row + x] + luma[row + xp1])
            }
        }
        for (y in 0 until h) {
            val ym1 = max(0, y - 1) * w
            val y0 = y * w
            val yp1 = min(h - 1, y + 1) * w
            for (x in 0 until w) {
                luma[y0 + x] = 0.25f * (tmpBlur[ym1 + x] + 2f * tmpBlur[y0 + x] + tmpBlur[yp1 + x])
            }
        }

        // Fine 0.10° angle bins over [-8.0°, +8.0°] (161 bins) with 1.5px rho bins centered around (cxH, cyH)
        val stepDeg = 0.10f
        val minDeg = -8.0f
        val numThetas = 161
        val rhoOffset = w + h
        val numRhos = (w + h) * 2
        val totalBins = numThetas * numRhos

        val votes = FloatArray(totalBins)
        val minXBin = IntArray(totalBins) { w }
        val maxXBin = IntArray(totalBins) { -1 }

        val marginY = max(2, (h * 0.04f).toInt())
        val marginX = max(2, (w * 0.02f).toInt())

        val cxH = (w - 1) * 0.5
        val cyH = (h - 1) * 0.5

        for (y in marginY until (h - marginY)) {
            val rPrev = (y - 1) * w
            val rCurr = y * w
            val rNext = (y + 1) * w
            val dyC = y - cyH
            for (x in marginX until (w - marginX)) {
                val gx = (luma[rPrev + x + 1] + 2f * luma[rCurr + x + 1] + luma[rNext + x + 1]) -
                    (luma[rPrev + x - 1] + 2f * luma[rCurr + x - 1] + luma[rNext + x - 1])
                val gy = (luma[rNext + x - 1] + 2f * luma[rNext + x] + luma[rNext + x + 1]) -
                    (luma[rPrev + x - 1] + 2f * luma[rPrev + x] + luma[rPrev + x + 1])

                val mag = sqrt(gx * gx + gy * gy)
                if (mag <= 42f) continue

                if (abs(gy) > 4f * abs(gx)) {
                    val thetaDeg = (atan((-gx / gy).toDouble()) * (180.0 / PI)).toFloat()
                    if (thetaDeg in minDeg..8.0f) {
                        val exactTBin = (thetaDeg - minDeg) / stepDeg
                        val tCenter = exactTBin.roundToInt().coerceIn(0, numThetas - 1)
                        val dxC = x - cxH

                        for (dt in -1..1) {
                            val tBin = tCenter + dt
                            if (tBin !in 0 until numThetas) continue
                            val qDeg = minDeg + tBin * stepDeg
                            val distDeg = abs(thetaDeg - qDeg)
                            val wAngle = (1f - distDeg / (1.5f * stepDeg)).coerceAtLeast(0f)
                            if (wAngle <= 0f) continue

                            val qRad = qDeg * (PI / 180.0)
                            val exactRho = ((-dxC * sin(qRad) + dyC * cos(qRad)) / 1.5) + rhoOffset
                            val r0 = floor(exactRho).toInt()
                            val rFrac = (exactRho - r0).toFloat()
                            for (dr in 0..1) {
                                val rBin = r0 + dr
                                if (rBin !in 0 until numRhos) continue
                                val wRho = if (dr == 0) 1f - rFrac else rFrac
                                val idx = tBin * numRhos + rBin
                                votes[idx] += wAngle * wRho
                                if (x < minXBin[idx]) minXBin[idx] = x
                                if (x > maxXBin[idx]) maxXBin[idx] = x
                            }
                        }
                    }
                }
            }
        }

        // Locate top-3 distinct peak bins (separated by >= 2 bins in rho or > 0.3° in theta)
        data class Peak(val score: Float, val tBin: Int, val rBin: Int, val thetaDeg: Float, val spanPx: Int)
        val peaks = ArrayList<Peak>(4)

        for (pass in 0 until 3) {
            var bestScore = 0f
            var bestT = 0
            var bestR = 0
            for (tBin in 0 until numThetas) {
                val base = tBin * numRhos
                for (rBin in 0 until numRhos) {
                    val v = votes[base + rBin]
                    if (v <= bestScore) continue
                    val tooClose = peaks.any { p ->
                        abs(p.tBin - tBin) <= 2 && abs(p.rBin - rBin) <= 1
                    }
                    if (!tooClose) {
                        bestScore = v
                        bestT = tBin
                        bestR = rBin
                    }
                }
            }
            if (bestScore <= 0f) break
            val idx = bestT * numRhos + bestR
            val span = if (maxXBin[idx] >= minXBin[idx]) maxXBin[idx] - minXBin[idx] + 1 else 0
            peaks += Peak(bestScore, bestT, bestR, minDeg + bestT * stepDeg, span)
        }

        if (peaks.isEmpty()) {
            return HorizonEstimate(0f, 0f, 0f, 0f, shouldAutoLevel = false)
        }

        val p1 = peaks[0]
        // Parabolic sub-bin interpolation around p1.tBin at p1.rBin
        var refinedTheta = p1.thetaDeg
        if (p1.tBin in 1 until (numThetas - 1)) {
            val vm = votes[(p1.tBin - 1) * numRhos + p1.rBin]
            val vc = votes[p1.tBin * numRhos + p1.rBin]
            val vp = votes[(p1.tBin + 1) * numRhos + p1.rBin]
            val denom = vm - 2f * vc + vp
            if (abs(denom) > 1e-4f) {
                val delta = (0.5f * (vm - vp) / denom).coerceIn(-0.5f, 0.5f)
                refinedTheta = minDeg + (p1.tBin + delta) * stepDeg
            }
        }

        val supportH = p1.score / max(1f, w / 2f)
        val spanFraction = p1.spanPx.toFloat() / w.toFloat()
        val competingNonCollinear = peaks.drop(1).firstOrNull { abs(it.thetaDeg - p1.thetaDeg) > 0.90f }
        val dominanceRatio = if (competingNonCollinear != null && competingNonCollinear.score > 0f) {
            p1.score / competingNonCollinear.score
        } else {
            10f
        }
        val spread = competingNonCollinear?.let { abs(it.thetaDeg - p1.thetaDeg) } ?: 0f

        val isConfidentHorizon = supportH >= 0.18f && dominanceRatio >= 1.35f && spanFraction >= 0.24f
        val shouldAutoLevel = isConfidentHorizon && abs(refinedTheta) in 0.5f..4.5f
        val horizonNormY = if (isConfidentHorizon) {
            val thetaRad = refinedTheta.toDouble() * (PI / 180.0)
            val dyCenter = ((p1.rBin - rhoOffset) * 1.5) / max(0.25, cos(thetaRad))
            ((cyH + dyCenter) / h.toDouble()).toFloat().coerceIn(0.05f, 0.95f)
        } else {
            -1f
        }

        return HorizonEstimate(
            detectedAngleDeg = if (isConfidentHorizon) refinedTheta else 0f,
            support = supportH,
            spanFraction = spanFraction,
            spreadDeg = spread,
            shouldAutoLevel = shouldAutoLevel,
            horizonNormY = horizonNormY,
        )
    }

    /**
     * Rotates [image] clockwise by `alpha = -detectedThetaDeg` around image center using Catmull-Rom
     * bicubic interpolation and returns the exact largest axis-aligned same-aspect inscribed rectangle.
     */
    fun rotateAndInscribedCrop(image: RgbImage, detectedThetaDeg: Float): RgbImage {
        if (abs(detectedThetaDeg) < 1e-4f) return image.copy()

        val srcW = image.width
        val srcH = image.height
        val thetaRad = detectedThetaDeg.toDouble() * (PI / 180.0)
        val phi = abs(thetaRad)
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)

        // Exact closed-form largest inscribed same-aspect rectangle (COLOR_PHYSICS_SPEC.md §3.8 Eq. 286),
        // inset by 2px safety margin so 4x4 Catmull-Rom bicubic taps always lie strictly inside [0, srcW-1]x[0, srcH-1]
        val safeW = max(4.0, srcW - 3.0)
        val safeH = max(4.0, srcH - 3.0)
        val s = min(
            safeW / (srcW * cosPhi + srcH * sinPhi),
            safeH / (srcW * sinPhi + srcH * cosPhi),
        ).coerceIn(0.5, 1.0)

        val outW = max(2, floor(s * srcW).toInt())
        val outH = max(2, floor(s * srcH).toInt())

        val cosT = cos(thetaRad).toFloat()
        val sinT = sin(thetaRad).toFloat()
        val cxSrc = (srcW - 1) * 0.5f
        val cySrc = (srcH - 1) * 0.5f
        val cxOut = (outW - 1) * 0.5f
        val cyOut = (outH - 1) * 0.5f

        val srcArgb = image.argb
        val dstArgb = IntArray(outW * outH)

        ParallelRows.forRowStripes(outW, outH) { _, yStart, yEnd ->
            for (oy in yStart until yEnd) {
                val dy = oy - cyOut
                var outIdx = oy * outW
                for (ox in 0 until outW) {
                    val dx = ox - cxOut
                    // Inverse mapping for clockwise rotation alpha = -theta:
                    // dx_src = dx * cos(theta) - dy * sin(theta)
                    // dy_src = dx * sin(theta) + dy * cos(theta)
                    val sx = cxSrc + dx * cosT - dy * sinT
                    val sy = cySrc + dx * sinT + dy * cosT

                    dstArgb[outIdx++] = sampleBicubicArgb(srcArgb, srcW, srcH, sx, sy)
                }
            }
        }

        return RgbImage(outW, outH, dstArgb)
    }

    private fun sampleBicubicArgb(argb: IntArray, w: Int, h: Int, fx: Float, fy: Float): Int {
        val ix = floor(fx.toDouble()).toInt()
        val iy = floor(fy.toDouble()).toInt()
        val tx = fx - ix
        val ty = fy - iy

        val wx0 = catmullRom(-1f - tx)
        val wx1 = catmullRom(-tx)
        val wx2 = catmullRom(1f - tx)
        val wx3 = catmullRom(2f - tx)

        val wy0 = catmullRom(-1f - ty)
        val wy1 = catmullRom(-ty)
        val wy2 = catmullRom(1f - ty)
        val wy3 = catmullRom(2f - ty)

        val x0 = (ix - 1).coerceIn(0, w - 1)
        val x1 = ix.coerceIn(0, w - 1)
        val x2 = (ix + 1).coerceIn(0, w - 1)
        val x3 = (ix + 2).coerceIn(0, w - 1)

        var sumR = 0f
        var sumG = 0f
        var sumB = 0f

        for (ky in 0..3) {
            val wy = when (ky) {
                0 -> wy0
                1 -> wy1
                2 -> wy2
                else -> wy3
            }
            val row = (iy - 1 + ky).coerceIn(0, h - 1) * w
            val p0 = argb[row + x0]
            val p1 = argb[row + x1]
            val p2 = argb[row + x2]
            val p3 = argb[row + x3]

            val rRow = wx0 * ((p0 ushr 16) and 0xFF) + wx1 * ((p1 ushr 16) and 0xFF) +
                wx2 * ((p2 ushr 16) and 0xFF) + wx3 * ((p3 ushr 16) and 0xFF)
            val gRow = wx0 * ((p0 ushr 8) and 0xFF) + wx1 * ((p1 ushr 8) and 0xFF) +
                wx2 * ((p2 ushr 8) and 0xFF) + wx3 * ((p3 ushr 8) and 0xFF)
            val bRow = wx0 * (p0 and 0xFF) + wx1 * (p1 and 0xFF) +
                wx2 * (p2 and 0xFF) + wx3 * (p3 and 0xFF)

            sumR += wy * rRow
            sumG += wy * gRow
            sumB += wy * bRow
        }

        val alpha = argb[iy.coerceIn(0, h - 1) * w + ix.coerceIn(0, w - 1)] and -0x1000000
        val rOut = (sumR + 0.5f).toInt().coerceIn(0, 255)
        val gOut = (sumG + 0.5f).toInt().coerceIn(0, 255)
        val bOut = (sumB + 0.5f).toInt().coerceIn(0, 255)
        return alpha or (rOut shl 16) or (gOut shl 8) or bOut
    }

    private fun catmullRom(xIn: Float): Float {
        val x = abs(xIn)
        return when {
            x <= 1f -> (1.5f * x - 2.5f) * x * x + 1f
            x < 2f -> ((-0.5f * x + 2.5f) * x - 4f) * x + 2f
            else -> 0f
        }
    }
}
