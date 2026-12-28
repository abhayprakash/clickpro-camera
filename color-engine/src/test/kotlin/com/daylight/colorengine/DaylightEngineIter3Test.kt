package com.daylight.colorengine

import com.daylight.colorengine.benchmark.BenchmarkRunner
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.assertTrue

/**
 * Iteration 3 Gate 3A regression guard tests verifying elimination of both portrait P0s
 * (`01` salmon jacket/pavement bleed + `04` face posterization & pink forehead), P1 neutral
 * jackets / pastel-blue facade / white tee / berries, and M7 Subject Separation.
 */
class DaylightEngineIter3Test {

    @Test
    fun `portrait 01 has zero salmon pavement halo or terracotta jacket plastic drift and crisp highlights`() {
        val file = locatePhoto("01_portrait_cafe.jpg")
        val before = BenchmarkRunner.decodeToRgbImage(file)
        val res = DaylightEngine.process(before, DaylightConfig(Look.TRUE_BRIGHT))
        val after = res.image

        // 1. Concrete pavement strip just right of terracotta sleeve (norm x in 0.84..0.92, y in 0.58..0.78)
        val pavBefore = measureRoi(before, 0.845f, 0.58f, 0.925f, 0.78f)
        val pavAfter = measureRoi(after, 0.845f, 0.58f, 0.925f, 0.78f)
        val pavDeltaC = pavAfter.medianC - pavBefore.medianC
        assertTrue(
            pavDeltaC <= 0.010f && pavAfter.medianC <= 0.015f,
            "01 concrete pavement salmon halo detected! C: ${pavBefore.medianC} -> ${pavAfter.medianC} (ΔC=$pavDeltaC)",
        )

        // 2. Terracotta jacket left sleeve/chest (norm x in 0.25..0.38, y in 0.58..0.80)
        val jktBefore = measureRoi(before, 0.25f, 0.58f, 0.38f, 0.80f)
        val jktAfter = measureRoi(after, 0.25f, 0.58f, 0.38f, 0.80f)
        val jktHueDiff = ColorSpace.angleDiffDeg(jktBefore.medianH, jktAfter.medianH)
        assertTrue(
            jktHueDiff <= 5.0f,
            "01 jacket hue shifted too far (salmon leak?): ${jktBefore.medianH}° -> ${jktAfter.medianH}°",
        )
        assertTrue(
            jktAfter.medianC - jktBefore.medianC <= 0.025f,
            "01 jacket over-saturated: C ${jktBefore.medianC} -> ${jktAfter.medianC}",
        )

        // 3. White tee stays crisp neutral (norm x in 0.51..0.58, y in 0.64..0.74, inside cotton tee)
        val teeAfter = measureRoi(after, 0.51f, 0.64f, 0.58f, 0.74f)
        assertTrue(
            teeAfter.medianC <= 0.025f,
            "01 white tee retained cool tint: C=${teeAfter.medianC}, h=${teeAfter.medianH}°",
        )

        // 4. M7 Subject lifted fired on portrait
        assertTrue(
            res.report.rules.any { it.label == "Subject lifted" },
            "01 portrait expected 'Subject lifted' (M7) in RuleReport",
        )
    }

    @Test
    fun `portrait 04 has smooth anti-posterized face, warm non-pink forehead, and neutral charcoal jacket`() {
        val file = locatePhoto("04_backlit_portrait.jpg")
        val before = BenchmarkRunner.decodeToRgbImage(file)
        val res = DaylightEngine.process(before, DaylightConfig(Look.TRUE_BRIGHT))
        val after = res.image

        // 1. Face ROI anti-posterization & zero B=0 clipping check (norm x in 0.38..0.62, y in 0.27..0.60)
        val faceAfter = measureRoi(after, 0.38f, 0.27f, 0.62f, 0.60f)
        assertTrue(
            faceAfter.zeroBlueCount == 0,
            "04 face ROI suffered B=0 posterization clipping (${faceAfter.zeroBlueCount} pixels)!",
        )
        assertTrue(
            faceAfter.uniqueLuma8 >= 120,
            "04 face ROI posterized! Only ${faceAfter.uniqueLuma8} unique 8-bit luma levels (expected >= 120)",
        )

        // 2. Forehead ROI (norm x in 0.40..0.60, y in 0.27..0.36): warm golden bronze, NOT pink/magenta!
        val fhBefore = measureRoi(before, 0.40f, 0.27f, 0.60f, 0.36f)
        val fhAfter = measureRoi(after, 0.40f, 0.27f, 0.60f, 0.36f)
        assertTrue(
            fhAfter.medianC - fhBefore.medianC <= 0.025f,
            "04 forehead over-saturated pink: C ${fhBefore.medianC} -> ${fhAfter.medianC}",
        )
        assertTrue(
            fhAfter.medianH in 28.0f..55.0f,
            "04 forehead drifted pink/magenta! h=${fhAfter.medianH}° (expected [28°, 55°])",
        )
        val cheekAfter = measureRoi(after, 0.54f, 0.43f, 0.62f, 0.50f)
        assertTrue(
            cheekAfter.medianC >= 0.046f && cheekAfter.medianH in 34.0f..48.0f,
            "04 midtone cheek lost warm melanin richness: C=${cheekAfter.medianC}, h=${cheekAfter.medianH}°",
        )

        // 3. Dark jacket ROI (norm x in 0.16..0.38, y in 0.74..0.94): neutral charcoal <= 0.43 (§5.2) (NOT navy blue!)
        val jktAfter = measureRoi(after, 0.16f, 0.74f, 0.38f, 0.94f)
        assertTrue(
            jktAfter.medianL <= 0.43f,
            "04 dark jacket too lifted: L=${jktAfter.medianL} (expected <= 0.43 per §5.2)",
        )
        assertTrue(
            jktAfter.medianC <= 0.019f,
            "04 dark jacket turned navy-blue instead of neutral charcoal: C=${jktAfter.medianC}, h=${jktAfter.medianH}°",
        )

        assertTrue(
            res.report.rules.any { it.label == "Subject lifted" },
            "04 portrait expected 'Subject lifted' (M7) in RuleReport",
        )
    }

