package com.daylight.camera.gl

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import com.daylight.colorengine.DaylightShaderSpec
import com.daylight.colorengine.ShaderUniforms
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Real-time OpenGL ES 3.0 viewfinder renderer executing [DaylightShaderSpec.FRAGMENT_SHADER]
 * directly on CameraX's external OES preview stream (unit 0) + 48x48 R8 spatial skin-field
 * texture (unit 1) so the viewfinder matches Kotlin's capture pipeline 1:1.
 */
class DaylightGlRenderer(
    private val requestRenderCallback: () -> Unit,
) : GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {

    private val uniformSmoother = UniformSmoother()
    private val frameAvailable = AtomicBoolean(false)
    private val lock = Any()

    private val texMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val quadVertices: FloatBuffer = createFloatBuffer(QUAD_POSITIONS)
    private val quadTexCoords: FloatBuffer = createFloatBuffer(QUAD_TEX_COORDS)

    private var programId: Int = 0
    private var oesTextureId: Int = 0
    private var skinFieldTexId: Int = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var activeSurface: Surface? = null
    private var pendingRequest: SurfaceRequest? = null
    private var pendingExecutor: Executor? = null

    private var viewWidth: Int = 0
    private var viewHeight: Int = 0
    private var bufferWidth: Int = 1080
    private var bufferHeight: Int = 1440

    // Reusable 48x48 spatial skin-field staging buffer (zero allocation churn per frame).
    private var pendingSkinBytes: ByteArray = ByteArray(DEFAULT_SKIN_FIELD_DIM * DEFAULT_SKIN_FIELD_DIM)
    private var pendingSkinWidth: Int = DEFAULT_SKIN_FIELD_DIM
    private var pendingSkinHeight: Int = DEFAULT_SKIN_FIELD_DIM
    private var skinDirty: Boolean = false
    private var skinTexAllocatedWidth: Int = 0
    private var skinTexAllocatedHeight: Int = 0
    private var skinUploadBuffer: ByteBuffer = ByteBuffer.allocateDirect(
        DEFAULT_SKIN_FIELD_DIM * DEFAULT_SKIN_FIELD_DIM,
    )

    // Vertex uniform locations
    private var uTexMatrixLoc: Int = -1
    private var uCropScaleLoc: Int = -1
    private var uCropOffsetLoc: Int = -1

    // Fragment uniform locations (1:1 with DaylightShaderSpec.ALL_FRAGMENT_UNIFORMS)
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

    /**
     * Bridges CameraX [Preview.SurfaceProvider] directly into this renderer's external OES texture.
     */
    fun createSurfaceProvider(callbackExecutor: Executor): Preview.SurfaceProvider {
        return Preview.SurfaceProvider { request ->
            val st = synchronized(lock) {
                surfaceTexture ?: run {
                    pendingRequest?.willNotProvideSurface()
                    pendingRequest = request
                    pendingExecutor = callbackExecutor
                    return@SurfaceProvider
                }
            }
            attachSurfaceRequest(st, request, callbackExecutor)
        }
    }

    fun updateTargetUniforms(uniforms: ShaderUniforms) {
        uniformSmoother.setTarget(uniforms)
        requestRenderCallback()
    }

    /**
     * Stages a new row-major unsigned 8-bit spatial skin field (`48x48`) for upload to
     * `GL_TEXTURE1` (`GL_R8`) on the next GL draw frame without per-frame allocations.
     */
    fun updateSkinField(bytes: ByteArray, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val expected = width * height
        if (bytes.size < expected) return
        synchronized(lock) {
            if (pendingSkinBytes.size < expected) {
                pendingSkinBytes = ByteArray(expected)
            }
            System.arraycopy(bytes, 0, pendingSkinBytes, 0, expected)
            pendingSkinWidth = width
            pendingSkinHeight = height
            skinDirty = true
        }
        requestRenderCallback()
    }

    fun updateBrillianceImmediate(brilliance: Float) {
        uniformSmoother.setUserBrillianceImmediate(brilliance)
        requestRenderCallback()
    }

    override fun onFrameAvailable(surfaceTexture: SurfaceTexture?) {
        frameAvailable.set(true)
        requestRenderCallback()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)

        programId = compileAndLinkProgram(
            vertexSource = DaylightShaderSpec.VERTEX_SHADER,
            fragmentSource = DaylightShaderSpec.FRAGMENT_SHADER,
        )
        if (programId == 0) {
            Log.e(TAG, "Failed to link Daylight ES 3.0 shader program")
            return
        }

        resolveUniformLocations(programId)
        oesTextureId = createExternalOesTexture()
        skinFieldTexId = createSkinFieldTexture()

        val st = SurfaceTexture(oesTextureId).apply {
            setOnFrameAvailableListener(this@DaylightGlRenderer)
        }

        val deferredRequest: SurfaceRequest?
        val deferredExecutor: Executor?
        synchronized(lock) {
            surfaceTexture?.release()
            surfaceTexture = st
            deferredRequest = pendingRequest
            deferredExecutor = pendingExecutor
            pendingRequest = null
            pendingExecutor = null
        }

        if (deferredRequest != null && deferredExecutor != null) {
            attachSurfaceRequest(st, deferredRequest, deferredExecutor)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (programId == 0 || oesTextureId == 0) return

        val st = synchronized(lock) { surfaceTexture } ?: return
        if (frameAvailable.compareAndSet(true, false)) {
            runCatching {
                st.updateTexImage()
                st.getTransformMatrix(texMatrix)
            }.onFailure { t ->
                Log.w(TAG, "updateTexImage skipped frame", t)
            }
        }

        uploadPendingSkinFieldIfDirty()

        val uniforms = uniformSmoother.step(SystemClock.elapsedRealtime())
        val crop = ViewportTransformMath.computeCenterCrop(
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
        )

        GLES30.glUseProgram(programId)

        // Vertex uniforms
        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniform2f(uCropScaleLoc, crop.scaleX, crop.scaleY)
        GLES30.glUniform2f(uCropOffsetLoc, crop.offsetX, crop.offsetY)

        // Unit 0: External OES camera texture
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glUniform1i(uCameraTexLoc, 0)

        // Unit 1: 48x48 R8 spatial skin-field texture
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skinFieldTexId)
        GLES30.glUniform1i(uSkinFieldTexLoc, 1)
        if (uSkinFieldTexLoc != -1) {
            GLES30.glUniform1i(uSkinFieldTexLoc, 1)
        }

        // Fragment uniforms — exact 1:1 contract with DaylightShaderSpec.ALL_FRAGMENT_UNIFORMS
        val texelW = 1f / bufferWidth.coerceAtLeast(1).toFloat()
        val texelH = 1f / bufferHeight.coerceAtLeast(1).toFloat()
        GLES30.glUniform2f(uTexelSizeLoc, texelW, texelH)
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

        // Fullscreen quad draw
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quadVertices)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, quadTexCoords)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    /**
     * Releases GL program, OES & R8 skin-field textures, Surface, and SurfaceTexture.
     * Invoke on the GL thread (`queueEvent { renderer.releaseGlResources() }`) before view disposal.
     */
    fun releaseGlResources() {
        synchronized(lock) {
            pendingRequest?.willNotProvideSurface()
            pendingRequest = null
            pendingExecutor = null
            activeSurface?.release()
            activeSurface = null
            surfaceTexture?.setOnFrameAvailableListener(null)
            surfaceTexture?.release()
            surfaceTexture = null
            skinDirty = false
        }
        if (oesTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            oesTextureId = 0
        }
        if (skinFieldTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(skinFieldTexId), 0)
            skinFieldTexId = 0
            skinTexAllocatedWidth = 0
            skinTexAllocatedHeight = 0
        }
        if (programId != 0) {
            GLES30.glDeleteProgram(programId)
            programId = 0
        }
        uniformSmoother.reset()
    }

    private fun uploadPendingSkinFieldIfDirty() {
        if (skinFieldTexId == 0) return
        val uploadW: Int
        val uploadH: Int
        synchronized(lock) {
            if (!skinDirty) return
            uploadW = pendingSkinWidth
            uploadH = pendingSkinHeight
            val byteCount = uploadW * uploadH
            if (skinUploadBuffer.capacity() < byteCount) {
                skinUploadBuffer = ByteBuffer.allocateDirect(byteCount)
            }
            skinUploadBuffer.clear()
            skinUploadBuffer.put(pendingSkinBytes, 0, byteCount)
            skinUploadBuffer.flip()
            skinDirty = false
        }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skinFieldTexId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        if (uploadW == skinTexAllocatedWidth && uploadH == skinTexAllocatedHeight) {
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                0,
                0,
                uploadW,
                uploadH,
                GLES30.GL_RED,
                GLES30.GL_UNSIGNED_BYTE,
                skinUploadBuffer,
            )
        } else {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                GLES30.GL_R8,
                uploadW,
                uploadH,
                0,
                GLES30.GL_RED,
                GLES30.GL_UNSIGNED_BYTE,
                skinUploadBuffer,
            )
            skinTexAllocatedWidth = uploadW
            skinTexAllocatedHeight = uploadH
        }
    }

    private fun attachSurfaceRequest(
        st: SurfaceTexture,
        request: SurfaceRequest,
        callbackExecutor: Executor,
    ) {
        val resolution = request.resolution
        st.setDefaultBufferSize(resolution.width, resolution.height)
        val isPortraitView = viewHeight >= viewWidth
        if (isPortraitView && resolution.width > resolution.height) {
            bufferWidth = resolution.height
            bufferHeight = resolution.width
        } else {
            bufferWidth = resolution.width
            bufferHeight = resolution.height
        }

        val surface = Surface(st)
        synchronized(lock) {
            activeSurface?.release()
            activeSurface = surface
        }

        request.provideSurface(surface, callbackExecutor) {
            synchronized(lock) {
                if (activeSurface === surface) {
                    activeSurface = null
                }
            }
            surface.release()
        }
    }

    private fun resolveUniformLocations(program: Int) {
        uTexMatrixLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_TEX_MATRIX)
        uCropScaleLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CROP_SCALE)
        uCropOffsetLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CROP_OFFSET)

        uCameraTexLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_CAMERA_TEX)
        uSkinFieldTexLoc = GLES30.glGetUniformLocation(program, DaylightShaderSpec.UNIFORM_SKIN_FIELD_TEX)
        if (uSkinFieldTexLoc != -1) {
            GLES30.glUniform1i(uSkinFieldTexLoc, 1)
        }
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

    private fun createExternalOesTexture(): Int {
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val texId = textures[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MIN_FILTER,
            GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MAG_FILTER,
            GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_S,
            GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_T,
            GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        return texId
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

        // Seed 1x1 zero byte so sampling before the first analysis frame is deterministic.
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
        skinTexAllocatedWidth = 1
        skinTexAllocatedHeight = 1
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun compileAndLinkProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        if (vertexShader == 0) return 0
        val fragmentShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        if (fragmentShader == 0) {
            GLES30.glDeleteShader(vertexShader)
            return 0
        }

        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        GLES30.glDeleteShader(vertexShader)
        GLES30.glDeleteShader(fragmentShader)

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
        private const val TAG = "DaylightGlRenderer"
        private const val DEFAULT_SKIN_FIELD_DIM = 48

        private val QUAD_POSITIONS = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        )

        private val QUAD_TEX_COORDS = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f,
        )
    }
}
