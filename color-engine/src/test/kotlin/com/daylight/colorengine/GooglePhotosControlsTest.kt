package com.daylight.colorengine

import com.daylight.colorengine.benchmark.BenchmarkMetrics
import com.daylight.colorengine.benchmark.BenchmarkRunner
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GooglePhotosControlsTest {

    @Test
    fun `zero delta processWithAdjustments matches DaylightEngine process bit-for-bit`() {
        val dir = locateTestPhotosDir()
        val file = File(dir, "01_portrait_cafe.jpg")
        val img = BenchmarkRunner.decodeToRgbImage(file)
        val cfg = DaylightConfig(Look.TRUE_BRIGHT, brilliance = 0.1f, autoLevelHorizon = true)

        val base = DaylightEngine.process(img, cfg)
        val zeroDelta = DaylightEngine.processWithAdjustments(img, cfg, GooglePhotosControls.ZERO)

        assertEquals(base.image, zeroDelta.image, "Zero delta must produce bit-for-bit identical pixels")
        assertEquals(base.autoControls, zeroDelta.autoControls)
        assertEquals(base.report, zeroDelta.report)
    }

    @Test
    fun `autoControls reflect real computed Daylight physics across benchmark scenes`() {
        val dir = locateTestPhotosDir()

        val r01 = DaylightEngine.process(BenchmarkRunner.decodeToRgbImage(File(dir, "01_portrait_cafe.jpg")))
        assertTrue(r01.autoControls.blackPoint >= 20, "01 flared shadows should log blackPoint >= 20, got ${r01.autoControls.blackPoint}")
        assertTrue(r01.autoControls.skinTone > 0, "01 portrait should log skinTone > 0, got ${r01.autoControls.skinTone}")

        val r02 = DaylightEngine.process(BenchmarkRunner.decodeToRgbImage(File(dir, "02_coastal_sunset.jpg")))
        assertTrue(
            r02.autoControls.straightenDeg in 3.0f..4.2f,
            "02 coastal sunset should log straightenDeg ~ +3.6°, got ${r02.autoControls.straightenDeg}",
        )

        val r04 = DaylightEngine.process(BenchmarkRunner.decodeToRgbImage(File(dir, "04_backlit_portrait.jpg")))
        assertTrue(r04.autoControls.blackPoint >= 20, "04 flared shadows should log blackPoint >= 20, got ${r04.autoControls.blackPoint}")
        assertTrue(r04.autoControls.skinTone > 0, "04 portrait should log skinTone > 0, got ${r04.autoControls.skinTone}")

        val r06 = DaylightEngine.process(BenchmarkRunner.decodeToRgbImage(File(dir, "06_night_alley.jpg")))
        assertTrue(r06.autoControls.blueTone > 0, "06 twilight alley should log blueTone > 0, got ${r06.autoControls.blueTone}")
    }

    @Test
    fun `all 14 Google Photos controls are monotonic, bounded, NaN-free, and gamut-safe`() {
        val dir = locateTestPhotosDir()
        // Combine portrait + blue sky + dark shadows in a fast 320px proxy from 01 + 02 + 04
        val img01 = downsample(BenchmarkRunner.decodeToRgbImage(File(dir, "01_portrait_cafe.jpg")), 240)
        val img02 = downsample(BenchmarkRunner.decodeToRgbImage(File(dir, "02_coastal_sunset.jpg")), 240)
        val img04 = downsample(BenchmarkRunner.decodeToRgbImage(File(dir, "04_backlit_portrait.jpg")), 240)

        val base01 = DaylightEngine.process(img01).image
        val base02 = DaylightEngine.process(img02).image
        val base04 = DaylightEngine.process(img04).image

        val mBase01 = measureImg(base01)
        val mBase02 = measureImg(base02)
        val mBase04 = measureImg(base04)

        // 1. Brightness (+/-)
        val mBrPlus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(brightness = 60)))
        val mBrMinus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(brightness = -60)))
        assertTrue(mBrPlus.p50_L > mBase01.p50_L + 0.04f, "brightness +60 must lift p50_L")
        assertTrue(mBrMinus.p50_L < mBase01.p50_L - 0.04f, "brightness -60 must lower p50_L")

        // 2. Contrast (+/-)
        val mCtPlus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(contrast = 70)))
        val mCtMinus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(contrast = -70)))
        assertTrue((mCtPlus.p95_L - mCtPlus.p5_L) > (mBase01.p95_L - mBase01.p5_L) + 0.03f, "contrast +70 must expand spread")
        assertTrue((mCtMinus.p95_L - mCtMinus.p5_L) < (mBase01.p95_L - mBase01.p5_L) - 0.03f, "contrast -70 must compress spread")

        // 3. Black point (+/-)
        val mBpPlus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(blackPoint = 80)))
        val mBpMinus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(blackPoint = -80)))
        assertTrue(mBpPlus.p5_L < mBase01.p5_L, "blackPoint +80 must deepen shadows")
        assertTrue(mBpMinus.p5_L > mBase01.p5_L, "blackPoint -80 must lift shadows")

        // 4. White point (+/-)
        val mWpPlus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(whitePoint = 80)))
        val mWpMinus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(whitePoint = -80)))
        assertTrue(mWpPlus.p95_L > mBase01.p95_L, "whitePoint +80 must raise upper whites")
        assertTrue(mWpMinus.p95_L < mBase01.p95_L, "whitePoint -80 must lower upper whites")

        // 5. Highlights (+/-)
        val mHiMinus = measureImg(DaylightEngine.applyControlDelta(base02, GooglePhotosControls(highlights = -80)))
        val mHiPlus = measureImg(DaylightEngine.applyControlDelta(base02, GooglePhotosControls(highlights = 80)))
        assertTrue(mHiMinus.p95_L < mBase02.p95_L, "highlights -80 must recover bright region")
        assertTrue(mHiPlus.p95_L > mBase02.p95_L, "highlights +80 must brighten highlight region")

        // 6. Shadows (+/-)
        val mShPlus = measureImg(DaylightEngine.applyControlDelta(base04, GooglePhotosControls(shadows = 80)))
        val mShMinus = measureImg(DaylightEngine.applyControlDelta(base04, GooglePhotosControls(shadows = -80)))
        assertTrue(mShPlus.p5_L > mBase04.p5_L + 0.01f, "shadows +80 must open dark shadows")
        assertTrue(mShMinus.p5_L < mBase04.p5_L - 0.01f, "shadows -80 must deepen shadows")

        // 7. Vignette (+/-): verify corner luminance drops on +80 and lifts on -80
        val vgPlus = DaylightEngine.applyControlDelta(base01, GooglePhotosControls(vignette = 80))
        val vgMinus = DaylightEngine.applyControlDelta(base01, GooglePhotosControls(vignette = -80))
        assertTrue(cornerLuma(vgPlus) < cornerLuma(base01) - 0.02f, "vignette +80 must darken corners")
        assertTrue(cornerLuma(vgMinus) > cornerLuma(base01) + 0.02f, "vignette -80 must lift corners")

        // 8. Saturation (+/-)
        val mSatPlus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(saturation = 80)))
        val mSatMinus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(saturation = -80)))
        assertTrue(mSatPlus.mean_C > mBase01.mean_C + 0.01f, "saturation +80 must boost mean_C")
        assertTrue(mSatMinus.mean_C < mBase01.mean_C * 0.45f, "saturation -80 must strongly desaturate")

        // 9. Warmth (+/-)
        val mWmPlus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(warmth = 80)))
        val mWmMinus = measureImg(DaylightEngine.applyControlDelta(base01, GooglePhotosControls(warmth = -80)))
        assertTrue(mWmPlus.mean_r_over_b > mBase01.mean_r_over_b + 0.12f, "warmth +80 must raise R/B")
        assertTrue(mWmMinus.mean_r_over_b < mBase01.mean_r_over_b - 0.12f, "warmth -80 must lower R/B")

        // 10. Tint (+/-): +tint adds magenta (reduces G vs R/B)
        val tnPlus = DaylightEngine.applyControlDelta(base01, GooglePhotosControls(tint = 80))
        val tnMinus = DaylightEngine.applyControlDelta(base01, GooglePhotosControls(tint = -80))
        assertTrue(meanGreenRatio(tnPlus) < meanGreenRatio(base01) - 0.02f, "tint +80 must shift toward magenta")
        assertTrue(meanGreenRatio(tnMinus) > meanGreenRatio(base01) + 0.02f, "tint -80 must shift toward green")

        // 11. Skin tone (+/-)
        val mSkPlus = measureImg(DaylightEngine.applyControlDelta(base04, GooglePhotosControls(skinTone = 80)))
        val mSkMinus = measureImg(DaylightEngine.applyControlDelta(base04, GooglePhotosControls(skinTone = -80)))
        assertTrue(mSkPlus.skin_median_C > mSkMinus.skin_median_C, "skinTone +80 must enrich skin more than -80")
        assertTrue(mSkPlus.skin_median_h > mSkMinus.skin_median_h, "skinTone +80 must warm skin hue vs -80")

        // 12. Blue tone (+/-) on coastal sky/ocean (02)
        val mBlPlus = measureImg(DaylightEngine.applyControlDelta(base02, GooglePhotosControls(blueTone = 80)))
        val mBlMinus = measureImg(DaylightEngine.applyControlDelta(base02, GooglePhotosControls(blueTone = -80)))
        assertTrue(mBlPlus.sky_median_L <= mBlMinus.sky_median_L, "blueTone +80 must deepen blue sky vs -80")

        // 13. Pop (0..100) raises local micro-contrast without clipping explosion
        val popImg = DaylightEngine.applyControlDelta(base01, GooglePhotosControls(pop = 80))
        val mPop = measureImg(popImg)
        assertTrue(mPop.clipped_pct <= mBase01.clipped_pct + 0.8f, "pop +80 clipped_pct exploded: ${mPop.clipped_pct}")
        assertTrue(localEdgeEnergy(popImg) > localEdgeEnergy(base01), "pop +80 must increase edge crispness")

        // 14. Straighten (-15..+15) produces zero black corners and levels cleanly
        for (deg in listOf(-12.5f, 12.5f)) {
            val rotated = DaylightEngine.applyControlDelta(base01, GooglePhotosControls(straightenDeg = deg))
            val corners = listOf(
                rotated.argb[0],
                rotated.argb[rotated.width - 1],
                rotated.argb[(rotated.height - 1) * rotated.width],
                rotated.argb[rotated.pixelCount - 1],
            )
            assertTrue(corners.all { (it and 0x00FFFFFF) != 0 }, "Black corner pixel at straightenDeg=$deg")
        }

        // Extreme combined stress test: gamut-safe, zero NaN/crash
        val stress = DaylightEngine.processWithAdjustments(
            img01,
            DaylightConfig(Look.GOLDEN, brilliance = 0.5f),
            GooglePhotosControls(
                brightness = 100,
                contrast = 100,
                saturation = 100,
                warmth = 100,
                pop = 100,
                vignette = 60,
                straightenDeg = 8.0f,
            ),
        )
        assertTrue(stress.image.width > 100 && stress.image.height > 100)
    }

    @Test
    fun `applyControlDelta on 1080p preview executes within fast responsive budget`() {
        val w = 810
        val h = 1080
        val argb = IntArray(w * h) { i ->
            val r = (80 + (i % 140))
            val g = (75 + ((i * 3) % 130))
            val b = (70 + ((i * 7) % 120))
            -0x1000000 or (r shl 16) or (g shl 8) or b
        }
        val img = RgbImage(w, h, argb)
        val delta = GooglePhotosControls(brightness = 25, contrast = 20, warmth = 15, saturation = 20, vignette = 15)
        // Warmup
        DaylightEngine.applyControlDelta(img, delta)
        val t0 = System.nanoTime()
        val out = DaylightEngine.applyControlDelta(img, delta)
        val ms = (System.nanoTime() - t0) / 1_000_000.0
        assertEquals(w, out.width)
        assertTrue(ms < 500.0, "1080p non-pop slider delta unexpectedly slow: ${ms}ms")
    }

    private fun measureImg(img: RgbImage) = BenchmarkMetrics.measure(img, elapsedMs = 0.0)

    private fun downsample(img: RgbImage, maxDim: Int): RgbImage {
        val cur = maxOf(img.width, img.height)
        if (cur <= maxDim) return img
        val sc = maxDim.toFloat() / cur
        val nw = maxOf(8, (img.width * sc).toInt())
        val nh = maxOf(8, (img.height * sc).toInt())
        val out = IntArray(nw * nh)
        for (y in 0 until nh) {
            val sy = (y * img.height / nh).coerceIn(0, img.height - 1)
            for (x in 0 until nw) {
                val sx = (x * img.width / nw).coerceIn(0, img.width - 1)
                out[y * nw + x] = img.argb[sy * img.width + sx]
            }
        }
        return RgbImage(nw, nh, out)
    }

    private fun cornerLuma(img: RgbImage): Float {
        val p = img.argb[2 * img.width + 2]
        return (0.2126f * ((p ushr 16) and 0xFF) + 0.7152f * ((p ushr 8) and 0xFF) + 0.0722f * (p and 0xFF)) / 255f
    }

    private fun meanGreenRatio(img: RgbImage): Float {
        var sum = 0.0
        for (p in img.argb) {
            val r = ((p ushr 16) and 0xFF).toDouble()
            val g = ((p ushr 8) and 0xFF).toDouble()
            val b = (p and 0xFF).toDouble()
            sum += g / maxOf(1.0, 0.5 * (r + b))
        }
        return (sum / img.pixelCount).toFloat()
    }

    private fun localEdgeEnergy(img: RgbImage): Double {
        var sum = 0.0
        for (y in 1 until img.height - 1) {
            for (x in 1 until img.width - 1) {
                val c = (img.argb[y * img.width + x] ushr 8) and 0xFF
                val r = (img.argb[y * img.width + x + 1] ushr 8) and 0xFF
                val d = (img.argb[(y + 1) * img.width + x] ushr 8) and 0xFF
                sum += abs(c - r) + abs(c - d)
            }
        }
        return sum / img.pixelCount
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
