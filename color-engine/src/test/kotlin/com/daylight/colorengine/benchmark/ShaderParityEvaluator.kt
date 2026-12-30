package com.daylight.colorengine.benchmark

import com.daylight.colorengine.ColorSpace
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.Look
import com.daylight.colorengine.PreviewAnalysis
import com.daylight.colorengine.RgbImage
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class ParityPairMetrics(
    val photo: String,
    val look: String,
    val meanDeltaE00: Double,
    val p99DeltaE00: Double,
    val maxDeltaE00: Double,
    val meanDeltaEOk: Double,
    val p99DeltaEOk: Double,
    val pixelCount: Int,
)

/**
 * Exact float32 CPU simulator of [com.daylight.colorengine.DaylightShaderSpec.FRAGMENT_SHADER]
 * (including `GL_R8` quantized bilinear `uSkinFieldTex`, 2-scale normalized-UV clarity,
 * `evalToneCurve` C1 spline + Brilliance warp, `M7` separation, polar skin protection,
 * 6-step `GamutMap`, and `linearToSrgb`) plus full Sharma (2005) CIEDE2000 & OKLab parity metrics.
 */
object ShaderParityEvaluator {

    private const val RAD_TO_DEG = 57.2957795131f
    private const val DEG_TO_RAD = 0.01745329252f

    fun evaluateAll(photoFiles: List<File>): List<ParityPairMetrics> {
        val results = ArrayList<ParityPairMetrics>(photoFiles.size * Look.entries.size)
        for (file in photoFiles) {
            val img = BenchmarkRunner.decodeToRgbImage(file)
            for (look in Look.entries) {
                results += evaluatePair(file.name, img, DaylightConfig(look = look, autoLevelHorizon = false))
            }
        }
        return results
    }

    fun evaluatePair(
        photoName: String,
        image: RgbImage,
        config: DaylightConfig,
    ): ParityPairMetrics {
        // Kotlin reference (disable M6 geometric rotation so parity compares color/tone/clarity per pixel 1:1)
        val kotlinImg = DaylightEngine.process(image, config.copy(autoLevelHorizon = false)).image

        // Live GPU path: 160px proxy -> analyzePreviewFrame -> GLSL fragment shader simulation
        val proxy = downsampleProxy(image, maxDim = 160)
        val preview = DaylightEngine.analyzePreviewFrame(proxy, config)
        val glslImg = simulateFragmentShader(image, preview)

        val n = kotlinImg.pixelCount
        val de00 = DoubleArray(n)
        var sumDe00 = 0.0
        var sumDeOk = 0.0
        val deOkArr = DoubleArray(n)

        val kPx = kotlinImg.argb
        val gPx = glslImg.argb
        val lut = ColorSpace.SRGB8_TO_LINEAR

        for (i in 0 until n) {
            val kp = kPx[i]
            val gp = gPx[i]
            if (kp == gp) {
                de00[i] = 0.0
                deOkArr[i] = 0.0
                continue
            }
            val kr = lut[(kp ushr 16) and 0xFF]
            val kg = lut[(kp ushr 8) and 0xFF]
            val kb = lut[kp and 0xFF]

            val gr = lut[(gp ushr 16) and 0xFF]
            val gg = lut[(gp ushr 8) and 0xFF]
            val gb = lut[gp and 0xFF]

            val kOk = ColorSpace.linearSrgbToOklab(kr, kg, kb)
            val gOk = ColorSpace.linearSrgbToOklab(gr, gg, gb)
            val dOk = sqrt(
                (kOk.l - gOk.l) * (kOk.l - gOk.l).toDouble() +
                    (kOk.a - gOk.a) * (kOk.a - gOk.a).toDouble() +
                    (kOk.b - gOk.b) * (kOk.b - gOk.b).toDouble(),
            )
            deOkArr[i] = dOk
            sumDeOk += dOk

            val d00 = ciede2000FromLinearSrgb(kr, kg, kb, gr, gg, gb)
            de00[i] = d00
            sumDe00 += d00
        }

        de00.sort()
        deOkArr.sort()
        val p99Idx = ((n - 1) * 0.99).toInt().coerceIn(0, n - 1)
        return ParityPairMetrics(
            photo = photoName,
            look = config.look.label,
            meanDeltaE00 = sumDe00 / n,
            p99DeltaE00 = de00[p99Idx],
            maxDeltaE00 = de00[n - 1],
            meanDeltaEOk = sumDeOk / n,
            p99DeltaEOk = deOkArr[p99Idx],
            pixelCount = n,
        )
    }

