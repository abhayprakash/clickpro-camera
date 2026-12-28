package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HorizonLevelerTest {

    @Test
    fun `synthetic tilt sweep levels angles in 0_5 to 4_5 deg with zero black corners and ignores 0 and 7 deg`() {
        val w = 480
        val h = 360

        // 1. Angles inside [0.5°, 4.5°] auto-level window must be straightened to <= 0.35° residual with 0 black corners
        for (tiltDeg in listOf(-4.0f, -2.0f, 2.0f, 4.0f)) {
            val synth = buildSyntheticSeascape(w, h, tiltDeg)
            val res = HorizonLeveler.autoLevel(synth)

            assertTrue(
                abs(res.detectedAngleDeg - tiltDeg) <= 0.35f,
                "Tilt $tiltDeg° mis-estimated as ${res.detectedAngleDeg}°",
            )
            assertTrue(
                abs(res.appliedAngleDeg - (-tiltDeg)) <= 0.35f,
                "Expected corrective rotation ${-tiltDeg}°, applied ${res.appliedAngleDeg}°",
            )

            // Aspect ratio preserved & dimensions strictly positive
            val inAspect = w.toFloat() / h.toFloat()
            val outAspect = res.image.width.toFloat() / res.image.height.toFloat()
            assertTrue(abs(inAspect - outAspect) < 0.01f, "Aspect ratio drifted: $inAspect -> $outAspect")

            // Zero black corner or border pixels
            var pureBlackCount = 0
            for (p in res.image.argb) {
                if ((p and 0x00FFFFFF) == 0) pureBlackCount++
            }
            assertEquals(0, pureBlackCount, "Found $pureBlackCount black pixels after inscribed crop at tilt=$tiltDeg°")

            // Post-correction residual tilt must be <= 0.35°
            val postEst = HorizonLeveler.detectHorizon(res.image)
            assertTrue(
                abs(postEst.detectedAngleDeg) <= 0.35f,
                "Residual horizon tilt ${postEst.detectedAngleDeg}° exceeded 0.35° after leveling $tiltDeg°",
            )
        }

        // 2. 0.0° (already level) must not trigger rotation or crop
        val levelImg = buildSyntheticSeascape(w, h, 0.0f)
        val levelRes = HorizonLeveler.autoLevel(levelImg)
        assertEquals(0f, levelRes.appliedAngleDeg, 1e-4f)
        assertEquals(w, levelRes.image.width)
        assertEquals(h, levelRes.image.height)

        // 3. +7.0° (> 4.5° intentional Dutch angle) must NOT auto-rotate
        val dutchImg = buildSyntheticSeascape(w, h, 7.0f)
        val dutchRes = HorizonLeveler.autoLevel(dutchImg)
        assertEquals(0f, dutchRes.appliedAngleDeg, 1e-4f)
        assertEquals(w, dutchRes.image.width)
        assertEquals(h, dutchRes.image.height)
    }

    private fun buildSyntheticSeascape(w: Int, h: Int, tiltDeg: Float): RgbImage {
        val slope = tan(tiltDeg.toDouble() * (PI / 180.0)).toFloat()
        val cx = (w - 1) * 0.5f
        val cy = (h - 1) * 0.48f
        val argb = IntArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val horizonY = cy + (x - cx) * slope
                // Anti-aliased 1.5px subpixel transition between bright sky (205,214,228) and dark ocean (74,98,124)
                val dist = y - horizonY
                val tSea = ColorSpace.smoothstep(-0.8f, 0.8f, dist)
                val r = (ColorSpace.lerp(205f, 74f, tSea) + 0.5f).toInt().coerceIn(1, 254)
                val g = (ColorSpace.lerp(214f, 98f, tSea) + 0.5f).toInt().coerceIn(1, 254)
                val b = (ColorSpace.lerp(228f, 124f, tSea) + 0.5f).toInt().coerceIn(1, 254)
                argb[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return RgbImage(w, h, argb)
    }
}
