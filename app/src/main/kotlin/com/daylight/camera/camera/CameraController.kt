package com.daylight.camera.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCase
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.daylight.camera.ui.BrillianceMath
import com.daylight.camera.ui.CaptureMode
import com.daylight.camera.ui.FlashOption
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Pure JVM-testable camera control math (Flash cycling, zoom ratio clamping, normalized focus coords).
 */
object CameraControlsMath {
    fun nextFlash(current: FlashOption): FlashOption = when (current) {
        FlashOption.OFF -> FlashOption.AUTO
        FlashOption.AUTO -> FlashOption.ON
        FlashOption.ON -> FlashOption.OFF
    }

    fun toCameraXFlashMode(option: FlashOption): Int = when (option) {
        FlashOption.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashOption.ON -> ImageCapture.FLASH_MODE_ON
    }

    fun clampZoom(requestedRatio: Float, minRatio: Float, maxRatio: Float): Float {
        val lo = minRatio.coerceAtLeast(0.5f)
        val hi = maxRatio.coerceAtLeast(lo)
        return requestedRatio.coerceIn(lo, hi)
    }

    fun applyPinchZoom(currentRatio: Float, zoomFactor: Float, minRatio: Float, maxRatio: Float): Float {
        if (!zoomFactor.isFinite() || zoomFactor <= 0f) return clampZoom(currentRatio, minRatio, maxRatio)
        return clampZoom(currentRatio * zoomFactor, minRatio, maxRatio)
    }

    fun clampFocusNormalized(coord: Float): Float = coord.coerceIn(0.02f, 0.98f)
}

/**
 * Lifecycle-safe CameraX 1.4 controller binding:
 * - `Preview` -> OpenGL ES 3.0 [Preview.SurfaceProvider] (`DaylightGlRenderer`)
 * - `ImageAnalysis` -> ~6 Hz RGBA_8888 proxy analyzer feeding live uniforms & guidance
 * - `ImageCapture` -> max-quality q=95 JPEG with Camera2 interop hints, Flash, Tap-to-Focus & Pinch-to-Zoom
 */
class CameraController(private val appContext: Context) {