    /**
     * Exact float32 line-by-line execution of `DaylightShaderSpec.FRAGMENT_SHADER` on [image].
     */
    fun simulateFragmentShader(
        image: RgbImage,
        preview: PreviewAnalysis,
    ): RgbImage {
        val w = image.width
        val h = image.height
        val n = w * h
        val src = image.argb
        val dst = IntArray(n)

        val u = preview.uniforms
        val wbR = u.wbGainR
        val wbG = u.wbGainG
        val wbB = u.wbGainB

        val k1 = u.toneK1
        val k2 = u.toneK2
        val k3 = u.toneK3
        val k4 = u.toneK4
        val y0 = u.toneY0
        val y1 = u.toneY1
        val y2 = u.toneY2
        val y3 = u.toneY3
        val y4 = u.toneY4
        val s0 = u.toneS0
        val s1 = u.toneS1
        val s2 = u.toneS2
        val s3 = u.toneS3
        val s4 = u.toneS4
        val s5 = u.toneS5
        val userBr = u.userBrilliance

        val clarityStr = u.clarityStrength
        val vibranceStr = u.vibranceStrength
        val warmHi = u.warmHighlight
        val nightW = u.nightWeight
        val subjX = u.subjectCenterX
        val subjY = u.subjectCenterY
        val vigStr = u.vignetteStrength
        val chromaCap = u.chromaCap
        val skinProt = u.skinProtectionStrength

        val skinBytes = preview.skinField
        val skinW = preview.skinFieldWidth
        val skinH = preview.skinFieldHeight

        val texelW = 1.0f / w.toFloat()
        val texelH = 1.0f / h.toFloat()
        val fineStepX = max(texelW * 4.5f, 0.0045f)
        val fineStepY = max(texelH * 4.5f, 0.0045f)
        val coarseStepX = max(texelW * 18.0f, 0.018f)
        val coarseStepY = max(texelH * 18.0f, 0.018f)
        val invTwoSigmaSq = 1.0f / (2.0f * 0.085f * 0.085f)

        // Pre-decode texel sRGB -> OKLab after WB matching GLSL texture fetch + evalToneCurve
        val lut = ColorSpace.SRGB8_TO_LINEAR
        val texL = FloatArray(n)
        val texA = FloatArray(n)
        val texB = FloatArray(n)
        val texTm = FloatArray(n)
        for (i in 0 until n) {
            val p = src[i]
            val rLin = lut[(p ushr 16) and 0xFF] * wbR
            val gLin = lut[(p ushr 8) and 0xFF] * wbG
            val bLin = lut[p and 0xFF] * wbB
            val lab = ColorSpace.linearSrgbToOklab(rLin, gLin, bLin)
            texL[i] = lab.l
            texA[i] = lab.a
            texB[i] = lab.b
            texTm[i] = evalGlslToneCurve(lab.l, k1, k2, k3, k4, y0, y1, y2, y3, y4, s0, s1, s2, s3, s4, s5, userBr)
        }

        val fineDx = floatArrayOf(-fineStepX, fineStepX, 0f, 0f)
        val fineDy = floatArrayOf(0f, 0f, -fineStepY, fineStepY)
        val coarseDx = floatArrayOf(-coarseStepX, coarseStepX, -coarseStepX, coarseStepX)
        val coarseDy = floatArrayOf(-coarseStepY, -coarseStepY, coarseStepY, coarseStepY)

        var idx = 0
        for (py in 0 until h) {
            val uvY = (py + 0.5f) * texelH
            for (px in 0 until w) {
                val uvX = (px + 0.5f) * texelW
                val lIn = texL[idx]
                val aIn = texA[idx]
                val bIn = texB[idx]
                val cIn = hypot(aIn, bIn)
                val hIn = if (cIn > 1e-6f) ((atan2(bIn, aIn) * RAD_TO_DEG) % 360f + 360f) % 360f else 0f
                val lTm = texTm[idx]

                val spatialSkin = if (skinProt > 0.5f) {
                    sampleR8Bilinear(skinBytes, skinW, skinH, uvX, uvY)
                } else {
                    0f
                }
                val skinMaskApprox = if (skinProt > 0.5f) {
                    min(spatialSkin, glslSkinLikelihood(lIn, cIn, hIn))
                } else {
                    0f
                }

                var lClar = lTm
                if (clarityStr > 0.005f) {
                    var sumWF = 0.36f
                    var sumVF = 0.36f * lTm
                    for (k in 0 until 4) {
                        val sx = (uvX + fineDx[k]).coerceIn(0.001f, 0.999f)
                        val sy = (uvY + fineDy[k]).coerceIn(0.001f, 0.999f)
                        val nIdx = bilinearNearestTexelIdx(sx, sy, w, h)
                        val diff = texL[nIdx] - lIn
                        val wt = 0.16f * exp(-diff * diff * invTwoSigmaSq)
                        sumWF += wt
                        sumVF += wt * texTm[nIdx]
                    }
                    val dFine = lTm - (sumVF / max(1e-5f, sumWF))

                    var sumWC = 0.32f
                    var sumVC = 0.32f * lTm
                    for (k in 0 until 4) {
                        val sx = (uvX + coarseDx[k]).coerceIn(0.001f, 0.999f)
                        val sy = (uvY + coarseDy[k]).coerceIn(0.001f, 0.999f)
                        val nIdx = bilinearNearestTexelIdx(sx, sy, w, h)
                        val diff = texL[nIdx] - lIn
                        val wt = 0.17f * exp(-diff * diff * invTwoSigmaSq)
                        sumWC += wt
                        sumVC += wt * texTm[nIdx]
                    }
                    val dCoarse = lTm - (sumVC / max(1e-5f, sumWC))

                    val deltaMulti = 0.72f * dCoarse + 0.28f * dFine
                    val wEdge = exp(-deltaMulti * deltaMulti * invTwoSigmaSq)
                    val wRange = glslSmoothstep(0.15f, 0.30f, lTm) * (1f - glslSmoothstep(0.74f, 0.88f, lTm))
                    val wSkinAtten = 1f - 0.62f * skinMaskApprox
                    lClar = (lTm + clarityStr * wSkinAtten * wRange * deltaMulti * wEdge).coerceIn(0.032f, 0.988f)
                }

                // Stage 5 (M7)
                val diffX = uvX - subjX
                val diffY = (uvY - subjY) / 0.88f
                val d2 = diffX * diffX + diffY * diffY
                val wVig = glslSmoothstep(0.105f, 0.43f, d2)
                val lMapped = (lClar * (1f - vigStr * wVig)).coerceIn(0.014f, 0.994f)

                if (cIn < 1e-6f) {
                    val outRgb = glslGamutMap(lMapped, 0f, 0f)
                    val r8 = ColorSpace.linearToSrgb8(outRgb.r)
                    val g8 = ColorSpace.linearToSrgb8(outRgb.g)
                    val b8 = ColorSpace.linearToSrgb8(outRgb.b)
                    dst[idx] = -0x1000000 or (r8 shl 16) or (g8 shl 8) or b8
                    idx++
                    continue
                }

                var hDeg = hIn
                val wDarkNeutral = glslSmoothstep(0.54f, 0.36f, lIn)
                val baseLow = glslMix(0.006f, 0.015f, wDarkNeutral)
                val baseHigh = glslMix(0.020f, 0.032f, wDarkNeutral)

                val wCeruleanMid = (1f - glslSmoothstep(16f, 28f, glslAngleDiffDeg(hIn, 230f))) *
                    glslSmoothstep(0.52f, 0.62f, lIn) * (1f - glslSmoothstep(0.79f, 0.86f, lIn))

                val effLow = glslMix(baseLow, 0.004f, wCeruleanMid)
                val effHigh = glslMix(baseHigh, 0.016f, wCeruleanMid)
                val wChromaBase = glslSmoothstep(effLow, effHigh, cIn)

                val isCoolBrightNeutral = (lIn > 0.78f || (lIn > 0.66f && hIn > 258f)) &&
                    cIn < 0.038f && hIn in 220f..335f && wCeruleanMid < 0.25f
                val wWhiteGuard = if (isCoolBrightNeutral) {
                    1f - 0.88f * glslSmoothstep(0.66f, 0.78f, lIn) * (1f - glslSmoothstep(0.018f, 0.038f, cIn))
                } else {
                    1f
                }
                val wChroma = wChromaBase * wWhiteGuard

                val hiVibranceTaper = glslMix(
                    1f - 0.84f * glslSmoothstep(0.76f, 0.90f, lMapped),
                    1f - 0.55f * glslSmoothstep(0.80f, 0.92f, lMapped),
                    wCeruleanMid,
                )

                val cDecayScale = glslMix(0.058f, 0.042f, nightW)
                val cRatio = (cIn / cDecayScale).pow(1.60f)
                val vividTaper = 1.0f - 0.55f * glslSmoothstep(0.09f, 0.18f, cIn)
                val vBoost = (vibranceStr * 1.62f) * wChroma * hiVibranceTaper * vividTaper * exp(-cRatio)
                var sC = 1f + vBoost + 0.22f * wCeruleanMid * glslSmoothstep(0.005f, 0.014f, cIn)

                val wDarkCoolCast = glslSmoothstep(0.60f, 0.42f, lIn) *
                    (1f - glslSmoothstep(0.018f, 0.029f, cIn)) *
                    (1f - glslSmoothstep(35f, 60f, glslAngleDiffDeg(hIn, 280f)))
                sC = glslMix(sC, 0.50f, wDarkCoolCast)

                val wBrightCoolCast = glslSmoothstep(0.76f, 0.84f, lIn) *
                    (1f - glslSmoothstep(0.028f, 0.044f, cIn)) *
                    (1f - glslSmoothstep(24f, 44f, glslAngleDiffDeg(hIn, 282f)))
                sC = glslMix(sC, 0.56f, wBrightCoolCast)

                val lRatio = (lMapped / max(0.08f, lIn)).coerceIn(0.45f, 1.35f)
                val hkBalance = lRatio.pow(0.12f).coerceIn(0.90f, 1.06f)
                sC *= hkBalance

                var wSkin = 0f
                var lOut = lMapped
                var aOut = aIn * sC
                var bOut = bIn * sC
                var usedPolarSkin = false

                val wSpatial = glslSmoothstep(0.16f, 0.54f, spatialSkin)
                if (skinProt > 0.5f && wSpatial > 1e-4f) {
                    val wHCore = 1f - glslSmoothstep(13f, 22f, glslAngleDiffDeg(hIn, 39f))
                    val wCCore = glslSmoothstep(0.018f, 0.030f, cIn) * (1f - glslSmoothstep(0.064f, 0.088f, cIn))
                    val wLCore = glslSmoothstep(0.32f, 0.42f, lIn) * (1f - glslSmoothstep(0.78f, 0.88f, lIn))
                    val wCore = wSpatial * wHCore * wCCore * wLCore

                    val wFaceInterior = glslSmoothstep(0.20f, 0.48f, spatialSkin)
                    val wCoolBacklit = wFaceInterior *
                        glslSmoothstep(0.004f, 0.012f, aIn) *
                        glslSmoothstep(0.007f, 0.015f, cIn) *
                        (1f - glslSmoothstep(0.042f, 0.058f, cIn)) *
                        glslSmoothstep(0.40f, 0.52f, lIn) *
                        (1f - glslSmoothstep(0.89f, 0.96f, lIn)) *
                        (1f - glslSmoothstep(40f, 56f, glslAngleDiffDeg(hIn, 336f)))

                    wSkin = max(wCore, 0.96f * wCoolBacklit).coerceIn(0f, 1f)
                    if (wSkin > 1e-4f) {
                        val ashyFactor = (1f - glslSmoothstep(0.028f, 0.041f, cIn)) *
                            (1f - glslSmoothstep(0.58f, 0.68f, lIn)) *
                            glslSmoothstep(0.26f, 0.38f, lMapped)
                        val maxSkinScale = glslMix(1.12f, 1.62f, ashyFactor)
                        val targetScale = min(sC, maxSkinScale)
                        val finalScale = glslMix(sC, targetScale, wSkin)

                        val targetHue = glslMix(36.5f, 41.0f, wCoolBacklit)
                        var rawSignedDelta = targetHue - hIn
                        if (rawSignedDelta > 180f) rawSignedDelta -= 360f
                        if (rawSignedDelta < -180f) rawSignedDelta += 360f

                        val rotDeg = if (rawSignedDelta > 0f) {
                            val coolExtra = 11.5f * glslSmoothstep(35f, 24f, hIn)
                            val glareRot = rawSignedDelta * 0.96f * wCoolBacklit
                            val coreMaxRot = (0.5f + coolExtra) * wCore
                            max(min(rawSignedDelta, coreMaxRot), glareRot)
                        } else {
                            0f
                        }

                        val rotRad = rotDeg * DEG_TO_RAD
                        val cs = cos(rotRad)
                        val sn = sin(rotRad)
                        val aRot = aIn * cs - bIn * sn
                        val bRot = aIn * sn + bIn * cs

                        val melaninLift = 0.015f * wCore *
                            glslSmoothstep(0.32f, 0.44f, lMapped) *
                            (1f - glslSmoothstep(0.032f, 0.041f, cIn)) *
                            (1f - glslSmoothstep(0.56f, 0.64f, lIn))
                        val darkShadowCap = glslMix(max(cIn * 1.12f, 0.128f * lMapped), 0.16f, glslSmoothstep(0.26f, 0.36f, lMapped))
                        val targetC = min(cIn * finalScale + melaninLift, darkShadowCap)
                        val finalRatio = targetC / max(1e-5f, cIn)

                        lOut = max(0.01f, lMapped - 0.022f * wFaceInterior * glslSmoothstep(0.73f, 0.89f, lMapped))
                        aOut = aRot * finalRatio
                        bOut = bRot * finalRatio
                        hDeg = ((atan2(bOut, aOut) * RAD_TO_DEG) % 360f + 360f) % 360f
                        sC = hypot(aOut, bOut) / cIn
                        usedPolarSkin = true
                    }
                }

                if (nightW > 0.05f && wSkin < 0.2f) {
                    val wCoolHue = 1f - glslSmoothstep(18f, 38f, glslAngleDiffDeg(hIn, 256f))
                    if (wCoolHue > 0f) {
                        val wSkyBand = glslSmoothstep(0.26f, 0.42f, lIn) * (1f - glslSmoothstep(0.66f, 0.80f, lIn))
                        lOut = max(0.036f, lOut - 0.095f * nightW * wCoolHue * wSkyBand)
                    }
                }

                val wFol = 1f - glslSmoothstep(15f, 32f, glslAngleDiffDeg(hDeg, 125f))
                if (wFol > 0f && wSkin < 0.3f) {
                    sC = glslMix(sC, min(sC, 1.46f), 0.45f * wFol)
                    if (hDeg in 96f..120f && wFol > 0.45f) {
                        hDeg = (hDeg + 2.5f * glslSmoothstep(0.45f, 0.95f, wFol)) % 360f
                    }
                    usedPolarSkin = false
                }

                val wBlue = 1f - glslSmoothstep(22f, 45f, glslAngleDiffDeg(hDeg, 255f))
                if (wBlue > 0f && cIn < 0.095f && wSkin < 0.2f) {
                    val wSkyL = glslSmoothstep(0.32f, 0.55f, lIn)
                    sC = glslMix(sC, min(sC, 1.48f), 0.35f * wBlue * wSkyL)
                    val maxAllowedBlueHue = glslMix(258f, 263f, nightW)
                    if (hDeg > maxAllowedBlueHue && hDeg < 305f) {
                        val pullBack = glslSmoothstep(maxAllowedBlueHue, 285f, hDeg) * 0.78f
                        hDeg = glslMix(hDeg, maxAllowedBlueHue - 3f, pullBack)
                    }
                    usedPolarSkin = false
                }

                val tShadowDay = 0.24f + 0.76f * glslSmoothstep(0.11f, 0.25f, lOut)
                val tShadowNight = 0.38f + 0.62f * glslSmoothstep(0.025f, 0.12f, lOut)
                val tShadow = glslMix(tShadowDay, tShadowNight, nightW)
                val effectiveCap = min(chromaCap, glslMix(0.26f, 0.22f, nightW))
                val bgChromaFactor = 1f - (0.06f * (vigStr / 0.065f).coerceIn(0f, 1.15f)) * wVig
                val taper = tShadow * bgChromaFactor

                var finalL = lOut
                var finalA: Float
                var finalB: Float
                if (usedPolarSkin) {
                    val rawC = hypot(aOut, bOut)
                    val cappedC = min(effectiveCap, rawC * taper)
                    val ratio = if (rawC > 1e-6f) cappedC / rawC else 0f
                    finalA = aOut * ratio
                    finalB = bOut * ratio
                } else {
                    val cOut = max(0f, min(effectiveCap, cIn * sC * taper))
                    val rad = hDeg * DEG_TO_RAD
                    finalA = cOut * cos(rad)
                    finalB = cOut * sin(rad)
                }

                if (warmHi > 1e-5f) {
                    val wNeutralWhite = glslSmoothstep(0.70f, 0.85f, finalL) * (1f - glslSmoothstep(0.015f, 0.035f, cIn))
                    val wWarmPrint = glslSmoothstep(0.26f, 0.48f, finalL) *
                        (1f - glslSmoothstep(0.76f, 0.90f, finalL)) *
                        (1f - wNeutralWhite) *
                        (1f - 0.65f * wSkin)
                    finalA += warmHi * 0.34f * wWarmPrint
                    finalB += warmHi * 0.88f * wWarmPrint
                    if (warmHi >= 0.008f) {
                        val wShadowSplit = (1f - glslSmoothstep(0.10f, 0.24f, finalL)) * (1f - 0.80f * wSkin)
                        finalB -= 0.0025f * wShadowSplit
                    }
                }
                val wSunNeutral = glslSmoothstep(0.68f, 0.78f, lIn) *
                    glslSmoothstep(0.70f, 0.76f, lMapped) *
                    (1f - glslSmoothstep(0.019f, 0.033f, cIn)) *
                    (1f - glslSmoothstep(65f, 92f, glslAngleDiffDeg(hIn, 240f))) *
                    (1f - glslSmoothstep(0.15f, 0.40f, wCeruleanMid)) *
                    (1f - wSkin)
                val neutralWarm = max(wBrightCoolCast * (1f - wSkin), 0.90f * wSunNeutral)
                if (neutralWarm > 0f) {
                    finalB += 0.0115f * neutralWarm * (1f - glslSmoothstep(0.91f, 0.98f, finalL))
                }

                val outRgb = glslGamutMap(finalL, finalA, finalB)
                val r8 = ColorSpace.linearToSrgb8(outRgb.r)
                val g8 = ColorSpace.linearToSrgb8(outRgb.g)
                val b8 = ColorSpace.linearToSrgb8(outRgb.b)
                dst[idx] = -0x1000000 or (r8 shl 16) or (g8 shl 8) or b8
                idx++
            }
        }
        return RgbImage(w, h, dst)
    }

