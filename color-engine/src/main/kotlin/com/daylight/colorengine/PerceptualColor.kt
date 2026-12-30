package com.daylight.colorengine

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class PerceptualColorOutput(
    val l: Float,
    val a: Float,
    val b: Float,
    val skinWeight: Float,
)

/**
 * Reusable per-thread mutable output holder eliminating millions of `PerceptualColorOutput` / `Oklab`
 * allocations in multi-megapixel hot loops.
 */
internal class PerceptualScratch {
    var l: Float = 0f
    var a: Float = 0f
    var b: Float = 0f
    var skinWeight: Float = 0f
}

/**
 * Stage 6 (`M1-C` + `M4`) — Achromatic-Safe Adaptive Perceptual Vibrance, Helmholtz-Kohlrausch Balance,
 * Fitzpatrick I–VI Skin Protection, Twilight Sky Density, Foliage/Sky Guards, and Chroma Ceiling (`COLOR_PHYSICS_SPEC.md` §3.6).
 */
object PerceptualColor {

    // Precomputed LUT for exp(-(u)^1.60) on u ∈ [0, 5.0] (eliminates per-pixel pow + exp!)
    private const val DECAY_LUT_MAX: Float = 5.0f
    private const val DECAY_LUT_SIZE: Int = 2048
    private const val DECAY_LUT_SCALE: Float = DECAY_LUT_SIZE / DECAY_LUT_MAX
    private val EXP_POW160_LUT: FloatArray = FloatArray(DECAY_LUT_SIZE + 1) { i ->
        val u = (i.toDouble() / DECAY_LUT_SIZE) * DECAY_LUT_MAX
        exp(-u.pow(1.60)).toFloat()
    }

    // Precomputed LUT for lRatio^0.12 on lRatio ∈ [0.45, 1.35] (eliminates per-pixel pow(0.12)!)
    private const val HK_MIN: Float = 0.45f
    private const val HK_MAX: Float = 1.35f
    private const val HK_SIZE: Int = 512
    private const val HK_SCALE: Float = HK_SIZE / (HK_MAX - HK_MIN)
    private val HK_POW012_LUT: FloatArray = FloatArray(HK_SIZE + 1) { i ->
        val r = HK_MIN + (i.toDouble() / HK_SIZE) * (HK_MAX - HK_MIN)
        r.pow(0.12).toFloat().coerceIn(0.90f, 1.06f)
    }

    private fun fastExpPow160(u: Float): Float {
        if (u <= 0f) return 1f
        if (u >= DECAY_LUT_MAX) return 0f
        val scaled = u * DECAY_LUT_SCALE
        val i = scaled.toInt()
        if (i >= DECAY_LUT_SIZE) return 0f
        val v0 = EXP_POW160_LUT[i]
        return v0 + (scaled - i) * (EXP_POW160_LUT[i + 1] - v0)
    }

    private fun fastHkBalance(lRatio: Float): Float {
        val clamped = lRatio.coerceIn(HK_MIN, HK_MAX)
        val scaled = (clamped - HK_MIN) * HK_SCALE
        val i = scaled.toInt()
        if (i >= HK_SIZE) return HK_POW012_LUT[HK_SIZE]
        val v0 = HK_POW012_LUT[i]
        return v0 + (scaled - i) * (HK_POW012_LUT[i + 1] - v0)
    }

    fun apply(
        lIn: Float,
        aIn: Float,
        bIn: Float,
        lMapped: Float,
        lookParams: LookParams,
        nightWeight: Float = 0f,
        spatialSkinWeight: Float = 0f,
        vignetteWeight: Float = 0f,
        vignetteStrength: Float = 0.065f,
        skinStage: SkinProtectionStage = SkinProtection,
    ): PerceptualColorOutput {
        val scratch = PerceptualScratch()
        applyInto(
            out = scratch,
            lIn = lIn,
            aIn = aIn,
            bIn = bIn,
            lMapped = lMapped,
            lookParams = lookParams,
            nightWeight = nightWeight,
            spatialSkinWeight = spatialSkinWeight,
            vignetteWeight = vignetteWeight,
            vignetteStrength = vignetteStrength,
            skinStage = skinStage,
        )
        return PerceptualColorOutput(scratch.l, scratch.a, scratch.b, scratch.skinWeight)
    }

