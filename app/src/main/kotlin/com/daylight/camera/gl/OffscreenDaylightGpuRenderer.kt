package com.daylight.camera.gl

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import com.daylight.colorengine.DaylightShaderSpec
import com.daylight.colorengine.ShaderUniforms
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Reusable offscreen OpenGL ES 3.0 renderer that processes full-resolution (e.g. 12.5 MP)
 * True Color captures on the phone GPU using the exact same single-source-of-truth shader
 * as the live viewfinder ([DaylightShaderSpec.VERTEX_SHADER] + [DaylightShaderSpec.FRAGMENT_SHADER_2D]).
 *
 * Thread-safe via `@Synchronized` and releases its thread-local `EGL14` binding after every shot
 * so any executor worker thread can safely invoke [render].
 *
 * Returns `null` on any EGL/GL failure or when image dimensions exceed `GL_MAX_TEXTURE_SIZE`,
 * allowing callers to fall back silently to CPU `DaylightEngine.processInPlace`.
 */
class OffscreenDaylightGpuRenderer {

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programId: Int = 0
    private var skinFieldTexId: Int = 0
    private var maxTextureSize: Int = 0
    private var initialized: Boolean = false
    private var initFailed: Boolean = false

    private var uTexMatrixLoc = -1
    private var uCropScaleLoc = -1
    private var uCropOffsetLoc = -1
    private var uCameraTexLoc = -1
    private var uSkinFieldTexLoc = -1
    private var uTexelSizeLoc = -1
    private var uWbGainLoc = -1
    private var uToneKnotsKLoc = -1
    private var uToneY03Loc = -1
    private var uToneS03Loc = -1
    private var uToneTailLoc = -1
    private var uClarityStrengthLoc = -1
    private var uVibranceStrengthLoc = -1
    private var uWarmHighlightLoc = -1
    private var uNightWeightLoc = -1
    private var uSubjectCenterLoc = -1
    private var uVignetteStrengthLoc = -1
    private var uChromaCapLoc = -1
    private var uSkinProtectionLoc = -1

    private val identityMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val quadVertices: FloatBuffer = createFloatBuffer(QUAD_POSITIONS)
    private val quadTexCoords: FloatBuffer = createFloatBuffer(QUAD_TEX_COORDS)

