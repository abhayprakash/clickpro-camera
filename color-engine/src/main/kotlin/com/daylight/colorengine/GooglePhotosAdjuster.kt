package com.daylight.colorengine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Linear-light OKLab/OKLCh refinement engine implementing Google Photos-compatible
 * Lighting, Color, Pop, and Straighten adjustments on top of Daylight's output, plus
 * calibrated estimation of Daylight's own `autoControls` recipe.
 */
internal object GooglePhotosAdjuster {

    fun computeAutoControls(
        stats: SceneStats,
        wb: WbGains,
        toneParams: ToneCurveParams,
        lookParams: LookParams,
        vigStrength: Float,
        clarityActive: Boolean,
        skinCoverage: Float,
        appliedHorizonDeg: Float,
    ): GooglePhotosControls {
        val blackPull = toneParams.p1 - toneParams.y1
        val blackPoint = (blackPull * 290f).roundToInt().coerceIn(-100, 100)

        val wbHeadroomApprox = (lookParams.wbWarmBias * 0.25f).coerceAtLeast(0f)
        val whitePoint = ((toneParams.hiBoost - wbHeadroomApprox) * 340f).roundToInt().coerceIn(-100, 100)

        val p50Mapped = ToneCurve.evaluate(stats.p50L, toneParams)
        val brightness = ((p50Mapped - stats.p50L) * 420f).roundToInt().coerceIn(-100, 100)

        val avgMidSlope = 0.5f * (toneParams.splS2 + toneParams.splS3)
        val contrast = (((avgMidSlope - 1.0f) * 78f) + lookParams.contrastSlopeDelta * 120f)
            .roundToInt().coerceIn(-100, 100)

        val shadowRef = 0.32f
        val shadows = ((ToneCurve.evaluate(shadowRef, toneParams) - shadowRef) * 180f)
            .roundToInt().coerceIn(-100, 100)

        val hiRef = 0.88f
        val highlights = ((ToneCurve.evaluate(hiRef, toneParams) - hiRef - lookParams.highlightWarmth * 0.4f) * 260f)
            .roundToInt().coerceIn(-100, 100)

        val vignette = if (vigStrength > 0f) (vigStrength * 340f).roundToInt().coerceIn(0, 100) else 0

        val saturation = (lookParams.vibranceStrength * 48f).roundToInt().coerceIn(-100, 100)

        val warmth = ((wb.r - wb.b) * 190f + lookParams.highlightWarmth * 1200f)
            .roundToInt().coerceIn(-100, 100)

        val tint = ((1f - wb.tintGain) * 700f).roundToInt().coerceIn(-100, 100)

        val skinTone = if (skinCoverage >= 0.015f) {
            (12f + skinCoverage * 240f).roundToInt().coerceIn(0, 100)
        } else {
            0
        }

        val skyBlueSignal = if (stats.nightWeight >= 0.25f) {
            stats.nightWeight * 36f
        } else if (stats.p50L >= 0.56f && stats.cctKelvin >= 6200f) {
            16f
        } else {
            0f
        }
        val blueTone = skyBlueSignal.roundToInt().coerceIn(0, 100)

        val pop = if (clarityActive) (lookParams.clarityStrength * 85f).roundToInt().coerceIn(0, 100) else 0

        val straighten = if (abs(appliedHorizonDeg) >= 0.5f) {
            (appliedHorizonDeg * 100f).roundToInt() / 100f
        } else {
            0f
        }

        return GooglePhotosControls(
            brightness = brightness,
            contrast = contrast,
            blackPoint = blackPoint,
            whitePoint = whitePoint,
            highlights = highlights,
            shadows = shadows,
            vignette = vignette,
            saturation = saturation,
            warmth = warmth,
            tint = tint,
            skinTone = skinTone,
            blueTone = blueTone,
            pop = pop,
            straightenDeg = straighten,
        ).clamped()
    }

