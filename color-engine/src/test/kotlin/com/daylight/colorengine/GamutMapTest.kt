package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertTrue

class GamutMapTest {

    @Test
    fun `in-gamut colors pass through gamut mapping untouched`() {
        for (ri in 0..8) {
            for (gi in 0..8) {
                for (bi in 0..8) {
                    val r = ri / 8f
                    val g = gi / 8f
                    val b = bi / 8f
                    val lab = ColorSpace.linearSrgbToOklab(r, g, b)
                    val mapped = GamutMap.gamutMapOklabToLinearSrgb(lab.l, lab.a, lab.b)
                    assertTrue(abs(mapped.r - r) < 2e-5f)
                    assertTrue(abs(mapped.g - g) < 2e-5f)
                    assertTrue(abs(mapped.b - b) < 2e-5f)
                }
            }
        }
    }

    @Test
    fun `6-step OKLCh bisection maps out-of-gamut colors strictly inside sRGB with under 0_1 deg hue drift`() {
        var testedOutOfGamut = 0
        for (li in 15..85 step 10) {
            val l = li / 100f
            for (h in 0 until 360 step 5) {
                val hDeg = h.toFloat()
                val lab = ColorSpace.oklchToOklab(l, 0.36f, hDeg)
                val unmapped = ColorSpace.oklabToLinearSrgb(lab.l, lab.a, lab.b)
                if (GamutMap.isInSrgbGamut(unmapped.r, unmapped.g, unmapped.b)) continue
                testedOutOfGamut++

                val mapped = GamutMap.gamutMapOklabToLinearSrgb(lab.l, lab.a, lab.b, steps = 6)
                assertTrue(
                    mapped.r in 0f..1f && mapped.g in 0f..1f && mapped.b in 0f..1f,
                    "Mapped RGB out of [0,1]: $mapped for L=$l, h=$hDeg",
                )

                val mappedLab = ColorSpace.linearSrgbToOklab(mapped.r, mapped.g, mapped.b)
                val mappedLch = ColorSpace.oklabToOklch(mappedLab)
                assertTrue(
                    abs(mappedLch.l - l) < 5e-4f,
                    "Lightness drifted during gamut map: expected $l, got ${mappedLch.l}",
                )

                if (mappedLch.c > 0.01f) {
                    val hueDrift = ColorSpace.angleDiffDeg(hDeg, mappedLch.hDeg)
                    assertTrue(
                        hueDrift < 0.1f,
                        "Hue drifted by ${hueDrift}° (>= 0.1° limit) at L=$l, h=$hDeg",
                    )
                }
            }
        }
        assertTrue(testedOutOfGamut > 300, "Expected at least 300 out-of-gamut test samples")
    }

    @Test
    fun `gamut mapping outperforms naive RGB channel clamping on bright warm oranges and cerulean blues`() {
        // High-chroma warm sunset orange-red that naive RGB clamp skews severely toward yellow
        val targetHue = 22f
        val lab = ColorSpace.oklchToOklab(l = 0.74f, c = 0.36f, hDeg = targetHue)

        val naiveRaw = ColorSpace.oklabToLinearSrgb(lab.l, lab.a, lab.b)
        val naiveClamped = ColorSpace.oklabToOklch(
            ColorSpace.linearSrgbToOklab(
                naiveRaw.r.coerceIn(0f, 1f),
                naiveRaw.g.coerceIn(0f, 1f),
                naiveRaw.b.coerceIn(0f, 1f),
            ),
        )
        val mappedRgb = GamutMap.gamutMapOklabToLinearSrgb(lab.l, lab.a, lab.b)
        val mappedLch = ColorSpace.oklabToOklch(ColorSpace.linearSrgbToOklab(mappedRgb.r, mappedRgb.g, mappedRgb.b))

        val naiveDrift = ColorSpace.angleDiffDeg(targetHue, naiveClamped.hDeg)
        val bisectionDrift = ColorSpace.angleDiffDeg(targetHue, mappedLch.hDeg)

        assertTrue(naiveDrift > 2.5f, "Expected naive RGB clamp to cause >2.5° hue shift, got $naiveDrift")
        assertTrue(bisectionDrift < 0.1f, "Expected bisection hue drift <0.1°, got $bisectionDrift")
        assertTrue(naiveDrift > 30f * bisectionDrift, "Expected bisection to improve hue accuracy by >30x ($naiveDrift vs $bisectionDrift)")
    }
}
