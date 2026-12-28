package com.daylight.camera

import com.daylight.colorengine.DaylightShaderSpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies 1:1 shader uniform binding contract between `:color-engine`'s [DaylightShaderSpec]
 * and `:app`'s [DaylightGlRenderer] (including `uSkinFieldTex` on `GL_TEXTURE1`), plus static
 * OpenGL ES 3.0 shader source integrity.
 */
class ShaderUniformBindingTest {

    @Test
    fun `gl renderer resolves and binds every single uniform declared in DaylightShaderSpec`() {
        val rendererFile = resolveAppFile("src/main/kotlin/com/daylight/camera/gl/DaylightGlRenderer.kt")
        assertTrue("DaylightGlRenderer.kt must exist", rendererFile.exists())
        val source = rendererFile.readText()

        val allExpectedUniforms = buildList {
            add(DaylightShaderSpec.UNIFORM_TEX_MATRIX)
            add(DaylightShaderSpec.UNIFORM_CROP_SCALE)
            add(DaylightShaderSpec.UNIFORM_CROP_OFFSET)
            addAll(DaylightShaderSpec.ALL_FRAGMENT_UNIFORMS)
        }

        val uniformNameToConst = mapOf(
            DaylightShaderSpec.UNIFORM_TEX_MATRIX to "UNIFORM_TEX_MATRIX",
            DaylightShaderSpec.UNIFORM_CROP_SCALE to "UNIFORM_CROP_SCALE",
            DaylightShaderSpec.UNIFORM_CROP_OFFSET to "UNIFORM_CROP_OFFSET",
            DaylightShaderSpec.UNIFORM_CAMERA_TEX to "UNIFORM_CAMERA_TEX",
            DaylightShaderSpec.UNIFORM_SKIN_FIELD_TEX to "UNIFORM_SKIN_FIELD_TEX",
            DaylightShaderSpec.UNIFORM_TEXEL_SIZE to "UNIFORM_TEXEL_SIZE",
            DaylightShaderSpec.UNIFORM_WB_GAIN to "UNIFORM_WB_GAIN",
            DaylightShaderSpec.UNIFORM_TONE_KNOTS_K to "UNIFORM_TONE_KNOTS_K",
            DaylightShaderSpec.UNIFORM_TONE_Y03 to "UNIFORM_TONE_Y03",
            DaylightShaderSpec.UNIFORM_TONE_S03 to "UNIFORM_TONE_S03",
            DaylightShaderSpec.UNIFORM_TONE_TAIL to "UNIFORM_TONE_TAIL",
            DaylightShaderSpec.UNIFORM_CLARITY_STRENGTH to "UNIFORM_CLARITY_STRENGTH",
            DaylightShaderSpec.UNIFORM_VIBRANCE_STRENGTH to "UNIFORM_VIBRANCE_STRENGTH",
            DaylightShaderSpec.UNIFORM_WARM_HIGHLIGHT to "UNIFORM_WARM_HIGHLIGHT",
            DaylightShaderSpec.UNIFORM_NIGHT_WEIGHT to "UNIFORM_NIGHT_WEIGHT",
            DaylightShaderSpec.UNIFORM_SUBJECT_CENTER to "UNIFORM_SUBJECT_CENTER",
            DaylightShaderSpec.UNIFORM_VIGNETTE_STRENGTH to "UNIFORM_VIGNETTE_STRENGTH",
            DaylightShaderSpec.UNIFORM_CHROMA_CAP to "UNIFORM_CHROMA_CAP",
            DaylightShaderSpec.UNIFORM_SKIN_PROTECTION to "UNIFORM_SKIN_PROTECTION",
        )

        val missing = mutableListOf<String>()
        for (uniform in allExpectedUniforms) {
            val constName = uniformNameToConst[uniform]
            val referencesConst = constName != null && source.contains("DaylightShaderSpec.$constName")
            val referencesLiteral = source.contains("\"$uniform\"")
            if (!referencesConst && !referencesLiteral) {
                missing += uniform
            }
        }

        assertTrue(
            "DaylightGlRenderer is missing bindings for shader uniforms: $missing",
            missing.isEmpty(),
        )
        assertTrue("Renderer must bind GL_TEXTURE1 for uSkinFieldTex", source.contains("GL_TEXTURE1"))
        assertTrue("Renderer must upload R8 format for uSkinFieldTex", source.contains("GL_R8"))
        assertTrue("Renderer must set GL_UNPACK_ALIGNMENT = 1 for R8 rows", source.contains("GL_UNPACK_ALIGNMENT"))
    }

    @Test
    fun `es 3_0 shader sources declare valid headers external OES extension and balanced braces`() {
        val vert = DaylightShaderSpec.VERTEX_SHADER
        val frag = DaylightShaderSpec.FRAGMENT_SHADER

        assertTrue(vert.startsWith("#version 300 es"))
        assertTrue(frag.startsWith("#version 300 es"))
        assertTrue(frag.contains("#extension GL_OES_EGL_image_external_essl3 : require"))
        assertTrue(frag.contains("samplerExternalOES"))
        assertTrue(frag.contains("uSkinFieldTex"))
        assertTrue(frag.contains("signedCbrt"))

        DaylightShaderSpec.ALL_FRAGMENT_UNIFORMS.forEach { uniform ->
            assertTrue("Fragment shader missing uniform $uniform", frag.contains(uniform))
        }

        assertTrue(vert.count { it == '{' } == vert.count { it == '}' })
        assertTrue(frag.count { it == '{' } == frag.count { it == '}' })
        assertFalse("Fragment shader must not contain NaN literals", frag.contains("NaN"))
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val fromRoot = File("app", relativePath)
        if (fromRoot.exists()) return fromRoot
        return direct
    }
}
