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
 * raw JPEG -> OOM-safe upright ARGB_8888 decode -> DaylightEngine.process / processWithAdjustments ->
 * thumbnail + q=95 MediaStore save directly to `DCIM/Camera` (Google Photos) with EXIF & sidecars.
 */
class DaylightCaptureProcessor(
    private val appContext: Context,
    private val mediaStoreSaver: MediaStoreSaver,
) : CaptureProcessor {

    override fun processAndSave(
        frame: CapturedFrame,
        config: DaylightConfig,
        saveFolder: SaveFolder,
    ): ProcessedCapture {
        val decodedBitmap = BitmapOrientationDecoder.decodeUprightArgb8888(
            jpegBytes = frame.jpegBytes,
            fallbackRotationDegrees = frame.rotationDegrees,
        )

        val rgbInput = try {
            RgbImageBridge.toRgbImage(decodedBitmap)
        } finally {
            decodedBitmap.recycle()
        }

        val result = DaylightEngine.process(rgbInput, config)
        val processedBitmap = RgbImageBridge.toBitmap(result.image)

        return try {
            val thumbnail = BitmapOrientationDecoder.createThumbnail(processedBitmap)
            val saved = mediaStoreSaver.saveProcessedPhoto(
                processedBitmap = processedBitmap,
                originalJpegBytes = frame.jpegBytes,
                capturedAtMillis = frame.capturedAtMillis,
                report = result.report,
                autoControls = result.autoControls,
                saveFolder = saveFolder,
            )
            ProcessedCapture(
                contentUri = saved.contentUri,
                displayName = saved.displayName,
                thumbnail = thumbnail,
                report = result.report,
                autoControls = result.autoControls,
                originalSidecarPath = saved.originalSidecarPath,
                reportSidecarPath = saved.reportSidecarPath,
            )
        } finally {
            processedBitmap.recycle()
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

        val decoded = BitmapOrientationDecoder.decodeUprightArgb8888(jpegBytes = sourceBytes)
        val rgbInput = try {
            RgbImageBridge.toRgbImage(decoded)
        } finally {
            decoded.recycle()
        }

        val (outputRgb, report, controls) = if (sidecarBytes != null) {
            val res = DaylightEngine.processWithAdjustments(rgbInput, config, delta)
            Triple(res.image, res.report, res.autoControls)
        } else {
            val adjusted = DaylightEngine.applyControlDelta(rgbInput, delta)
            Triple(adjusted, RuleReport(emptyList()), delta)
        }

        val processedBitmap = RgbImageBridge.toBitmap(outputRgb)
        return try {
            val thumbnail = BitmapOrientationDecoder.createThumbnail(processedBitmap)
            val saved = mediaStoreSaver.saveProcessedPhoto(
                processedBitmap = processedBitmap,
                originalJpegBytes = sidecarBytes,
                capturedAtMillis = System.currentTimeMillis(),
                report = report,
                autoControls = controls,
                saveFolder = saveFolder,
            )
            ProcessedCapture(
                contentUri = saved.contentUri,
                displayName = saved.displayName,
                thumbnail = thumbnail,
                report = report,
                autoControls = controls,
                originalSidecarPath = saved.originalSidecarPath ?: originalSidecarPath,
                reportSidecarPath = saved.reportSidecarPath,
            )
        } finally {
            processedBitmap.recycle()
        }
    }
}