    fun buildParityReportJson(iterName: String, pairs: List<ParityPairMetrics>): String {
        val sb = StringBuilder()
        val maxMean00 = pairs.maxOfOrNull { it.meanDeltaE00 } ?: 0.0
        val maxP9900 = pairs.maxOfOrNull { it.p99DeltaE00 } ?: 0.0
        val maxMeanOk = pairs.maxOfOrNull { it.meanDeltaEOk } ?: 0.0
        val avgMean00 = pairs.map { it.meanDeltaE00 }.average()
        val avgMeanOk = pairs.map { it.meanDeltaEOk }.average()

        sb.appendLine("{")
        sb.appendLine("  \"iteration\": \"$iterName\",")
        sb.appendLine("  \"gate\": {")
        sb.appendLine("    \"maxAllowedMeanDeltaE00\": 1.000,")
        sb.appendLine("    \"maxAllowedP99DeltaE00\": 2.500,")
        sb.appendLine("    \"maxAllowedMeanDeltaEOk\": 0.0060,")
        sb.appendLine(String.format(Locale.US, "    \"observedAvgMeanDeltaE00\": %.4f,", avgMean00))
        sb.appendLine(String.format(Locale.US, "    \"observedMaxMeanDeltaE00\": %.4f,", maxMean00))
        sb.appendLine(String.format(Locale.US, "    \"observedMaxP99DeltaE00\": %.4f,", maxP9900))
        sb.appendLine(String.format(Locale.US, "    \"observedAvgMeanDeltaEOk\": %.6f,", avgMeanOk))
        sb.appendLine(String.format(Locale.US, "    \"observedMaxMeanDeltaEOk\": %.6f,", maxMeanOk))
        sb.appendLine("    \"passed\": ${maxMean00 <= 1.0 && maxP9900 <= 2.5 && maxMeanOk <= 0.006}")
        sb.appendLine("  },")
        sb.appendLine("  \"pairs\": [")
        pairs.forEachIndexed { idx, p ->
            val comma = if (idx + 1 < pairs.size) "," else ""
            sb.appendLine(
                String.format(
                    Locale.US,
                    "    {\"photo\": \"%s\", \"look\": \"%s\", \"meanDeltaE00\": %.4f, \"p99DeltaE00\": %.4f, \"maxDeltaE00\": %.4f, \"meanDeltaEOk\": %.6f, \"p99DeltaEOk\": %.6f, \"pixels\": %d}%s",
                    p.photo,
                    p.look,
                    p.meanDeltaE00,
                    p.p99DeltaE00,
                    p.maxDeltaE00,
                    p.meanDeltaEOk,
                    p.p99DeltaEOk,
                    p.pixelCount,
                    comma,
                ),
            )
        }
        sb.appendLine("  ]")
        sb.appendLine("}")
        return sb.toString()
    }

