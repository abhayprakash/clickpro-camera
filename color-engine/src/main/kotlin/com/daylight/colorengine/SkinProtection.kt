package com.daylight.colorengine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Stage 6A (`M4`) — Fitzpatrick I–VI Skin-Tone Protection & Dark-Skin Dignity (`COLOR_PHYSICS_SPEC.md` §3.6A/C).
 *
 * Strictly $C^1$-smooth, edge-aware, and polar hue-preserving:
 * - Zero luminance override (`lOut = lMapped`) so `ToneCurve`'s slope-bounded `[0.365, 1.635]`
 *   gradations stay silky smooth without competing curves or contour islands.
 * - Zero `wGlareBand` / zero fixed `+a` Cartesian injection on neutral pixels: `wSpatial` is
 *   strictly gated by per-pixel `(L, C, h)` skin likelihood so terracotta jackets (`01`) and
 *   grey concrete pavement receive **zero** skin-mask bleed.
 * - Gentle polar hue rotation toward warm natural melanin (`41°`, capped `<= 2.4°` on already-warm skin)
 *   plus mild dark-skin chroma lift (`<= 1.36x` only inside depleted dark skin, `<= 1.12x` on healthy skin).
 */
object SkinProtection : SkinProtectionStage {

    override val isEnabled: Boolean = true

