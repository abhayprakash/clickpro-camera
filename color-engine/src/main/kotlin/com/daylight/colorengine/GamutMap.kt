package com.daylight.colorengine

/**
 * Hue-preserving OKLCh gamut mapping into linear sRGB `[0, 1]^3` per `COLOR_PHYSICS_SPEC.md` §2.3.
 * Eliminates RGB per-channel clipping hue shifts (such as orange-red shifting to yellow or
 * cerulean sky shifting to cyan/purple).
 */
object GamutMap {

    /**
     * Checks whether linear sRGB `(r, g, b)` lies inside `[-eps, 1 + eps]^3`.
     */
    fun isInSrgbGamut(r: Float, g: Float, b: Float, eps: Float = 0f): Boolean {
        val lo = -eps
        val hi = 1f + eps
        return r in lo..hi && g in lo..hi && b in lo..hi
    }

    /**
     * Maps OKLab `(l, a, b)` into valid linear sRGB `[0, 1]^3` while preserving lightness `L`
     * and hue angle `atan2(b, a)` via 6-step bisection along the chroma ray `(Lc, t*a, t*b)`.
     */
    fun gamutMapOklabToLinearSrgb(
        l: Float,
        a: Float,
        b: Float,
        steps: Int = 6,
    ): LinearRgb {
        val lc = l.coerceIn(0f, 1f)
        if (lc <= 0f) return LinearRgb(0f, 0f, 0f)
        if (lc >= 1f) return LinearRgb(1f, 1f, 1f)

        val direct = ColorSpace.oklabToLinearSrgb(lc, a, b)
        // Absorb IEEE-754 float round-trip epsilon (1e-4 << 1/255 sRGB step) so in-gamut boundary colors stay untouched
        if (isInSrgbGamut(direct.r, direct.g, direct.b, eps = 1e-4f)) {
            return LinearRgb(
                r = direct.r.coerceIn(0f, 1f),
                g = direct.g.coerceIn(0f, 1f),
                b = direct.b.coerceIn(0f, 1f),
            )
        }

        var lo = 0f
        var hi = 1f
        var bestR = lc * lc * lc
        var bestG = bestR
        var bestB = bestR

        repeat(steps) {
            val mid = 0.5f * (lo + hi)
            val candidate = ColorSpace.oklabToLinearSrgb(lc, mid * a, mid * b)
            if (isInSrgbGamut(candidate.r, candidate.g, candidate.b)) {
                lo = mid
                bestR = candidate.r
                bestG = candidate.g
                bestB = candidate.b
            } else {
                hi = mid
            }
        }

        return LinearRgb(
            r = bestR.coerceIn(0f, 1f),
            g = bestG.coerceIn(0f, 1f),
            b = bestB.coerceIn(0f, 1f),
        )
    }

    /**
     * Zero-allocation fast path returning packed `0x00RRGGBB` sRGB directly from OKLab `(l, a, b)`.
     * Bit-identical to `gamutMapOklabToLinearSrgb` + `ColorSpace.linearToSrgb8`.
     */
    fun gamutMapOklabToRgb24(
        l: Float,
        a: Float,
        b: Float,
        steps: Int = 6,
    ): Int {
        val lc = l.coerceIn(0f, 1f)
        if (lc <= 0f) return 0
        if (lc >= 1f) return 0x00FFFFFF

        val lC0 = lc + 0.39633778f * a + 0.21580376f * b
        val mC0 = lc - 0.10556135f * a - 0.06385417f * b
        val sC0 = lc - 0.08948418f * a - 1.29148555f * b
        val lL0 = lC0 * lC0 * lC0
        val mL0 = mC0 * mC0 * mC0
        val sL0 = sC0 * sC0 * sC0
        val r0 = +4.07674166f * lL0 - 3.30771159f * mL0 + 0.23096993f * sL0
        val g0 = -1.26843800f * lL0 + 2.60975740f * mL0 - 0.34131940f * sL0
        val b0 = -0.00419609f * lL0 - 0.70341861f * mL0 + 1.70761470f * sL0

        if (r0 >= -1e-4f && r0 <= 1.0001f &&
            g0 >= -1e-4f && g0 <= 1.0001f &&
            b0 >= -1e-4f && b0 <= 1.0001f
        ) {
            return (ColorSpace.linearToSrgb8(r0) shl 16) or
                (ColorSpace.linearToSrgb8(g0) shl 8) or
                ColorSpace.linearToSrgb8(b0)
        }

        var lo = 0f
        var hi = 1f
        var bestR = lc * lc * lc
        var bestG = bestR
        var bestB = bestR

        var k = 0
        while (k < steps) {
            val mid = 0.5f * (lo + hi)
            val ma = mid * a
            val mb = mid * b
            val lC = lc + 0.39633778f * ma + 0.21580376f * mb
            val mC = lc - 0.10556135f * ma - 0.06385417f * mb
            val sC = lc - 0.08948418f * ma - 1.29148555f * mb
            val lL = lC * lC * lC
            val mL = mC * mC * mC
            val sL = sC * sC * sC
            val cr = +4.07674166f * lL - 3.30771159f * mL + 0.23096993f * sL
            val cg = -1.26843800f * lL + 2.60975740f * mL - 0.34131940f * sL
            val cb = -0.00419609f * lL - 0.70341861f * mL + 1.70761470f * sL
            if (cr >= 0f && cr <= 1f && cg >= 0f && cg <= 1f && cb >= 0f && cb <= 1f) {
                lo = mid
                bestR = cr
                bestG = cg
                bestB = cb
            } else {
                hi = mid
            }
            k++
        }

        return (ColorSpace.linearToSrgb8(bestR) shl 16) or
            (ColorSpace.linearToSrgb8(bestG) shl 8) or
            ColorSpace.linearToSrgb8(bestB)
    }
}
