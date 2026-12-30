package com.daylight.camera.gl

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import androidx.core.util.Consumer
import com.daylight.colorengine.DaylightShaderSpec
import com.daylight.colorengine.ShaderUniforms
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor

/**
 * Real-time CameraX 1.4 [CameraEffect] targeting [CameraEffect.VIDEO_CAPTURE].
 * Executes the exact single-source-of-truth [DaylightShaderSpec.FRAGMENT_SHADER] on every
 * recorded MP4 video frame using live scene uniforms + 48x48 spatial skin-field protection,
 * so saved videos receive the same ClickPro color science, Look, Brilliance, black anchor,
 * vibrance, micro-clarity, and skin protection as the live viewfinder and Photo mode.
 */
class DaylightVideoEffect(
    private val uniformSmoother: UniformSmoother,
) {
    private val glThread = HandlerThread("clickpro-video-gl").apply { start() }
    private val glHandler = Handler(glThread.looper)
    private val glExecutor = Executor { runnable -> glHandler.post(runnable) }

    private val skinLock = Any()
    private var pendingSkinBytes: ByteArray = ByteArray(DEFAULT_SKIN_DIM * DEFAULT_SKIN_DIM)
    private var pendingSkinWidth: Int = DEFAULT_SKIN_DIM
    private var pendingSkinHeight: Int = DEFAULT_SKIN_DIM
    private var skinDirty: Boolean = false
    private var skinTexAllocatedWidth: Int = 0
    private var skinTexAllocatedHeight: Int = 0
    private var skinUploadBuffer: ByteBuffer = ByteBuffer.allocateDirect(DEFAULT_SKIN_DIM * DEFAULT_SKIN_DIM)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programId: Int = 0
    private var oesTextureId: Int = 0
    private var skinFieldTexId: Int = 0

    // Uniform locations
    private var uTexMatrixLoc: Int = -1
    private var uCropScaleLoc: Int = -1
    private var uCropOffsetLoc: Int = -1
    private var uCameraTexLoc: Int = -1
    private var uSkinFieldTexLoc: Int = -1
    private var uTexelSizeLoc: Int = -1
    private var uWbGainLoc: Int = -1
    private var uToneKnotsKLoc: Int = -1
    private var uToneY03Loc: Int = -1
    private var uToneS03Loc: Int = -1
    private var uToneTailLoc: Int = -1
    private var uClarityStrengthLoc: Int = -1
    private var uVibranceStrengthLoc: Int = -1
    private var uWarmHighlightLoc: Int = -1
    private var uNightWeightLoc: Int = -1
    private var uSubjectCenterLoc: Int = -1
    private var uVignetteStrengthLoc: Int = -1
    private var uChromaCapLoc: Int = -1
    private var uSkinProtectionLoc: Int = -1

    private val quadVertices: FloatBuffer = createFloatBuffer(QUAD_POSITIONS)
    private val quadTexCoords: FloatBuffer = createFloatBuffer(QUAD_TEX_COORDS)
    private val rawMatrix = FloatArray(16)
    private val outMatrix = FloatArray(16)

    private val outputSurfaces = LinkedHashMap<SurfaceOutput, EGLSurface>()
    private var released = false

    val cameraEffect: CameraEffect = object : CameraEffect(
        VIDEO_CAPTURE,
        glExecutor,
        VideoSurfaceProcessor(),
        Consumer { err -> Log.w(TAG, "DaylightVideoEffect error", err) },
    ) {}

    fun updateTargetUniforms(uniforms: ShaderUniforms) {
        uniformSmoother.setTarget(uniforms)
    }

    fun updateBrillianceImmediate(brilliance: Float) {
        uniformSmoother.setUserBrillianceImmediate(brilliance)
    }

    fun updateSkinField(bytes: ByteArray, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val expected = width * height
        if (bytes.size < expected) return
        synchronized(skinLock) {
            if (pendingSkinBytes.size < expected) {
                pendingSkinBytes = ByteArray(expected)
            }
            System.arraycopy(bytes, 0, pendingSkinBytes, 0, expected)
            pendingSkinWidth = width
            pendingSkinHeight = height
            skinDirty = true
        }
    }

    fun release() {
        glExecutor.execute {
            released = true
            releaseAllOutputs()
            if (oesTextureId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                oesTextureId = 0
            }
            if (skinFieldTexId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(skinFieldTexId), 0)
                skinFieldTexId = 0
            }
            if (programId != 0) {
                GLES30.glDeleteProgram(programId)
                programId = 0
            }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
                    pbufferSurface = EGL14.EGL_NO_SURFACE
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                    eglContext = EGL14.EGL_NO_CONTEXT
                }
                EGL14.eglTerminate(eglDisplay)
                eglDisplay = EGL14.EGL_NO_DISPLAY
            }
            glThread.quitSafely()
        }
    }

    private inner class VideoSurfaceProcessor : SurfaceProcessor {
        override fun onInputSurface(request: SurfaceRequest) {
            if (released) {
                request.willNotProvideSurface()
                return
            }
            ensureGlInitialized()
            val surfaceTexture = SurfaceTexture(oesTextureId)
            surfaceTexture.setDefaultBufferSize(request.resolution.width, request.resolution.height)
            val surface = Surface(surfaceTexture)
            surfaceTexture.setOnFrameAvailableListener({ st ->
                if (released) return@setOnFrameAvailableListener
                renderFrameToOutputs(st, request.resolution.width, request.resolution.height)
            }, glHandler)
            request.provideSurface(surface, glExecutor) {
                surfaceTexture.setOnFrameAvailableListener(null)
                surfaceTexture.release()
                surface.release()
            }
        }

        override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
            if (released) {
                surfaceOutput.close()
                return
            }
            ensureGlInitialized()
            val surface = surfaceOutput.getSurface(glExecutor) {
                val eglSurf = outputSurfaces.remove(surfaceOutput)
                if (eglSurf != null && eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurf)
                }
                surfaceOutput.close()
            }
            val attribList = intArrayOf(EGL14.EGL_NONE)
            val eglSurf = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, attribList, 0)
            if (eglSurf != null && eglSurf != EGL14.EGL_NO_SURFACE) {
                outputSurfaces[surfaceOutput] = eglSurf
            } else {
                Log.w(TAG, "Failed to create EGL window surface for video output")
                surfaceOutput.close()
            }
        }
    }

    private fun ensureGlInitialized() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && programId != 0) return

        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGLExt.EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)
        eglConfig = configs[0]

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)

        val pbAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        pbufferSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, pbAttribs, 0)
        EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)

        programId = compileAndLink(DaylightShaderSpec.VERTEX_SHADER, DaylightShaderSpec.FRAGMENT_SHADER)
        if (programId != 0) {
            resolveUniforms(programId)
        }
        oesTextureId = createExternalOesTexture()
        skinFieldTexId = createSkinFieldTexture()
    }

    private fun renderFrameToOutputs(st: SurfaceTexture, bufW: Int, bufH: Int) {
        if (programId == 0 || outputSurfaces.isEmpty()) {
            runCatching { st.updateTexImage() }
            return
        }
        runCatching {
            st.updateTexImage()
            st.getTransformMatrix(rawMatrix)
        }.onFailure { return }

        val timestampNs = st.timestamp
        uploadPendingSkinFieldIfDirty()
        val uniforms = uniformSmoother.step(SystemClock.elapsedRealtime())

        for ((surfaceOutput, eglSurf) in outputSurfaces) {
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurf, eglSurf, eglContext)) continue
            val outSize = surfaceOutput.size
            GLES30.glViewport(0, 0, outSize.width, outSize.height)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

            surfaceOutput.updateTransformMatrix(outMatrix, rawMatrix)

            GLES30.glUseProgram(programId)
            GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, outMatrix, 0)
            GLES30.glUniform2f(uCropScaleLoc, 1f, 1f)
            GLES30.glUniform2f(uCropOffsetLoc, 0f, 0f)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES30.glUniform1i(uCameraTexLoc, 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skinFieldTexId)
            if (uSkinFieldTexLoc != -1) {
                GLES30.glUniform1i(uSkinFieldTexLoc, 1)
            }

            GLES30.glUniform2f(uTexelSizeLoc, 1f / bufW.coerceAtLeast(1), 1f / bufH.coerceAtLeast(1))
            GLES30.glUniform3f(uWbGainLoc, uniforms.wbGainR, uniforms.wbGainG, uniforms.wbGainB)
            GLES30.glUniform4f(uToneKnotsKLoc, uniforms.toneK1, uniforms.toneK2, uniforms.toneK3, uniforms.toneK4)
            GLES30.glUniform4f(uToneY03Loc, uniforms.toneY0, uniforms.toneY1, uniforms.toneY2, uniforms.toneY3)
            GLES30.glUniform4f(uToneS03Loc, uniforms.toneS0, uniforms.toneS1, uniforms.toneS2, uniforms.toneS3)
            GLES30.glUniform4f(uToneTailLoc, uniforms.toneY4, uniforms.toneS4, uniforms.toneS5, uniforms.userBrilliance)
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

            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurf, timestampNs)
            EGL14.eglSwapBuffers(eglDisplay, eglSurf)
        }
    }

    private fun releaseAllOutputs() {
        for ((so, eglSurf) in outputSurfaces) {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglDestroySurface(eglDisplay, eglSurf)
            }
            so.close()
        }
        outputSurfaces.clear()
    }

    private fun uploadPendingSkinFieldIfDirty() {
        if (skinFieldTexId == 0) return
        val w: Int
        val h: Int
        synchronized(skinLock) {
            if (!skinDirty) return
            w = pendingSkinWidth
            h = pendingSkinHeight
            val count = w * h
            if (skinUploadBuffer.capacity() < count) {
                skinUploadBuffer = ByteBuffer.allocateDirect(count)
            }
            skinUploadBuffer.clear()
            skinUploadBuffer.put(pendingSkinBytes, 0, count)
            skinUploadBuffer.flip()
            skinDirty = false
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skinFieldTexId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        if (w == skinTexAllocatedWidth && h == skinTexAllocatedHeight) {
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, skinUploadBuffer)
        } else {
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, w, h, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, skinUploadBuffer)
            skinTexAllocatedWidth = w
            skinTexAllocatedHeight = h
        }
    }

    private fun resolveUniforms(program: Int) {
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

    private fun compileAndLink(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSource)
        if (vs == 0) return 0
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSource)
        if (fs == 0) {
            GLES30.glDeleteShader(vs)
            return 0
        }
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linkStatus, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            Log.e(TAG, "Video shader link failed: ${GLES30.glGetProgramInfoLog(prog)}")
            GLES30.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Video shader compile failed: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun createExternalOesTexture(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun createSkinFieldTexture(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun createFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(data)
            position(0)
        }

    companion object {
        private const val TAG = "DaylightVideoEffect"
        private const val DEFAULT_SKIN_DIM = 48
        private val QUAD_POSITIONS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        private val QUAD_TEX_COORDS = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    }
}