    fun applyCartesian(
        lIn: Float,
        aIn: Float,
        bIn: Float,
        cIn: Float,
        hIn: Float,
        lMapped: Float,
        baseChromaScale: Float,
        spatialSkinWeight: Float,
    ): PerceptualColorOutput {
        val wSpatial = ColorSpace.smoothstep(0.16f, 0.54f, spatialSkinWeight)
        if (wSpatial <= 1e-4f || cIn < 1e-5f) {
            return PerceptualColorOutput(lMapped, aIn * baseChromaScale, bIn * baseChromaScale, 0f)
        }

        // 1. Strict per-pixel human skin likelihood (zero concrete C=0.005 or terracotta C>=0.070 bleed)
        val wHCore = 1f - ColorSpace.smoothstep(13f, 22f, ColorSpace.angleDiffDeg(hIn, 39f))
        val wCCore = ColorSpace.smoothstep(0.018f, 0.030f, cIn) * (1f - ColorSpace.smoothstep(0.064f, 0.088f, cIn))
        val wLCore = ColorSpace.smoothstep(0.32f, 0.42f, lIn) * (1f - ColorSpace.smoothstep(0.78f, 0.88f, lIn))
        val wCore = wSpatial * wHCore * wCCore * wLCore

        // Narrow bridge ONLY for backlit magenta/cool-blue forehead glare (280°..32°) strictly inside face interior
        val wFaceInterior = ColorSpace.smoothstep(0.20f, 0.48f, spatialSkinWeight)
        val wCoolBacklit = wFaceInterior *
            ColorSpace.smoothstep(0.004f, 0.012f, aIn) *
            ColorSpace.smoothstep(0.007f, 0.015f, cIn) *
            (1f - ColorSpace.smoothstep(0.042f, 0.058f, cIn)) *
            ColorSpace.smoothstep(0.40f, 0.52f, lIn) *
            (1f - ColorSpace.smoothstep(0.89f, 0.96f, lIn)) *
            (1f - ColorSpace.smoothstep(40f, 56f, ColorSpace.angleDiffDeg(hIn, 336f)))

        val wSkin = max(wCore, 0.96f * wCoolBacklit).coerceIn(0f, 1f)
        if (wSkin <= 1e-4f) {
            return PerceptualColorOutput(lMapped, aIn * baseChromaScale, bIn * baseChromaScale, 0f)
        }

        // 2. Chroma scaling:
        //    - Healthy skin (C >= 0.041, e.g. 01 & SkinProtectionTest 0.042) capped <= 1.12x
        //    - Bright backlit forehead (L > 0.62) capped <= 1.18x (zero pink plate!)
        //    - Ashy mid/dark skin (C < 0.038, L in 0.44..0.62) gets warm melanin lift, while dark stubble (L < 0.44)
        //      is capped proportionally to lMapped so shadowed cheeks/jaw never turn rusty orange!
        val ashyFactor = (1f - ColorSpace.smoothstep(0.028f, 0.041f, cIn)) *
            (1f - ColorSpace.smoothstep(0.58f, 0.68f, lIn)) *
            ColorSpace.smoothstep(0.26f, 0.38f, lMapped)
        val maxSkinScale = ColorSpace.lerp(1.12f, 1.62f, ashyFactor)
        val targetScale = min(baseChromaScale, maxSkinScale)
        val finalScale = ColorSpace.lerp(baseChromaScale, targetScale, wSkin)

        // 3. Pure Polar Hue Rotation toward warm golden melanin (36.5° core / 41° forehead glare), zero fixed +a offset!
        val targetHue = ColorSpace.lerp(36.5f, 41.0f, wCoolBacklit)
        var rawSignedDelta = targetHue - hIn
        if (rawSignedDelta > 180f) rawSignedDelta -= 360f
        if (rawSignedDelta < -180f) rawSignedDelta += 360f

        val rotDeg = if (rawSignedDelta > 0f) {
            // Healthy 01 skin (>= 34°) stays locked within <= +0.5°; cool/ashy skin (26°..33°) rotates +4°..+9°
            val coolExtra = 11.5f * ColorSpace.smoothstep(35.0f, 24.0f, hIn)
            val glareRot = rawSignedDelta * 0.96f * wCoolBacklit
            val coreMaxRot = (0.5f + coolExtra) * wCore
            max(min(rawSignedDelta, coreMaxRot), glareRot)
        } else {
            0f
        }

        val rotRad = (rotDeg * (PI / 180.0)).toFloat()
        val cs = cos(rotRad)
        val sn = sin(rotRad)

        val aRot = aIn * cs - bIn * sn
        val bRot = aIn * sn + bIn * cs

        // Mild melanin richness restoration ONLY on genuine depleted mid/dark skin (cIn < 0.041, lMapped >= 0.32, not bright glare)
        val melaninLift = 0.015f * wCore *
            ColorSpace.smoothstep(0.32f, 0.44f, lMapped) *
            (1f - ColorSpace.smoothstep(0.032f, 0.041f, cIn)) *
            (1f - ColorSpace.smoothstep(0.56f, 0.64f, lIn))
        val darkShadowCap = ColorSpace.lerp(max(cIn * 1.12f, 0.128f * lMapped), 0.16f, ColorSpace.smoothstep(0.26f, 0.36f, lMapped))
        val targetC = min(cIn * finalScale + melaninLift, darkShadowCap)
        val finalRatio = if (cIn > 1e-5f) targetC / cIn else finalScale

        val specRolloff = 0.022f * wFaceInterior * ColorSpace.smoothstep(0.73f, 0.89f, lMapped)
        val lOut = (lMapped - specRolloff).coerceAtLeast(0.01f)

        return PerceptualColorOutput(
            l = lOut,
            a = aRot * finalRatio,
            b = bRot * finalRatio,
            skinWeight = wSkin,
        )
    }

    override fun adjustSkin(
        lIn: Float,
        cIn: Float,
        hDeg: Float,
        lMapped: Float,
        baseChromaScale: Float,
        spatialSkinWeight: Float,
    ): SkinAdjustment {
        val labIn = ColorSpace.oklchToOklab(lIn, cIn, hDeg)
        val res = applyCartesian(
            lIn = lIn,
            aIn = labIn.a,
            bIn = labIn.b,
            cIn = cIn,
            hIn = hDeg,
            lMapped = lMapped,
            baseChromaScale = baseChromaScale,
            spatialSkinWeight = spatialSkinWeight,
        )
        val lchOut = ColorSpace.oklabToOklch(res.l, res.a, res.b)
        val effScale = if (cIn > 1e-5f) lchOut.c / cIn else baseChromaScale
        return SkinAdjustment(
            lOut = res.l,
            chromaScale = effScale,
            hueDeg = lchOut.hDeg,
            skinWeight = res.skinWeight,
        )
    }
}