    /**
     * Applies [delta] controls cleanly in linear-light OKLab/OKLCh with 6-step gamut mapping
     * and zero full-resolution FloatArray bloat (1-pass streaming when `pop == 0`, compact 16-bit
     * streaming clarity when `pop > 0`).
     */
    fun applyDelta(
        image: RgbImage,
        delta: GooglePhotosControls,
        inPlace: Boolean = false,
    ): RgbImage {
        val d = delta.clamped()
        if (d.isZero()) return if (inPlace) image else image.copy()

        val width = image.width
        val height = image.height
        val n = width * height
        val src = image.argb
        val lut = ColorSpace.SRGB8_TO_LINEAR

        // 1. White balance gains (warmth & tint) normalized by Rec.709 luminance
        val wNorm = d.warmth / 100f
        val tNorm = d.tint / 100f
        val rawR = (1f + 0.14f * wNorm).coerceIn(0.80f, 1.24f)
        val rawG = (1f - 0.10f * tNorm).coerceIn(0.84f, 1.18f)
        val rawB = (1f - 0.14f * wNorm).coerceIn(0.80f, 1.24f)
        val yNorm = max(1e-5f, ColorSpace.REC709_R * rawR + ColorSpace.REC709_G * rawG + ColorSpace.REC709_B * rawB)
        val wbR = rawR / yNorm
        val wbG = rawG / yNorm
        val wbB = rawB / yNorm

        // 2. Precompute monotonic 1025-entry Lighting LUT in OKLab L for ultra-fast pixel lookup
        val hasLightingCurve = d.brightness != 0 || d.contrast != 0 || d.blackPoint != 0 ||
            d.whitePoint != 0 || d.highlights != 0 || d.shadows != 0
        val lLut = if (hasLightingCurve) buildLightingLut(d) else null
        val needWb = d.warmth != 0 || d.tint != 0

        val popStrength = (d.pop / 100f) * 0.48f
        val usePop = d.pop > 0 && width >= 4 && height >= 4

        val vg = d.vignette / 100f
        val sat = d.saturation / 100f
        val satScale = if (sat >= 0f) 1f + 0.68f * sat else (1f + 0.96f * sat).coerceAtLeast(0.04f)
        val sk = d.skinTone / 100f
        val bl = d.blueTone / 100f

        val needVig = d.vignette != 0
        val needSat = d.saturation != 0
        val needSkin = d.skinTone != 0
        val needBlue = d.blueTone != 0
        val needHue = abs(d.hueShiftDeg) >= 0.05f
        val needDehaze = d.dehaze != 0
        val dh = d.dehaze / 100f
        val needSkinMask = usePop || needSkin || needHue

        val hasPixelWork = needWb || hasLightingCurve || usePop || needVig || needSat || needSkin || needBlue || needHue || needDehaze
        val dst = if (inPlace) src else if (hasPixelWork) IntArray(n) else src.copyOf()

        if (hasPixelWork) {
            val clarityCtx: LocalClarity.StreamingClarityContext? = if (usePop) {
                val l16 = ShortArray(n)
                ParallelRows.forRowStripes(width, height) { _, yStart, yEnd ->
                    for (y in yStart until yEnd) {
                        var i = y * width
                        val end = i + width
                        while (i < end) {
                            val p = src[i]
                            var rLin = lut[(p ushr 16) and 0xFF]
                            var gLin = lut[(p ushr 8) and 0xFF]
                            var bLin = lut[p and 0xFF]
                            if (needWb) {
                                rLin *= wbR
                                gLin *= wbG
                                bLin *= wbB
                            }
                            val lIn = ColorSpace.linearSrgbToOklabL(rLin, gLin, bLin)
                            val lMapped = if (lLut != null) evalLightingLut(lLut, lIn) else lIn
                            l16[i] = LocalClarity.encodeL16(lMapped)
                            i++
                        }
                    }
                }
                LocalClarity.prepareStreaming(width, height, l16)
            } else {
                null
            }

            val invW = 1f / width
            val invH = 1f / height
            ParallelRows.forRowStripes(width, height) { _, yStart, yEnd ->
                val cursor = clarityCtx?.newStripeCursor()
                for (y in yStart until yEnd) {
                    cursor?.prepareRow(y)
                    val ny = (y + 0.5f) * invH - 0.5f
                    val ny2 = ny * ny
                    var idx = y * width
                    for (x in 0 until width) {
                        val p = src[idx]
                        val alpha = p and -0x1000000
                        var rLin = lut[(p ushr 16) and 0xFF]
                        var gLin = lut[(p ushr 8) and 0xFF]
                        var bLin = lut[p and 0xFF]
                        if (needWb) {
                            rLin *= wbR
                            gLin *= wbG
                            bLin *= wbB
                        }
                        val lC = ColorSpace.fastCbrt(0.41222147f * rLin + 0.53633254f * gLin + 0.05144599f * bLin)
                        val mC = ColorSpace.fastCbrt(0.21190350f * rLin + 0.68069955f * gLin + 0.10739696f * bLin)
                        val sC = ColorSpace.fastCbrt(0.08830246f * rLin + 0.28171884f * gLin + 0.62997870f * bLin)
                        val labL = 0.21045426f * lC + 0.79361779f * mC - 0.00407205f * sC
                        var aOut = 1.97799850f * lC - 2.42859221f * mC + 0.45059371f * sC
                        var bOut = 0.02590404f * lC + 0.78277177f * mC - 0.80867577f * sC

                        val lMapped = if (lLut != null) evalLightingLut(lLut, labL) else labL

                        val wSk = if (needSkinMask) {
                            val c = sqrt(aOut * aOut + bOut * bOut)
                            if (c in 0.015f..0.080f && labL in 0.22f..0.90f) {
                                val hDeg = ColorSpace.fastAtan2Deg(bOut, aOut)
                                SceneAnalyzer.skinLikelihood(labL, c, hDeg)
                            } else {
                                0f
                            }
                        } else {
                            0f
                        }

                        var lOut = if (cursor != null) {
                            cursor.clarifyPixel(x, y, lMapped, lMapped, wSk, popStrength)
                        } else {
                            lMapped
                        }.coerceIn(0.005f, 0.996f)

                        if (needDehaze) {
                            val veil = (1f - ColorSpace.smoothstep(0.14f, 0.78f, lOut)) * ColorSpace.smoothstep(0.04f, 0.18f, lOut)
                            lOut = (lOut - dh * 0.16f * veil).coerceIn(0.005f, 0.996f)
                            val cDh = (1f + dh * 0.22f).coerceIn(0.70f, 1.35f)
                            aOut *= cDh
                            bOut *= cDh
                        }

                        if (needVig) {
                            val nx = (x + 0.5f) * invW - 0.5f
                            val d2 = nx * nx + ny2
                            val wVig = ColorSpace.smoothstep(0.08f, 0.48f, d2)
                            lOut = (lOut * (1f - 0.34f * vg * wVig)).coerceIn(0.005f, 0.996f)
                        }

                        if (needSat) {
                            aOut *= satScale
                            bOut *= satScale
                        }

                        if (needHue) {
                            val rotDeg = d.hueShiftDeg * (1f - wSk * 0.85f)
                            if (abs(rotDeg) >= 0.05f) {
                                val rotRad = rotDeg * (PI / 180.0)
                                val cs = cos(rotRad).toFloat()
                                val sn = sin(rotRad).toFloat()
                                val ar = aOut * cs - bOut * sn
                                val br = aOut * sn + bOut * cs
                                aOut = ar
                                bOut = br
                            }
                        }

                        if (needSkin && wSk > 1e-4f) {
                            val rotDeg = sk * 8.5f * wSk
                            val rotRad = rotDeg * (PI / 180.0)
                            val cs = cos(rotRad).toFloat()
                            val sn = sin(rotRad).toFloat()
                            val cScale = 1f + (if (sk >= 0f) 0.28f else 0.22f) * sk * wSk
                            val ar = (aOut * cs - bOut * sn) * cScale
                            val br = (aOut * sn + bOut * cs) * cScale
                            aOut = ar
                            bOut = br
                        }

                        if (needBlue) {
                            val cNow = sqrt(aOut * aOut + bOut * bOut)
                            if (cNow > 0.004f) {
                                val hDeg = ColorSpace.fastAtan2Deg(bOut, aOut)
                                val wBl = (1f - ColorSpace.smoothstep(22f, 44f, ColorSpace.angleDiffDeg(hDeg, 238f))) *
                                    ColorSpace.smoothstep(0.005f, 0.020f, cNow)
                                if (wBl > 1e-4f) {
                                    lOut = (lOut - 0.080f * bl * wBl * ColorSpace.smoothstep(0.22f, 0.50f, lOut))
                                        .coerceIn(0.005f, 0.996f)
                                    val cScale = 1f + 0.55f * bl * wBl
                                    val targetH = hDeg + bl * 6.0f * wBl * (if (hDeg < 248f) 1f else -0.4f)
                                    val rad = targetH * (PI / 180.0)
                                    val cNew = (cNow * cScale).coerceIn(0f, 0.27f)
                                    aOut = (cNew * cos(rad)).toFloat()
                                    bOut = (cNew * sin(rad)).toFloat()
                                }
                            }
                        }

                        // Enforce C <= 0.28f natural ceiling before gamut map
                        val cFinal = sqrt(aOut * aOut + bOut * bOut)
                        if (cFinal > 0.28f) {
                            val sc = 0.28f / cFinal
                            aOut *= sc
                            bOut *= sc
                        }

                        dst[idx] = alpha or GamutMap.gamutMapOklabToRgb24(lOut, aOut, bOut, steps = 6)
                        idx++
                    }
                }
            }
        }

        var outImage = RgbImage(width, height, dst)

        if (d.verticalKeystone != 0 || d.horizontalKeystone != 0) {
            outImage = HumanDarkroom.applyPerspective(outImage, d.verticalKeystone, d.horizontalKeystone)
        }

        // 5. Additional Straighten rotation + exact inscribed crop (0 black corners across [-15°, +15°])
        if (abs(d.straightenDeg) >= 0.05f) {
            outImage = HorizonLeveler.rotateAndInscribedCrop(outImage, -d.straightenDeg)
        }

        return outImage
    }