    @Test
    fun `street alley pastel blue facade and night alley dark jacket stay true to life`() {
        // 03 pastel blue facade (norm x in 0.33..0.41, y in 0.18..0.36)
        val f03 = locatePhoto("03_street_alley.jpg")
        val b03 = BenchmarkRunner.decodeToRgbImage(f03)
        val a03 = DaylightEngine.process(b03, DaylightConfig(Look.TRUE_BRIGHT)).image
        val blueBefore = measureRoi(b03, 0.34f, 0.22f, 0.40f, 0.32f)
        val blueAfter = measureRoi(a03, 0.34f, 0.22f, 0.40f, 0.32f)
        assertTrue(
            blueAfter.medianC >= blueBefore.medianC * 0.95f,
            "03 pastel-blue facade desaturated: C ${blueBefore.medianC} -> ${blueAfter.medianC}",
        )

        // 06 foreground dark jacket (norm x in 0.64..0.70, y in 0.60..0.70): no magenta amplification
        val f06 = locatePhoto("06_night_alley.jpg")
        val b06 = BenchmarkRunner.decodeToRgbImage(f06)
        val a06 = DaylightEngine.process(b06, DaylightConfig(Look.TRUE_BRIGHT)).image
        val jkt06After = measureRoi(a06, 0.64f, 0.60f, 0.70f, 0.70f)
        assertTrue(
            jkt06After.medianC <= 0.018f,
            "06 foreground dark jacket picked up tint: C=${jkt06After.medianC}, h=${jkt06After.medianH}°",
        )
    }

    private data class RoiStats(
        val medianL: Float,
        val medianC: Float,
        val medianH: Float,
        val uniqueLuma8: Int,
        val zeroBlueCount: Int,
    )

    private fun measureRoi(img: RgbImage, nx0: Float, ny0: Float, nx1: Float, ny1: Float): RoiStats {
        val x0 = (nx0 * img.width).roundToInt().coerceIn(0, img.width - 1)
        val x1 = (nx1 * img.width).roundToInt().coerceIn(x0 + 1, img.width)
        val y0 = (ny0 * img.height).roundToInt().coerceIn(0, img.height - 1)
        val y1 = (ny1 * img.height).roundToInt().coerceIn(y0 + 1, img.height)

        val lList = ArrayList<Float>()
        val cList = ArrayList<Float>()
        var sumSin = 0.0
        var sumCos = 0.0
        val seenY = BooleanArray(256)
        var zeroB = 0
        val lut = ColorSpace.SRGB8_TO_LINEAR

        for (y in y0 until y1) {
            val row = y * img.width
            for (x in x0 until x1) {
                val p = img.argb[row + x]
                val r8 = (p ushr 16) and 0xFF
                val g8 = (p ushr 8) and 0xFF
                val b8 = p and 0xFF
                if (b8 == 0) zeroB++
                val luma = (0.2126f * r8 + 0.7152f * g8 + 0.0722f * b8).roundToInt().coerceIn(0, 255)
                seenY[luma] = true

                val lab = ColorSpace.linearSrgbToOklab(lut[r8], lut[g8], lut[b8])
                val c = hypot(lab.a.toDouble(), lab.b.toDouble()).toFloat()
                val rad = atan2(lab.b.toDouble(), lab.a.toDouble())
                lList.add(lab.l)
                cList.add(c)
                sumSin += sin(rad) * c
                sumCos += cos(rad) * c
            }
        }
        lList.sort()
        cList.sort()
        val meanH = (((atan2(sumSin, sumCos) * 180.0 / PI) % 360.0) + 360.0) % 360.0
        return RoiStats(
            medianL = lList[lList.size / 2],
            medianC = cList[cList.size / 2],
            medianH = meanH.toFloat(),
            uniqueLuma8 = seenY.count { it },
            zeroBlueCount = zeroB,
        )
    }

    private fun locatePhoto(name: String): File {
        val candidates = listOf(
            File("../test-photos/$name"),
            File("test-photos/$name"),
            File("/home/antigravity/android-camera-app/test-photos/$name"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $name")
    }
}
