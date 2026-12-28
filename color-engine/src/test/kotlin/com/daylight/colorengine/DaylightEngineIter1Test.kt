package com.daylight.colorengine

import com.daylight.colorengine.benchmark.BenchmarkMetrics
import com.daylight.colorengine.benchmark.BenchmarkRunner
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DaylightEngineIter1Test {

    private val bannedJargon = listOf(
        "AWB", "EV", "ISO", "OKLCh", "OKLab", "EOTF", "OETF", "LUT",
        "RAW", "HDR", "Duv", "Guided Filter", "Laplacian", "Saliency",
        "Lumen", "Golden Film", "Crisp Studio",
    )

    @Test
    fun `process is pure deterministic preserves alpha and emits plain-English rule labels only`() {
        val w = 48
        val h = 36
        val originalPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val a = 0xCC
            val r = (40 + (x * 160) / w).coerceIn(0, 255)
            val g = (42 + (y * 150) / h).coerceIn(0, 255)
            val b = (48 + ((x + y) * 140) / (w + h)).coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val snapshot = originalPixels.copyOf()
        val input = RgbImage(w, h, originalPixels)

        val res1 = DaylightEngine.process(input, DaylightConfig(Look.TRUE_BRIGHT, brilliance = 0f))
        val res2 = DaylightEngine.process(input, DaylightConfig(Look.TRUE_BRIGHT, brilliance = 0f))

        // Input array must never be mutated
        assertContentEquals(snapshot, input.argb)

        // Output must be 100% deterministic
        assertEquals(res1.image, res2.image)
        assertEquals(res1.uniforms, res2.uniforms)
        assertEquals(res1.report, res2.report)

        // Alpha channel must be preserved pixel-for-pixel
        for (i in res1.image.argb.indices) {
            assertEquals(0xCC, (res1.image.argb[i] ushr 24) and 0xFF)
        }

        // Rule labels must strictly avoid technical jargon per STEVE_JOBS_MANIFESTO.md
        assertTrue(res1.report.rules.isNotEmpty(), "Expected active rules in RuleReport")
        for (rule in res1.report.rules) {
            assertTrue(rule.strength in 0f..1f, "Rule strength out of [0,1]: $rule")
            for (term in bannedJargon) {
                assertFalse(
                    rule.label.contains(term, ignoreCase = true),
                    "Banned technical jargon '$term' leaked into rule label '${rule.label}'",
                )
            }
        }
    }

    @Test
    fun `Golden TrueBright and Crisp looks and Brilliance dial produce physically ordered shifts`() {
        val w = 32
        val h = 32
        val midGrey = IntArray(w * h) { (0xFF shl 24) or (118 shl 16) or (118 shl 8) or 118 }
        val img = RgbImage(w, h, midGrey)

        val tb = DaylightEngine.process(img, DaylightConfig(Look.TRUE_BRIGHT))
        val golden = DaylightEngine.process(img, DaylightConfig(Look.GOLDEN))
        val crisp = DaylightEngine.process(img, DaylightConfig(Look.CRISP))

        // Golden warms R/B compared to True Bright; Crisp cools R/B compared to True Bright
        assertTrue(golden.uniforms.wbGainR > tb.uniforms.wbGainR)
        assertTrue(golden.uniforms.wbGainB < tb.uniforms.wbGainB)
        assertTrue(crisp.uniforms.wbGainR < tb.uniforms.wbGainR)
        assertTrue(crisp.uniforms.wbGainB > tb.uniforms.wbGainB)

        // Brilliance dial ordering
        val darker = DaylightEngine.process(img, DaylightConfig(Look.TRUE_BRIGHT, brilliance = -0.6f))
        val brighter = DaylightEngine.process(img, DaylightConfig(Look.TRUE_BRIGHT, brilliance = +0.6f))
        val lDark = (darker.image.argb[0] ushr 8) and 0xFF
        val lMid = (tb.image.argb[0] ushr 8) and 0xFF
        val lBright = (brighter.image.argb[0] ushr 8) and 0xFF
        assertTrue(lDark < lMid && lMid < lBright, "Expected brilliance ordering $lDark < $lMid < $lBright")
    }

    @Test
    fun `all 6 benchmark photos pass Iteration 1 Kill-the-Grey physics invariants`() {
        val photosDir = locateTestPhotosDir()
        val files = photosDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
            ?.sortedBy { it.name }
            ?: emptyList()
        assertEquals(6, files.size, "Expected 6 benchmark photos in ${photosDir.absolutePath}")

        for (file in files) {
            val beforeImg = BenchmarkRunner.decodeToRgbImage(file)
            val before = BenchmarkMetrics.measure(beforeImg, elapsedMs = 0.0)

            val result = DaylightEngine.process(beforeImg, DaylightConfig(Look.TRUE_BRIGHT))
            val after = BenchmarkMetrics.measure(result.image, elapsedMs = 0.0)

            // 1. Global black-floor anchor & anti-crush invariants (COLOR_PHYSICS_SPEC.md §5.1)
            assertTrue(
                after.p1_L in 0.030f..0.115f,
                "${file.name}: p1_L=${after.p1_L} outside [0.030, 0.115] (before=${before.p1_L})",
            )
            assertTrue(
                after.crushed_pct <= 1.0f,
                "${file.name}: crushed_pct=${after.crushed_pct}% exceeded 1.0% limit",
            )

            // 2. Highlight shoulder clipping budget & chroma anti-neon ceiling (§5.1)
            val addedClip = after.clipped_pct - before.clipped_pct
            assertTrue(
                addedClip <= 0.8f,
                "${file.name}: added clipped_pct=${addedClip}% (${before.clipped_pct}% -> ${after.clipped_pct}%) exceeded +0.8% limit",
            )
            assertTrue(
                after.p99_C <= 0.28f,
                "${file.name}: p99_C=${after.p99_C} exceeded 0.28 chroma ceiling",
            )

            // 3. Anti-grey transformation: significant grey-haze drop & perceptual chroma gain
            assertTrue(
                after.pct_grey_haze < before.pct_grey_haze - 8.0f,
                "${file.name}: insufficient grey-haze reduction (${before.pct_grey_haze}% -> ${after.pct_grey_haze}%)",
            )
            assertTrue(
                after.mean_C > before.mean_C,
                "${file.name}: expected mean_C gain (${before.mean_C} -> ${after.mean_C})",
            )

            // 4. Scene-specific tonal & atmospheric checks
            if (file.name.startsWith("06_")) {
                // Night alley stays moody twilight (never lifted into daylight grey!)
                assertTrue(
                    after.p50_L in 0.38f..0.45f,
                    "${file.name}: night p50_L=${after.p50_L} outside moody [0.38, 0.45]",
                )
            } else {
                // Daylight scenes gain midtone brilliance
                assertTrue(
                    after.p50_L > before.p50_L,
                    "${file.name}: daylight p50_L did not increase (${before.p50_L} -> ${after.p50_L})",
                )
            }

            if (file.name.startsWith("02_")) {
                // Sunset warmth recovery >= +3% R/B ratio & Hough horizon tilt measurement ~ -3.75°
                assertTrue(
                    after.mean_r_over_b >= before.mean_r_over_b * 1.03f,
                    "${file.name}: expected >= +3% sunset warmth R/B gain (${before.mean_r_over_b} -> ${after.mean_r_over_b})",
                )
                assertTrue(
                    abs(before.horizon_detected_deg - (-3.75f)) <= 0.6f,
                    "${file.name}: expected Hough horizon detection near -3.75°, got ${before.horizon_detected_deg}°",
                )
            } else {
                assertEquals(
                    0.0f,
                    before.horizon_detected_deg,
                    1e-3f,
                    "${file.name}: false-positive horizon tilt detected (${before.horizon_detected_deg}°)",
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
            ?: error("Could not locate test-photos directory from working dir ${File(".").absolutePath}")
    }
}
