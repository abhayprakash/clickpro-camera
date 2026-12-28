package com.daylight.colorengine.benchmark

import com.daylight.colorengine.ColorSpace
import com.daylight.colorengine.HorizonLeveler
import com.daylight.colorengine.RgbImage
import com.daylight.colorengine.SceneAnalyzer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Full-resolution quantitative colorimetry & geometry metrics per `COLOR_PHYSICS_SPEC.md` §1.1 & §5.
 */
data class PhotoMetrics(
    val p1_L: Float,
    val p5_L: Float,
    val p50_L: Float,
    val p95_L: Float,
    val p99_L: Float,
    val pct_L_below_008: Float,
    val pct_luma8_below_5: Float,
    val pct_grey_haze: Float,
    val mean_C: Float,
    val p90_C: Float,
    val p99_C: Float,
    val clipped_pct: Float,
    val wb_cct: Float,
    val wb_duv: Float,
    val bright_neutral_mean_b: Float,
    val skin_median_C: Float,
    val skin_median_h: Float,
    val skin_median_L: Float,
    val sky_median_L: Float,
    val sky_median_C: Float,
    val sky_median_h: Float,
    val horizon_detected_deg: Float,
    val residual_horizon_deg: Float,
    val halo_overshoot_pct: Float,
    val mean_delta_e_ok: Float,
    val mean_C_gain_pct: Float,
    val elapsed_ms: Double,
    val crushed_pct: Float,
    val p1_luma8: Float,
    val p50_luma8: Float,
    val p99_luma8: Float,
    val mean_r_over_b: Float,
)

object BenchmarkMetrics {

