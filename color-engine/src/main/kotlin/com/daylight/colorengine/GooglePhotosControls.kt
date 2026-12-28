package com.daylight.colorengine

import kotlin.math.abs

/**
 * Google Photos-compatible Lighting, Color, Detail, and Geometry adjustment set.
 *
 * Used in two symmetric roles across the Daylight hybrid workflow:
 * 1. **Readback (`DaylightResult.autoControls`)**: Populated automatically on every
 *    `DaylightEngine.process` call with the true physical adjustments Daylight applied
 *    so the Review drawer displays Google Photos' exact mental model.
 * 2. **Delta Adjustments (`DaylightEngine.processWithAdjustments` / `applyControlDelta`)**:
 *    When `delta == GooglePhotosControls.ZERO`, output is bit-for-bit identical to
 *    `DaylightEngine.process`. Any non-zero slider applies smooth, linear-light OKLab/OKLCh
 *    refinements on top of Daylight's automatic rendering.
 *
 * @property brightness Overall midtone lightness shift in `[-100, +100]`.
 * @property contrast S-curve contrast around mid-grey in `[-100, +100]`.
 * @property blackPoint Shadow toe depth in `[-100, +100]` (`+` deepens blacks, `-` lifts blacks).
 * @property whitePoint Upper highlight ceiling in `[-100, +100]`.
 * @property highlights Highlight recovery/lift in `[-100, +100]` (`-` recovers clouds, `+` brightens).
 * @property shadows Shadow fill/depth in `[-100, +100]` (`+` opens shadows, `-` deepens).
 * @property vignette Corner falloff in `[-100, +100]` (`+` darkens corners, `-` lifts corners).
 * @property saturation Perceptual chroma scale in `[-100, +100]`.
 * @property warmth Amber-blue temperature bias in `[-100, +100]` (`+` warmer, `-` cooler).
 * @property tint Green-magenta tint bias in `[-100, +100]` (`+` warmer magenta, `-` greener).
 * @property skinTone Targeted skin warmth & richness in `[-100, +100]` inside skin-likely pixels.
 * @property blueTone Targeted cerulean/indigo sky & water depth in `[-100, +100]`.
 * @property pop Two-scale halo-free bilateral micro-contrast boost in `[0, 100]`.
 * @property straightenDeg Additional horizon rotation in `[-15f, +15f]` degrees with inscribed crop.
 */
data class GooglePhotosControls(
    // Lighting
    val brightness: Int = 0,
    val contrast: Int = 0,
    val blackPoint: Int = 0,
    val whitePoint: Int = 0,
    val highlights: Int = 0,
    val shadows: Int = 0,
    val vignette: Int = 0,
    // Color
    val saturation: Int = 0,
    val warmth: Int = 0,
    val tint: Int = 0,
    val skinTone: Int = 0,
    val blueTone: Int = 0,
    // Detail & Geometry
    val pop: Int = 0,
    val straightenDeg: Float = 0f,
) {
    fun clamped(): GooglePhotosControls = copy(
        brightness = brightness.coerceIn(-100, 100),
        contrast = contrast.coerceIn(-100, 100),
        blackPoint = blackPoint.coerceIn(-100, 100),
        whitePoint = whitePoint.coerceIn(-100, 100),
        highlights = highlights.coerceIn(-100, 100),
        shadows = shadows.coerceIn(-100, 100),
        vignette = vignette.coerceIn(-100, 100),
        saturation = saturation.coerceIn(-100, 100),
        warmth = warmth.coerceIn(-100, 100),
        tint = tint.coerceIn(-100, 100),
        skinTone = skinTone.coerceIn(-100, 100),
        blueTone = blueTone.coerceIn(-100, 100),
        pop = pop.coerceIn(0, 100),
        straightenDeg = straightenDeg.coerceIn(-15f, 15f),
    )

    fun isZero(): Boolean =
        brightness == 0 &&
            contrast == 0 &&
            blackPoint == 0 &&
            whitePoint == 0 &&
            highlights == 0 &&
            shadows == 0 &&
            vignette == 0 &&
            saturation == 0 &&
            warmth == 0 &&
            tint == 0 &&
            skinTone == 0 &&
            blueTone == 0 &&
            pop == 0 &&
            abs(straightenDeg) < 0.05f

    companion object {
        val ZERO = GooglePhotosControls()
    }
}
