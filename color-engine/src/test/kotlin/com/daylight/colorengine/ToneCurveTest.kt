package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.test.assertTrue

class ToneCurveTest {

    @Test
    fun `shadow-toe anchor strictly obeys max local slope under 1_48 invariant across all p1 and Looks`() {
        val dl = 0.0005f
        val samples = 2000

        for (look in Look.entries) {
            val lookParams = LookParams.forLook(look)
            for (nightWeight in listOf(0f, 0.5f, 1f)) {
                for (p1Step in 1..40) {
                    val p1 = p1Step / 100f
                    val stats = syntheticStats(p1 = p1, p50 = (p1 + 0.28f).coerceAtMost(0.85f), nightWeight = nightWeight)
                    val params = ToneCurve.computeParams(stats, lookParams, userBrilliance = 0f)

                    var prev = ToneCurve.anchorShadowToe(0f, params.p1, params.y1, params.knee)
                    for (i in 1..samples) {
                        val l = i * dl
                        val curr = ToneCurve.anchorShadowToe(l, params.p1, params.y1, params.knee)
                        val slope = (curr - prev) / dl

                        assertTrue(
                            slope >= -1e-4f,
                            "Non-monotonic shadow anchor at look=$look, p1=$p1, L=$l: slope=$slope",
                        )
                        assertTrue(
                            slope <= ToneCurve.MAX_ANCHOR_SLOPE_INVARIANT + 1e-3f,
                            "Anchor slope $slope exceeded 1.48 invariant at look=$look, night=$nightWeight, p1=$p1, L=$l (y1=${params.y1}, knee=${params.knee})",
                        )
                        prev = curr
                    }
                }
            }
        }
    }

    @Test
    fun `composed ToneCurve evaluate obeys 0_35 to 1_65 slope invariant across 0_03 to 0_96 for all p1 and Looks`() {
        val dl = 0.001f
        for (look in Look.entries) {
            val lookParams = LookParams.forLook(look)
            for (nightWeight in listOf(0f, 0.5f, 1f)) {
                for (p1Step in 2..32) {
                    val p1 = p1Step / 100f
                    val p50 = (p1 + 0.28f).coerceAtMost(0.82f)
                    val stats = syntheticStats(p1 = p1, p50 = p50, nightWeight = nightWeight)
                    val params = ToneCurve.computeParams(stats, lookParams, userBrilliance = 0f)

                    var prev = ToneCurve.evaluate(0.03f, params)
                    for (step in 31..960) {
                        val l = step * dl
                        val curr = ToneCurve.evaluate(l, params)
                        val slope = (curr - prev) / dl
                        assertTrue(
                            slope in ToneCurve.MIN_COMPOSITE_SLOPE..ToneCurve.MAX_COMPOSITE_SLOPE,
                            "Composite evaluate slope $slope outside [${ToneCurve.MIN_COMPOSITE_SLOPE}, ${ToneCurve.MAX_COMPOSITE_SLOPE}] at look=$look, night=$nightWeight, p1=$p1, L=$l",
                        )
                        prev = curr
                    }
                }
            }
        }
    }

    @Test
    fun `256-level smooth gradient ramp produces adjacent step at most 3 of 255 with zero B=0 clipping`() {
        val stats = syntheticStats(p1 = 0.268f, p50 = 0.549f, p95 = 0.81f, nightWeight = 0f)
        for (look in Look.entries) {
            val params = ToneCurve.computeParams(stats, LookParams.forLook(look), userBrilliance = 0f)

            var prevOut8 = -1
            for (v in 0..255) {
                val lin = ColorSpace.SRGB8_TO_LINEAR[v]
                val lIn = cbrt(lin.toDouble()).toFloat()
                val lOut = ToneCurve.evaluate(lIn, params)
                val linOut = lOut * lOut * lOut
                val out8 = ColorSpace.linearToSrgb8(linOut)
                if (prevOut8 >= 0) {
                    val step = out8 - prevOut8
                    assertTrue(
                        step in 0..3,
                        "Posterization step jump $step/255 at look=$look, input=$v ($prevOut8 -> $out8)",
                    )
                }
                prevOut8 = out8
            }
        }

        // Full engine run on smooth warm-skin 256-px portrait ramp (L ~ 0.26..0.78) must preserve smoothness & zero B=0 clipping
        val w = 256
        val h = 32
        val rampPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val t = x / 255f
            val r = (75 + t * 140).toInt().coerceIn(0, 255)
            val g = (58 + t * 116).toInt().coerceIn(0, 255)
            val b = (52 + t * 106).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val res = DaylightEngine.process(RgbImage(w, h, rampPixels), DaylightConfig(Look.TRUE_BRIGHT, autoLevelHorizon = false))
        val rowMid = h / 2
        var prevG = -1
        for (x in 0 until w) {
            val p = res.image.argb[rowMid * w + x]
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            assertTrue(b > 0, "Zero-blue clipping detected at x=$x on smooth skin ramp!")
            if (prevG >= 0) {
                assertTrue(abs(g - prevG) <= 3, "Adjacent step jump ${g - prevG}/255 at x=$x")
            }
            prevG = g
        }
    }

