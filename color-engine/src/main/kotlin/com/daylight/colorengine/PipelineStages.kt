package com.daylight.colorengine

/**
 * Modular pipeline stage contracts for Daylight (`M4`, `M5`, `M6`, `M7`)
 * maintaining fixed execution order (`COLOR_PHYSICS_SPEC.md` §3).
 */

data class SkinAdjustment(
    val lOut: Float,
    val chromaScale: Float,
    val hueDeg: Float,
    val skinWeight: Float,
)

/** Stage 6A (`M4`) — Fitzpatrick I–VI Skin-Tone Protection & Dark-Skin Anti-Ashiness. */
interface SkinProtectionStage {
    val isEnabled: Boolean
    fun adjustSkin(
        lIn: Float,
        cIn: Float,
        hDeg: Float,
        lMapped: Float,
        baseChromaScale: Float,
        spatialSkinWeight: Float = 1f,
    ): SkinAdjustment
}

object NoOpSkinProtectionStage : SkinProtectionStage {
    override val isEnabled: Boolean = false
    override fun adjustSkin(
        lIn: Float,
        cIn: Float,
        hDeg: Float,
        lMapped: Float,
        baseChromaScale: Float,
        spatialSkinWeight: Float,
    ): SkinAdjustment = SkinAdjustment(
        lOut = lMapped,
        chromaScale = baseChromaScale,
        hueDeg = hDeg,
        skinWeight = 0f,
    )
}

/** Stage 4 (`M5`) — Multi-Scale Halo-Free Local Contrast / Bilateral Clarity. */
interface LocalClarityStage {
    val isEnabled: Boolean
    fun applyClarity(
        width: Int,
        height: Int,
        lBase: FloatArray,
        lToneMapped: FloatArray,
        skinWeights: FloatArray,
        strength: Float,
    ): FloatArray
}

object NoOpLocalClarityStage : LocalClarityStage {
    override val isEnabled: Boolean = false
    override fun applyClarity(
        width: Int,
        height: Int,
        lBase: FloatArray,
        lToneMapped: FloatArray,
        skinWeights: FloatArray,
        strength: Float,
    ): FloatArray = lToneMapped
}

/** Stage 5 (`M7`) — Subtle Optical Subject-Separation Falloff (Iteration 3). */
interface SubjectSeparationStage {
    val isEnabled: Boolean
    fun vignetteWeight(normX: Float, normY: Float, centerX: Float, centerY: Float): Float
}

object NoOpSubjectSeparationStage : SubjectSeparationStage {
    override val isEnabled: Boolean = false
    override fun vignetteWeight(normX: Float, normY: Float, centerX: Float, centerY: Float): Float = 0f
}

data class HorizonResult(
    val image: RgbImage,
    val appliedAngleDeg: Float,
    val detectedAngleDeg: Float,
    val confidence: Float,
)

/** Stage 8 (`M6`) — Gradient-Voted Hough Micro-Horizon Auto-Level & Inscribed Crop. */
interface HorizonLevelStage {
    val isEnabled: Boolean
    fun autoLevel(image: RgbImage): HorizonResult
}

object NoOpHorizonLevelStage : HorizonLevelStage {
    override val isEnabled: Boolean = false
    override fun autoLevel(image: RgbImage): HorizonResult = HorizonResult(
        image = image,
        appliedAngleDeg = 0f,
        detectedAngleDeg = 0f,
        confidence = 0f,
    )
}
