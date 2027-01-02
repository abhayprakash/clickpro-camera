package com.daylight.colorengine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GpuTrueColorPlanTest {

    private fun makeColorGradient(w: Int = 240, h: Int = 180): RgbImage {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val r = ((x * 220) / w + 20).coerceIn(0, 255)
                val g = ((y * 190) / h + 30).coerceIn(0, 255)
                val b = (((w - x) * 160) / w + 40).coerceIn(0, 255)
                px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return RgbImage(w, h, px)
    }

    private fun makeMonochromeGradient(w: Int = 240, h: Int = 180): RgbImage {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = (((x + y) * 200) / (w + h) + 25).coerceIn(0, 255)
                px[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return RgbImage(w, h, px)
    }

    @Test
    fun colorImageProducesValidGpuPlanAndMatchesCpuUniforms() {
        val img = makeColorGradient()
        val cfg = DaylightConfig(enable57Rules = true, applyAutoCompositionCrop = false)
        val plan = DaylightEngine.prepareTrueColorGpuPlan(img, cfg)

        assertFalse(plan.needsCpuFallback, "Expected GPU plan for clean color image, got fallback=${plan.fallbackReason}")
        val uniforms = assertNotNull(plan.uniforms)
        val skinBytes = assertNotNull(plan.skinField)
        assertTrue(plan.skinFieldWidth > 0 && plan.skinFieldHeight > 0)
        assertEquals(plan.skinFieldWidth * plan.skinFieldHeight, skinBytes.size)
        assertNotNull(plan.report)

        val cpu = DaylightEngine.process(img, cfg)
        assertEquals(cpu.uniforms.wbGainR, uniforms.wbGainR, 1e-4f)
        assertEquals(cpu.uniforms.wbGainG, uniforms.wbGainG, 1e-4f)
        assertEquals(cpu.uniforms.wbGainB, uniforms.wbGainB, 1e-4f)
        assertEquals(cpu.uniforms.toneY0, uniforms.toneY0, 1e-4f)
        assertEquals(cpu.uniforms.toneY4, uniforms.toneY4, 1e-4f)
        assertEquals(cpu.uniforms.clarityStrength, uniforms.clarityStrength, 1e-4f)
        assertEquals(cpu.uniforms.vibranceStrength, uniforms.vibranceStrength, 1e-4f)
    }

    @Test
    fun monochromeImageFallsBackToCpu() {
        val img = makeMonochromeGradient()
        val plan = DaylightEngine.prepareTrueColorGpuPlan(img, DaylightConfig(enable57Rules = true))
        assertTrue(plan.needsCpuFallback)
        assertEquals("monochrome", plan.fallbackReason)
    }

    @Test
    fun aiRecipeFallsBackToCpu() {
        val img = makeColorGradient()
        val cfg = DaylightConfig(enable57Rules = true, aiRecipe = AiPhotoRecipe(summary = "test"))
        val plan = DaylightEngine.prepareTrueColorGpuPlan(img, cfg)
        assertTrue(plan.needsCpuFallback)
        assertEquals("ai_recipe", plan.fallbackReason)
    }
}
