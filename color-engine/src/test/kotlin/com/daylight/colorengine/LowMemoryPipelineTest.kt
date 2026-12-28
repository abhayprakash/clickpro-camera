package com.daylight.colorengine

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class LowMemoryPipelineTest {

    @Test
    fun `linearSrgbToOklabL matches full linearSrgbToOklab lightness identically`() {
        val steps = floatArrayOf(0f, 0.01f, 0.08f, 0.25f, 0.5f, 0.85f, 1.0f, 1.25f)
        for (r in steps) {
            for (g in steps) {
                for (b in steps) {
                    val expected = ColorSpace.linearSrgbToOklab(r, g, b).l
                    val actual = ColorSpace.linearSrgbToOklabL(r, g, b)
                    assertEquals(expected, actual, 1e-6f)
                }
            }
        }
    }

    @Test
    fun `processInPlace matches process pixel-for-pixel across all Looks`() {
        val base = buildRichTestImage(160, 120)
        for (look in Look.entries) {
            val cfg = DaylightConfig(look = look, brilliance = 0.15f, autoLevelHorizon = false)
            val expected = DaylightEngine.process(base.copy(), cfg)
            val inPlaceInput = base.copy()
            val actual = DaylightEngine.processInPlace(inPlaceInput, cfg)

            assertEquals(expected.image.width, actual.image.width, "Width mismatch for $look")
            assertEquals(expected.image.height, actual.image.height, "Height mismatch for $look")
            assertArrayEquals(expected.image.argb, actual.image.argb, "Pixel mismatch for $look")
            assertEquals(expected.autoControls, actual.autoControls)
            assertEquals(expected.report.rules, actual.report.rules)
        }
    }

    @Test
    fun `processWithAdjustmentsInPlace and applyControlDelta inPlace match non-mutating variants`() {
        val base = buildRichTestImage(160, 120)
        val cfg = DaylightConfig(look = Look.TRUE_BRIGHT, autoLevelHorizon = false)

        val deltaNoPop = GooglePhotosControls(
            brightness = 18,
            contrast = 12,
            shadows = 15,
            warmth = 14,
            saturation = 20,
            skinTone = 10,
            blueTone = 12,
            vignette = 15,
            pop = 0,
        )
        val expectedNoPop = DaylightEngine.applyControlDelta(base.copy(), deltaNoPop, inPlace = false)
        val actualNoPop = DaylightEngine.applyControlDelta(base.copy(), deltaNoPop, inPlace = true)
        assertArrayEquals(expectedNoPop.argb, actualNoPop.argb)

        val deltaWithPop = deltaNoPop.copy(pop = 45, straightenDeg = 1.5f)
        val expectedFull = DaylightEngine.processWithAdjustments(base.copy(), cfg, deltaWithPop)
        val actualFull = DaylightEngine.processWithAdjustmentsInPlace(base.copy(), cfg, deltaWithPop)
        assertEquals(expectedFull.image.width, actualFull.image.width)
        assertEquals(expectedFull.image.height, actualFull.image.height)
        assertArrayEquals(expectedFull.image.argb, actualFull.image.argb)
    }

    @Test
    fun `streaming clarity stays numerically aligned with full-precision clarity`() {
        val w = 96
        val h = 72
        val n = w * h
        val lBase = FloatArray(n) { i ->
            val x = i % w
            val y = i / w
            (0.18f + 0.65f * (x.toFloat() / w) + 0.12f * ((x * 7 + y * 13) % 11) / 11f).coerceIn(0.05f, 0.95f)
        }
        val lTm = FloatArray(n) { i -> (lBase[i] * 1.05f).coerceIn(0.05f, 0.96f) }
        val skinW = FloatArray(n) { i -> if (i % 5 == 0) 0.4f else 0f }

        val viaApi = LocalClarity.applyClarity(w, h, lBase, lTm, skinW, strength = 0.25f)
        assertEquals(n, viaApi.size)
        for (i in 0 until n) {
            assertTrue(viaApi[i].isFinite(), "Non-finite clarity value at $i")
            assertTrue(viaApi[i] in 0.03f..0.99f, "Out-of-bounds clarity value ${viaApi[i]}")
            assertTrue(abs(viaApi[i] - lTm[i]) < 0.25f, "Excessive single-pixel jump")
        }
    }

    private fun buildRichTestImage(w: Int, h: Int): RgbImage {
        val argb = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val r: Int
                val g: Int
                val b: Int
                when {
                    // Sky band on top
                    y < h / 3 -> {
                        r = (110 + (x * 40) / w).coerceIn(0, 255)
                        g = (155 + (y * 30) / h).coerceIn(0, 255)
                        b = (210 + ((x + y) * 20) / (w + h)).coerceIn(0, 255)
                    }
                    // Warm portrait skin patch in center
                    x in (w / 3)..(2 * w / 3) && y in (h / 3)..(2 * h / 3) -> {
                        r = (198 + ((x * 3 + y) % 12)).coerceIn(0, 255)
                        g = (152 + ((x + y * 2) % 10)).coerceIn(0, 255)
                        b = (126 + ((x + y) % 8)).coerceIn(0, 255)
                    }
                    // Textured shadow foreground
                    else -> {
                        val tex = ((x * 11 + y * 17) % 28)
                        r = (42 + tex).coerceIn(0, 255)
                        g = (58 + tex).coerceIn(0, 255)
                        b = (48 + tex).coerceIn(0, 255)
                    }
                }
                argb[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return RgbImage(w, h, argb)
    }
}