    @Test
    fun `full tone curve is monotonically non-decreasing and bounded away from 0 crush and 1 clip`() {
        val stats = syntheticStats(p1 = 0.27f, p50 = 0.53f, nightWeight = 0f)
        for (look in Look.entries) {
            for (brilliance in listOf(-1f, -0.4f, 0f, 0.4f, 1f)) {
                val params = ToneCurve.computeParams(stats, LookParams.forLook(look), brilliance)
                var prev = ToneCurve.evaluate(0f, params)
                assertTrue(prev >= 0.012f - 1e-6f, "Black crush floor violated: $prev")

                for (i in 1..1000) {
                    val l = i / 1000f
                    val curr = ToneCurve.evaluate(l, params)
                    assertTrue(
                        curr >= prev - 1e-5f,
                        "Non-monotonic full tone curve at look=$look, brilliance=$brilliance, L=$l ($prev -> $curr)",
                    )
                    assertTrue(curr <= 0.995f + 1e-6f, "Highlight ceiling violated: $curr")
                    prev = curr
                }
            }
        }
    }

    @Test
    fun `tone curve pulls lifted daylight shadows down while lifting flat midtones and keeping night scenes moody`() {
        // Lifted daylight portrait stats (similar to 01_portrait_cafe / 04_backlit_portrait)
        val dayStats = syntheticStats(p1 = 0.255f, p50 = 0.523f, p95 = 0.768f, nightWeight = 0f)
        val dayParams = ToneCurve.computeParams(dayStats, LookParams.TRUE_BRIGHT, userBrilliance = 0f)

        val outP1Day = ToneCurve.evaluate(dayStats.p1L, dayParams)
        val outP50Day = ToneCurve.evaluate(dayStats.p50L, dayParams)
        assertTrue(outP1Day in 0.045f..0.115f, "Expected anchored daylight p1 in [0.045, 0.115], got $outP1Day")
        assertTrue(outP50Day > dayStats.p50L + 0.010f, "Expected lifted daylight p50 > ${dayStats.p50L}, got $outP50Day")

        // Night alley stats (similar to 06_night_alley)
        val nightStats = syntheticStats(p1 = 0.169f, p50 = 0.439f, p95 = 0.775f, nightWeight = 0.92f)
        val nightParams = ToneCurve.computeParams(nightStats, LookParams.TRUE_BRIGHT, userBrilliance = 0f)

        val outP1Night = ToneCurve.evaluate(nightStats.p1L, nightParams)
        val outP50Night = ToneCurve.evaluate(nightStats.p50L, nightParams)
        assertTrue(outP1Night in 0.035f..0.105f, "Expected anchored night p1 in [0.035, 0.105], got $outP1Night")
        assertTrue(outP50Night < nightStats.p50L, "Expected moody night p50 < ${nightStats.p50L}, got $outP50Night")
    }

    private fun syntheticStats(
        p1: Float,
        p50: Float,
        p95: Float = 0.85f,
        nightWeight: Float = 0f,
    ): SceneStats = SceneStats(
        p1L = p1,
        p5L = (p1 + 0.05f).coerceAtMost(p50),
        p25L = 0.5f * (p1 + p50),
        p50L = p50,
        p95L = p95,
        p99L = (p95 + 0.07f).coerceAtMost(0.99f),
        meanC = 0.035f,
        darkFraction = if (nightWeight > 0.5f) 0.30f else 0.05f,
        nightWeight = nightWeight,
        neutralMeanR = 0.25f,
        neutralMeanG = 0.25f,
        neutralMeanB = 0.25f,
        cctKelvin = 5500f,
        duv = 0f,
        subjectCenterX = 0.5f,
        subjectCenterY = 0.46f,
        subjectConfidence = 0.5f,
    )
}
