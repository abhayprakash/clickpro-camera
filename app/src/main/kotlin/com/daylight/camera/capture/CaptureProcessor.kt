package com.daylight.camera.capture

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.daylight.camera.camera.CapturedFrame
import com.daylight.camera.data.SaveFolder
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.RuleReport
import java.io.File
import java.io.IOException

data class ProcessedCapture(
    val contentUri: Uri,
    val displayName: String,
    val thumbnail: Bitmap,
    val report: RuleReport,
    val autoControls: GooglePhotosControls,
    val originalSidecarPath: String?,
    val reportSidecarPath: String?,
)

interface CaptureProcessor {
    fun processAndSave(
        frame: CapturedFrame,
        config: DaylightConfig,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
    ): ProcessedCapture

    fun saveAdjustedPhoto(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        config: DaylightConfig,
        delta: GooglePhotosControls,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
    ): ProcessedCapture
}

/**
 * Production end-to-end capture & re-edit pipeline:
 * raw JPEG -> OOM-safe upright ARGB_8888 decode -> in-place streaming DaylightEngine ->
 * thumbnail + q=95 MediaStore save directly to `DCIM/Camera` (Google Photos) with EXIF & sidecars.
 * Automatically steps down working resolution on `OutOfMemoryError` so saves succeed even under
 * extreme device memory pressure.
 */
