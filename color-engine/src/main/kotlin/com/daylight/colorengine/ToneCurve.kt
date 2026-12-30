package com.daylight.colorengine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Per-frame tone curve parameters shared between Kotlin `ToneCurve` and `ShaderUniforms`.
 *
 * Uses a $C^1$-smooth 5-segment piecewise-quadratic spline (exact antiderivative of a continuous
 * piecewise-linear slope profile) whose knot slopes `[s0..s5]` are unconditionally bounded in
 * `[0.365, 1.635]`. This guarantees `0.35 <= d(ToneCurve.evaluate(L))/dL <= 1.65` everywhere on
 * `[0.03, 0.96]` and eliminates midtone slope cliffs / portrait posterization.
 */
data class ToneCurveParams(
    val p1: Float,
    val y1: Float,
    val knee: Float,
    val midLift: Float,
    val hiBoost: Float,
    val pivot: Float,
    val contrastLo: Float,
    val contrastHi: Float,
    val blackPull: Float,
    val nightWeight: Float = 0f,
    val highKeyContrastWeight: Float = 0f,
    val userBrilliance: Float = 0f,
    // Exact C1 piecewise-quadratic spline knots [0, k1, k2, k3, k4, 1], heights y[0..4], slopes s[0..5]
    val k1: Float = 0.09f,
    val k2: Float = 0.126f,
    val k3: Float = 0.56f,
    val k4: Float = 0.87f,
    val splY0: Float = 0.017f,
    val splY1: Float = 0.058f,
    val splY2: Float = 0.092f,
    val splY3: Float = 0.58f,
    val splY4: Float = 0.88f,
    val splS0: Float = 0.85f,
    val splS1: Float = 0.85f,
    val splS2: Float = 1.15f,
    val splS3: Float = 1.05f,
    val splS4: Float = 0.90f,
    val splS5: Float = 0.75f,
) {
    /** Normalized firing strength `[0, 1]` for `M2` ("Deep blacks"). */
    val blackAnchorStrength: Float
        get() = (blackPull / 0.145f).coerceIn(0f, 1f)
}

/**
 * Stage 3 (`M2` + `M1-L`) — Slope-Bounded True-Black Anchor, Midtone Brilliance Lift,
 * Adaptive White-Point Stretch, Night Twilight Pivot, and Filmic Highlight Shoulder (`COLOR_PHYSICS_SPEC.md` §3.3).
 */
object ToneCurve {

    /** Hard mathematical ceiling on `dL_anch / dL` (`COLOR_PHYSICS_SPEC.md` §3.3 invariant). */
    const val MAX_ANCHOR_SLOPE_INVARIANT: Float = 1.48f

    /** End-to-end composite slope invariants on `[0.03, 0.96]` (`COLOR_PHYSICS_SPEC.md` §3.3). */
    const val MIN_COMPOSITE_SLOPE: Float = 0.35f
    const val MAX_COMPOSITE_SLOPE: Float = 1.65f

    /** Internal design cap (`1.45 < 1.48`) leaving float safety margin for `anchorShadowToe`. */
    private const val DESIGN_MAX_SLOPE: Float = 1.45f

    /** Internal composite slope design bounds `[0.365, 1.635]` strictly inside `[0.35, 1.65]`. */
    private const val DESIGN_SLOPE_MIN: Float = 0.365f
    private const val DESIGN_SLOPE_MAX: Float = 1.635f

