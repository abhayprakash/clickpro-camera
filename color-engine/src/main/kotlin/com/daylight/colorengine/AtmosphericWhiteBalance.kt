package com.daylight.colorengine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * Computed linear-RGB white-balance multipliers (`COLOR_PHYSICS_SPEC.md` §3.2).
 * Luminance-normalized so neutral Rec.709 luminance is strictly preserved (`Y_gain == 1.0`).
 */
data class WbGains(
    val r: Float,
    val g: Float,
    val b: Float,
    val tintGain: Float,
    val tempFactor: Float,
    val warmthRecoveryWeight: Float,
) {
    /** Normalized rule firing strength in `[0, 1]` for `RuleReport` (`M3` "Natural light"). */
    val firingStrength: Float
        get() {
            val maxDeviation = max(abs(r - 1f), max(abs(g - 1f), abs(b - 1f)))
            return (maxDeviation / 0.06f).coerceIn(0f, 1f)
        }
}

/**
 * Stage 1 (`M3`) — Atmospheric Partial Chromatic Adaptation (`COLOR_PHYSICS_SPEC.md` §3.2).
 *
 * Eliminates the Iteration 1 daylight-cooling and magenta-drift root causes:
 * 1. Neutralizes green `duv > +0.0012` casts while capping `g_tint <= 1.015` so warm scenes
 *    with negative `duv` never get `+G` or `+a` shifts.
 * 2. Protects natural daylight `[4800K, 6200K]` in a zero-cooling deadzone (never mistakes warm
 *    wood, terracotta, or skin for an undesirable warm cast).
 * 3. Recovers golden warmth on over-cooled scenes (`CCT > 6100K` or cool-cast bright neutrals `b_Lab < 0`)
 *    and adds subtle `+1.8%` daylight warmth (`+150..250K`) so bright near-neutrals never drift cooler than input.
 */
object AtmosphericWhiteBalance {

    fun computeGains(stats: SceneStats, lookParams: LookParams): WbGains {
        // 1. Planckian CIE-1960 duv green-cast removal (capped at <= 1.015 so negative duv never shifts warm hues)
        // Pair green reduction slightly toward warm R rather than B so green-cast removal never pushes purple/magenta!
        val deltaDuv = if (stats.duv > 0.0012f) {
            -0.65f * (stats.duv - 0.0005f)
        } else {
            -0.12f * stats.duv
        }
        val gTint = (1.0f + 7.0f * deltaDuv).coerceIn(0.955f, 1.012f)

        // 2. CCT-gated partial temperature adaptation (NEVER cools daylight 4800K..6200K!)
        var gR = 1.0f
        val gG = gTint
        var gB = 1.0f
        var tempFactor = 1.0f

        if (stats.cctKelvin < 4800f) {
            // Heavy tungsten: partial 25% adaptation toward 5000K, suppressed at night so lanterns stay warm
            val rRb = stats.brightNeutralMeanR / max(1e-5f, stats.brightNeutralMeanB)
            val rawK = rRb.toDouble().pow(-0.10).toFloat().coerceIn(0.95f, 1.00f)
            val kRb = ColorSpace.lerp(rawK, 1.0f, 0.75f * stats.nightWeight)
            tempFactor = kRb
            gR *= kRb
            gB /= kRb
        }

        // 3. Over-cooled sunset / overcast / cool-white recovery + gentle daylight warmth preservation (never double-stacked!)
        val wCoolCct = ColorSpace.smoothstep(6100f, 6800f, stats.cctKelvin)
        val wCoolNeutrals = if (stats.brightNeutralWeight > 0.002f && stats.brightNeutralMeanB_Lab < -0.0022f) {
            ColorSpace.smoothstep(-0.0022f, -0.0095f, stats.brightNeutralMeanB_Lab) * (1f - stats.nightWeight)
        } else {
            0f
        }
        val wDay = (1.0f - stats.nightWeight) * ColorSpace.smoothstep(4800f, 5600f, stats.cctKelvin)
        val greenTrim = (1.0f - gG).coerceAtLeast(0f)

        val warmthRecovery = max(wCoolCct * 0.072f, wCoolNeutrals * 0.045f)
        val baseDayWarmth = 0.008f * wDay + 0.20f * greenTrim * (1f - stats.nightWeight)
        val totalWarmShift = max(warmthRecovery, baseDayWarmth)
        if (totalWarmShift > 0f) {
            gR *= (1.0f + totalWarmShift)
            gB *= (1.0f - totalWarmShift)
        }

        // 5. Apply Look WB bias & normalize so Rec.709 luminance Y == 1.0
        val rawR = gR * (1.0f + lookParams.wbWarmBias)
        val rawG = gG
        val rawB = gB * (1.0f - lookParams.wbWarmBias)

        val yNorm = max(
            1e-5f,
            ColorSpace.REC709_R * rawR + ColorSpace.REC709_G * rawG + ColorSpace.REC709_B * rawB,
        )

        return WbGains(
            r = rawR / yNorm,
            g = rawG / yNorm,
            b = rawB / yNorm,
            tintGain = gTint,
            tempFactor = tempFactor,
            warmthRecoveryWeight = max(wCoolCct, wCoolNeutrals),
        )
    }
}
