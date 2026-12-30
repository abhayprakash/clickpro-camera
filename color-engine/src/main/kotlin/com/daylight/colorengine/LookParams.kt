package com.daylight.colorengine

/**
 * Single-source-of-truth parameter set for the three natural Daylight Looks (`COLOR_PHYSICS_SPEC.md` §3.7).
 * Every Look anchors true blacks, respects skin-tone dignity, and obeys the `C <= 0.28` anti-neon ceiling.
 */
data class LookParams(
    val look: Look,
    val wbWarmBias: Float,
    val midtoneLiftOffset: Float,
    val contrastSlopeDelta: Float,
    val clarityStrength: Float,
    val vibranceStrength: Float,
    val highlightWarmth: Float,
    val blackTargetDay: Float,
    val blackTargetNight: Float,
    val chromaCap: Float = 0.28f,
) {
    companion object {
        val TRUE_BRIGHT = LookParams(
            look = Look.TRUE_BRIGHT,
            wbWarmBias = 0.00f,
            midtoneLiftOffset = 0.00f,
            contrastSlopeDelta = 0.00f,
            clarityStrength = 0.28f,
            vibranceStrength = 0.58f,
            highlightWarmth = 0.00f,
            blackTargetDay = 0.062f,
            blackTargetNight = 0.048f,
        )

        val GOLDEN = LookParams(
            look = Look.GOLDEN,
            wbWarmBias = 0.010f,
            midtoneLiftOffset = 0.011f,
            contrastSlopeDelta = -0.05f,
            clarityStrength = 0.24f,
            vibranceStrength = 0.58f,
            highlightWarmth = 0.018f,
            blackTargetDay = 0.062f,
            blackTargetNight = 0.048f,
        )

        val CRISP = LookParams(
            look = Look.CRISP,
            wbWarmBias = -0.026f,
            midtoneLiftOffset = 0.003f,
            contrastSlopeDelta = 0.11f,
            clarityStrength = 0.38f,
            vibranceStrength = 0.53f,
            highlightWarmth = 0.00f,
            blackTargetDay = 0.056f,
            blackTargetNight = 0.044f,
        )

        fun forLook(look: Look): LookParams = when (look) {
            Look.TRUE_BRIGHT -> TRUE_BRIGHT
            Look.GOLDEN -> GOLDEN
            Look.CRISP -> CRISP
        }
    }
}