    fun computeParams(
        stats: SceneStats,
        lookParams: LookParams,
        userBrilliance: Float,
        fogWeight: Float = 0f,
    ): ToneCurveParams {
        val wNight = stats.nightWeight
        val wFog = fogWeight.coerceIn(0f, 1f)
        val p1 = stats.p1L.coerceIn(0.02f, 0.38f)

        val wFlatHighKey = (1f - wNight) *
            ColorSpace.smoothstep(0.59f, 0.64f, stats.p50L) *
            ColorSpace.smoothstep(0.030f, 0.022f, stats.meanC)

        // Flat solid images (p50 - p1 < 0.05) have no shadow toe relative to midtone
        val hasShadowDynamicRange = ColorSpace.smoothstep(0.03f, 0.14f, stats.p50L - p1)
        val lowFlareMargin = 0.006f * (1f - ColorSpace.smoothstep(0.18f, 0.23f, p1)) * (1f - wFlatHighKey)
        val highFlarePort = ColorSpace.smoothstep(0.20f, 0.26f, p1)
        val extraDarkPort = highFlarePort * ColorSpace.smoothstep(0.535f, 0.555f, stats.p50L)
        val dayBlackTarget = 0.102f - 0.017f * wFlatHighKey + 0.013f * highFlarePort - 0.043f * extraDarkPort + lowFlareMargin
        val targetL1 = ColorSpace.lerp(dayBlackTarget, 0.090f, wNight)
        val y0 = ColorSpace.lerp(0.0155f, 0.0165f, wNight)

        val k1 = (p1 - 0.005f).coerceIn(0.04f, 0.33f)
        val k2 = k1 + ColorSpace.lerp(0.028f, 0.021f, extraDarkPort)
        val k3 = if (wFlatHighKey > 0.5f) {
            max(k2 + 0.10f, 0.48f)
        } else {
            max(
                k2 + 0.08f,
                ColorSpace.lerp(max(0.42f, stats.p50L + 0.03f), 0.60f, wNight),
            ).coerceIn(k2 + 0.08f, 0.72f)
        }
        val k4 = max(k3 + 0.09f, if (wFlatHighKey > 0.5f) 0.84f else 0.855f).coerceAtMost(0.91f)
        val k5 = 1.0f

        val rawY1Des = if (p1 <= targetL1) p1 else max(targetL1, p1 - 0.198f)
        // Soften black-point pull on fog/mist so atmospheric haze stays airy instead of muddy
        val fogRestraint = 1f - 0.65f * wFog
        val y1Des = ColorSpace.lerp(p1, rawY1Des, hasShadowDynamicRange * fogRestraint)
        val tP1 = ((p1 - k1) / (k2 - k1)).coerceIn(0f, 1f)
        val coeffSToe = k1 + (p1 - k1) * (1f - 0.5f * tP1)

        val br = userBrilliance.coerceIn(-1f, 1f)
        val baseDayP50Lift = ColorSpace.lerp(
            0.046f + 0.048f * ColorSpace.smoothstep(0.64f, 0.48f, stats.p50L),
            0.028f,
            wFlatHighKey,
        )
        val dayP50Lift = ColorSpace.lerp(baseDayP50Lift, 0.034f - 0.021f * extraDarkPort, highFlarePort)
        val nightP50Shift = 0.006f
        val targetP50 = stats.p50L +
            ColorSpace.lerp(dayP50Lift, nightP50Shift, wNight) +
            lookParams.midtoneLiftOffset * 0.6f

        var sMidLo: Float
        var sToe: Float
        var s3: Float

        if (wNight > 0.5f) {
            sMidLo = (1.20f - 0.04f * wNight + 0.10f * lookParams.contrastSlopeDelta).coerceIn(0.75f, 1.45f)
            sToe = ((y1Des - (y0 + 0.5f * sMidLo * tP1 * (p1 - k1))) / max(1e-4f, coeffSToe))
                .coerceIn(DESIGN_SLOPE_MIN, 1.35f)
            val yK1Tmp = y0 + sToe * k1
            val yK2Tmp = yK1Tmp + 0.5f * (sToe + sMidLo) * (k2 - k1)
            val yK3Des = (k3 + 0.016f + lookParams.midtoneLiftOffset * 0.5f)
                .coerceIn(yK2Tmp + 0.42f * (k3 - k2), min(0.76f, yK2Tmp + 1.45f * (k3 - k2)))
            s3 = (2.0f * (yK3Des - yK2Tmp) / (k3 - k2) - sMidLo).coerceIn(0.55f, 1.50f)
        } else if (wFlatHighKey > 0.5f && stats.p50L > k3 + 0.05f) {
            // Flat high-key coastal/overcast scenes: ground hazy cliffs [k2, k3] while expanding sunset clouds [k3, k4]!
            sMidLo = (0.78f + 0.08f * lookParams.contrastSlopeDelta).coerceIn(0.65f, 1.18f)
            sToe = ((y1Des - (y0 + 0.5f * sMidLo * tP1 * (p1 - k1))) / max(1e-4f, coeffSToe))
                .coerceIn(DESIGN_SLOPE_MIN, 1.35f)
            val yK1 = y0 + sToe * k1
            val yK2 = yK1 + 0.5f * (sToe + sMidLo) * (k2 - k1)
            val yK3Des = (yK2 + 1.14f * (k3 - k2)).coerceIn(yK2 + 0.55f * (k3 - k2), yK2 + 1.45f * (k3 - k2))
            s3 = (2.0f * (yK3Des - yK2) / (k3 - k2) - sMidLo).coerceIn(0.95f, DESIGN_SLOPE_MAX)
        } else if (stats.p50L > k2 + 0.02f) {
            val sMidLoTmp = if (p1 > 0.22f) 1.635f else 1.32f
            sToe = ((y1Des - (y0 + 0.5f * sMidLoTmp * tP1 * (p1 - k1))) / max(1e-4f, coeffSToe))
                .coerceIn(DESIGN_SLOPE_MIN, 1.35f)
            val yK2Tmp = y0 + sToe * k1 + 0.5f * (sToe + sMidLoTmp) * (k2 - k1)
            val neededAvgTmp = (targetP50 - yK2Tmp) / (stats.p50L - k2)
            sMidLo = (neededAvgTmp + 0.07f + 0.10f * lookParams.contrastSlopeDelta)
                .coerceIn(0.68f, DESIGN_SLOPE_MAX)
            sToe = ((y1Des - (y0 + 0.5f * sMidLo * tP1 * (p1 - k1))) / max(1e-4f, coeffSToe))
                .coerceIn(DESIGN_SLOPE_MIN, 1.35f)
            val yK1 = y0 + sToe * k1
            val yK2 = yK1 + 0.5f * (sToe + sMidLo) * (k2 - k1)
            val neededAvg = (targetP50 - yK2) / (stats.p50L - k2)
            val tP50 = ((stats.p50L - k2) / (k3 - k2)).coerceIn(0.15f, 1.0f)
            s3 = (sMidLo + 2.0f * (neededAvg - sMidLo) / tP50).coerceIn(0.55f, DESIGN_SLOPE_MAX)
        } else {
            sMidLo = (1.05f + 0.10f * lookParams.contrastSlopeDelta).coerceIn(0.70f, 1.55f)
            sToe = ((y1Des - (y0 + 0.5f * sMidLo * tP1 * (p1 - k1))) / max(1e-4f, coeffSToe))
                .coerceIn(DESIGN_SLOPE_MIN, 1.35f)
            s3 = 1.05f
        }

        val yK1 = y0 + sToe * k1
        val yK2 = yK1 + 0.5f * (sToe + sMidLo) * (k2 - k1)

        // Reserve tiny red-channel highlight headroom when Look adds warm WB bias (Golden) so clouds/lanterns never clip
        val wbHeadroom = (lookParams.wbWarmBias * 1.05f).coerceIn(0f, 0.030f)
        // Adaptive white-point airiness for compressed daylight ceilings (01=0.854, 05=0.910) & warm night lanterns (06)
        val hiBoost = if (stats.p99L < 0.922f) {
            (1f - wNight) * ((0.948f - stats.p99L) * 1.24f).coerceIn(0f, 0.114f)
        } else {
            0f
        }
        val sparkleFactor = max(ColorSpace.smoothstep(0.014f, 0.055f, hiBoost), wNight * 0.65f)
        val yTopDes = (ColorSpace.lerp(0.977f, 0.990f, sparkleFactor) - wbHeadroom).coerceAtLeast(0.955f)

        val maxYK3 = yTopDes - 0.39f * (k5 - k3)
        if (yK2 + 0.5f * (sMidLo + s3) * (k3 - k2) > maxYK3) {
            s3 = (2.0f * (maxYK3 - yK2) / (k3 - k2) - sMidLo).coerceIn(DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX)
        }
        val yK3 = yK2 + 0.5f * (sMidLo + s3) * (k3 - k2)

        val maxYK4Top = yTopDes - 0.375f * (k5 - k4)
        val shoulderPull = 0.020f * (1f - ColorSpace.smoothstep(0.012f, 0.042f, hiBoost)) *
            (1f - 0.85f * wFlatHighKey) * (1f - 0.80f * wNight)
        val yK4Des = (k4 + hiBoost + 0.008f * wNight + 0.047f * wFlatHighKey - shoulderPull - wbHeadroom * 0.85f)
            .coerceIn(yK3 + 0.40f * (k4 - k3), min(0.954f - wbHeadroom * 0.85f, maxYK4Top))

        val maxS4ForTop = (2.0f * (yTopDes - yK3) - s3 * (k4 - k3) - DESIGN_SLOPE_MIN * (k5 - k4)) / (k5 - k3)
        val s4Hi = max(DESIGN_SLOPE_MIN, min(1.58f, maxS4ForTop))
        var s4 = (2.0f * (yK4Des - yK3) / (k4 - k3) - s3).coerceIn(DESIGN_SLOPE_MIN, s4Hi)
        var yK4 = yK3 + 0.5f * (s3 + s4) * (k4 - k3)
        val avg4 = (yTopDes - yK4) / (k5 - k4)
        var s5 = (2.0f * avg4 - s4).coerceIn(DESIGN_SLOPE_MIN, 1.35f)

        val rawTop = yK4 + 0.5f * (s4 + s5) * (k5 - k4)
        if (rawTop > 0.991f) {
            val baseMinTop = yK2 + DESIGN_SLOPE_MIN * (k5 - k2)
            val targetSpan = (0.990f - baseMinTop).coerceAtLeast(1e-4f)
            val currentSpan = (rawTop - baseMinTop).coerceAtLeast(1e-4f)
            val lam = (targetSpan / currentSpan).coerceIn(0f, 1f)
            sMidLo = ColorSpace.lerp(DESIGN_SLOPE_MIN, sMidLo, lam)
            s3 = ColorSpace.lerp(DESIGN_SLOPE_MIN, s3, lam)
            s4 = ColorSpace.lerp(DESIGN_SLOPE_MIN, s4, lam)
            s5 = ColorSpace.lerp(DESIGN_SLOPE_MIN, s5, lam)
        }

        val finalS0 = sToe.coerceIn(DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX)
        val finalS1 = finalS0
        val finalS2 = sMidLo.coerceIn(DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX)
        val finalS3 = s3.coerceIn(DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX)
        val finalS4 = s4.coerceIn(DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX)
        val finalS5 = s5.coerceIn(DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX)

        val fy1 = y0 + 0.5f * (finalS0 + finalS1) * k1
        val fy2 = fy1 + 0.5f * (finalS1 + finalS2) * (k2 - k1)
        val fy3 = fy2 + 0.5f * (finalS2 + finalS3) * (k3 - k2)
        yK4 = fy3 + 0.5f * (finalS3 + finalS4) * (k4 - k3)

        val legacyPull = min(0.145f, max(0f, p1 - targetL1))
        val legacyY1 = (p1 - 0.94f * legacyPull).coerceAtLeast(0.055f)
        val legacyKnee = computeSlopeBoundedKnee(p1, legacyY1)

        val pivot = ColorSpace.lerp(0.49f + 0.07f * wFlatHighKey, 0.58f, wNight)
        val contrastLo = (ColorSpace.lerp(1.11f + 0.32f * wFlatHighKey, 1.18f, wNight) + lookParams.contrastSlopeDelta)
            .coerceIn(1.00f, 1.45f)
        val contrastHi = (ColorSpace.lerp(1.02f + 0.08f * wFlatHighKey, 1.02f, wNight) + 0.35f * lookParams.contrastSlopeDelta)
            .coerceIn(0.98f, 1.15f)

        val midLiftSummary = ((fy3 - k3) + 0.065f * br).coerceIn(-0.12f, 0.12f)

        return ToneCurveParams(
            p1 = p1,
            y1 = legacyY1,
            knee = legacyKnee,
            midLift = midLiftSummary,
            hiBoost = hiBoost,
            pivot = pivot,
            contrastLo = contrastLo,
            contrastHi = contrastHi,
            blackPull = max(0f, p1 - y1Des),
            nightWeight = wNight,
            highKeyContrastWeight = wFlatHighKey,
            userBrilliance = br,
            k1 = k1,
            k2 = k2,
            k3 = k3,
            k4 = k4,
            splY0 = y0,
            splY1 = fy1,
            splY2 = fy2,
            splY3 = fy3,
            splY4 = yK4,
            splS0 = finalS0,
            splS1 = finalS1,
            splS2 = finalS2,
            splS3 = finalS3,
            splS4 = finalS4,
            splS5 = finalS5,
        )
    }

