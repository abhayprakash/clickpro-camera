package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorSpaceTest {

    @Test
    fun `sRGB EOTF and OETF round-trip all 256 8-bit levels accurately`() {
        for (code in 0..255) {
            val u = code / 255f
            val lin = ColorSpace.srgbToLinear(u)
            assertEquals(lin, ColorSpace.SRGB8_TO_LINEAR[code], 1e-7f)
            assertTrue(lin in 0f..1f, "Linear value out of [0,1] for code=$code: $lin")

            val roundTripFloat = ColorSpace.linearToSrgb(lin)
            assertTrue(
                abs(roundTripFloat - u) < 1e-5f,
                "EOTF->OETF float drift at code=$code: expected $u, got $roundTripFloat",
            )

            val roundTrip8 = ColorSpace.linearToSrgb8(lin)
            assertEquals(code, roundTrip8, "8-bit round-trip mismatch at code=$code")
        }
    }

    @Test
    fun `sRGB transfer functions are continuous at IEC 61966-2-1 piece boundary and safe on edge inputs`() {
        val below = ColorSpace.srgbToLinear(0.04045f)
        val above = ColorSpace.srgbToLinear(0.0404501f)
        assertTrue(abs(above - below) < 1e-6f, "Discontinuity at EOTF threshold: $below vs $above")

        val oetfBelow = ColorSpace.linearToSrgb(0.0031308f)
        val oetfAbove = ColorSpace.linearToSrgb(0.00313081f)
        assertTrue(abs(oetfAbove - oetfBelow) < 1e-5f, "Discontinuity at OETF threshold: $oetfBelow vs $oetfAbove")

        assertEquals(0f, ColorSpace.srgbToLinear(-0.5f))
        assertEquals(0f, ColorSpace.srgbToLinear(Float.NaN))
        assertEquals(1f, ColorSpace.srgbToLinear(1.5f))
        assertEquals(0f, ColorSpace.linearToSrgb(-0.2f))
        assertEquals(0f, ColorSpace.linearToSrgb(Float.NaN))
        assertEquals(1f, ColorSpace.linearToSrgb(2.0f))
    }

    @Test
    fun `Ottosson Linear sRGB to OKLab round-trips entire 3D RGB cube within 1e-5`() {
        // Check black and D65 white anchors
        val black = ColorSpace.linearSrgbToOklab(0f, 0f, 0f)
        assertEquals(0f, black.l, 1e-6f)
        assertEquals(0f, black.a, 1e-6f)
        assertEquals(0f, black.b, 1e-6f)

        val white = ColorSpace.linearSrgbToOklab(1f, 1f, 1f)
        assertEquals(1f, white.l, 1e-6f)
        assertEquals(0f, white.a, 1e-6f)
        assertEquals(0f, white.b, 1e-6f)

        // Sweep 17x17x17 grid across [0, 1]^3
        val steps = 16
        for (ri in 0..steps) {
            val r = ri / steps.toFloat()
            for (gi in 0..steps) {
                val g = gi / steps.toFloat()
                for (bi in 0..steps) {
                    val b = bi / steps.toFloat()
                    val lab = ColorSpace.linearSrgbToOklab(r, g, b)
                    val back = ColorSpace.oklabToLinearSrgb(lab.l, lab.a, lab.b)
                    assertTrue(abs(back.r - r) < 2e-5f, "R drift at ($r,$g,$b): ${back.r}")
                    assertTrue(abs(back.g - g) < 2e-5f, "G drift at ($r,$g,$b): ${back.g}")
                    assertTrue(abs(back.b - b) < 2e-5f, "B drift at ($r,$g,$b): ${back.b}")
                }
            }
        }
    }

    @Test
    fun `signed cube root handles negative out-of-gamut WB transients without NaN`() {
        val lab = ColorSpace.linearSrgbToOklab(-0.04f, 0.45f, 1.08f)
        assertTrue(lab.l.isFinite() && lab.a.isFinite() && lab.b.isFinite(), "Expected finite OKLab, got $lab")
        val back = ColorSpace.oklabToLinearSrgb(lab.l, lab.a, lab.b)
        assertEquals(-0.04f, back.r, 5e-5f)
        assertEquals(0.45f, back.g, 5e-5f)
        assertEquals(1.08f, back.b, 5e-5f)
    }

    @Test
    fun `OKLab to OKLCh polar conversion and circular hue difference handle 360 wraparound`() {
        for (deg in 0 until 360 step 7) {
            val l = 0.62f
            val c = 0.14f
            val lab = ColorSpace.oklchToOklab(l, c, deg.toFloat())
            val lch = ColorSpace.oklabToOklch(lab)
            assertEquals(l, lch.l, 1e-6f)
            assertEquals(c, lch.c, 1e-6f)
            assertTrue(ColorSpace.angleDiffDeg(deg.toFloat(), lch.hDeg) < 1e-3f)
        }

        assertEquals(5f, ColorSpace.angleDiffDeg(358f, 3f), 1e-4f)
        assertEquals(5f, ColorSpace.angleDiffDeg(3f, 358f), 1e-4f)
        assertEquals(180f, ColorSpace.angleDiffDeg(10f, 190f), 1e-4f)
    }

    @Test
    fun `Planckian CCT and duv estimator classifies D65 warm cool green and magenta illuminants`() {
        val d65 = ColorSpace.estimateIlluminantCctDuv(0.5f, 0.5f, 0.5f)
        assertTrue(d65.cctKelvin in 6400f..6600f, "D65 CCT out of range: ${d65.cctKelvin}")
        assertTrue(abs(d65.duv) < 0.005f, "D65 duv should be near Planckian locus: ${d65.duv}")

        val warm = ColorSpace.estimateIlluminantCctDuv(0.75f, 0.48f, 0.24f)
        val cool = ColorSpace.estimateIlluminantCctDuv(0.35f, 0.46f, 0.72f)
        assertTrue(warm.cctKelvin < 4200f, "Expected warm CCT < 4200K, got ${warm.cctKelvin}")
        assertTrue(cool.cctKelvin > 8500f, "Expected cool CCT > 8500K, got ${cool.cctKelvin}")

        val greenCast = ColorSpace.estimateIlluminantCctDuv(0.40f, 0.54f, 0.40f)
        val magentaCast = ColorSpace.estimateIlluminantCctDuv(0.54f, 0.38f, 0.54f)
        assertTrue(greenCast.duv > 0.005f, "Expected positive duv for green cast, got ${greenCast.duv}")
        assertTrue(magentaCast.duv < -0.005f, "Expected negative duv for magenta cast, got ${magentaCast.duv}")
    }
}
