package com.daylight.camera.gl

import com.daylight.colorengine.ShaderUniforms

/**
 * Exponential moving average (EMA) smoother for live viewfinder [ShaderUniforms].
 * Eliminates frame-to-frame lighting flicker (`tau = 0.25s`) while keeping interactive
 * user Brilliance drags responsive (`tau = 0.04s`).
 */
class UniformSmoother(
    private val sceneTauSeconds: Float = 0.25f,
    private val brillianceTauSeconds: Float = 0.04f,
) {
    private var current: ShaderUniforms? = null
    private var target: ShaderUniforms = ShaderUniforms()
    private var lastStepMs: Long = -1L

    @Synchronized
    fun setTarget(nextTarget: ShaderUniforms) {
        target = nextTarget
        if (current == null) {
            current = nextTarget
        }
    }

    @Synchronized
    fun setUserBrillianceImmediate(brilliance: Float) {
        val clamped = brilliance.coerceIn(-1f, 1f)
        target = target.copy(userBrilliance = clamped)
        current = (current ?: target).copy(userBrilliance = clamped)
    }

    @Synchronized
    fun step(nowMs: Long): ShaderUniforms {
        val cur = current ?: run {
            current = target
            lastStepMs = nowMs
            return target
        }
        if (lastStepMs < 0L) {
            lastStepMs = nowMs
            return cur
        }
        val dtMs = (nowMs - lastStepMs).coerceAtLeast(0L)
        lastStepMs = nowMs
        if (dtMs == 0L) return cur

        val a = ViewportTransformMath.emaAlpha(dtMs, sceneTauSeconds)
        val ab = ViewportTransformMath.emaAlpha(dtMs, brillianceTauSeconds)
        val tgt = target

        val blended = ShaderUniforms(
            wbGainR = lerp(cur.wbGainR, tgt.wbGainR, a),
            wbGainG = lerp(cur.wbGainG, tgt.wbGainG, a),
            wbGainB = lerp(cur.wbGainB, tgt.wbGainB, a),
            p1 = lerp(cur.p1, tgt.p1, a),
            y1 = lerp(cur.y1, tgt.y1, a),
            knee = lerp(cur.knee, tgt.knee, a),
            midLift = lerp(cur.midLift, tgt.midLift, a),
            hiBoost = lerp(cur.hiBoost, tgt.hiBoost, a),
            pivot = lerp(cur.pivot, tgt.pivot, a),
            contrastLo = lerp(cur.contrastLo, tgt.contrastLo, a),
            contrastHi = lerp(cur.contrastHi, tgt.contrastHi, a),
            clarityStrength = lerp(cur.clarityStrength, tgt.clarityStrength, a),
            vibranceStrength = lerp(cur.vibranceStrength, tgt.vibranceStrength, a),
            warmHighlight = lerp(cur.warmHighlight, tgt.warmHighlight, a),
            nightWeight = lerp(cur.nightWeight, tgt.nightWeight, a),
            subjectCenterX = lerp(cur.subjectCenterX, tgt.subjectCenterX, a),
            subjectCenterY = lerp(cur.subjectCenterY, tgt.subjectCenterY, a),
            vignetteStrength = lerp(cur.vignetteStrength, tgt.vignetteStrength, a),
            chromaCap = lerp(cur.chromaCap, tgt.chromaCap, a),
            skinProtectionStrength = lerp(cur.skinProtectionStrength, tgt.skinProtectionStrength, a),
            toneK1 = lerp(cur.toneK1, tgt.toneK1, a),
            toneK2 = lerp(cur.toneK2, tgt.toneK2, a),
            toneK3 = lerp(cur.toneK3, tgt.toneK3, a),
            toneK4 = lerp(cur.toneK4, tgt.toneK4, a),
            toneY0 = lerp(cur.toneY0, tgt.toneY0, a),
            toneY1 = lerp(cur.toneY1, tgt.toneY1, a),
            toneY2 = lerp(cur.toneY2, tgt.toneY2, a),
            toneY3 = lerp(cur.toneY3, tgt.toneY3, a),
            toneY4 = lerp(cur.toneY4, tgt.toneY4, a),
            toneS0 = lerp(cur.toneS0, tgt.toneS0, a),
            toneS1 = lerp(cur.toneS1, tgt.toneS1, a),
            toneS2 = lerp(cur.toneS2, tgt.toneS2, a),
            toneS3 = lerp(cur.toneS3, tgt.toneS3, a),
            toneS4 = lerp(cur.toneS4, tgt.toneS4, a),
            toneS5 = lerp(cur.toneS5, tgt.toneS5, a),
            userBrilliance = lerp(cur.userBrilliance, tgt.userBrilliance, ab),
        )
        current = blended
        return blended
    }

    @Synchronized
    fun reset() {
        current = null
        lastStepMs = -1L
    }

    private fun lerp(c: Float, t: Float, alpha: Float): Float =
        ViewportTransformMath.lerp(c, t, alpha)
}
