package com.daylight.colorengine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Linear-light sRGB (D65) color tuple. Nominal in-gamut range is `[0f, 1f]`,
 * though intermediate white-balanced values may exceed `[0f, 1f]` prior to gamut mapping.
 */
data class LinearRgb(
    val r: Float,
    val g: Float,
    val b: Float,
)

/**
 * Björn Ottosson's perceptual OKLab color space (`L` in `[0, 1]`, `a` green-red, `b` blue-yellow).
 */
data class Oklab(
    val l: Float,
    val a: Float,
    val b: Float,
)

/**
 * Cylindrical polar OKLCh representation (`l` in `[0, 1]`, `c >= 0`, `hDeg` in `[0, 360)`).
 */
data class Oklch(
    val l: Float,
    val c: Float,
    val hDeg: Float,
)

/**
 * Estimated scene illuminant Correlated Color Temperature (`cctKelvin`) and
 * signed CIE 1960 UCS distance from the Planckian locus (`duv`: positive = green, negative = magenta).
 */
data class IlluminantEstimate(
    val cctKelvin: Float,
    val duv: Float,
)

/**
 * Exact IEC 61966-2-1 sRGB EOTF/OETF, Björn Ottosson OKLab/OKLCh transforms,
 * and CIE 1960 Planckian colorimetry foundations shared with the OpenGL ES 3.0 shader.
 */
object ColorSpace {

    /** Precomputed 256-entry 8-bit sRGB -> Linear RGB lookup table. */
    val SRGB8_TO_LINEAR: FloatArray = FloatArray(256) { i ->
        srgbToLinear(i / 255f)
    }

    private const val OETF_LUT_SIZE: Int = 8192
    private val LINEAR_TO_SRGB_LUT: FloatArray = FloatArray(OETF_LUT_SIZE + 1) { i ->
        linearToSrgb(i.toFloat() / OETF_LUT_SIZE.toFloat())
    }

    const val REC709_R: Float = 0.2126729f
    const val REC709_G: Float = 0.7151522f
    const val REC709_B: Float = 0.0721750f

    /**
     * Exact IEC 61966-2-1 EOTF (gamma-encoded sRGB `[0, 1]` -> linear sRGB `[0, 1]`).
     */
    fun srgbToLinear(u: Float): Float {
        if (!u.isFinite() || u <= 0f) return 0f
        if (u >= 1f) return 1f
        return if (u <= 0.04045f) {
            u / 12.92f
        } else {
            ((u + 0.055) / 1.055).pow(2.4).toFloat()
        }
    }

    /**
     * Exact IEC 61966-2-1 OETF (linear sRGB -> gamma-encoded sRGB `[0, 1]`), clamping input to `[0, 1]`.
     */
    fun linearToSrgb(uLin: Float): Float {
        if (!uLin.isFinite() || uLin <= 0f) return 0f
        if (uLin >= 1f) return 1f
        return if (uLin <= 0.0031308f) {
            12.92f * uLin
        } else {
            (1.055 * uLin.toDouble().pow(1.0 / 2.4) - 0.055).toFloat().coerceIn(0f, 1f)
        }
    }