    /**
     * Zero-allocation hot-loop variant writing results directly into [out].
     */
    internal fun applyInto(
        out: PerceptualScratch,
        lIn: Float,
        aIn: Float,
        bIn: Float,
        lMapped: Float,
        lookParams: LookParams,
        nightWeight: Float = 0f,
        spatialSkinWeight: Float = 0f,
        vignetteWeight: Float = 0f,
        vignetteStrength: Float = 0.065f,
        skinStage: SkinProtectionStage = SkinProtection,
    ) {
        val cIn = sqrt(aIn * aIn + bIn * bIn)
        if (cIn < 1e-6f) {
            val hw = lookParams.highlightWarmth
            var aW = 0f
            var bW = 0f
            if (hw > 1e-5f) {
                val wHi = ColorSpace.smoothstep(0.58f, 0.74f, lMapped) *
                    (1f - ColorSpace.smoothstep(0.76f, 0.88f, lMapped))
                if (wHi > 0f) {
                    aW = hw * 0.45f * wHi
                    bW = hw * 1.10f * wHi
                }
            }
            out.l = lMapped
            out.a = aW
            out.b = bW
            out.skinWeight = 0f
            return
        }

        val hIn = ColorSpace.fastAtan2Deg(bIn, aIn)
        var hDeg = hIn

        // 1. Achromatic Neutral Guard
        val wDarkNeutral = ColorSpace.smoothstep(0.54f, 0.36f, lIn)
        val baseLow = ColorSpace.lerp(0.006f, 0.015f, wDarkNeutral)
        val baseHigh = ColorSpace.lerp(0.020f, 0.032f, wDarkNeutral)

        val wCeruleanMid = (1f - ColorSpace.smoothstep(16f, 28f, ColorSpace.angleDiffDeg(hIn, 230f))) *
            ColorSpace.smoothstep(0.52f, 0.62f, lIn) *
            (1f - ColorSpace.smoothstep(0.79f, 0.86f, lIn))

        val effLow = ColorSpace.lerp(baseLow, 0.004f, wCeruleanMid)
        val effHigh = ColorSpace.lerp(baseHigh, 0.016f, wCeruleanMid)
        val wChromaBase = ColorSpace.smoothstep(effLow, effHigh, cIn)

        val isCoolBrightNeutral = (lIn > 0.78f || (lIn > 0.66f && hIn > 258f)) &&
            cIn < 0.038f && hIn in 220f..335f && wCeruleanMid < 0.25f
        val wWhiteGuard = if (isCoolBrightNeutral) {
            1f - 0.88f * ColorSpace.smoothstep(0.66f, 0.78f, lIn) * (1f - ColorSpace.smoothstep(0.018f, 0.038f, cIn))
        } else {
            1f
        }
        val wChroma = wChromaBase * wWhiteGuard

        val hiVibranceTaper = ColorSpace.lerp(
            1.0f - 0.84f * ColorSpace.smoothstep(0.76f, 0.90f, lMapped),
            1.0f - 0.55f * ColorSpace.smoothstep(0.80f, 0.92f, lMapped),
            wCeruleanMid,
        )

        val cDecayScale = ColorSpace.lerp(0.058f, 0.088f, nightWeight)
        val vBoost = (lookParams.vibranceStrength * 1.62f) * wChroma * hiVibranceTaper * fastExpPow160(cIn / cDecayScale)
        var sC = 1.0f + vBoost + 0.22f * wCeruleanMid * ColorSpace.smoothstep(0.005f, 0.014f, cIn)

        val wDarkCoolCast = ColorSpace.smoothstep(0.60f, 0.42f, lIn) *
            (1f - ColorSpace.smoothstep(0.018f, 0.029f, cIn)) *
            (1f - ColorSpace.smoothstep(35f, 60f, ColorSpace.angleDiffDeg(hIn, 280f)))
        if (wDarkCoolCast > 0f) {
            sC = ColorSpace.lerp(sC, 0.50f, wDarkCoolCast)
        }
        val wBrightCoolCast = ColorSpace.smoothstep(0.76f, 0.84f, lIn) *
            (1f - ColorSpace.smoothstep(0.028f, 0.044f, cIn)) *
            (1f - ColorSpace.smoothstep(24f, 44f, ColorSpace.angleDiffDeg(hIn, 282f)))
        if (wBrightCoolCast > 0f) {
            sC = ColorSpace.lerp(sC, 0.56f, wBrightCoolCast)
        }

        // Helmholtz-Kohlrausch / Hunt luminance-coupled balance (LUT-accelerated!)
        val lRatio = lMapped / max(0.08f, lIn)
        sC *= fastHkBalance(lRatio)

        // 2. Stage 6A (M4): Fitzpatrick I-VI Skin-Tone Protection & Dark-Skin Anti-Ashiness
        var lOut: Float
        val skinWeight: Float
        var hasPostSkin = false
        var postSkinA = 0f
        var postSkinB = 0f

        if (skinStage === SkinProtection) {
            if (spatialSkinWeight <= 0.16f) {
                // wSpatial = smoothstep(0.16, 0.54, spatialSkinWeight) is identically 0 below 0.16!
                lOut = lMapped
                skinWeight = 0f
            } else {
                val cart = SkinProtection.applyCartesian(
                    lIn = lIn,
                    aIn = aIn,
                    bIn = bIn,
                    cIn = cIn,
                    hIn = hDeg,
                    lMapped = lMapped,
                    baseChromaScale = sC,
                    spatialSkinWeight = spatialSkinWeight,
                )
                lOut = cart.l
                skinWeight = cart.skinWeight
                if (skinWeight > 1e-4f) {
                    val ca = cart.a
                    val cb = cart.b
                    val newC = sqrt(ca * ca + cb * cb)
                    sC = if (cIn > 1e-5f) newC / cIn else sC
                    if (newC >= 1e-7f) {
                        hDeg = ColorSpace.fastAtan2Deg(cb, ca)
                    }
                    hasPostSkin = true
                    postSkinA = ca
                    postSkinB = cb
                }
            }
        } else {
            val skinAdj = skinStage.adjustSkin(
                lIn = lIn,
                cIn = cIn,
                hDeg = hDeg,
                lMapped = lMapped,
                baseChromaScale = sC,
                spatialSkinWeight = spatialSkinWeight,
            )
            lOut = skinAdj.lOut
            sC = skinAdj.chromaScale
            hDeg = skinAdj.hueDeg
            skinWeight = skinAdj.skinWeight
        }

        // 3. Twilight Indigo Sky Density
        if (nightWeight > 0.05f && skinWeight < 0.2f) {
            val wCoolHue = 1f - ColorSpace.smoothstep(18f, 38f, ColorSpace.angleDiffDeg(hIn, 256f))
            if (wCoolHue > 0f) {
                val wSkyBand = ColorSpace.smoothstep(0.26f, 0.42f, lIn) * (1f - ColorSpace.smoothstep(0.66f, 0.80f, lIn))
                val skyPull = 0.114f * nightWeight * wCoolHue * wSkyBand
                lOut = (lOut - skyPull).coerceAtLeast(0.032f)
            }
        }

        // 4. Foliage Emerald Guard
        val wFol = 1f - ColorSpace.smoothstep(15f, 32f, ColorSpace.angleDiffDeg(hDeg, 125f))
        if (wFol > 0f && skinWeight < 0.3f) {
            sC = ColorSpace.lerp(sC, min(sC, 1.46f), 0.45f * wFol)
            if (hDeg in 96f..120f && wFol > 0.45f) {
                val shiftStrength = ColorSpace.smoothstep(0.45f, 0.95f, wFol)
                hDeg = (hDeg + 2.5f * shiftStrength) % 360f
            }
        }

        // 5. Sky & Sea Cerulean Guard
        val wBlue = 1f - ColorSpace.smoothstep(22f, 45f, ColorSpace.angleDiffDeg(hDeg, 255f))
        if (wBlue > 0f && cIn < 0.095f && skinWeight < 0.2f) {
            val wSkyL = ColorSpace.smoothstep(0.32f, 0.55f, lIn)
            sC = ColorSpace.lerp(sC, min(sC, 1.48f), 0.35f * wBlue * wSkyL)
            val maxAllowedBlueHue = ColorSpace.lerp(258f, 263f, nightWeight)
            if (hDeg > maxAllowedBlueHue && hDeg < 305f) {
                val pullBack = ColorSpace.smoothstep(maxAllowedBlueHue, 285f, hDeg) * 0.78f
                hDeg = ColorSpace.lerp(hDeg, maxAllowedBlueHue - 3f, pullBack)
            }
        }

        // 6. Shadow-floor chroma taper + M7 -6% bg taper
        val tShadowDay = 0.24f + 0.76f * ColorSpace.smoothstep(0.11f, 0.25f, lOut)
        val tShadowNight = 0.38f + 0.62f * ColorSpace.smoothstep(0.025f, 0.12f, lOut)
        val tShadow = ColorSpace.lerp(tShadowDay, tShadowNight, nightWeight)
        val effectiveCap = min(lookParams.chromaCap, 0.26f)
        val bgChromaFactor = 1.0f - (0.06f * (vignetteStrength / 0.065f).coerceIn(0f, 1.15f)) * vignetteWeight
        val taper = tShadow * bgChromaFactor

        var finalA: Float
        var finalB: Float
        if (hasPostSkin && wFol <= 0f && wBlue <= 0f) {
            val rawC = sqrt(postSkinA * postSkinA + postSkinB * postSkinB)
            val cappedC = min(effectiveCap, rawC * taper)
            val ratio = if (rawC > 1e-6f) cappedC / rawC else 0f
            finalA = postSkinA * ratio
            finalB = postSkinB * ratio
        } else if (hDeg == hIn) {
            // Hue unchanged: skip cos/sin completely by scaling Cartesian (aIn, bIn) directly!
            val cOut = min(effectiveCap, cIn * sC * taper).coerceAtLeast(0f)
            val ratio = cOut / cIn
            finalA = aIn * ratio
            finalB = bIn * ratio
        } else {
            val cOut = min(effectiveCap, cIn * sC * taper).coerceAtLeast(0f)
            val rad = hDeg.toDouble() * (PI / 180.0)
            finalA = (cOut * cos(rad)).toFloat()
            finalB = (cOut * sin(rad)).toFloat()
        }

        val hw = lookParams.highlightWarmth
        if (hw > 1e-5f) {
            val wHi = ColorSpace.smoothstep(0.58f, 0.74f, lOut) *
                (1f - ColorSpace.smoothstep(0.76f, 0.88f, lOut)) *
                (1f - 0.80f * skinWeight)
            if (wHi > 0f) {
                finalA += hw * 0.45f * wHi
                finalB += hw * 1.10f * wHi
            }
        }

        val wSunNeutral = ColorSpace.smoothstep(0.68f, 0.78f, lIn) *
            ColorSpace.smoothstep(0.70f, 0.76f, lMapped) *
            (1f - ColorSpace.smoothstep(0.019f, 0.033f, cIn)) *
            (1f - ColorSpace.smoothstep(65f, 92f, ColorSpace.angleDiffDeg(hIn, 240f))) *
            (1f - ColorSpace.smoothstep(0.15f, 0.40f, wCeruleanMid)) *
            (1f - skinWeight)
        val neutralWarm = max(wBrightCoolCast * (1f - skinWeight), 0.90f * wSunNeutral)
        if (neutralWarm > 0f) {
            finalB += 0.0115f * neutralWarm * (1f - ColorSpace.smoothstep(0.91f, 0.98f, lOut))
        }

        out.l = lOut
        out.a = finalA
        out.b = finalB
        out.skinWeight = skinWeight
    }
}
