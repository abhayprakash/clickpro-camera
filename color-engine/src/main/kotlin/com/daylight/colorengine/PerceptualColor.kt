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
 * Stage 6 (`M1-C` + `M4`) — Achromatic-Safe Adaptive Perceptual Vibrance, Helmholtz-Kohlrausch Balance,
 * Fitzpatrick I–VI Skin Protection, Twilight Sky Density, Foliage/Sky Guards, and Chroma Ceiling (`COLOR_PHYSICS_SPEC.md` §3.6).
 */
object PerceptualColor {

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
        val cIn = sqrt(aIn * aIn + bIn * bIn)
        if (cIn < 1e-6f) {
            val warmed = applyHighlightWarmth(Oklab(lMapped, 0f, 0f), lookParams.highlightWarmth, skinWeight = 0f)
            return PerceptualColorOutput(warmed.l, warmed.a, warmed.b, 0f)
        }

        val rawHue = atan2(bIn.toDouble(), aIn.toDouble()) * (180.0 / PI)
        val hIn = (((rawHue % 360.0) + 360.0) % 360.0).toFloat()
        var hDeg = hIn

        // 1. Achromatic Neutral Guard:
        //    - Dark neutral fabrics (L_in < 0.54, e.g. 04/06 charcoal jackets) get higher onset [0.016, 0.036]
        //      plus gentle cool/magenta tint damping so dark charcoal never turns navy-blue or purple!
        //    - Coherent bright-mid cerulean blues (h in 205..256°, L in 0.44..0.77, e.g. 03 pastel blue facade)
        //      get lowered onset [0.004, 0.016] so pastel blues never desaturate!
        //    - Bright cool whites (L > 0.76 or h > 258° at L > 0.68, e.g. 01 white tee, 05 white plate) stay crisp neutral!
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

        // Taper boost in upper highlights (L > 0.76) where sRGB gamut cone narrows; preserve coherent cerulean facades up to L=0.84
        val hiVibranceTaper = ColorSpace.lerp(
            1.0f - 0.84f * ColorSpace.smoothstep(0.76f, 0.90f, lMapped),
            1.0f - 0.55f * ColorSpace.smoothstep(0.80f, 0.92f, lMapped),
            wCeruleanMid,
        )

        // Broad natural perceptual decay so muted colors pop while saturated day terracotta stays natural; preserve night neon glow!
        val cDecayScale = ColorSpace.lerp(0.058f, 0.088f, nightWeight)
        val cRatio = (cIn / cDecayScale).toDouble().pow(1.60)
        val vBoost = (lookParams.vibranceStrength * 1.62f) * wChroma * hiVibranceTaper * exp(-cRatio).toFloat()
        var sC = 1.0f + vBoost + 0.22f * wCeruleanMid * ColorSpace.smoothstep(0.005f, 0.014f, cIn)

        // Suppress residual cool/magenta sensor cast on dark charcoal jackets (04 jacket up to L=0.58, 06 jacket) and white tees (01)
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

        // Helmholtz-Kohlrausch / Hunt luminance-coupled balance
        val lRatio = (lMapped / max(0.08f, lIn)).coerceIn(0.45f, 1.35f)
        val hkBalance = lRatio.toDouble().pow(0.12).toFloat().coerceIn(0.90f, 1.06f)
        sC *= hkBalance

        // 2. Stage 6A (M4): Fitzpatrick I-VI Skin-Tone Protection & Dark-Skin Anti-Ashiness
        var lOut: Float
        val skinWeight: Float
        var postSkinA: Float? = null
        var postSkinB: Float? = null