    private fun evalGlslToneCurve(
        lIn: Float,
        k1: Float,
        k2: Float,
        k3: Float,
        k4: Float,
        y0: Float,
        y1: Float,
        y2: Float,
        y3: Float,
        y4: Float,
        s0: Float,
        s1: Float,
        s2: Float,
        s3: Float,
        s4: Float,
        s5: Float,
        br: Float,
    ): Float {
        val l = lIn.coerceIn(0f, 1f)
        val d: Float
        val yA: Float
        val sA: Float
        val sB: Float
        val h: Float
        if (l < k1) {
            d = l; yA = y0; sA = s0; sB = s1; h = k1
        } else if (l < k2) {
            d = l - k1; yA = y1; sA = s1; sB = s2; h = k2 - k1
        } else if (l < k3) {
            d = l - k2; yA = y2; sA = s2; sB = s3; h = k3 - k2
        } else if (l < k4) {
            d = l - k3; yA = y3; sA = s3; sB = s4; h = k4 - k3
        } else {
            d = l - k4; yA = y4; sA = s4; sB = s5; h = 1f - k4
        }
        val slopeGrad = (sB - sA) / max(1e-5f, h)
        val lSpl = (yA + sA * d + 0.5f * slopeGrad * d * d).coerceIn(0.014f, 0.994f)
        if (abs(br) <= 1e-4f) return lSpl
        val gammaVal = 2.0f.pow(-0.38f * br)
        return lSpl.pow(gammaVal).coerceIn(0.014f, 0.994f)
    }

