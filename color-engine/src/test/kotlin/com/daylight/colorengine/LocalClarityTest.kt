package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.assertTrue

class LocalClarityTest {

    @Test
    fun `2-scale bilateral clarity keeps halo overshoot strictly under 2 percent across sharp high-contrast step edges`() {
        val w = 160
        val h = 120
        val n = w * h
        val lLow = 0.26f
        val lHigh = 0.76f
        val stepHeight = lHigh - lLow

        val lBase = FloatArray(n) { idx ->
            val x = idx % w
            if (x < w / 2) lLow else lHigh
        }
        val skinZero = FloatArray(n)

        // Test even at Crisp Look's maximum clarity strength (0.36)
        val clarified = LocalClarity.applyClarity(
            width = w,
            height = h,
            lBase = lBase,
            lToneMapped = lBase,
            skinWeights = skinZero,
            strength = LookParams.CRISP.clarityStrength,
        )

        var maxDarkUndershoot = 0f
        var maxBrightOvershoot = 0f
        for (y in 8 until (h - 8)) {
            for (x in 8 until (w - 8)) {
                val v = clarified[y * w + x]
                if (x < w / 2) {
                    val undershoot = (lLow - v).coerceAtLeast(0f)
                    if (undershoot > maxDarkUndershoot) maxDarkUndershoot = undershoot
                } else {
                    val overshoot = (v - lHigh).coerceAtLeast(0f)
                    if (overshoot > maxBrightOvershoot) maxBrightOvershoot = overshoot
                }
            }
        }

        val darkHaloPct = (maxDarkUndershoot / stepHeight) * 100f
        val brightHaloPct = (maxBrightOvershoot / stepHeight) * 100f

        assertTrue(
            darkHaloPct <= 2.0f,
            "Dark-side halo undershoot ${darkHaloPct}% exceeded 2.0% threshold",
        )
        assertTrue(
            brightHaloPct <= 2.0f,
            "Bright-side halo overshoot ${brightHaloPct}% exceeded 2.0% threshold",
        )
    }

    @Test
    fun `clarity boosts midtone micro-texture contrast and attenuates inside skin mask by ~62 percent`() {
        val w = 128
        val h = 128
        val n = w * h
        val lBase = FloatArray(n) { idx ->
            val x = idx % w
            val y = idx / w
            0.52f + 0.032f * sin(2.0 * PI * x / 10.0).toFloat() * sin(2.0 * PI * y / 10.0).toFloat()
        }

        val noSkinOut = LocalClarity.applyClarity(w, h, lBase, lBase, FloatArray(n) { 0f }, strength = 0.28f)
        val fullSkinOut = LocalClarity.applyClarity(w, h, lBase, lBase, FloatArray(n) { 1f }, strength = 0.28f)

        val rmsIn = rmsAroundMean(lBase, w, h)
        val rmsNoSkin = rmsAroundMean(noSkinOut, w, h)
        val rmsSkin = rmsAroundMean(fullSkinOut, w, h)

        val gainNoSkin = rmsNoSkin - rmsIn
        val gainSkin = rmsSkin - rmsIn

        assertTrue(rmsNoSkin >= rmsIn * 1.15f, "Expected >= +15% micro-texture RMS boost, got ${rmsNoSkin / rmsIn}x")
        assertTrue(
            gainSkin <= gainNoSkin * 0.42f,
            "Expected >= 58% clarity attenuation on skin: skinGain=$gainSkin vs nonSkinGain=$gainNoSkin",
        )
    }

    private fun rmsAroundMean(arr: FloatArray, w: Int, h: Int): Float {
        var sum = 0.0
        var cnt = 0
        for (y in 16 until (h - 16)) {
            for (x in 16 until (w - 16)) {
                sum += arr[y * w + x]
                cnt++
            }
        }
        val mean = sum / cnt
        var sq = 0.0
        for (y in 16 until (h - 16)) {
            for (x in 16 until (w - 16)) {
                val d = arr[y * w + x] - mean
                sq += d * d
            }
        }
        return sqrt(sq / cnt).toFloat()
    }
}
