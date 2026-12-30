package com.daylight.camera.capture

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.daylight.camera.ai.AiPhotoDirector
import com.daylight.camera.ai.GeminiPhotoDirectorClient
import com.daylight.camera.camera.CapturedFrame
import com.daylight.camera.data.SaveFolder
import com.daylight.camera.photos.ExternalPhotoIntentParser
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.AiPhotoRecipe
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.RuleReport
import java.io.ByteArrayOutputStream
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
    val thumbnailPath: String? = null,
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val aiRecipe: AiPhotoRecipe? = null,
    val aiFallbackMessage: String? = null,
)

interface CaptureProcessor {
    fun processAndSave(
        frame: CapturedFrame,
        config: DaylightConfig,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
        processingMode: ProcessingMode = ProcessingMode.RULES_57,
        geminiApiKey: String = "",
        geminiModel: String = AiDirectorProtocol.DEFAULT_MODEL,
    ): ProcessedCapture

    fun saveAdjustedPhoto(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        config: DaylightConfig,
        delta: GooglePhotosControls,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
        existingDisplayName: String? = null,
        existingCapturedAtMillis: Long? = null,
    ): ProcessedCapture

    fun reprocessPhoto(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        config: DaylightConfig,
        processingMode: ProcessingMode,
        geminiApiKey: String,
        geminiModel: String,
        existingAiRecipe: AiPhotoRecipe? = null,
        allowOfflinePreview: Boolean = false,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
        existingDisplayName: String? = null,
        existingCapturedAtMillis: Long? = null,
    ): ProcessedCapture {
        return saveAdjustedPhoto(
            originalSidecarPath = originalSidecarPath,
            fallbackProcessedUri = fallbackProcessedUri,
            config = config,
            delta = GooglePhotosControls.ZERO,
            saveFolder = saveFolder,
            existingDisplayName = existingDisplayName,
            existingCapturedAtMillis = existingCapturedAtMillis,
        )
    }

    /**
     * Imports any external photo URI (from Android Photo Picker, Google Photos Share, or Edit
     * intent), applies ClickPro's 57 rules or Gemini AI Darkroom non-destructively, and saves
     * a brand-new processed copy into `DCIM/Camera` without modifying the original photo.
     */
    fun importAndProcess(
        sourceUri: Uri,
        config: DaylightConfig,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
        processingMode: ProcessingMode = ProcessingMode.RULES_57,
        geminiApiKey: String = "",
        geminiModel: String = AiDirectorProtocol.DEFAULT_MODEL,
    ): ProcessedCapture {
        throw UnsupportedOperationException("External photo import is not supported by this processor.")
    }
}

/**
 * Production end-to-end capture & re-edit pipeline:
 * raw JPEG -> OOM-safe upright ARGB_8888 decode -> All 57 deterministic photography rules OR
 * Gemini Helium Human Darkroom AI + 57-rule unified in-place DaylightEngine ->
 * thumbnail + q=95 MediaStore save directly to `DCIM/Camera` (in-place overwrite on re-edits).
 */
