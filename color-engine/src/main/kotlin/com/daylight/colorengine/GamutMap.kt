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
}