    internal fun computeSlopeBoundedKnee(p1: Float, y1: Float): Float {
        val baseKnee = (p1 + 0.25f).coerceAtLeast(0.44f)
        if (p1 <= 0.038f || y1 >= p1 - 1e-5f) {
            return baseKnee.coerceAtMost(0.995f)
        }
        val (_, _, s0) = rawToeParameters(p1, y1)
        val s1 = 1.0f
        val m = DESIGN_MAX_SLOPE
        val sMax = (m + s0 + s1 + sqrt(max(0f, (m - s0) * (m - s1)))) / 3.0f
        val dxMin = (p1 - y1) / max(0.05f, sMax - 1.0f)
        return max(baseKnee, p1 + dxMin).coerceIn(0.44f, 0.995f)
    }

    private data class ToeSpec(val y0: Float, val gamma: Float, val slopeAtP1: Float)

    private fun rawToeParameters(p1: Float, y1: Float): ToeSpec {
        val y0 = min(0.050f, 0.64f * y1)
        val spanY = max(1e-4f, y1 - y0)
        val gamma = (1.10f * p1 / spanY).coerceIn(1.22f, 2.80f)
        val s0 = (gamma * spanY / max(1e-4f, p1)).coerceAtMost(DESIGN_MAX_SLOPE)
        return ToeSpec(y0 = y0, gamma = gamma, slopeAtP1 = s0)
    }