class DaylightCaptureProcessor(
    private val appContext: Context,
    private val mediaStoreSaver: MediaStoreSaver,
    private val aiPhotoDirector: AiPhotoDirector = GeminiPhotoDirectorClient(),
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
        processingMode: ProcessingMode,
        geminiApiKey: String,
        geminiModel: String,
    ): ProcessedCapture {
        var resolvedRecipe: AiPhotoRecipe? = config.aiRecipe
        var fallbackNote: String? = null

        if (processingMode == ProcessingMode.AI_DARKROOM && resolvedRecipe == null) {
            if (geminiApiKey.isNotBlank()) {
                val aiAttempt = runCatching {
                    aiPhotoDirector.requestRecipeFromJpeg(
                        jpegBytes = frame.jpegBytes,
                        rotationDegrees = frame.rotationDegrees,
                        apiKey = geminiApiKey,
                        model = geminiModel,
                    )
                }
                resolvedRecipe = aiAttempt.getOrNull()
                if (aiAttempt.isFailure) {
                    fallbackNote = aiAttempt.exceptionOrNull()?.message
                        ?: "AI unavailable right now — saved with all 57 rules."
                }
            } else {
                fallbackNote = "Add a Gemini key in AI Setup for live AI — saved with all 57 rules."
            }
        }

        val effectiveConfig = config.copy(
            enable57Rules = true,
            aiRecipe = if (processingMode == ProcessingMode.AI_DARKROOM) resolvedRecipe else null,
        )

        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            val rendered = renderCapturedFrame(frame, effectiveConfig, maxPixels)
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
                    thumbnailPath = saved.thumbnailPath,
                    capturedAtMillis = frame.capturedAtMillis,
                    aiRecipe = effectiveConfig.aiRecipe,
                    aiFallbackMessage = fallbackNote,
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
        existingDisplayName: String?,
        existingCapturedAtMillis: Long?,
    ): ProcessedCapture {
        val sidecarBytes = originalSidecarPath
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.isFile }
            ?.readBytes()

        val sourceBytes = sidecarBytes ?: appContext.contentResolver
            .openInputStream(fallbackProcessedUri)
            ?.use { it.readBytes() }
            ?: throw IOException("Could not load source photo for saving adjustments.")

        val timestamp = existingCapturedAtMillis ?: System.currentTimeMillis()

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
                val saved = if (!existingDisplayName.isNullOrBlank()) {
                    mediaStoreSaver.overwriteProcessedPhoto(
                        existingUri = fallbackProcessedUri,
                        displayName = existingDisplayName,
                        processedBitmap = rendered.bitmap,
                        originalJpegBytes = sidecarBytes,
                        existingOriginalPath = originalSidecarPath,
                        capturedAtMillis = timestamp,
                        report = rendered.report,
                        autoControls = rendered.autoControls,
                        saveFolder = saveFolder,
                    )
                } else {
                    mediaStoreSaver.saveProcessedPhoto(
                        processedBitmap = rendered.bitmap,
                        originalJpegBytes = sidecarBytes,
                        capturedAtMillis = timestamp,
                        report = rendered.report,
                        autoControls = rendered.autoControls,
                        saveFolder = saveFolder,
                    )
                }
                ProcessedCapture(
                    contentUri = saved.contentUri,
                    displayName = saved.displayName,
                    thumbnail = thumbnail,
                    report = rendered.report,
                    autoControls = rendered.autoControls,
                    originalSidecarPath = saved.originalSidecarPath ?: originalSidecarPath,
                    reportSidecarPath = saved.reportSidecarPath,
                    thumbnailPath = saved.thumbnailPath,
                    capturedAtMillis = timestamp,
                    aiRecipe = config.aiRecipe,
                )
            } finally {
                if (!rendered.bitmap.isRecycled) {
                    rendered.bitmap.recycle()
                }
            }
        }
    }

    override fun reprocessPhoto(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        config: DaylightConfig,
        processingMode: ProcessingMode,
        geminiApiKey: String,
        geminiModel: String,
        existingAiRecipe: AiPhotoRecipe?,
        allowOfflinePreview: Boolean,
        saveFolder: SaveFolder,
        existingDisplayName: String?,
        existingCapturedAtMillis: Long?,
    ): ProcessedCapture {
        val sidecarBytes = originalSidecarPath
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.isFile }
            ?.readBytes()

        val sourceBytes = sidecarBytes ?: appContext.contentResolver
            .openInputStream(fallbackProcessedUri)
            ?.use { it.readBytes() }
            ?: throw IOException("Could not load source photo for reprocessing.")

        var resolvedRecipe: AiPhotoRecipe? = if (processingMode == ProcessingMode.AI_DARKROOM) existingAiRecipe else null
        var fallbackNote: String? = null

        if (processingMode == ProcessingMode.AI_DARKROOM && resolvedRecipe == null) {
            if (geminiApiKey.isNotBlank() && !allowOfflinePreview) {
                val aiAttempt = runCatching {
                    aiPhotoDirector.requestRecipeFromJpeg(
                        jpegBytes = sourceBytes,
                        rotationDegrees = 0,
                        apiKey = geminiApiKey,
                        model = geminiModel,
                    )
                }
                resolvedRecipe = aiAttempt.getOrNull()
                if (aiAttempt.isFailure) {
                    fallbackNote = aiAttempt.exceptionOrNull()?.message
                        ?: "AI unavailable — saved with all 57 rules."
                }
            } else if (allowOfflinePreview) {
                val proxyBmp = BitmapOrientationDecoder.decodeUprightArgb8888(sourceBytes, maxPixels = 260_000L)
                val telemetry = try {
                    DaylightEngine.analyzeForAi57(RgbImageBridge.toRgbImage(proxyBmp))
                } finally {
                    if (!proxyBmp.isRecycled) proxyBmp.recycle()
                }
                resolvedRecipe = AiDirectorProtocol.buildOfflineDarkroomPreviewRecipe(
                    sceneSummary = telemetry.sceneSummary,
                    signals57 = telemetry.signals57,
                )
            }
        }

        val effectiveConfig = config.copy(
            enable57Rules = true,
            aiRecipe = if (processingMode == ProcessingMode.AI_DARKROOM) resolvedRecipe else null,
        )
        val timestamp = existingCapturedAtMillis ?: System.currentTimeMillis()

        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            val rendered = renderAdjustedFrame(
                sourceBytes = sourceBytes,
                hasOriginalSidecar = true,
                config = effectiveConfig,
                delta = GooglePhotosControls.ZERO,
                maxPixels = maxPixels,
            )
            try {
                val thumbnail = BitmapOrientationDecoder.createThumbnail(rendered.bitmap)
                val saved = if (!existingDisplayName.isNullOrBlank()) {
                    mediaStoreSaver.overwriteProcessedPhoto(
                        existingUri = fallbackProcessedUri,
                        displayName = existingDisplayName,
                        processedBitmap = rendered.bitmap,
                        originalJpegBytes = sidecarBytes,
                        existingOriginalPath = originalSidecarPath,
                        capturedAtMillis = timestamp,
                        report = rendered.report,
                        autoControls = rendered.autoControls,
                        saveFolder = saveFolder,
                    )
                } else {
                    mediaStoreSaver.saveProcessedPhoto(
                        processedBitmap = rendered.bitmap,
                        originalJpegBytes = sidecarBytes,
                        capturedAtMillis = timestamp,
                        report = rendered.report,
                        autoControls = rendered.autoControls,
                        saveFolder = saveFolder,
                    )
                }
                ProcessedCapture(
                    contentUri = saved.contentUri,
                    displayName = saved.displayName,
                    thumbnail = thumbnail,
                    report = rendered.report,
                    autoControls = rendered.autoControls,
                    originalSidecarPath = saved.originalSidecarPath ?: originalSidecarPath,
                    reportSidecarPath = saved.reportSidecarPath,
                    thumbnailPath = saved.thumbnailPath,
                    capturedAtMillis = timestamp,
                    aiRecipe = effectiveConfig.aiRecipe,
                    aiFallbackMessage = fallbackNote,
                )
            } finally {
                if (!rendered.bitmap.isRecycled) {
                    rendered.bitmap.recycle()
                }
            }
        }
    }

    override fun importAndProcess(
        sourceUri: Uri,
        config: DaylightConfig,
        saveFolder: SaveFolder,
        processingMode: ProcessingMode,
        geminiApiKey: String,
        geminiModel: String,
    ): ProcessedCapture {
        val rawBytes = readBoundedUriBytes(sourceUri)
        val normalizedJpegBytes = if (ExternalPhotoIntentParser.isJpegBytes(rawBytes)) {
            rawBytes
        } else {
            normalizeNonJpegToUprightJpeg(rawBytes)
        }
        val importedFrame = CapturedFrame(
            jpegBytes = normalizedJpegBytes,
            rotationDegrees = 0,
            capturedAtMillis = System.currentTimeMillis(),
        )
        // Initial import ALWAYS creates a brand-new ClickPro copy; user's external source is never touched.
        return processAndSave(
            frame = importedFrame,
            config = config.copy(aiRecipe = null),
            saveFolder = saveFolder,
            processingMode = processingMode,
            geminiApiKey = geminiApiKey,
            geminiModel = geminiModel,
        )
    }

    private fun readBoundedUriBytes(uri: Uri): ByteArray {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open selected photo.")
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_IMPORT_BYTES) {
                    throw IOException("Selected photo is too large to import safely.")
                }
                out.write(buf, 0, read)
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) throw IOException("Selected photo is empty.")
            bytes
        }
    }

    private fun normalizeNonJpegToUprightJpeg(rawBytes: ByteArray): ByteArray {
        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            val decoded = BitmapOrientationDecoder.decodeUprightArgb8888(
                jpegBytes = rawBytes,
                fallbackRotationDegrees = 0,
                maxPixels = maxPixels,
            )
            try {
                val baos = ByteArrayOutputStream()
                val ok = decoded.compress(Bitmap.CompressFormat.JPEG, 95, baos)
                if (!ok) throw IOException("Could not convert imported image.")
                baos.toByteArray()
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }
        }
    }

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
        private const val MAX_IMPORT_BYTES: Long = 50L * 1024L * 1024L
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