    /**
     * Encodes linear sRGB channel `[0, 1]` to rounded 8-bit integer `[0, 255]`.
     * Uses exact IEC linear segment below `0.0031308f` and linearly-interpolated 8192-point OETF table above.
     */
    fun linearToSrgb8(uLin: Float): Int {
        if (!uLin.isFinite() || uLin <= 0f) return 0
        if (uLin >= 1f) return 255
        val srgb = if (uLin <= 0.0031308f) {
            12.92f * uLin
        } else {
            val scaled = uLin * OETF_LUT_SIZE
            val i0 = scaled.toInt().coerceIn(0, OETF_LUT_SIZE - 1)
            val frac = scaled - i0
            val v0 = LINEAR_TO_SRGB_LUT[i0]
            v0 + frac * (LINEAR_TO_SRGB_LUT[i0 + 1] - v0)
        }
        return (srgb * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    /**
     * Exact Björn Ottosson forward transform: Linear sRGB (D65) -> LMS (M1) -> signed cbrt -> OKLab (M2).
     * Uses `cbrt(Double)` so negative out-of-gamut transients never produce `NaN`.
     */
    fun linearSrgbToOklab(r: Float, g: Float, b: Float): Oklab {
        val rd = r.toDouble()
        val gd = g.toDouble()
        val bd = b.toDouble()

        val l = 0.4122214708 * rd + 0.5363325363 * gd + 0.0514459929 * bd
        val m = 0.2119034982 * rd + 0.6806995451 * gd + 0.1073969566 * bd
        val s = 0.0883024619 * rd + 0.2817188376 * gd + 0.6299787005 * bd

        val lCbrt = cbrt(l)
        val mCbrt = cbrt(m)
        val sCbrt = cbrt(s)

        val okL = (0.2104542553 * lCbrt + 0.7936177850 * mCbrt - 0.0040720468 * sCbrt).toFloat()
        val okA = (1.9779984951 * lCbrt - 2.4285922050 * mCbrt + 0.4505937099 * sCbrt).toFloat()
        val okB = (0.0259040371 * lCbrt + 0.7827717662 * mCbrt - 0.8086757660 * sCbrt).toFloat()
        return Oklab(okL, okA, okB)
    }

    /**
     * Allocation-free OKLab lightness (`L`) transform matching [linearSrgbToOklab] identically.
     */
    fun linearSrgbToOklabL(r: Float, g: Float, b: Float): Float {
        val rd = r.toDouble()
        val gd = g.toDouble()
        val bd = b.toDouble()

        val l = 0.4122214708 * rd + 0.5363325363 * gd + 0.0514459929 * bd
        val m = 0.2119034982 * rd + 0.6806995451 * gd + 0.1073969566 * bd
        val s = 0.0883024619 * rd + 0.2817188376 * gd + 0.6299787005 * bd

        return (0.2104542553 * cbrt(l) + 0.7936177850 * cbrt(m) - 0.0040720468 * cbrt(s)).toFloat()
    }

    /**
     * Exact Björn Ottosson inverse transform: OKLab -> LMS' (M2^-1) -> cube -> Linear sRGB (M1^-1).
     * Does not clamp channels so out-of-gamut detection in [GamutMap] is exact.
     */
    fun oklabToLinearSrgb(l: Float, a: Float, b: Float): LinearRgb {
        val ld = l.toDouble()
        val ad = a.toDouble()
        val bd = b.toDouble()

        val lCbrt = ld + 0.3963377774 * ad + 0.2158037573 * bd
        val mCbrt = ld - 0.1055613458 * ad - 0.0638541728 * bd
        val sCbrt = ld - 0.0894841775 * ad - 1.2914855480 * bd

        val lLin = lCbrt * lCbrt * lCbrt
        val mLin = mCbrt * mCbrt * mCbrt
        val sLin = sCbrt * sCbrt * sCbrt

        val r = (+4.0767416621 * lLin - 3.3077115913 * mLin + 0.2309699292 * sLin).toFloat()
        val g = (-1.2684380046 * lLin + 2.6097574011 * mLin - 0.3413193965 * sLin).toFloat()
        val bOut = (-0.0041960863 * lLin - 0.7034186147 * mLin + 1.7076147010 * sLin).toFloat()
        return LinearRgb(r, g, bOut)
    }

    /**
     * Converts Cartesian OKLab `(l, a, b)` to cylindrical OKLCh `(l, c, hDeg)` with `hDeg in [0, 360)`.
     */
    fun oklabToOklch(l: Float, a: Float, b: Float): Oklch {
        val c = hypot(a.toDouble(), b.toDouble()).toFloat()
        val hDeg = if (c < 1e-7f) {
            0f
        } else {
            val raw = atan2(b.toDouble(), a.toDouble()) * (180.0 / PI)
            (((raw % 360.0) + 360.0) % 360.0).toFloat()
        }
        return Oklch(l, c, hDeg)
    }

    fun oklabToOklch(lab: Oklab): Oklch = oklabToOklch(lab.l, lab.a, lab.b)

    /**
     * Converts cylindrical OKLCh `(l, c, hDeg)` to Cartesian OKLab `(l, a, b)`.
     */
    fun oklchToOklab(l: Float, c: Float, hDeg: Float): Oklab {
        val rad = hDeg.toDouble() * (PI / 180.0)
        val a = (c.toDouble() * cos(rad)).toFloat()
        val b = (c.toDouble() * sin(rad)).toFloat()
        return Oklab(l, a, b)
    }

    fun oklchToOklab(lch: Oklch): Oklab = oklchToOklab(lch.l, lch.c, lch.hDeg)

    /**
     * Algebraic smoothstep supporting both `edge0 < edge1` and inverted `edge0 > edge1`
     * (matching `COLOR_PHYSICS_SPEC.md` notation such as `smoothstep(0.49, 0.43, p50)`).
     */
    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val denom = edge1 - edge0
        if (abs(denom) < 1e-7f) {
            return if (x >= edge1) 1f else 0f
        }
        val t = ((x - edge0) / denom).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /**
     * Shortest circular angular distance between two hue angles in degrees, in `[0f, 180f]`.
     */
    fun angleDiffDeg(h1Deg: Float, h2Deg: Float): Float {
        var diff = abs(h1Deg - h2Deg) % 360f
        if (diff > 180f) diff = 360f - diff
        return diff
    }

    /**
     * Estimates Correlated Color Temperature (McCamy approximation, `[2000K, 15000K]`)
     * and signed CIE 1960 UCS Planckian tint deviation `duv` (Krystek locus) from linear sRGB.
     */
    fun estimateIlluminantCctDuv(rLin: Float, gLin: Float, bLin: Float): IlluminantEstimate {
        val r = rLin.coerceAtLeast(0f).toDouble()
        val g = gLin.coerceAtLeast(0f).toDouble()
        val b = bLin.coerceAtLeast(0f).toDouble()

        val xCap = 0.4124564 * r + 0.3575761 * g + 0.1804375 * b
        val yCap = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
        val zCap = 0.0193339 * r + 0.1191920 * g + 0.9503041 * b

        val sumXyz = xCap + yCap + zCap
        val denomUcs = xCap + 15.0 * yCap + 3.0 * zCap
        if (sumXyz < 1e-7 || denomUcs < 1e-7) {
            return IlluminantEstimate(cctKelvin = 6504f, duv = 0f)
        }

        val x = xCap / sumXyz
        val y = yCap / sumXyz
        val mcDenom = (0.1858 - y).let { if (abs(it) < 1e-6) 1e-6 else it }
        val n = (x - 0.3320) / mcDenom
        val cct = (449.0 * n * n * n + 3525.0 * n * n + 6823.3 * n + 5520.33)
            .coerceIn(2000.0, 15000.0)

        val u = 4.0 * xCap / denomUcs
        val v = 6.0 * yCap / denomUcs

        val t = cct
        val t2 = t * t
        val up = (0.860117757 + 1.54118254e-4 * t + 1.28641212e-7 * t2) /
            (1.0 + 8.42420235e-4 * t + 7.08145163e-7 * t2)
        val vp = (0.317398726 + 4.22806245e-5 * t + 4.20481691e-8 * t2) /
            (1.0 - 2.89741816e-5 * t + 1.61456053e-7 * t2)

        val du = u - up
        val dv = v - vp
        val sign = if (dv >= 0.0) 1.0 else -1.0
        val duv = sign * sqrt(du * du + dv * dv)

        return IlluminantEstimate(
            cctKelvin = cct.toFloat(),
            duv = duv.toFloat(),
        )
    }
}
