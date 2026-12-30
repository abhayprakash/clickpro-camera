package com.daylight.colorengine

import kotlin.math.max

/**
 * Stage 5 (`M7`) — Subtle Optical Subject-Separation Falloff (`COLOR_PHYSICS_SPEC.md` §3.5).
 *
 * Applies a wide, gentle elliptical falloff centered on the detected subject centroid
 * (`max corner darkening <= 0.10 EV <= 0.12 EV`, background chroma `-6%`, feathered across
 * `>= 38%` of frame short side, zero darkening inside subject/face core, zero visible ring).
 */
object SubjectSeparation : SubjectSeparationStage {

    override val isEnabled: Boolean = true

    override fun vignetteWeight(normX: Float, normY: Float, centerX: Float, centerY: Float): Float {
        val dx = normX - centerX
        val dy = (normY - centerY) / 0.88f
        val d2 = dx * dx + dy * dy
        return ColorSpace.smoothstep(0.105f, 0.43f, d2)
    }

    fun vignetteStrengthForConfidence(subjectConfidence: Float): Float {
        val wConf = ColorSpace.smoothstep(0.25f, 0.65f, subjectConfidence)
        return ColorSpace.lerp(0.024f, 0.072f, wConf)
    }

    fun vignetteStrengthForScene(subjectConfidence: Float, nightWeight: Float): Float {
        return vignetteStrengthForConfidence(subjectConfidence) * (1f - 0.50f * nightWeight.coerceIn(0f, 1f))
    }
}
