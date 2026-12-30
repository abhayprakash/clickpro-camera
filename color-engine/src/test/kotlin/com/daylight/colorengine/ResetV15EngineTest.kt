package com.daylight.colorengine

import com.daylight.colorengine.benchmark.BenchmarkMetrics
import com.daylight.colorengine.benchmark.BenchmarkRunner
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies every photographic, color-science, and honesty fix in the v1.5.0 Reset:
 * 1. Zero deterministic D5 fake bokeh or portrait misfires on street/architecture (03) & night (06).
 * 2. Zero silent C3 33% / 22.6% amputations on coastal (02) or centered portraits (01); C3 stays optional `suggestedCrop`.
 * 3. Night neon vibrance & shadow restraint (06_night_alley: no +48% saturation explosion, no empty-alley spotlight).
 * 4. Backlit eye-band rescue L6/P8 triggers authentically on 04_backlit_portrait.
 * 5. GOLDEN protects neutral porcelain whites on 05_food_brunch plates.
 * 6. Honest 57-rule telemetry + linear-light DoF highlight glow.
 */
class ResetV15EngineTest {

    @Test
    fun `street 03 rejects false portrait and D5 bokeh and retains full framing`() {
        val img = BenchmarkRunner.decodeToRgbImage(locatePhoto("03_street_alley.jpg"))
        val res = DaylightEngine.process(img, DaylightConfig(Look.TRUE_BRIGHT, enable57Rules = true))

        assertEquals(img.width, res.image.width, "03 street alley must not be silently cropped")
        assertEquals(img.height, res.image.height)
        assertFalse(res.report.rules.any { it.id == "D5" }, "D5 fake bokeh must NEVER fire on offline street alley")
        assertFalse(res.report.rules.any { it.id == "M4" }, "M4 skin mask must NEVER misfire on street terracotta walls")
        assertEquals(
            Rule57Status.STANDBY,
            res.report.rules57.first { it.id == "P1" }.status,
            "P1 should be STANDBY on street alley (not classified as portrait)",
        )
    }

    @Test
    fun `coastal 02 levels horizon cleanly without C3 33pct amputation and preserves 4-to-3 aspect`() {
        val img = BenchmarkRunner.decodeToRgbImage(locatePhoto("02_coastal_sunset.jpg"))
        val res = DaylightEngine.process(img, DaylightConfig(Look.TRUE_BRIGHT, autoLevelHorizon = true, enable57Rules = true))

        val inAspect = img.width.toFloat() / img.height.toFloat()
        val outAspect = res.image.width.toFloat() / res.image.height.toFloat()
        val retainedArea = (res.image.width.toFloat() * res.image.height.toFloat()) / (img.width.toFloat() * img.height.toFloat())

        assertTrue(abs(outAspect - inAspect) <= 0.015f, "02 aspect drifted: $inAspect -> $outAspect")
        assertTrue(retainedArea >= 0.84f, "02 lost too much area: retained=${retainedArea * 100f}%")
        assertFalse(res.report.rules.any { it.id == "C3" }, "C3 must not crop silently when applyAutoCompositionCrop=false")
    }

    @Test
    fun `portrait 01 preserves 100pct framing without silent limb crop or fake D5 blur`() {
        val img = BenchmarkRunner.decodeToRgbImage(locatePhoto("01_portrait_cafe.jpg"))
        val res = DaylightEngine.process(img, DaylightConfig(Look.TRUE_BRIGHT, enable57Rules = true))

        assertEquals(img.width, res.image.width, "01 centered portrait must keep 100% width")
        assertEquals(img.height, res.image.height, "01 centered portrait must keep 100% height")
        assertFalse(res.report.rules.any { it.id == "D5" }, "Offline mode must not smear trees with deterministic D5 blur")

        // Even with applyAutoCompositionCrop=true, centered direct-gaze portrait 01 must NOT be shoved off-center!
        val optIn = DaylightEngine.process(
            img,
            DaylightConfig(Look.TRUE_BRIGHT, enable57Rules = true, applyAutoCompositionCrop = true),
        )
        assertEquals(
            img.width,
            optIn.image.width,
            "01 direct-gaze portrait cropped (suggestedCrop=${optIn.report.suggestedCrop}, gaze=${DaylightEngine.analyzePreviewFrame(img).gazeBiasX})",
        )
    }

