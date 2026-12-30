package com.daylight.colorengine

import com.daylight.colorengine.benchmark.BenchmarkMetrics
import com.daylight.colorengine.benchmark.BenchmarkRunner
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DaylightEngineIter2Test {

    @Test
    fun `Brilliance dial sweep is strictly monotonic in perceptual output lightness across -1 to +1`() {
        val w = 40
        val h = 40
        val pixels = IntArray(w * h) { idx ->
            val v = 60 + ((idx % w) * 140) / w
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val input = RgbImage(w, h, pixels)

        val biases = listOf(-1.0f, -0.5f, 0.0f, 0.5f, 1.0f)
        var prevP50 = -1f
        for (b in biases) {
            val res = DaylightEngine.process(input, DaylightConfig(Look.TRUE_BRIGHT, brilliance = b))
            val m = BenchmarkMetrics.measure(res.image, elapsedMs = 0.0)
            assertTrue(
                m.p50_L > prevP50,
                "Expected monotonic p50_L increase with brilliance=$b: prev=$prevP50, curr=${m.p50_L}",
            )
            assertTrue(m.clipped_pct <= 0.5f, "Brilliance=$b caused excessive clipping: ${m.clipped_pct}%")
            prevP50 = m.p50_L
        }
    }

    @Test
    fun `all 6 benchmark photos satisfy Iteration 2 Respect-the-Human physics and PM regression gates`() {
        val photosDir = locateTestPhotosDir()
        val files = photosDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
            ?.sortedBy { it.name }
            ?: emptyList()
        assertEquals(6, files.size)

        for (file in files) {
            val beforeImg = BenchmarkRunner.decodeToRgbImage(file)
            val before = BenchmarkMetrics.measure(beforeImg, elapsedMs = 0.0)

            val res = DaylightEngine.process(beforeImg, DaylightConfig(Look.TRUE_BRIGHT, brilliance = 0f, autoLevelHorizon = true))
            val alignedBefore = if (abs(res.report.horizonAngleDeg) >= 0.5f) {
                HorizonLeveler.rotateAndInscribedCrop(beforeImg, res.report.horizonAngleDeg)
            } else {
                beforeImg
            }
            val after = BenchmarkMetrics.measure(
                image = res.image,
                elapsedMs = 0.0,
                alignedBefore = alignedBefore,
                beforeMeanC = before.mean_C,
            )

            // 1. PM Visible-Delta Gate: daylight >= +25% chroma gain; night 06_ constrained to +12..24% (anti-neon restraint)
            val minCGain = if (file.name.startsWith("06_")) 12.0f else 25.0f
            assertTrue(
                after.mean_C_gain_pct >= minCGain,
                "${file.name}: mean_C_gain_pct=${after.mean_C_gain_pct}% < +${minCGain}% gate",
            )
            if (file.name.startsWith("06_")) {
                assertTrue(
                    after.mean_C_gain_pct <= 24.0f,
                    "06_night_alley: mean_C_gain_pct=${after.mean_C_gain_pct}% exceeded +24.0% night anti-neon cap",
                )
            }
            assertTrue(
                after.mean_delta_e_ok >= 0.040f,
                "${file.name}: mean_delta_e_ok=${after.mean_delta_e_ok} < 0.040 PM visible-delta gate",
            )

            // 2. Zero Cooling of Bright Near-Neutrals (matched-coordinate OKLab b >= input - 0.001)
            assertTrue(
                after.bright_neutral_mean_b >= before.bright_neutral_mean_b - 0.001f,
                "${file.name}: bright neutrals cooled (${before.bright_neutral_mean_b} -> ${after.bright_neutral_mean_b})",
            )

            // 3. Tight Highlight Clipping Guard (<= input + 0.25%) & Anti-Neon Ceiling (p99_C <= 0.24)
            assertTrue(
                after.clipped_pct <= before.clipped_pct + 0.25f,
                "${file.name}: clipped_pct=${after.clipped_pct}% exceeded before (${before.clipped_pct}%) + 0.25%",
            )
            assertTrue(
                after.p99_C <= 0.24f,
                "${file.name}: p99_C=${after.p99_C} exceeded 0.24 anti-neon cap",
            )

            // 4. Toe Anti-Crush Gate (Y < 5 <= 1.50% day / <= 4.00% night)
            val y5Cap = if (file.name.startsWith("06_")) 4.0f else 1.50f
            assertTrue(
                after.pct_luma8_below_5 <= y5Cap,
                "${file.name}: Y<5=${after.pct_luma8_below_5}% exceeded $y5Cap% cap",
            )

            // 5. Halo-Free Local Contrast Gate (<= 2.0%)
            assertTrue(
                after.halo_overshoot_pct <= 2.0f,
                "${file.name}: halo_overshoot_pct=${after.halo_overshoot_pct}% exceeded 2.0% cap",
            )
            assertTrue(
                res.report.rules.any { it.label == "Crisp detail" },
                "${file.name}: expected 'Crisp detail' (M5) in RuleReport",
            )

            // 6. Geometry (M6 Horizon Auto-Level) Gate
            if (file.name.startsWith("02_")) {
                assertTrue(
                    res.report.rules.any { it.label == "Horizon leveled" },
                    "02_coastal_sunset: expected 'Horizon leveled' in RuleReport",
                )
                assertTrue(
                    after.residual_horizon_deg <= 0.35f,
                    "02_coastal_sunset: residual_horizon_deg=${after.residual_horizon_deg}° > 0.35°",
                )
                // Verify 0 black corner pixels
                val outW = res.image.width
                val outH = res.image.height
                val corners = listOf(
                    res.image.argb[0],
                    res.image.argb[outW - 1],
                    res.image.argb[(outH - 1) * outW],
                    res.image.argb[outH * outW - 1],
                )
                assertTrue(corners.all { (it and 0x00FFFFFF) != 0 }, "02_coastal_sunset: black corner pixel detected!")
                assertTrue(after.sky_median_h <= 265f, "02_coastal_sunset: sky drifted purple (${after.sky_median_h}°)")
            } else {
                assertEquals(0f, res.report.horizonAngleDeg, 1e-4f, "${file.name}: unexpected false horizon rotation")
                assertEquals(beforeImg.width, res.image.width, "${file.name}: unexpected width change")
                assertEquals(beforeImg.height, res.image.height, "${file.name}: unexpected height change")
            }

            // 7. Portrait Skin Dignity (M4) & Twilight Sky (06) Gates
            if (file.name.startsWith("01_")) {
                assertTrue(res.report.rules.any { it.label == "Skin protected" })
                assertTrue(
                    after.skin_median_h >= before.skin_median_h - 0.5f &&
                        after.skin_median_h <= before.skin_median_h + 3.5f,
                    "01 skin hue drifted out of lock (${before.skin_median_h}° -> ${after.skin_median_h}°)",
                )
                assertTrue(after.skin_median_C <= 0.080f, "01 skin chroma too orange: ${after.skin_median_C}")
            }
            if (file.name.startsWith("04_")) {
                assertTrue(res.report.rules.any { it.label == "Skin protected" })
                assertTrue(
                    after.skin_median_h >= 37.0f && after.skin_median_h <= 52.0f,
                    "04 dark skin hue (${after.skin_median_h}°) outside warm melanin band [37°, 52°]",
                )
                assertTrue(
                    after.skin_median_C >= 0.042f,
                    "04 dark skin still ashy: skin_median_C=${after.skin_median_C}",
                )
            }
            if (file.name.startsWith("06_")) {
                assertTrue(
                    after.sky_median_L in 0.32f..0.43f,
                    "06 twilight sky L=${after.sky_median_L} outside [0.32, 0.43] (P0 ceiling 0.45)",
                )
                assertTrue(
                    after.sky_median_h in 245f..265f,
                    "06 twilight sky hue=${after.sky_median_h}° outside [245°, 265°]",
                )
            }
        }
    }

    private fun locateTestPhotosDir(): File {
        val candidates = listOf(
            File("../test-photos"),
            File("test-photos"),
            File("/home/antigravity/android-camera-app/test-photos"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate test-photos directory")
    }
}