    private fun glslSkinLikelihood(l: Float, c: Float, hDeg: Float): Float {
        val wH = 1f - glslSmoothstep(10f, 18f, glslAngleDiffDeg(hDeg, 39f))
        if (wH <= 0f) return 0f
        val wC = glslSmoothstep(0.017f, 0.032f, c) * (1f - glslSmoothstep(0.056f, 0.072f, c))
        val wL = glslSmoothstep(0.24f, 0.34f, l) * (1f - glslSmoothstep(0.78f, 0.88f, l))
        return wH * wC * wL
    }

    private fun sampleR8Bilinear(bytes: ByteArray, gw: Int, gh: Int, u: Float, v: Float): Float {
        if (gw <= 0 || gh <= 0 || bytes.isEmpty()) return 0f
        val fx = (u.coerceIn(0f, 1f) * gw - 0.5f).coerceIn(0f, (gw - 1).toFloat())
        val fy = (v.coerceIn(0f, 1f) * gh - 0.5f).coerceIn(0f, (gh - 1).toFloat())
        val x0 = fx.toInt().coerceIn(0, gw - 1)
        val y0 = fy.toInt().coerceIn(0, gh - 1)
        val x1 = min(gw - 1, x0 + 1)
        val y1 = min(gh - 1, y0 + 1)
        val wx = fx - x0
        val wy = fy - y0
        val v00 = (bytes[y0 * gw + x0].toInt() and 0xFF) / 255f
        val v10 = (bytes[y0 * gw + x1].toInt() and 0xFF) / 255f
        val v01 = (bytes[y1 * gw + x0].toInt() and 0xFF) / 255f
        val v11 = (bytes[y1 * gw + x1].toInt() and 0xFF) / 255f
        val top = v00 * (1f - wx) + v10 * wx
        val bot = v01 * (1f - wx) + v11 * wx
        return top * (1f - wy) + bot * wy
    }