    /**
     * Step A (`M2` standalone contract): Smooth C1 slope-bounded shadow-toe anchor (`0 <= dL_anch/dL <= 1.48`).
     */
    fun anchorShadowToe(lIn: Float, p1: Float, y1: Float, knee: Float): Float {
        val l = lIn.coerceIn(0f, 1f)
        val pull = p1 - y1
        if (p1 <= 0.038f || pull <= 1e-5f || knee <= p1 + 1e-4f || l >= knee) {
            return l
        }

        val (y0, gamma, s0) = rawToeParameters(p1, y1)
        val rawAnchored = if (l <= p1) {
            val u = (l / p1).coerceIn(0f, 1f)
            y0 + (y1 - y0) * u.toDouble().pow(gamma.toDouble()).toFloat()
        } else {
            val dx = knee - p1
            val t = ((l - p1) / dx).coerceIn(0f, 1f)
            val sec = knee - y1
            val m0 = min(s0 * dx, DESIGN_MAX_SLOPE * sec)
            val m1 = min(dx, DESIGN_MAX_SLOPE * sec)

            val t2 = t * t
            val t3 = t2 * t
            val h00 = 2f * t3 - 3f * t2 + 1f
            val h10 = t3 - 2f * t2 + t
            val h01 = -2f * t3 + 3f * t2
            val h11 = t3 - t2

            (h00 * y1 + h10 * m0 + h01 * knee + h11 * m1)
        }

        val pullBlend = ColorSpace.smoothstep(0f, 0.02f, pull)
        return ColorSpace.lerp(l, rawAnchored, pullBlend).coerceIn(0f, 1f)
    }