    /**
     * Renders [sourceBitmap] (`ARGB_8888`, upright) through `DaylightShaderSpec.FRAGMENT_SHADER_2D`
     * with [uniforms] and the `48×48` R8 [skinField]. Does NOT recycle [sourceBitmap].
     *
     * Returns a freshly allocated upright `ARGB_8888` [Bitmap], or `null` if GPU rendering is
     * unavailable or exceeds hardware limits (caller must fall back to CPU).
     */
    @Synchronized
    fun render(
        sourceBitmap: Bitmap,
        uniforms: ShaderUniforms,
        skinField: ByteArray?,
        skinFieldWidth: Int,
        skinFieldHeight: Int,
    ): Bitmap? {
        if (sourceBitmap.isRecycled) return null
        val width = sourceBitmap.width
        val height = sourceBitmap.height
        if (width <= 0 || height <= 0) return null
        if (initFailed) return null

        var madeCurrent = false
        var inputTexId = 0
        var outputTexId = 0
        var fboId = 0
        return try {
            if (!initialized) {
                if (!initEgl()) {
                    initFailed = true
                    return null
                }
                initialized = true
            }
            if (maxTextureSize > 0 && (width > maxTextureSize || height > maxTextureSize)) {
                Log.w(TAG, "Image ${width}x$height exceeds GL_MAX_TEXTURE_SIZE=$maxTextureSize; falling back to CPU")
                return null
            }

            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                Log.w(TAG, "eglMakeCurrent failed: ${EGL14.eglGetError()}")
                return null
            }
            madeCurrent = true

            // Drain any stale GL error before starting this capture.
            while (GLES30.glGetError() != GLES30.GL_NO_ERROR) {
                // no-op
            }

            inputTexId = uploadBitmapTexture(sourceBitmap)
            if (inputTexId == 0) return null

            val fboPair = createOutputFbo(width, height) ?: return null
            fboId = fboPair.first
            outputTexId = fboPair.second

            uploadSkinField(skinField, skinFieldWidth, skinFieldHeight)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)
            GLES30.glViewport(0, 0, width, height)
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glClearColor(0f, 0f, 0f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

            GLES30.glUseProgram(programId)
            GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, identityMatrix, 0)
            GLES30.glUniform2f(uCropScaleLoc, 1f, 1f)
            GLES30.glUniform2f(uCropOffsetLoc, 0f, 0f)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTexId)
            GLES30.glUniform1i(uCameraTexLoc, 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skinFieldTexId)
            if (uSkinFieldTexLoc != -1) {
                GLES30.glUniform1i(uSkinFieldTexLoc, 1)
            }

            // Fragment uniforms — exact 1:1 contract with DaylightGlRenderer & DaylightShaderSpec
            GLES30.glUniform2f(uTexelSizeLoc, 1f / width.toFloat(), 1f / height.toFloat())
            GLES30.glUniform3f(uWbGainLoc, uniforms.wbGainR, uniforms.wbGainG, uniforms.wbGainB)
            GLES30.glUniform4f(
                uToneKnotsKLoc,
                uniforms.toneK1,
                uniforms.toneK2,
                uniforms.toneK3,
                uniforms.toneK4,
            )
            GLES30.glUniform4f(
                uToneY03Loc,
                uniforms.toneY0,
                uniforms.toneY1,
                uniforms.toneY2,
                uniforms.toneY3,
            )
            GLES30.glUniform4f(
                uToneS03Loc,
                uniforms.toneS0,
                uniforms.toneS1,
                uniforms.toneS2,
                uniforms.toneS3,
            )
            GLES30.glUniform4f(
                uToneTailLoc,
                uniforms.toneY4,
                uniforms.toneS4,
                uniforms.toneS5,
                uniforms.userBrilliance,
            )
            GLES30.glUniform1f(uClarityStrengthLoc, uniforms.clarityStrength)
            GLES30.glUniform1f(uVibranceStrengthLoc, uniforms.vibranceStrength)
            GLES30.glUniform1f(uWarmHighlightLoc, uniforms.warmHighlight)
            GLES30.glUniform1f(uNightWeightLoc, uniforms.nightWeight)
            GLES30.glUniform2f(uSubjectCenterLoc, uniforms.subjectCenterX, uniforms.subjectCenterY)
            GLES30.glUniform1f(uVignetteStrengthLoc, uniforms.vignetteStrength)
            GLES30.glUniform1f(uChromaCapLoc, uniforms.chromaCap)
            GLES30.glUniform1f(uSkinProtectionLoc, uniforms.skinProtectionStrength)

            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quadVertices)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, quadTexCoords)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

            GLES30.glDisableVertexAttribArray(0)
            GLES30.glDisableVertexAttribArray(1)

            val drawErr = GLES30.glGetError()
            if (drawErr != GLES30.GL_NO_ERROR) {
                Log.w(TAG, "glDrawArrays failed with error=$drawErr")
                return null
            }

            val rowBytes = width * 4
            val readBuf = ByteBuffer.allocateDirect(rowBytes * height).order(ByteOrder.nativeOrder())
            GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
            GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, readBuf)

            val readErr = GLES30.glGetError()
            if (readErr != GLES30.GL_NO_ERROR) {
                Log.w(TAG, "glReadPixels failed with error=$readErr")
                return null
            }

            flipRowsInPlace(readBuf, rowBytes, height)
            readBuf.position(0)

            val outBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            outBitmap.copyPixelsFromBuffer(readBuf)
            outBitmap
        } catch (t: Throwable) {
            Log.w(TAG, "Offscreen GPU True Color render failed; falling back to CPU", t)
            null
        } finally {
            if (madeCurrent) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                if (fboId != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
                if (outputTexId != 0) GLES30.glDeleteTextures(1, intArrayOf(outputTexId), 0)
                if (inputTexId != 0) GLES30.glDeleteTextures(1, intArrayOf(inputTexId), 0)
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
        }
    }

    @Synchronized
    fun release() {
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                if (skinFieldTexId != 0) {
                    GLES30.glDeleteTextures(1, intArrayOf(skinFieldTexId), 0)
                    skinFieldTexId = 0
                }
                if (programId != 0) {
                    GLES30.glDeleteProgram(programId)
                    programId = 0
                }
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
                if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                }
                if (eglContext !== EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                }
                EGL14.eglTerminate(eglDisplay)
            }
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
        initialized = false
        initFailed = false
    }

    private fun initEgl(): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display === EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT or EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0 ||
            configs[0] == null
        ) {
            EGL14.eglTerminate(display)
            return false
        }

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (context === EGL14.EGL_NO_CONTEXT) {
            EGL14.eglTerminate(display)
            return false
        }

        val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], pbufferAttribs, 0)
        if (surface === EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            return false
        }

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            return false
        }

        val maxTex = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        maxTextureSize = maxTex[0]

        val prog = compileAndLinkProgram(
            vertexSource = DaylightShaderSpec.VERTEX_SHADER,
            fragmentSource = DaylightShaderSpec.FRAGMENT_SHADER_2D,
        )
        if (prog == 0) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            return false
        }

        resolveUniformLocations(prog)
        skinFieldTexId = createSkinFieldTexture()

        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        eglDisplay = display
        eglContext = context
        eglSurface = surface
        programId = prog
        return true
    }

    private fun uploadBitmapTexture(bitmap: Bitmap): Int {
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val texId = textures[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        val err = GLES30.glGetError()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        if (err != GLES30.GL_NO_ERROR) {
            GLES30.glDeleteTextures(1, intArrayOf(texId), 0)
            Log.w(TAG, "GLUtils.texImage2D failed with error=$err")
            return 0
        }
        return texId
    }

    private fun createOutputFbo(width: Int, height: Int): Pair<Int, Int>? {
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val outTex = textures[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, outTex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA8,
            width,
            height,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            null,
        )

        val fbos = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        val fbo = fbos[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D,
            outTex,
            0,
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.w(TAG, "Framebuffer incomplete: status=$status")
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(outTex), 0)
            return null
        }
        return fbo to outTex
    }

    private fun createSkinFieldTexture(): Int {
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val texId = textures[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val dummy = ByteBuffer.allocateDirect(1).apply {
            put(0.toByte())
            flip()
        }
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            1,
            1,
            0,
            GLES30.GL_RED,
            GLES30.GL_UNSIGNED_BYTE,
            dummy,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun uploadSkinField(skinField: ByteArray?, width: Int, height: Int) {
        if (skinFieldTexId == 0) return
        val valid = skinField != null && width > 0 && height > 0 && skinField.size >= width * height
        val uploadW = if (valid) width else 1
        val uploadH = if (valid) height else 1
        val byteCount = uploadW * uploadH
        val buf = ByteBuffer.allocateDirect(byteCount)
        if (valid && skinField != null) {
            buf.put(skinField, 0, byteCount)
        } else {
            buf.put(0.toByte())
        }
        buf.flip()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skinFieldTexId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            uploadW,
            uploadH,
            0,
            GLES30.GL_RED,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
    }

    private fun resolveUniformLocations(program: Int) {
        uTexMatrixLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_TEX_MATRIX)
        uCropScaleLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CROP_SCALE)
        uCropOffsetLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CROP_OFFSET)
        uCameraTexLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CAMERA_TEX)
        uSkinFieldTexLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_SKIN_FIELD_TEX)
        uTexelSizeLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_TEXEL_SIZE)
        uWbGainLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_WB_GAIN)
        uToneKnotsKLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_TONE_KNOTS_K)
        uToneY03Loc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_TONE_Y03)
        uToneS03Loc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_TONE_S03)
        uToneTailLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_TONE_TAIL)
        uClarityStrengthLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CLARITY_STRENGTH)
        uVibranceStrengthLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_VIBRANCE_STRENGTH)
        uWarmHighlightLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_WARM_HIGHLIGHT)
        uNightWeightLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_NIGHT_WEIGHT)
        uSubjectCenterLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_SUBJECT_CENTER)
        uVignetteStrengthLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_VIGNETTE_STRENGTH)
        uChromaCapLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CHROMA_CAP)
        uSkinProtectionLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_SKIN_PROTECTION)
    }

    private fun compileAndLinkProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        if (vs == 0) return 0
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        if (fs == 0) {
            GLES30.glDeleteShader(vs)
            return 0
        }
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            Log.e(TAG, "GLSL link error: ${GLES30.glGetProgramInfoLog(program)}")
            GLES30.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "GLSL compile error (type=$type): ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun flipRowsInPlace(buffer: ByteBuffer, rowBytes: Int, height: Int) {
        val topRow = ByteArray(rowBytes)
        val botRow = ByteArray(rowBytes)
        val half = height / 2
        for (y in 0 until half) {
            val topOff = y * rowBytes
            val botOff = (height - 1 - y) * rowBytes
            buffer.position(topOff)
            buffer.get(topRow)
            buffer.position(botOff)
            buffer.get(botRow)
            buffer.position(topOff)
            buffer.put(botRow)
            buffer.position(botOff)
            buffer.put(topRow)
        }
    }

    private fun createFloatBuffer(data: FloatArray): FloatBuffer {
        return ByteBuffer
            .allocateDirect(data.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
    }

    companion object {
        private const val TAG = "OffscreenDaylightGpu"
        private const val EGL_OPENGL_ES3_BIT_KHR = 0x0040

        private val QUAD_POSITIONS = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        )

        // Matched to DaylightShaderSpec.VERTEX_SHADER vScreenUv (aPosition.y = +1 -> top row v = 0)
        private val QUAD_TEX_COORDS = floatArrayOf(
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f,
        )
    }
}