    private fun bilinearNearestTexelIdx(u: Float, v: Float, w: Int, h: Int): Int {
        val x = (u * w - 0.5f).roundToInt().coerceIn(0, w - 1)
        val y = (v * h - 0.5f).roundToInt().coerceIn(0, h - 1)
        return y * w + x
    }

    private data class LinRgb(val r: Float, val g: Float, val b: Float)

    private fun glslOklabToLinear(l: Float, a: Float, b: Float): LinRgb {
        val lC = l + 0.3963377774f * a + 0.2158037573f * b
        val mC = l - 0.1055613458f * a - 0.0638541728f * b
        val sC = l - 0.0894841775f * a - 1.2914855480f * b
        val lc3 = lC * lC * lC
        val mc3 = mC * mC * mC
        val sc3 = sC * sC * sC
        return LinRgb(
            4.0767416621f * lc3 - 3.3077115913f * mc3 + 0.2309699292f * sc3,
            -1.2684380046f * lc3 + 2.6097574011f * mc3 - 0.3413193965f * sc3,
            -0.0041960863f * lc3 - 0.7034186147f * mc3 + 1.7076147010f * sc3,
        )
    }

    private fun glslGamutMap(lIn: Float, a: Float, b: Float): LinRgb {
        val l = lIn.coerceIn(0f, 1f)
        if (l <= 1e-4f) return LinRgb(0f, 0f, 0f)
        if (l >= 1f - 1e-4f) return LinRgb(1f, 1f, 1f)
        val rgb = glslOklabToLinear(l, a, b)
        val minC = min(rgb.r, min(rgb.g, rgb.b))
        val maxC = max(rgb.r, max(rgb.g, rgb.b))
        if (minC >= -1e-5f && maxC <= 1f + 1e-5f) {
            return LinRgb(rgb.r.coerceIn(0f, 1f), rgb.g.coerceIn(0f, 1f), rgb.b.coerceIn(0f, 1f))
        }
        var lo = 0f
        var hi = 1f
        for (i in 0 until 6) {
            val mid = 0.5f * (lo + hi)
            val t = glslOklabToLinear(l, a * mid, b * mid)
            val tMin = min(t.r, min(t.g, t.b))
            val tMax = max(t.r, max(t.g, t.b))
            if (tMin >= 0f && tMax <= 1f) lo = mid else hi = mid
        }
        val mapped = glslOklabToLinear(l, a * lo, b * lo)
        return LinRgb(mapped.r.coerceIn(0f, 1f), mapped.g.coerceIn(0f, 1f), mapped.b.coerceIn(0f, 1f))
    }