    /**
     * Full Stage 3 (`M2` + `M1-L`) luminance transform (shared identically by Kotlin and GLSL ES 3.0).
     * Guaranteed C1-continuous with exact slope strictly inside `[0.365, 1.635]` across `[0, 1]` at `brilliance=0`,
     * and strictly monotonic across all `userBrilliance in [-1, +1]`.
     */
    fun evaluate(lIn: Float, params: ToneCurveParams): Float {
        val l = lIn.coerceIn(0f, 1f)
        val d: Float
        val yA: Float
        val sA: Float
        val sB: Float
        val h: Float

        if (l < params.k1) {
            d = l
            yA = params.splY0
            sA = params.splS0
            sB = params.splS1
            h = params.k1
        } else if (l < params.k2) {
            d = l - params.k1
            yA = params.splY1
            sA = params.splS1
            sB = params.splS2
            h = params.k2 - params.k1
        } else if (l < params.k3) {
            d = l - params.k2
            yA = params.splY2
            sA = params.splS2
            sB = params.splS3
            h = params.k3 - params.k2
        } else if (l < params.k4) {
            d = l - params.k3
            yA = params.splY3
            sA = params.splS3
            sB = params.splS4
            h = params.k4 - params.k3
        } else {
            d = l - params.k4
            yA = params.splY4
            sA = params.splS4
            sB = params.splS5
            h = 1.0f - params.k4
        }

        val slopeGrad = (sB - sA) / max(1e-5f, h)
        val lSpl = (yA + sA * d + 0.5f * slopeGrad * d * d).coerceIn(0.014f, 0.994f)
        if (kotlin.math.abs(params.userBrilliance) <= 1e-4f) {
            return lSpl
        }
        val gamma = 2.0.pow((-0.38f * params.userBrilliance).toDouble()).toFloat()
        return lSpl.toDouble().pow(gamma.toDouble()).toFloat().coerceIn(0.014f, 0.994f)
    }
}