class DaylightCaptureProcessor(
    private val appContext: Context,
    private val mediaStoreSaver: MediaStoreSaver,
) : CaptureProcessor {

    private data class RenderedBitmap(
        val bitmap: Bitmap,
        val report: RuleReport,
        val autoControls: GooglePhotosControls,
    )

    override fun processAndSave(
        frame: CapturedFrame,
        config: DaylightConfig,
        saveFolder: SaveFolder,
    ): ProcessedCapture {
        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            val rendered = renderCapturedFrame(frame, config, maxPixels)
            try {
                val thumbnail = BitmapOrientationDecoder.createThumbnail(rendered.bitmap)
                val saved = mediaStoreSaver.saveProcessedPhoto(
                    processedBitmap = rendered.bitmap,
                    originalJpegBytes = frame.jpegBytes,
                    capturedAtMillis = frame.capturedAtMillis,
                    report = rendered.report,
                    autoControls = rendered.autoControls,
                    saveFolder = saveFolder,
                )
                ProcessedCapture(
                    contentUri = saved.contentUri,
                    displayName = saved.displayName,
                    thumbnail = thumbnail,
                    report = rendered.report,
                    autoControls = rendered.autoControls,
                    originalSidecarPath = saved.originalSidecarPath,
                    reportSidecarPath = saved.reportSidecarPath,
                )
            } finally {
                if (!rendered.bitmap.isRecycled) {
                    rendered.bitmap.recycle()
                }
            }
        }
    }

    override fun saveAdjustedPhoto(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        config: DaylightConfig,
        delta: GooglePhotosControls,
        saveFolder: SaveFolder,
    ): ProcessedCapture {
        val sidecarBytes = originalSidecarPath
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.isFile }
            ?.readBytes()

        val sourceBytes = sidecarBytes ?: appContext.contentResolver
            .openInputStream(fallbackProcessedUri)
            ?.use { it.readBytes() }
            ?: throw IOException("Could not load source photo for saving adjustments.")

        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            val rendered = renderAdjustedFrame(
                sourceBytes = sourceBytes,
                hasOriginalSidecar = sidecarBytes != null,
                config = config,
                delta = delta,
                maxPixels = maxPixels,
            )
            try {
                val thumbnail = BitmapOrientationDecoder.createThumbnail(rendered.bitmap)
                val saved = mediaStoreSaver.saveProcessedPhoto(
                    processedBitmap = rendered.bitmap,
                    originalJpegBytes = sidecarBytes,
                    capturedAtMillis = System.currentTimeMillis(),
                    report = rendered.report,
                    autoControls = rendered.autoControls,
                    saveFolder = saveFolder,
                )
                ProcessedCapture(
                    contentUri = saved.contentUri,
                    displayName = saved.displayName,
                    thumbnail = thumbnail,
                    report = rendered.report,
                    autoControls = rendered.autoControls,
                    originalSidecarPath = saved.originalSidecarPath ?: originalSidecarPath,
                    reportSidecarPath = saved.reportSidecarPath,
                )
            } finally {
                if (!rendered.bitmap.isRecycled) {
                    rendered.bitmap.recycle()
                }
            }
        }
    }

    /**
     * Scopes `rgbInput` and `DaylightResult.image` inside a separate stack frame so the 30–50 MB
     * Java pixel array is immediately eligible for GC once copied into [RenderedBitmap.bitmap].
     */
    private fun renderCapturedFrame(
        frame: CapturedFrame,
        config: DaylightConfig,
        maxPixels: Long,
    ): RenderedBitmap {
        val decodedBitmap = BitmapOrientationDecoder.decodeUprightArgb8888(
            jpegBytes = frame.jpegBytes,
            fallbackRotationDegrees = frame.rotationDegrees,
            maxPixels = maxPixels,
        )
        val rgbInput = try {
            RgbImageBridge.toRgbImage(decodedBitmap)
        } finally {
            decodedBitmap.recycle()
        }
        val result = DaylightEngine.processInPlace(rgbInput, config)
        val processedBitmap = RgbImageBridge.toBitmap(result.image)
        return RenderedBitmap(
            bitmap = processedBitmap,
            report = result.report,
            autoControls = result.autoControls,
        )
    }

    private fun renderAdjustedFrame(
        sourceBytes: ByteArray,
        hasOriginalSidecar: Boolean,
        config: DaylightConfig,
        delta: GooglePhotosControls,
        maxPixels: Long,
    ): RenderedBitmap {
        val decoded = BitmapOrientationDecoder.decodeUprightArgb8888(
            jpegBytes = sourceBytes,
            maxPixels = maxPixels,
        )
        val rgbInput = try {
            RgbImageBridge.toRgbImage(decoded)
        } finally {
            decoded.recycle()
        }
        val (outputRgb, report, controls) = if (hasOriginalSidecar) {
            val res = DaylightEngine.processWithAdjustmentsInPlace(rgbInput, config, delta)
            Triple(res.image, res.report, res.autoControls)
        } else {
            val adjusted = DaylightEngine.applyControlDelta(rgbInput, delta, inPlace = true)
            Triple(adjusted, RuleReport(emptyList()), delta)
        }
        val processedBitmap = RgbImageBridge.toBitmap(outputRgb)
        return RenderedBitmap(
            bitmap = processedBitmap,
            report = report,
            autoControls = controls,
        )
    }

    companion object {
        private const val FALLBACK_TIER_1_PIXELS: Long = 6_000_000L
        private const val FALLBACK_TIER_2_PIXELS: Long = 3_200_000L

        internal fun buildRetryPixelCeilings(
            maxHeapBytes: Long = Runtime.getRuntime().maxMemory(),
        ): List<Long> {
            val initial = BitmapOrientationDecoder.computeSafeMaxPixels(maxHeapBytes)
            return listOf(initial, FALLBACK_TIER_1_PIXELS, FALLBACK_TIER_2_PIXELS)
                .map { minOf(it, initial) }
                .distinct()
        }

        internal inline fun <T> executeWithOomFallback(
            ceilings: List<Long>,
            onOomBeforeRetry: () -> Unit = { System.gc() },
            block: (maxPixels: Long) -> T,
        ): T {
            require(ceilings.isNotEmpty()) { "At least one pixel ceiling is required." }
            var lastOom: OutOfMemoryError? = null
            for (index in ceilings.indices) {
                try {
                    return block(ceilings[index])
                } catch (oom: OutOfMemoryError) {
                    lastOom = oom
                    if (index < ceilings.lastIndex) {
                        onOomBeforeRetry()
                    }
                }
            }
            throw lastOom ?: OutOfMemoryError("Capture processing exhausted all memory tiers.")
        }
    }
}