        if (skinStage === SkinProtection) {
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
                val lchAfterSkin = ColorSpace.oklabToOklch(cart.l, cart.a, cart.b)
                sC = if (cIn > 1e-5f) lchAfterSkin.c / cIn else sC
                hDeg = lchAfterSkin.hDeg
                postSkinA = cart.a
                postSkinB = cart.b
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

        // 3. Twilight Indigo Sky Density (Rule L7 / T6: pulls Night Sight lifted slate-blue sky into L in [0.32, 0.42])
        if (nightWeight > 0.05f && skinWeight < 0.2f) {
            val wCoolHue = 1f - ColorSpace.smoothstep(18f, 38f, ColorSpace.angleDiffDeg(hIn, 256f))
            if (wCoolHue > 0f) {
                val wSkyBand = ColorSpace.smoothstep(0.26f, 0.42f, lIn) * (1f - ColorSpace.smoothstep(0.66f, 0.80f, lIn))
                val skyPull = 0.114f * nightWeight * wCoolHue * wSkyBand
                lOut = (lOut - skyPull).coerceAtLeast(0.032f)
            }
        }

        // 4. Foliage Emerald Guard (H ~ 125°: vibrant living emerald-olive, never radioactive neon)
        val wFol = 1f - ColorSpace.smoothstep(15f, 32f, ColorSpace.angleDiffDeg(hDeg, 125f))
        if (wFol > 0f && skinWeight < 0.3f) {
            sC = ColorSpace.lerp(sC, min(sC, 1.46f), 0.45f * wFol)
            if (hDeg in 96f..120f && wFol > 0.45f) {
                val shiftStrength = ColorSpace.smoothstep(0.45f, 0.95f, wFol)
                hDeg = (hDeg + 2.5f * shiftStrength) % 360f
            }
        }

        // 5. Sky & Sea Cerulean Guard (H ~ 245°..265°: rich cerulean/slate-blue, NEVER purple > 265°!)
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

        // 6. Shadow-floor chroma taper (prevents daytime beard/eye B=0 clipping while preserving night neon reflections) + M7 -6% bg taper
        val tShadowDay = 0.24f + 0.76f * ColorSpace.smoothstep(0.11f, 0.25f, lOut)
        val tShadowNight = 0.38f + 0.62f * ColorSpace.smoothstep(0.025f, 0.12f, lOut)
        val tShadow = ColorSpace.lerp(tShadowDay, tShadowNight, nightWeight)
        val effectiveCap = min(lookParams.chromaCap, 0.26f)
        val bgChromaFactor = 1.0f - (0.06f * (vignetteStrength / 0.065f).coerceIn(0f, 1.15f)) * vignetteWeight
        val taper = tShadow * bgChromaFactor

        val outLab = if (postSkinA != null && postSkinB != null && wFol <= 0f && wBlue <= 0f) {
            val rawC = sqrt(postSkinA * postSkinA + postSkinB * postSkinB)
            val cappedC = min(effectiveCap, rawC * taper)
            val ratio = if (rawC > 1e-6f) cappedC / rawC else 0f
            Oklab(lOut, postSkinA * ratio, postSkinB * ratio)
        } else {
            val cOut = min(effectiveCap, cIn * sC * taper).coerceAtLeast(0f)
            val rad = hDeg.toDouble() * (PI / 180.0)
            Oklab(lOut, (cOut * cos(rad)).toFloat(), (cOut * sin(rad)).toFloat())
        }

        var finalLab = applyHighlightWarmth(outLab, lookParams.highlightWarmth, skinWeight)
        val wSunNeutral = ColorSpace.smoothstep(0.68f, 0.78f, lIn) *
            ColorSpace.smoothstep(0.70f, 0.76f, lMapped) *
            (1f - ColorSpace.smoothstep(0.019f, 0.033f, cIn)) *
            (1f - ColorSpace.smoothstep(65f, 92f, ColorSpace.angleDiffDeg(hIn, 240f))) *
            (1f - ColorSpace.smoothstep(0.15f, 0.40f, wCeruleanMid)) *
            (1f - skinWeight)
        val neutralWarm = max(wBrightCoolCast * (1f - skinWeight), 0.90f * wSunNeutral)
        if (neutralWarm > 0f) {
            finalLab = Oklab(
                finalLab.l,
                finalLab.a,
                finalLab.b + 0.0115f * neutralWarm * (1f - ColorSpace.smoothstep(0.91f, 0.98f, finalLab.l)),
            )
        }
        return PerceptualColorOutput(finalLab.l, finalLab.a, finalLab.b, skinWeight)
    }

    private fun applyHighlightWarmth(lab: Oklab, highlightWarmth: Float, skinWeight: Float): Oklab {
        if (highlightWarmth <= 1e-5f) return lab
        val wHi = ColorSpace.smoothstep(0.58f, 0.74f, lab.l) *
            (1f - ColorSpace.smoothstep(0.76f, 0.88f, lab.l)) *
            (1f - 0.80f * skinWeight)
        if (wHi <= 0f) return lab
        return Oklab(
            l = lab.l,
            a = lab.a + highlightWarmth * 0.45f * wHi,
            b = lab.b + highlightWarmth * 1.10f * wHi,
        )
    }
}