    @Test
    fun `backlit portrait 04 triggers L6 eye rescue and GOLDEN keeps food 05 porcelain plates neutral`() {
        val img04 = BenchmarkRunner.decodeToRgbImage(locatePhoto("04_backlit_portrait.jpg"))
        val res04 = DaylightEngine.process(img04, DaylightConfig(Look.TRUE_BRIGHT, enable57Rules = true))
        val l6Eval = res04.report.rules57.first { it.id == "L6" }
        val sig04 = DaylightEngine.analyzeForAi57(img04).signals57
        assertEquals(
            Rule57Status.APPLIED,
            l6Eval.status,
            "04 backlit portrait L6=${l6Eval.status}:${l6Eval.detail} (hasP=${sig04.hasPortrait}, box=${sig04.faceBox}, medL=${sig04.faceMedianL}, stops=${sig04.faceLumaDeficitStops})",
        )

        val img05 = BenchmarkRunner.decodeToRgbImage(locatePhoto("05_food_brunch.jpg"))
        val golden05 = DaylightEngine.process(img05, DaylightConfig(Look.GOLDEN, enable57Rules = true))
        // White plate rim ROI (x in 0.14..0.24, y in 0.68..0.80) must stay clean neutral white without yellow cast
        val whitePlateC = measurePlateChroma(golden05.image)
        assertTrue(
            whitePlateC <= 0.025f,
            "05 GOLDEN porcelain plate turned yellow: median chroma=$whitePlateC",
        )
    }

    @Test
    fun `night alley 06 stays within restrained chroma gain and does not misfire D1 crowd spotlight`() {
        val img06 = BenchmarkRunner.decodeToRgbImage(locatePhoto("06_night_alley.jpg"))
        val before = BenchmarkMetrics.measure(img06, elapsedMs = 0.0)
        val res06 = DaylightEngine.process(img06, DaylightConfig(Look.TRUE_BRIGHT, enable57Rules = true))
        val after = BenchmarkMetrics.measure(res06.image, elapsedMs = 0.0, beforeMeanC = before.mean_C)

        assertTrue(
            after.mean_C_gain_pct <= 24.0f,
            "06 night neon exploded: mean_C_gain_pct=${after.mean_C_gain_pct}%",
        )
        assertTrue(
            after.pct_luma8_below_5 <= 3.5f,
            "06 crushed shadows: Y<5=${after.pct_luma8_below_5}%",
        )
        assertFalse(res06.report.rules.any { it.id == "M4" }, "06 night alley must not misfire M4 skin mask")
        assertFalse(
            res06.report.rules57.first { it.id == "D1" }.status == Rule57Status.APPLIED,
            "06 wide night crowd must not fire empty-alley D1 spotlight",
        )
    }

    @Test
    fun `linear light DoF blur preserves highlight glow without greying out bright points`() {
        val w = 64
        val h = 64
        // Bright white point in corner over black background
        val argb = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 4..8 && y in 4..8) -0x1 else -0x1000000
        }
        val out = HumanDarkroom.applyDepthOfField(
            RgbImage(w, h, argb),
            DepthOfFieldSpec(enabled = true, focusX = 0.7f, focusY = 0.7f, radiusX = 0.2f, radiusY = 0.2f, blurStrength = 48, protectSkin = false),
        )
        // Energy near blurred highlight in linear light should be noticeably brighter than naive sRGB gamma average!
        val sample = out.argb[6 * w + 10]
        val lum = (sample ushr 8) and 0xFF
        assertTrue(lum >= 80, "Linear-light bokeh highlight should glow brightly, got luma=$lum")
    }

    private fun measurePlateChroma(img: RgbImage): Float {
        val x0 = (img.width * 0.14f).toInt()
        val x1 = (img.width * 0.24f).toInt()
        val y0 = (img.height * 0.68f).toInt()
        val y1 = (img.height * 0.80f).toInt()
        val lut = ColorSpace.SRGB8_TO_LINEAR
        val cs = ArrayList<Float>()
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val p = img.argb[y * img.width + x]
                val lab = ColorSpace.linearSrgbToOklab(
                    lut[(p ushr 16) and 0xFF],
                    lut[(p ushr 8) and 0xFF],
                    lut[p and 0xFF],
                )
                cs += kotlin.math.hypot(lab.a, lab.b)
            }
        }
        cs.sort()
        return cs[cs.size / 2]
    }

    private fun locatePhoto(name: String): File {
        val candidates = listOf(
            File("../test-photos/$name"),
            File("test-photos/$name"),
            File("/home/antigravity/android-camera-app/test-photos/$name"),
        )
        return candidates.firstOrNull { it.isFile } ?: error("Missing $name")
    }
}