    private val mainExecutor: Executor = ContextCompat.getMainExecutor(appContext)
    private val captureExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "clickpro-camera-capture").apply { isDaemon = true }
    }
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "clickpro-preview-analysis").apply { isDaemon = true }
    }

    @Volatile
    private var cameraProvider: ProcessCameraProvider? = null

    @Volatile
    private var imageCapture: ImageCapture? = null

    @Volatile
    private var videoCapture: VideoCapture<Recorder>? = null

    @Volatile
    private var activeRecording: Recording? = null

    @Volatile
    private var boundCamera: Camera? = null

    data class BindInfo(
        val canSwitchCamera: Boolean,
        val hasFlashUnit: Boolean,
        val minZoomRatio: Float,
        val maxZoomRatio: Float,
    )

    suspend fun bind(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        lensFacing: Int,
        flashOption: FlashOption = FlashOption.OFF,
        analyzer: ImageAnalysis.Analyzer? = null,
        targetRotation: Int = Surface.ROTATION_0,
        captureMode: CaptureMode = CaptureMode.PHOTO,
        videoEffect: CameraEffect? = null,
    ): BindInfo {
        stopVideoRecording()
        val provider = getCameraProvider()
        cameraProvider = provider

        val selector = resolveSelector(provider, lensFacing)
        val preview = Preview.Builder()
            .setTargetRotation(targetRotation)
            .build()
            .also { it.surfaceProvider = surfaceProvider }

        var imageAnalysis: ImageAnalysis? = null
        if (analyzer != null) {
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(240, 180),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                )
                .build()
            imageAnalysis = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setOutputImageRotationEnabled(true)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(resolutionSelector)
                .setTargetRotation(targetRotation)
                .build()
                .also { it.setAnalyzer(analysisExecutor, analyzer) }
        }

        provider.unbindAll()

        val camera: Camera
        if (captureMode == CaptureMode.VIDEO) {
            val qualitySelector = QualitySelector.fromOrderedList(
                listOf(Quality.FHD, Quality.HD, Quality.SD),
                FallbackStrategy.lowerQualityOrHigherThan(Quality.SD),
            )
            val recorder = Recorder.Builder()
                .setQualitySelector(qualitySelector)
                .build()
            val videoCap = VideoCapture.withOutput(recorder)
            camera = try {
                if (videoEffect != null) {
                    val group = UseCaseGroup.Builder()
                        .addUseCase(preview)
                        .addUseCase(videoCap)
                        .apply { if (imageAnalysis != null) addUseCase(imageAnalysis) }
                        .addEffect(videoEffect)
                        .build()
                    provider.bindToLifecycle(lifecycleOwner, selector, group)
                } else {
                    val list = mutableListOf<UseCase>(preview, videoCap)
                    if (imageAnalysis != null) list += imageAnalysis
                    provider.bindToLifecycle(lifecycleOwner, selector, *list.toTypedArray())
                }
            } catch (_: IllegalArgumentException) {
                provider.unbindAll()
                // Fallback 1: Try UseCaseGroup without ImageAnalysis
                try {
                    if (videoEffect != null) {
                        val group = UseCaseGroup.Builder()
                            .addUseCase(preview)
                            .addUseCase(videoCap)
                            .addEffect(videoEffect)
                            .build()
                        provider.bindToLifecycle(lifecycleOwner, selector, group)
                    } else {
                        provider.bindToLifecycle(lifecycleOwner, selector, preview, videoCap)
                    }
                } catch (_: IllegalArgumentException) {
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, videoCap)
                }
            }
            imageCapture = null
            videoCapture = videoCap
        } else {
            val captureBuilder = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setJpegQuality(95)
                .setFlashMode(CameraControlsMath.toCameraXFlashMode(flashOption))
                .setTargetRotation(targetRotation)
            applyCamera2InteropHints(captureBuilder)
            val capture = captureBuilder.build()

            val useCases = mutableListOf<UseCase>(preview, capture)
            if (imageAnalysis != null) useCases += imageAnalysis
            camera = provider.bindToLifecycle(
                lifecycleOwner,
                selector,
                *useCases.toTypedArray(),
            )
            imageCapture = capture
            videoCapture = null
        }

        boundCamera = camera

        val opposite = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        val canSwitch = runCatching {
            provider.hasCamera(CameraSelector.Builder().requireLensFacing(opposite).build())
        }.getOrDefault(false)

        val zoomState = camera.cameraInfo.zoomState.value
        val minZoom = zoomState?.minZoomRatio ?: 1f
        val maxZoom = zoomState?.maxZoomRatio ?: 1f
        val hasFlash = camera.cameraInfo.hasFlashUnit()

        return BindInfo(
            canSwitchCamera = canSwitch,
            hasFlashUnit = hasFlash,
            minZoomRatio = minZoom,
            maxZoomRatio = maxZoom,
        )
    }

    fun setFlashOption(option: FlashOption) {
        imageCapture?.flashMode = CameraControlsMath.toCameraXFlashMode(option)
        if (videoCapture != null) {
            runCatching { boundCamera?.cameraControl?.enableTorch(option == FlashOption.ON) }
        }
    }

    /**
     * Triggers hardware AF + AE metering at normalized viewfinder coordinates `[0..1, 0..1]`.
     */
    fun tapToFocusAndMeter(normalizedX: Float, normalizedY: Float) {
        val camera = boundCamera ?: return
        val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
        val point = factory.createPoint(
            CameraControlsMath.clampFocusNormalized(normalizedX),
            CameraControlsMath.clampFocusNormalized(normalizedY),
        )
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        )
            .setAutoCancelDuration(4L, TimeUnit.SECONDS)
            .build()
        runCatching { camera.cameraControl.startFocusAndMetering(action) }
    }

    /**
     * Applies a clamped hardware zoom ratio and returns the effective ratio applied.
     */
    fun setZoomRatio(requestedRatio: Float): Float {
        val camera = boundCamera ?: return 1f
        val zoomState = camera.cameraInfo.zoomState.value
        val minZoom = zoomState?.minZoomRatio ?: 1f
        val maxZoom = zoomState?.maxZoomRatio ?: 1f
        val clamped = CameraControlsMath.clampZoom(requestedRatio, minZoom, maxZoom)
        runCatching { camera.cameraControl.setZoomRatio(clamped) }
        return clamped
    }

    suspend fun captureJpeg(): CapturedFrame {
        val capture = imageCapture
            ?: throw IllegalStateException("Camera is not ready to capture.")

        return suspendCancellableCoroutine { continuation ->
            capture.takePicture(
                captureExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        try {
                            val rotation = image.imageInfo.rotationDegrees
                            val bytes = extractJpegBytes(image)
                            if (continuation.isActive) {
                                continuation.resume(
                                    CapturedFrame(
                                        jpegBytes = bytes,
                                        rotationDegrees = rotation,
                                        capturedAtMillis = System.currentTimeMillis(),
                                    ),
                                )
                            }
                        } catch (t: Throwable) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(t)
                            }
                        } finally {
                            image.close()
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(exception)
                        }
                    }
                },
            )
        }
    }

    fun startVideoRecording(
        onStarted: () -> Unit,
        onDurationSeconds: (Long) -> Unit,
        onFinalized: (Result<Uri>) -> Unit,
    ): Boolean {
        val capture = videoCapture ?: return false
        if (activeRecording != null) return false

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ClickPro_$stamp")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ClickPro")
            }
        }
        val outputOptions = MediaStoreOutputOptions.Builder(
            appContext.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        )
            .setContentValues(contentValues)
            .build()

        val hasAudio = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        var pending = capture.output.prepareRecording(appContext, outputOptions)
        if (hasAudio) {
            pending = pending.withAudioEnabled()
        }

        var started = false
        activeRecording = pending.start(mainExecutor) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    started = true
                    onStarted()
                }
                is VideoRecordEvent.Status -> {
                    val secs = TimeUnit.NANOSECONDS.toSeconds(event.recordingStats.recordedDurationNanos)
                    onDurationSeconds(secs)
                }
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    if (event.hasError()) {
                        val msg = event.cause?.message ?: "Video recording failed (${event.error})"
                        onFinalized(Result.failure(IllegalStateException(msg, event.cause)))
                    } else {
                        onFinalized(Result.success(event.outputResults.outputUri))
                    }
                }
            }
        }
        return true
    }

    fun stopVideoRecording() {
        activeRecording?.stop()
        activeRecording = null
    }

    fun updateTargetRotation(rotation: Int) {
        imageCapture?.targetRotation = rotation
        videoCapture?.targetRotation = rotation
    }

    fun applyBrillianceExposureHint(brilliance: Float) {
        val camera = boundCamera ?: return
        val exposureState = camera.cameraInfo.exposureState
        if (!exposureState.isExposureCompensationSupported) return
        val range = exposureState.exposureCompensationRange
        val step = exposureState.exposureCompensationStep.toFloat()
        val targetIndex = BrillianceMath.mapBrillianceToExposureIndex(
            brilliance = brilliance,
            minIndex = range.lower,
            maxIndex = range.upper,
            stepSize = step,
        )
        runCatching {
            camera.cameraControl.setExposureCompensationIndex(targetIndex)
        }
    }

    fun release() {
        stopVideoRecording()
        cameraProvider?.unbindAll()
        imageCapture = null
        videoCapture = null
        boundCamera = null
        captureExecutor.shutdown()
        analysisExecutor.shutdown()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyCamera2InteropHints(builder: ImageCapture.Builder) {
        val extender = Camera2Interop.Extender(builder)
        extender.setCaptureRequestOption(
            CaptureRequest.CONTROL_MODE,
            CaptureRequest.CONTROL_MODE_AUTO,
        )
        extender.setCaptureRequestOption(
            CaptureRequest.NOISE_REDUCTION_MODE,
            CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY,
        )
        extender.setCaptureRequestOption(
            CaptureRequest.EDGE_MODE,
            CaptureRequest.EDGE_MODE_FAST,
        )
    }

    private fun resolveSelector(provider: ProcessCameraProvider, preferredFacing: Int): CameraSelector {
        val preferred = CameraSelector.Builder().requireLensFacing(preferredFacing).build()
        if (runCatching { provider.hasCamera(preferred) }.getOrDefault(false)) {
            return preferred
        }
        val fallbackFacing = if (preferredFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        val fallback = CameraSelector.Builder().requireLensFacing(fallbackFacing).build()
        if (runCatching { provider.hasCamera(fallback) }.getOrDefault(false)) {
            return fallback
        }
        return CameraSelector.DEFAULT_BACK_CAMERA
    }

    private suspend fun getCameraProvider(): ProcessCameraProvider {
        cameraProvider?.let { return it }
        return suspendCancellableCoroutine { continuation ->
            val future = ProcessCameraProvider.getInstance(appContext)
            future.addListener(
                {
                    try {
                        if (continuation.isActive) {
                            continuation.resume(future.get())
                        }
                    } catch (t: Throwable) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(t)
                        }
                    }
                },
                mainExecutor,
            )
        }
    }

    private fun extractJpegBytes(image: ImageProxy): ByteArray {
        val buffer: ByteBuffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        return bytes
    }
}

data class CapturedFrame(
    val jpegBytes: ByteArray,
    val rotationDegrees: Int,
    val capturedAtMillis: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CapturedFrame) return false
        return rotationDegrees == other.rotationDegrees &&
            capturedAtMillis == other.capturedAtMillis &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + rotationDegrees
        result = 31 * result + capturedAtMillis.hashCode()
        return result
    }
}