    fun measure(
        image: RgbImage,
        elapsedMs: Double,
        alignedBefore: RgbImage? = null,
        beforeMeanC: Float? = null,
    ): PhotoMetrics {
        val w = image.width
        val h = image.height
        val n = w * h
        val argb = image.argb
        val lut = ColorSpace.SRGB8_TO_LINEAR

        val lArr = FloatArray(n)
        val lGrid = FloatArray(n)
        val cArr = FloatArray(n)
        val luma8Hist = IntArray(256)

        var countBelow008 = 0
        var countLumaBelow5 = 0
        var countCrushed = 0
        var countGreyHaze = 0
        var countClipped = 0
        var sumC = 0.0
        var sumR = 0.0
        var sumB = 0.0

        var sumBrightNeutralB = 0.0
        var countBrightNeutral = 0

        val skinL = ArrayList<Float>(n / 16)
        val skinC = ArrayList<Float>(n / 16)
        val skinHUnwrapped = ArrayList<Float>(n / 16)

        val skyL = ArrayList<Float>(n / 16)
        val skyC = ArrayList<Float>(n / 16)
        val skyH = ArrayList<Float>(n / 16)

        val xMin = (w * 0.24f).toInt()
        val xMax = (w * 0.76f).toInt()
        val yMin = (h * 0.16f).toInt()
        val yMax = (h * 0.64f).toInt()

        val skyXMin = (w * 0.22f).toInt()
        val skyXMax = (w * 0.78f).toInt()
        val skyYMax = (h * 0.26f).toInt()

        val sceneStats = SceneAnalyzer.analyze(image)

        var idx = 0
        for (y in 0 until h) {
            val inCenterY = y in yMin..yMax
            val inSkyY = y in 2..skyYMax
            val normY = (y + 0.5f) / h
            for (x in 0 until w) {
                val normX = (x + 0.5f) / w
                val p = argb[idx]
                val r8 = (p ushr 16) and 0xFF
                val g8 = (p ushr 8) and 0xFF
                val b8 = p and 0xFF

                if (r8 == 255 || g8 == 255 || b8 == 255) {
                    countClipped++
                }

                val luma8Float = 0.2126f * r8 + 0.7152f * g8 + 0.0722f * b8
                if (luma8Float < 5.0f) {
                    countLumaBelow5++
                }
                val luma8 = luma8Float.roundToInt().coerceIn(0, 255)
                luma8Hist[luma8]++

                val rLin = lut[r8]
                val gLin = lut[g8]
                val bLin = lut[b8]
                sumR += rLin
                sumB += bLin

                val lab = ColorSpace.linearSrgbToOklab(rLin, gLin, bLin)
                val okL = lab.l
                val okC = hypot(lab.a.toDouble(), lab.b.toDouble()).toFloat()
                val lch = ColorSpace.oklabToOklch(okL, lab.a, lab.b)

                lArr[idx] = okL
                lGrid[idx] = okL
                cArr[idx] = okC
                sumC += okC

                if (okL < 0.08f) countBelow008++
                if (okL < 0.015f || (r8 == 0 && g8 == 0 && b8 == 0)) countCrushed++
                if (okC < 0.035f && okL > 0.12f && okL < 0.60f) countGreyHaze++

                if (okL > 0.60f && okC < 0.030f) {
                    sumBrightNeutralB += lab.b
                    countBrightNeutral++
                }

                if (inCenterY && x in xMin..xMax) {
                    val spSkin = sceneStats.skinField.sample(normX, normY)
                    val wSkin = max(SceneAnalyzer.skinLikelihood(okL, okC, lch.hDeg), spSkin * 0.8f)
                    if (wSkin >= 0.28f && okL in 0.22f..0.84f && okC in 0.012f..0.14f) {
                        skinL.add(okL)
                        skinC.add(okC)
                        val unwrapped = if (lch.hDeg > 180f) lch.hDeg - 360f else lch.hDeg
                        skinHUnwrapped.add(unwrapped)
                    }
                }

                if (inSkyY && x in skyXMin..skyXMax) {
                    // Upper-frame sky pixels (cool blue/twilight or neutral-bright overcast clouds)
                    val isSkyBlue = lch.hDeg in 205f..295f && okL > 0.20f && okC < 0.14f
                    val isCloudSky = okL > 0.68f && okC < 0.045f
                    if (isSkyBlue || isCloudSky) {
                        skyL.add(okL)
                        skyC.add(okC)
                        skyH.add(lch.hDeg)
                    }
                }
                idx++
            }
        }

        lArr.sort()
        cArr.sort()

        val p1L = percentile(lArr, 0.01f)
        val p5L = percentile(lArr, 0.05f)
        val p50L = percentile(lArr, 0.50f)
        val p95L = percentile(lArr, 0.95f)
        val p99L = percentile(lArr, 0.99f)

        val p90C = percentile(cArr, 0.90f)
        val p99C = percentile(cArr, 0.99f)
        val meanC = (sumC / n).toFloat()

        val minSkinSamples = max(64, ((xMax - xMin) * (yMax - yMin) * 0.015f).toInt())
        val skinMedL: Float
        val skinMedC: Float
        val skinMedH: Float
        if (skinL.size >= minSkinSamples) {
            skinL.sort()
            skinC.sort()
            skinHUnwrapped.sort()
            skinMedL = skinL[skinL.size / 2]
            skinMedC = skinC[skinC.size / 2]
            val rawMedH = skinHUnwrapped[skinHUnwrapped.size / 2]
            skinMedH = ((rawMedH % 360f) + 360f) % 360f
        } else {
            skinMedL = 0f
            skinMedC = 0f
            skinMedH = 0f
        }

        val minSkySamples = max(64, ((skyXMax - skyXMin) * skyYMax * 0.08f).toInt())
        val skyMedL: Float
        val skyMedC: Float
        val skyMedH: Float
        if (skyL.size >= minSkySamples) {
            skyL.sort()
            skyC.sort()
            skyH.sort()
            skyMedL = skyL[skyL.size / 2]
            skyMedC = skyC[skyC.size / 2]
            skyMedH = skyH[skyH.size / 2]
        } else {
            skyMedL = 0f
            skyMedC = 0f
            skyMedH = 0f
        }

        val horizonEst = HorizonLeveler.detectHorizon(image)
        val horizonDeg = horizonEst.detectedAngleDeg

        val brightNeutralB = if (countBrightNeutral > 32) {
            (sumBrightNeutralB / countBrightNeutral).toFloat()
        } else {
            0f
        }

        val (meanDeltaEOk, haloPct, matchedBrightNeutralB) = if (alignedBefore != null && alignedBefore.width == w && alignedBefore.height == h) {
            computeDeltaHaloAndNeutralB(alignedBefore, image, lGrid)
        } else {
            Triple(0f, 0f, null)
        }

        val finalBrightNeutralB = matchedBrightNeutralB ?: if (countBrightNeutral > 32) {
            (sumBrightNeutralB / countBrightNeutral).toFloat()
        } else {
            0f
        }

        val cGainPct = if (beforeMeanC != null && beforeMeanC > 1e-5f) {
            ((meanC - beforeMeanC) / beforeMeanC) * 100f
        } else {
            0f
        }

        return PhotoMetrics(
            p1_L = round4(p1L),
            p5_L = round4(p5L),
            p50_L = round4(p50L),
            p95_L = round4(p95L),
            p99_L = round4(p99L),
            pct_L_below_008 = round2(countBelow008 * 100f / n),
            pct_luma8_below_5 = round2(countLumaBelow5 * 100f / n),
            pct_grey_haze = round2(countGreyHaze * 100f / n),
            mean_C = round4(meanC),
            p90_C = round4(p90C),
            p99_C = round4(p99C),
            clipped_pct = round3(countClipped * 100f / n),
            wb_cct = round1(sceneStats.cctKelvin),
            wb_duv = round4(sceneStats.duv),
            bright_neutral_mean_b = round4(finalBrightNeutralB),
            skin_median_C = round4(skinMedC),
            skin_median_h = round2(skinMedH),
            skin_median_L = round4(skinMedL),
            sky_median_L = round4(skyMedL),
            sky_median_C = round4(skyMedC),
            sky_median_h = round2(skyMedH),
            horizon_detected_deg = round2(horizonDeg),
            residual_horizon_deg = round2(abs(horizonDeg)),
            halo_overshoot_pct = round2(haloPct),
            mean_delta_e_ok = round4(meanDeltaEOk),
            mean_C_gain_pct = round2(cGainPct),
            elapsed_ms = round(elapsedMs * 100.0) / 100.0,
            crushed_pct = round3(countCrushed * 100f / n),
            p1_luma8 = round1(percentileFromHist(luma8Hist, n, 0.01f)),
            p50_luma8 = round1(percentileFromHist(luma8Hist, n, 0.50f)),
            p99_luma8 = round1(percentileFromHist(luma8Hist, n, 0.99f)),
            mean_r_over_b = round4((sumR / max(1e-6, sumB)).toFloat()),
        )
    }

