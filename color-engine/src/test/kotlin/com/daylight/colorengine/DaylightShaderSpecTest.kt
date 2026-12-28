package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DaylightShaderSpecTest {

    @Test
    fun `vertex and fragment shaders are strictly valid GLSL ES 300 es headers with required uniforms`() {
        assertTrue(DaylightShaderSpec.VERTEX_SHADER.startsWith("#version 300 es"), "Vertex shader must start with #version 300 es")
        assertTrue(DaylightShaderSpec.FRAGMENT_SHADER.startsWith("#version 300 es"), "Fragment shader must start with #version 300 es")
        assertTrue(
            DaylightShaderSpec.FRAGMENT_SHADER.contains("#extension GL_OES_EGL_image_external_essl3 : require"),
            "External OES fragment shader must require GL_OES_EGL_image_external_essl3",
        )
        assertTrue(DaylightShaderSpec.FRAGMENT_SHADER.contains("samplerExternalOES ${DaylightShaderSpec.UNIFORM_CAMERA_TEX}"))
        assertTrue(DaylightShaderSpec.FRAGMENT_SHADER_2D.contains("sampler2D ${DaylightShaderSpec.UNIFORM_CAMERA_TEX}"))
        assertFalse(DaylightShaderSpec.FRAGMENT_SHADER_2D.contains("samplerExternalOES"))

        for (uniformName in DaylightShaderSpec.ALL_FRAGMENT_UNIFORMS) {
            assertTrue(
                DaylightShaderSpec.FRAGMENT_SHADER.contains(uniformName),
                "Missing declared fragment uniform '$uniformName'",
            )
        }
        assertTrue(DaylightShaderSpec.VERTEX_SHADER.contains(DaylightShaderSpec.UNIFORM_TEX_MATRIX))
        assertTrue(DaylightShaderSpec.VERTEX_SHADER.contains(DaylightShaderSpec.UNIFORM_CROP_SCALE))
        assertTrue(DaylightShaderSpec.VERTEX_SHADER.contains(DaylightShaderSpec.UNIFORM_CROP_OFFSET))
        assertTrue(DaylightShaderSpec.VERTEX_SHADER.contains("vSkinUv"))
        assertTrue(DaylightShaderSpec.FRAGMENT_SHADER.contains("uniform sampler2D ${DaylightShaderSpec.UNIFORM_SKIN_FIELD_TEX}"))
    }

    @Test
    fun `fragment shader contains zero mediump float precision or unsafe integer literals`() {
        assertTrue(DaylightShaderSpec.FRAGMENT_SHADER.contains("precision highp float;"))
        assertFalse(DaylightShaderSpec.FRAGMENT_SHADER.contains("precision mediump float;"))
        // Guards against undefined atan(0,0) and negative base in pow
        assertTrue(DaylightShaderSpec.FRAGMENT_SHADER.contains("cIn > 1e-6 ? mod(atan(bIn, aIn)"))
        assertTrue(DaylightShaderSpec.FRAGMENT_SHADER.contains("signedCbrt("))
    }

    @Test
    fun `analyzePreviewFrame populates exact ShaderUniforms spline arrays, 48x48 skinField R8 bytes, and live guidance signals`() {
        // 1. Bright centered portrait proxy
        val w = 160
        val h = 120
        val portraitPx = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val nx = x / w.toFloat()
            val ny = y / h.toFloat()
            if (nx in 0.36f..0.64f && ny in 0.24f..0.62f) {
                (0xFF shl 24) or (180 shl 16) or (138 shl 8) or 124
            } else {
                (0xFF shl 24) or (105 shl 16) or (112 shl 8) or 98
            }
        }
        val preview = DaylightEngine.analyzePreviewFrame(
            proxyImage = RgbImage(w, h, portraitPx),
            config = DaylightConfig(Look.TRUE_BRIGHT, brilliance = 0.25f),
        )
        assertTrue(preview.subjectX in 0.30f..0.70f, "Expected centered subjectX, got ${preview.subjectX}")
        assertTrue(preview.subjectY in 0.20f..0.68f, "Expected upper-mid subjectY, got ${preview.subjectY}")
        assertTrue(preview.subjectConfidence >= 0.35f, "Expected strong subjectConfidence, got ${preview.subjectConfidence}")
        assertFalse(preview.isLowLight)

        assertEquals(48, preview.skinFieldWidth)
        assertEquals(48, preview.skinFieldHeight)
        assertEquals(48 * 48, preview.skinField.size)
        val centerIdx = 24 * 48 + 24
        val cornerIdx = 0
        assertTrue((preview.skinField[centerIdx].toInt() and 0xFF) > (preview.skinField[cornerIdx].toInt() and 0xFF))

        val u = preview.uniforms
        assertEquals(4, u.toneKnotsKArray().size)
        assertEquals(4, u.toneKnotsY0To3Array().size)
        assertEquals(4, u.toneSlopes0To3Array().size)
        assertEquals(4, u.toneTailArray().size)
        assertEquals(0.25f, u.userBrilliance, 1e-5f)
        assertEquals(0.25f, u.toneTailArray()[3], 1e-5f)

        // 2. Dark night frame triggers isLowLight
        val nightPx = IntArray(w * h) { (0xFF shl 24) or (18 shl 16) or (20 shl 8) or 28 }
        val nightPreview = DaylightEngine.analyzePreviewFrame(RgbImage(w, h, nightPx))
        assertTrue(nightPreview.isLowLight, "Expected isLowLight=true on dark frame (meanLuma=${nightPreview.meanLuma})")
    }
}