    private fun buildLightingLut(d: GooglePhotosControls): FloatArray {
        val size = 1025
        val lut = FloatArray(size)
        val br = d.brightness / 100f
        val ct = d.contrast / 100f
        val bp = d.blackPoint / 100f
        val wp = d.whitePoint / 100f
        val hi = d.highlights / 100f
        val sh = d.shadows / 100f

        val gamma = 2.0f.pow(-0.42f * br)
        val contrastK = 0.095f * ct

        for (i in 0 until size) {
            val u = i.toFloat() / (size - 1)
            var l = u

            // Black point & White point endpoints
            if (bp != 0f) {
                l += -bp * 0.085f * (1f - ColorSpace.smoothstep(0.02f, 0.42f, u)) * ColorSpace.smoothstep(0f, 0.04f, u)
            }
            if (wp != 0f) {
                l += wp * 0.085f * ColorSpace.smoothstep(0.45f, 0.92f, u) * (1f - ColorSpace.smoothstep(0.95f, 1.0f, u))
            }

            // Targeted Shadows & Highlights
            if (sh != 0f) {
                l += sh * 0.140f * ColorSpace.smoothstep(0.03f, 0.18f, u) * (1f - ColorSpace.smoothstep(0.32f, 0.62f, u))
            }
            if (hi != 0f) {
                l += hi * 0.130f * ColorSpace.smoothstep(0.44f, 0.72f, u) * (1f - ColorSpace.smoothstep(0.92f, 1.0f, u))
            }

            l = l.coerceIn(0.002f, 0.998f)

            // Brightness power warp
            if (br != 0f) {
                l = l.pow(gamma)
            }

            // Monotonic sinusoidal S-curve Contrast (f'(l) = 1 - 2*pi*k*cos(2*pi*l) >= 0.40 > 0)
            if (ct != 0f) {
                l = (l - contrastK * sin(2.0 * PI * l).toFloat()).coerceIn(0.002f, 0.998f)
            }

            // Enforce strict monotonicity across LUT
            if (i > 0 && l < lut[i - 1]) {
                l = lut[i - 1]
            }
            lut[i] = l.coerceIn(0.002f, 0.998f)
        }
        return lut
    }

    private fun evalLightingLut(lut: FloatArray, lIn: Float): Float {
        val scaled = lIn.coerceIn(0f, 1f) * (lut.size - 1)
        val lo = scaled.toInt().coerceIn(0, lut.size - 2)
        val t = scaled - lo
        return lut[lo] + (lut[lo + 1] - lut[lo]) * t
    }
}