    private fun glslSmoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun glslMix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun glslAngleDiffDeg(a: Float, b: Float): Float {
        val d = abs((((a - b) % 360f) + 360f) % 360f)
        return if (d > 180f) 360f - d else d
    }

    private fun downsampleProxy(image: RgbImage, maxDim: Int): RgbImage {
        val srcW = image.width
        val srcH = image.height
        val curMax = max(srcW, srcH)
        if (curMax <= maxDim) return image
        val scale = maxDim.toFloat() / curMax.toFloat()
        val pw = max(1, (srcW * scale).roundToInt())
        val ph = max(1, (srcH * scale).roundToInt())
        val out = IntArray(pw * ph)
        var i = 0
        for (py in 0 until ph) {
            val sy = ((py + 0.5f) * srcH / ph).toInt().coerceIn(0, srcH - 1)
            val row = sy * srcW
            for (px in 0 until pw) {
                val sx = ((px + 0.5f) * srcW / pw).toInt().coerceIn(0, srcW - 1)
                out[i++] = image.argb[row + sx]
            }
        }
        return RgbImage(pw, ph, out)
    }

    /**
     * Exact Sharma, Wu, Dalal (2005) CIEDE2000 color difference between two linear sRGB colors (D65).
     */
    fun ciede2000FromLinearSrgb(
        r1: Float,
        g1: Float,
        b1: Float,
        r2: Float,
        g2: Float,
        b2: Float,
    ): Double {
        val (l1, a1, b1Lab) = linearSrgbToCieLabD65(r1, g1, b1)
        val (l2, a2, b2Lab) = linearSrgbToCieLabD65(r2, g2, b2)
        return ciede2000(l1, a1, b1Lab, l2, a2, b2Lab)
    }