    /**
     * Computes mean OKLab `ΔE_OK`, net added strong-edge halo overshoot `%` (`|ΔL| > 0.25`, subtracting
     * pre-existing JPEG DCT ringing in `before`), and matched-pixel `bright_neutral_mean_b` on the exact
     * coordinates that were bright near-neutrals (`L > 0.60, C < 0.030`) in `before`.
     */
    private fun computeDeltaHaloAndNeutralB(
        before: RgbImage,
        after: RgbImage,
        afterL: FloatArray,
    ): Triple<Float, Float, Float?> {
        val w = after.width
        val h = after.height
        val n = w * h
        val lut = ColorSpace.SRGB8_TO_LINEAR
        val beforeL = FloatArray(n)

        var sumDe = 0.0
        var sumMatchedNeutralB = 0.0
        var matchedNeutralCount = 0

        for (i in 0 until n) {
            val pb = before.argb[i]
            val pa = after.argb[i]
            val labB = ColorSpace.linearSrgbToOklab(
                lut[(pb ushr 16) and 0xFF],
                lut[(pb ushr 8) and 0xFF],
                lut[pb and 0xFF],
            )
            val labA = ColorSpace.linearSrgbToOklab(
                lut[(pa ushr 16) and 0xFF],
                lut[(pa ushr 8) and 0xFF],
                lut[pa and 0xFF],
            )
            beforeL[i] = labB.l
            val cB = hypot(labB.a.toDouble(), labB.b.toDouble()).toFloat()
            if (labB.l > 0.60f && cB < 0.030f) {
                sumMatchedNeutralB += labA.b
                matchedNeutralCount++
            }

            val dl = labA.l - labB.l
            val da = labA.a - labB.a
            val db = labA.b - labB.b
            sumDe += sqrt((dl * dl + da * da + db * db).toDouble())
        }

        var sumAddedOvershootRatio = 0.0
        var edgeCount = 0
        for (y in 4 until (h - 4) step 2) {
            val row = y * w
            for (x in 4 until (w - 4) step 2) {
                val bLeft = beforeL[row + x - 2]
                val bRight = beforeL[row + x + 2]
                val step = bRight - bLeft
                if (abs(step) <= 0.25f) continue

                val bFarLeft = beforeL[row + x - 4]
                val bFarRight = beforeL[row + x + 4]
                if (abs(bLeft - bFarLeft) > 0.02f || abs(bRight - bFarRight) > 0.02f) continue

                val inStep = abs(bFarRight - bFarLeft)
                val aFarLeft = afterL[row + x - 4]
                val aLeft = afterL[row + x - 2]
                val aRight = afterL[row + x + 2]
                val aFarRight = afterL[row + x + 4]
                val outStep = abs(aFarRight - aFarLeft)
                if (inStep < 0.15f || outStep < 0.15f) continue

                val beforeOvershootRatio = if (step > 0f) {
                    max(0f, max(bRight - bFarRight, bFarLeft - bLeft)) / inStep
                } else {
                    max(0f, max(bLeft - bFarLeft, bFarRight - bRight)) / inStep
                }
                val afterOvershootRatio = if (step > 0f) {
                    max(0f, max(aRight - aFarRight, aFarLeft - aLeft)) / outStep
                } else {
                    max(0f, max(aLeft - aFarLeft, aFarRight - aRight)) / outStep
                }
                sumAddedOvershootRatio += max(0f, afterOvershootRatio - beforeOvershootRatio) * 100.0
                edgeCount++
            }
        }

        val haloPct = if (edgeCount >= 16) (sumAddedOvershootRatio / edgeCount).toFloat() else 0f
        val matchedB = if (matchedNeutralCount > 32) (sumMatchedNeutralB / matchedNeutralCount).toFloat() else null
        return Triple((sumDe / n).toFloat(), haloPct, matchedB)
    }

    private fun percentile(sorted: FloatArray, q: Float): Float {
        if (sorted.isEmpty()) return 0f
        val pos = q.coerceIn(0f, 1f) * (sorted.size - 1)
        val i0 = pos.toInt().coerceIn(0, sorted.size - 1)
        val i1 = min(sorted.size - 1, i0 + 1)
        val f = pos - i0
        return sorted[i0] + f * (sorted[i1] - sorted[i0])
    }

    private fun percentileFromHist(hist: IntArray, total: Int, q: Float): Float {
        val target = (q * total).toInt().coerceIn(0, max(0, total - 1))
        var acc = 0
        for (i in hist.indices) {
            acc += hist[i]
            if (acc > target) return i.toFloat()
        }
        return 255f
    }

    private fun round1(v: Float): Float = round(v * 10f) / 10f
    private fun round2(v: Float): Float = round(v * 100f) / 100f
    private fun round3(v: Float): Float = round(v * 1000f) / 1000f
    private fun round4(v: Float): Float = round(v * 10000f) / 10000f
}
