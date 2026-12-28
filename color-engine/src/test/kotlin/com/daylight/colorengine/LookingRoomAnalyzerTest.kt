package com.daylight.colorengine

import com.daylight.colorengine.benchmark.BenchmarkRunner
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LookingRoomAnalyzerTest {

    @Test
    fun `non-portrait and flat scenes emit strictly zero gazeBiasX`() {
        val w = 160
        val h = 120
        val skySea = IntArray(w * h) { idx ->
            val y = idx / w
            if (y < h / 2) {
                (0xFF shl 24) or (135 shl 16) or (175 shl 8) or 215
            } else {
                (0xFF shl 24) or (45 shl 16) or (82 shl 8) or 110
            }
        }
        val analysis = DaylightEngine.analyzePreviewFrame(RgbImage(w, h, skySea))
        assertEquals(0f, analysis.gazeBiasX, 1e-4f, "Non-portrait frame must emit gazeBiasX=0f")
    }

    @Test
    fun `symmetric front-facing portrait emits neutral gazeBiasX near zero`() {
        val frame = renderSyntheticPortrait(direction = 0)
        val analysis = DaylightEngine.analyzePreviewFrame(frame)
        assertTrue(
            abs(analysis.gazeBiasX) <= 0.20f,
            "Symmetric front-facing portrait should emit |gazeBiasX| <= 0.20, got ${analysis.gazeBiasX}",
        )
    }

    @Test
    fun `left-facing portrait emits negative gazeBiasX and right-facing emits positive gazeBiasX`() {
        val leftFacing = renderSyntheticPortrait(direction = -1)
        val rightFacing = renderSyntheticPortrait(direction = +1)

        val leftAnalysis = DaylightEngine.analyzePreviewFrame(leftFacing)
        val rightAnalysis = DaylightEngine.analyzePreviewFrame(rightFacing)

        assertTrue(
            leftAnalysis.gazeBiasX < -0.25f,
            "Left-facing portrait must emit gazeBiasX < -0.25, got ${leftAnalysis.gazeBiasX}",
        )
        assertTrue(
            rightAnalysis.gazeBiasX > 0.25f,
            "Right-facing portrait must emit gazeBiasX > +0.25, got ${rightAnalysis.gazeBiasX}",
        )
        assertTrue(leftAnalysis.gazeBiasX in -1f..1f)
        assertTrue(rightAnalysis.gazeBiasX in -1f..1f)
    }

    @Test
    fun `benchmark landscapes emit zero gazeBiasX and front portraits stay calm`() {
        val dir = locateTestPhotosDir()
        val warmImg = downsampleProxy(BenchmarkRunner.decodeToRgbImage(File(dir, "02_coastal_sunset.jpg")), 160)
        repeat(3) { DaylightEngine.analyzePreviewFrame(warmImg) }

        for (name in listOf("02_coastal_sunset.jpg", "03_street_alley.jpg", "05_food_brunch.jpg", "06_night_alley.jpg")) {
            val img = downsampleProxy(BenchmarkRunner.decodeToRgbImage(File(dir, name)), 160)
            val t0 = System.nanoTime()
            val preview = DaylightEngine.analyzePreviewFrame(img)
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            assertTrue(
                abs(preview.gazeBiasX) <= 0.05f,
                "$name (non-portrait) unexpectedly reported gazeBiasX=${preview.gazeBiasX}",
            )
            assertTrue(elapsedMs < 160.0, "Preview analysis exceeded 6Hz 160ms budget on $name: ${elapsedMs}ms")
        }

        // Front-facing portraits 01 and 04: calm gazeBiasX AND estimateGazeBiasX strictly < 2 ms
        for (name in listOf("01_portrait_cafe.jpg", "04_backlit_portrait.jpg")) {
            val img = downsampleProxy(BenchmarkRunner.decodeToRgbImage(File(dir, name)), 160)
            val preview = DaylightEngine.analyzePreviewFrame(img)
            assertTrue(
                abs(preview.gazeBiasX) <= 0.45f,
                "$name front portrait reported excessive gazeBiasX=${preview.gazeBiasX}",
            )
            val stats = SceneAnalyzer.analyze(img)
            val proxyL = FloatArray(img.pixelCount) { 0.5f }
            val proxyC = FloatArray(img.pixelCount) { 0.03f }
            val proxyH = FloatArray(img.pixelCount) { 39f }
            repeat(5) { SceneAnalyzer.estimateGazeBiasX(img.width, img.height, proxyL, proxyC, proxyH, stats.skinField) }
            val tG0 = System.nanoTime()
            SceneAnalyzer.estimateGazeBiasX(img.width, img.height, proxyL, proxyC, proxyH, stats.skinField)
            val gazeMs = (System.nanoTime() - tG0) / 1_000_000.0
            assertTrue(gazeMs < 2.0, "estimateGazeBiasX took ${gazeMs}ms on $name")
        }
    }

    /**
     * Synthesizes a 160x120 portrait frame:
     * - direction == -1: facing LEFT (hair/back-of-head on right, eye/nose/lips detail on left)
     * - direction == 0: symmetric front-facing (equal hair & eye detail both sides)
     * - direction == +1: facing RIGHT (hair/back-of-head on left, eye/nose/lips detail on right)
     */
    private fun renderSyntheticPortrait(direction: Int): RgbImage {
        val w = 160
        val h = 120
        val argb = IntArray(w * h)
        val cx = 0.50f
        val cy = 0.44f
        val rx = 0.14f
        val ry = 0.22f

        for (y in 0 until h) {
            val ny = (y + 0.5f) / h
            for (x in 0 until w) {
                val nx = (x + 0.5f) / w
                // Soft neutral outdoor background
                var r = 132
                var g = 148
                var b = 128

                val dxSkin = (nx - cx) / rx
                val dySkin = (ny - cy) / ry
                val inSkin = dxSkin * dxSkin + dySkin * dySkin <= 1.0f

                // Hair silhouette offset opposite gaze direction (back of head) or symmetric
                val hairOffset = -direction * 0.085f
                val dxHair = (nx - (cx + hairOffset)) / (rx * 1.15f)
                val dyHair = (ny - (cy - 0.04f)) / (ry * 1.10f)
                val inHair = dxHair * dxHair + dyHair * dyHair <= 1.0f

                if (inSkin) {
                    r = 186; g = 144; b = 128
                    // Add dark eye & brow/lip feature contrast on front-facing or gaze side
                    val eyeY = abs(ny - (cy - 0.05f)) < 0.025f
                    val noseY = ny in (cy - 0.02f)..(cy + 0.08f)
                    val isFeature = when (direction) {
                        0 -> eyeY && (abs(nx - (cx - 0.055f)) < 0.02f || abs(nx - (cx + 0.055f)) < 0.02f)
                        -1 -> (eyeY && abs(nx - (cx - 0.07f)) < 0.024f) || (noseY && abs(nx - (cx - 0.09f)) < 0.015f)
                        else -> (eyeY && abs(nx - (cx + 0.07f)) < 0.024f) || (noseY && abs(nx - (cx + 0.09f)) < 0.015f)
                    }
                    if (isFeature) {
                        r = 78; g = 56; b = 48
                    }
                } else if (inHair) {
                    r = 38; g = 32; b = 30
                }
                argb[y * w + x] = -0x1000000 or (r shl 16) or (g shl 8) or b
            }
        }
        return RgbImage(w, h, argb)
    }

    private fun downsampleProxy(image: RgbImage, maxDim: Int): RgbImage {
        val cur = maxOf(image.width, image.height)
        if (cur <= maxDim) return image
        val sc = maxDim.toFloat() / cur
        val nw = maxOf(1, (image.width * sc).toInt())
        val nh = maxOf(1, (image.height * sc).toInt())
        val out = IntArray(nw * nh)
        for (y in 0 until nh) {
            val sy = (y * image.height / nh).coerceIn(0, image.height - 1)
            for (x in 0 until nw) {
                val sx = (x * image.width / nw).coerceIn(0, image.width - 1)
                out[y * nw + x] = image.argb[sy * image.width + sx]
            }
        }
        return RgbImage(nw, nh, out)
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