    private fun linearSrgbToCieLabD65(r: Float, g: Float, b: Float): Triple<Double, Double, Double> {
        val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
        val y = (0.2126729 * r + 0.7151522 * g + 0.0721750 * b) / 1.00000
        val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883
        val fx = labF(x)
        val fy = labF(y)
        val fz = labF(z)
        return Triple(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
    }

    private fun labF(t: Double): Double =
        if (t > 0.008856451679035631) cbrt(t) else (7.787037037037037 * t + 16.0 / 116.0)

    fun ciede2000(
        l1: Double,
        a1: Double,
        b1: Double,
        l2: Double,
        a2: Double,
        b2: Double,
    ): Double {
        val c1 = sqrt(a1 * a1 + b1 * b1)
        val c2 = sqrt(a2 * a2 + b2 * b2)
        val cBar = 0.5 * (c1 + c2)
        val cBar7 = cBar.pow(7.0)
        val pow25_7 = 6103515625.0 // 25^7
        val g = 0.5 * (1.0 - sqrt(cBar7 / (cBar7 + pow25_7)))

        val a1P = (1.0 + g) * a1
        val a2P = (1.0 + g) * a2
        val c1P = sqrt(a1P * a1P + b1 * b1)
        val c2P = sqrt(a2P * a2P + b2 * b2)

        val h1P = hueAngleDeg(b1, a1P)
        val h2P = hueAngleDeg(b2, a2P)

        val dLP = l2 - l1
        val dCP = c2P - c1P

        val dhP = if (c1P * c2P == 0.0) {
            0.0
        } else {
            val diff = h2P - h1P
            when {
                abs(diff) <= 180.0 -> diff
                diff > 180.0 -> diff - 360.0
                else -> diff + 360.0
            }
        }
        val dHP = 2.0 * sqrt(c1P * c2P) * sin(Math.toRadians(dhP * 0.5))

        val lBarP = 0.5 * (l1 + l2)
        val cBarP = 0.5 * (c1P + c2P)

        val hBarP = if (c1P * c2P == 0.0) {
            h1P + h2P
        } else if (abs(h1P - h2P) <= 180.0) {
            0.5 * (h1P + h2P)
        } else if (h1P + h2P < 360.0) {
            0.5 * (h1P + h2P + 360.0)
        } else {
            0.5 * (h1P + h2P - 360.0)
        }

        val t = 1.0 -
            0.17 * cos(Math.toRadians(hBarP - 30.0)) +
            0.24 * cos(Math.toRadians(2.0 * hBarP)) +
            0.32 * cos(Math.toRadians(3.0 * hBarP + 6.0)) -
            0.20 * cos(Math.toRadians(4.0 * hBarP - 63.0))

        val dTheta = 30.0 * exp(-((hBarP - 275.0) / 25.0).pow(2.0))
        val cBarP7 = cBarP.pow(7.0)
        val rC = 2.0 * sqrt(cBarP7 / (cBarP7 + pow25_7))
        val lTerm = (lBarP - 50.0).pow(2.0)
        val sL = 1.0 + (0.015 * lTerm) / sqrt(20.0 + lTerm)
        val sC = 1.0 + 0.045 * cBarP
        val sH = 1.0 + 0.015 * cBarP * t
        val rT = -sin(Math.toRadians(2.0 * dTheta)) * rC

        val lPart = dLP / sL
        val cPart = dCP / sC
        val hPart = dHP / sH
        return sqrt(lPart * lPart + cPart * cPart + hPart * hPart + rT * cPart * hPart)
    }

    private fun hueAngleDeg(b: Double, aP: Double): Double {
        if (b == 0.0 && aP == 0.0) return 0.0
        val deg = Math.toDegrees(atan2(b, aP))
        return if (deg < 0.0) deg + 360.0 else deg
    }
}
