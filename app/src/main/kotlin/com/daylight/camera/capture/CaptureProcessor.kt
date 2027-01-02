package com.daylight.camera.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.daylight.camera.ai.AiPhotoDirector
import com.daylight.camera.ai.GeminiPhotoDirectorClient
import com.daylight.camera.camera.CapturedFrame
import com.daylight.camera.data.SaveFolder
import com.daylight.camera.gl.OffscreenDaylightGpuRenderer
import com.daylight.camera.photos.ExternalPhotoIntentParser
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.AiPhotoRecipe
import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.RuleReport
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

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

/**
 * Pure JVM-testable math for folding a user's manual adjustment delta cleanly onto existing
 * controls so cumulative Adjust saves preserve prior edits instead of overwriting them.
 */
object CumulativeAdjustMath {
    fun combine(base: GooglePhotosControls, delta: GooglePhotosControls): GooglePhotosControls {
        return GooglePhotosControls(
            brightness = base.brightness + delta.brightness,
            contrast = base.contrast + delta.contrast,
            blackPoint = base.blackPoint + delta.blackPoint,
            whitePoint = base.whitePoint + delta.whitePoint,
            highlights = base.highlights + delta.highlights,
            shadows = base.shadows + delta.shadows,
            vignette = base.vignette + delta.vignette,
            saturation = base.saturation + delta.saturation,
            warmth = base.warmth + delta.warmth,
            tint = base.tint + delta.tint,
            skinTone = base.skinTone + delta.skinTone,
            blueTone = base.blueTone + delta.blueTone,
            pop = base.pop + delta.pop,
            straightenDeg = base.straightenDeg + delta.straightenDeg,
        ).clamped()
    }
}

interface CaptureProcessor {
    fun processAndSave(
        frame: CapturedFrame,
        config: DaylightConfig,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
        processingMode: ProcessingMode = ProcessingMode.RULES_57,
        geminiApiKey: String = "",
        geminiModel: String = AiDirectorProtocol.DEFAULT_MODEL,
        onPreviewThumbnail: ((Bitmap) -> Unit)? = null,
    ): ProcessedCapture

    fun saveAdjustedPhoto(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        config: DaylightConfig,
        delta: GooglePhotosControls,
        previousControls: GooglePhotosControls = GooglePhotosControls.ZERO,
        previousUserDelta: GooglePhotosControls = GooglePhotosControls.ZERO,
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

    fun hasCachedModeRender(displayName: String?, mode: ProcessingMode): Boolean = false

    fun restoreOriginalToGallery(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        existingDisplayName: String?,
        existingCapturedAtMillis: Long?,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
    ): ProcessedCapture? = null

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
 * Production end-to-end capture & re-edit pipeline (v1.5.0 hardened):
 * - Upright original sidecar orientation preservation
 * - Non-double-cooking `reprocessPhoto` (`hasOriginalSidecar = sidecarBytes != null`)
 * - Strict `content://` URI enforcement on external imports
 * - EXIF `DateTimeOriginal` preservation on JPEG imports & white compositing for transparent PNG/WebP
 * - Cumulative `Adjust` delta folding so Adjustment #2 preserves Adjustment #1
 */
class DaylightCaptureProcessor(
    private val appContext: Context,
    private val mediaStoreSaver: MediaStoreSaver,
    private val aiPhotoDirector: AiPhotoDirector = GeminiPhotoDirectorClient(),
    private val gpuRenderer: OffscreenDaylightGpuRenderer = OffscreenDaylightGpuRenderer(),
) : CaptureProcessor {

    // Bounded 1-shot in-memory cache of the most recent captured original JPEG bytes so
    // tapping AI Enhance skips re-reading the multi-MB sidecar file from disk.
    @Volatile
    private var lastCachedOriginal: Pair<String, ByteArray>? = null

    private val modeCacheDir: File by lazy {
        File(appContext.cacheDir, "mode_cache").apply { mkdirs() }
    }

    private fun modeCacheFile(displayName: String, mode: ProcessingMode): File {
        val safeName = RecentShotsStore.sanitizeDisplayName(displayName)
        return File(modeCacheDir, "${safeName}_${mode.name}.jpg")
    }

    private fun storeCachedModeFile(displayName: String?, mode: ProcessingMode, sourceTempFile: File) {
        if (displayName.isNullOrBlank() || !sourceTempFile.isFile || sourceTempFile.length() <= 0L) return
        runCatching {
            modeCacheDir.mkdirs()
            val dest = modeCacheFile(displayName, mode)
            sourceTempFile.copyTo(dest, overwrite = true)
            dest.setLastModified(System.currentTimeMillis())
            pruneModeCache()
        }
    }

    private fun getCachedModeFile(displayName: String?, mode: ProcessingMode): File? {
        if (displayName.isNullOrBlank()) return null
        val file = modeCacheFile(displayName, mode)
        if (!RecentShotsStore.isContainedInDirectory(file, modeCacheDir)) return null
        if (!file.isFile || file.length() <= 0L) return null
        file.setLastModified(System.currentTimeMillis())
        return file
    }

    private fun pruneModeCache() {
        val files = modeCacheDir.listFiles() ?: return
        if (files.size <= MAX_CACHED_MODE_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_MODE_FILES)
            .forEach { runCatching { it.delete() } }
    }

    override fun hasCachedModeRender(displayName: String?, mode: ProcessingMode): Boolean {
        return getCachedModeFile(displayName, mode) != null
    }

    override fun restoreOriginalToGallery(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        existingDisplayName: String?,
        existingCapturedAtMillis: Long?,
        saveFolder: SaveFolder,
    ): ProcessedCapture? {
        if (originalSidecarPath.isNullOrBlank() || existingDisplayName.isNullOrBlank()) return null
        val origFile = File(originalSidecarPath)
        if (!RecentShotsStore.isContainedInDirectory(origFile, mediaStoreSaver.originalsDirectory)) return null
        if (!origFile.isFile || origFile.length() <= 0L) return null

        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(origFile.absolutePath, bounds)
        val w = bounds.outWidth.coerceAtLeast(1)
        val h = bounds.outHeight.coerceAtLeast(1)
        val thumbBmp = runCatching {
            val bytes = readContainedSidecarBytes(originalSidecarPath) ?: origFile.readBytes()
            val quick = BitmapOrientationDecoder.decodeUprightArgb8888(bytes, maxPixels = INSTANT_THUMB_DECODE_MAX_PIXELS)
            try {
                BitmapOrientationDecoder.createThumbnail(quick)
            } finally {
                if (!quick.isRecycled) quick.recycle()
            }
        }.getOrNull() ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        val report = RuleReport(rules = emptyList(), usedAiDarkroom = false)
        val timestamp = existingCapturedAtMillis ?: System.currentTimeMillis()
        val saved = mediaStoreSaver.overwriteFromEncodedFile(
            existingUri = fallbackProcessedUri,
            displayName = existingDisplayName,
            encodedFile = origFile,
            width = w,
            height = h,
            existingOriginalPath = originalSidecarPath,
            capturedAtMillis = timestamp,
            report = report,
            autoControls = GooglePhotosControls.ZERO,
            saveFolder = saveFolder,
        )
        return ProcessedCapture(
            contentUri = saved.contentUri,
            displayName = saved.displayName,
            thumbnail = thumbBmp,
            report = report,
            autoControls = GooglePhotosControls.ZERO,
            originalSidecarPath = saved.originalSidecarPath ?: originalSidecarPath,
            reportSidecarPath = saved.reportSidecarPath,
            thumbnailPath = saved.thumbnailPath,
            capturedAtMillis = timestamp,
            aiRecipe = null,
        )
    }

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
        onPreviewThumbnail: ((Bitmap) -> Unit)?,
    ): ProcessedCapture {
        // 1. Emit a tiny upright preview thumbnail immediately (<150ms) so the bottom-left
        // square shows the real captured photo while full-res True Color + MediaStore run.
        if (onPreviewThumbnail != null) {
            runCatching {
                val quickDecoded = BitmapOrientationDecoder.decodeUprightArgb8888(
                    jpegBytes = frame.jpegBytes,
                    fallbackRotationDegrees = frame.rotationDegrees,
                    maxPixels = INSTANT_THUMB_DECODE_MAX_PIXELS,
                )
                try {
                    val quickThumb = BitmapOrientationDecoder.createThumbnail(quickDecoded)
                    onPreviewThumbnail(quickThumb)
                } finally {
                    if (!quickDecoded.isRecycled) {
                        quickDecoded.recycle()
                    }
                }
            }
        }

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
                        ?: "AI unavailable right now — saved in True Color."
                }
            } else {
                fallbackNote = "Add a Gemini key for live AI — saved in True Color."
            }
        }

        val effectiveConfig = config.copy(
            enable57Rules = true,
            aiRecipe = if (processingMode == ProcessingMode.AI_DARKROOM) resolvedRecipe else null,
        )

        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            // Render directly from in-memory frame bytes first (no temp-file EXIF round-trip blocking render).
            val rendered = renderCapturedFrame(frame, effectiveConfig, maxPixels)
            try {
                val thumbnail = BitmapOrientationDecoder.createThumbnail(rendered.bitmap)
                // Patch EXIF orientation only for the persisted sidecar copy right at save time.
                val sidecarOriginalBytes = ensureOriginalExifOrientation(
                    jpegBytes = frame.jpegBytes,
                    rotationDegrees = frame.rotationDegrees,
                )
                val cachedMode = if (rendered.report.usedAiDarkroom) {
                    ProcessingMode.AI_DARKROOM
                } else {
                    ProcessingMode.RULES_57
                }
                val saved = mediaStoreSaver.saveProcessedPhoto(
                    processedBitmap = rendered.bitmap,
                    originalJpegBytes = sidecarOriginalBytes,
                    capturedAtMillis = frame.capturedAtMillis,
                    report = rendered.report,
                    autoControls = rendered.autoControls,
                    saveFolder = saveFolder,
                    onEncodedJpeg = { canonicalName, tmp ->
                        storeCachedModeFile(canonicalName, cachedMode, tmp)
                    },
                )
                if (!saved.originalSidecarPath.isNullOrBlank()) {
                    lastCachedOriginal = saved.originalSidecarPath to sidecarOriginalBytes
                }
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

    private fun clearCachedModes(displayName: String?) {
        if (displayName.isNullOrBlank()) return
        val safeName = RecentShotsStore.sanitizeDisplayName(displayName)
        for (mode in ProcessingMode.entries) {
            runCatching { File(modeCacheDir, "${safeName}_${mode.name}.jpg").delete() }
        }
    }

    override fun saveAdjustedPhoto(
        originalSidecarPath: String?,
        fallbackProcessedUri: Uri,
        config: DaylightConfig,
        delta: GooglePhotosControls,
        previousControls: GooglePhotosControls,
        previousUserDelta: GooglePhotosControls,
        saveFolder: SaveFolder,
        existingDisplayName: String?,
        existingCapturedAtMillis: Long?,
    ): ProcessedCapture {
        clearCachedModes(existingDisplayName)
        val sidecarBytes = readContainedSidecarBytes(originalSidecarPath)
        val sourceBytes = sidecarBytes ?: appContext.contentResolver
            .openInputStream(fallbackProcessedUri)
            ?.use { it.readBytes() }
            ?: throw IOException("Could not load source photo for saving adjustments.")

        val timestamp = existingCapturedAtMillis ?: System.currentTimeMillis()
        val effectiveDelta = if (sidecarBytes != null) {
            CumulativeAdjustMath.combine(previousUserDelta, delta)
        } else {
            delta
        }

        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            val rendered = renderAdjustedFrame(
                sourceBytes = sourceBytes,
                hasOriginalSidecar = sidecarBytes != null,
                config = config,
                delta = effectiveDelta,
                previousControls = previousControls,
                maxPixels = maxPixels,
            )
            try {
                val thumbnail = BitmapOrientationDecoder.createThumbnail(rendered.bitmap)
                val persistedControls = CumulativeAdjustMath.combine(previousControls, delta)
                val saved = if (!existingDisplayName.isNullOrBlank()) {
                    mediaStoreSaver.overwriteProcessedPhoto(
                        existingUri = fallbackProcessedUri,
                        displayName = existingDisplayName,
                        processedBitmap = rendered.bitmap,
                        originalJpegBytes = sidecarBytes,
                        existingOriginalPath = originalSidecarPath,
                        capturedAtMillis = timestamp,
                        report = rendered.report,
                        autoControls = persistedControls,
                        saveFolder = saveFolder,
                    )
                } else {
                    mediaStoreSaver.saveProcessedPhoto(
                        processedBitmap = rendered.bitmap,
                        originalJpegBytes = sidecarBytes,
                        capturedAtMillis = timestamp,
                        report = rendered.report,
                        autoControls = persistedControls,
                        saveFolder = saveFolder,
                    )
                }
                ProcessedCapture(
                    contentUri = saved.contentUri,
                    displayName = saved.displayName,
                    thumbnail = thumbnail,
                    report = rendered.report,
                    autoControls = persistedControls,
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
        val timestamp = existingCapturedAtMillis ?: System.currentTimeMillis()
        // Instant zero-re-render swap when this shot+mode already has a cached JPEG file on disk!
        val canUseCachedFile = !allowOfflinePreview &&
            !existingDisplayName.isNullOrBlank() &&
            (processingMode == ProcessingMode.RULES_57 || (existingAiRecipe != null && !existingAiRecipe.isPreviewFallback))
        if (canUseCachedFile) {
            val cachedFile = getCachedModeFile(existingDisplayName, processingMode)
            if (cachedFile != null) {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(cachedFile.absolutePath, bounds)
                val w = bounds.outWidth.coerceAtLeast(1)
                val h = bounds.outHeight.coerceAtLeast(1)
                val thumb = runCatching {
                    val quick = BitmapOrientationDecoder.decodeUprightArgb8888(
                        jpegBytes = cachedFile.readBytes(),
                        maxPixels = INSTANT_THUMB_DECODE_MAX_PIXELS,
                    )
                    try {
                        BitmapOrientationDecoder.createThumbnail(quick)
                    } finally {
                        if (!quick.isRecycled) quick.recycle()
                    }
                }.getOrNull() ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                val report = RuleReport(
                    rules = emptyList(),
                    usedAiDarkroom = processingMode == ProcessingMode.AI_DARKROOM,
                    aiSummary = if (processingMode == ProcessingMode.AI_DARKROOM) existingAiRecipe?.summary else null,
                    aiModel = if (processingMode == ProcessingMode.AI_DARKROOM) existingAiRecipe?.model else null,
                )
                val saved = mediaStoreSaver.overwriteFromEncodedFile(
                    existingUri = fallbackProcessedUri,
                    displayName = existingDisplayName!!,
                    encodedFile = cachedFile,
                    width = w,
                    height = h,
                    existingOriginalPath = originalSidecarPath,
                    capturedAtMillis = timestamp,
                    report = report,
                    autoControls = GooglePhotosControls.ZERO,
                    saveFolder = saveFolder,
                )
                return ProcessedCapture(
                    contentUri = saved.contentUri,
                    displayName = saved.displayName,
                    thumbnail = thumb,
                    report = report,
                    autoControls = GooglePhotosControls.ZERO,
                    originalSidecarPath = saved.originalSidecarPath ?: originalSidecarPath,
                    reportSidecarPath = saved.reportSidecarPath,
                    thumbnailPath = saved.thumbnailPath,
                    capturedAtMillis = timestamp,
                    aiRecipe = if (processingMode == ProcessingMode.AI_DARKROOM) existingAiRecipe else null,
                    aiFallbackMessage = null,
                )
            }
        }

        val sidecarBytes = readContainedSidecarBytes(originalSidecarPath)
        val hasOriginal = sidecarBytes != null
        val sourceBytes = sidecarBytes ?: appContext.contentResolver
            .openInputStream(fallbackProcessedUri)
            ?.use { it.readBytes() }
            ?: throw IOException("Could not load source photo for reprocessing.")

        var resolvedRecipe: AiPhotoRecipe? = if (processingMode == ProcessingMode.AI_DARKROOM) existingAiRecipe else null
        var fallbackNote: String? = null

        if (processingMode == ProcessingMode.AI_DARKROOM && resolvedRecipe == null) {
            if (!allowOfflinePreview) {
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
                        ?: "AI unavailable — saved in True Color."
                }
            } else if (allowOfflinePreview) {
                val proxyBmp = BitmapOrientationDecoder.decodeUprightArgb8888(sourceBytes, maxPixels = 260_000L)
                val proxyRgb = try {
                    RgbImageBridge.toRgbImage(proxyBmp)
                } finally {
                    if (!proxyBmp.isRecycled) proxyBmp.recycle()
                }
                val stats = com.daylight.colorengine.SceneAnalyzer.analyze(proxyRgb)
                val signals = com.daylight.colorengine.RulesCatalog57.extract57RuleSignals(proxyRgb, stats, null)
                resolvedRecipe = com.daylight.colorengine.OnDeviceDecisionModel.predictRecipe(
                    stats = stats,
                    signals = signals,
                    width = proxyRgb.width,
                    height = proxyRgb.height,
                )
            }
        }

        val effectiveConfig = config.copy(
            enable57Rules = true,
            aiRecipe = if (processingMode == ProcessingMode.AI_DARKROOM) resolvedRecipe else null,
        )

        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            // CRITICAL FIX: never double-cook an already-processed photo when its original aged out!
            val rendered = renderAdjustedFrame(
                sourceBytes = sourceBytes,
                hasOriginalSidecar = hasOriginal,
                config = effectiveConfig,
                delta = GooglePhotosControls.ZERO,
                previousControls = GooglePhotosControls.ZERO,
                maxPixels = maxPixels,
            )
            try {
                val thumbnail = BitmapOrientationDecoder.createThumbnail(rendered.bitmap)
                val resultMode = if (rendered.report.usedAiDarkroom) {
                    ProcessingMode.AI_DARKROOM
                } else {
                    ProcessingMode.RULES_57
                }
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
                        onEncodedJpeg = { canonicalName, tmp ->
                            if (!allowOfflinePreview) {
                                storeCachedModeFile(canonicalName, resultMode, tmp)
                            }
                        },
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
        val isJpeg = ExternalPhotoIntentParser.isJpegBytes(rawBytes)
        val capturedAt = if (isJpeg) {
            extractExifDateTakenMillis(rawBytes) ?: System.currentTimeMillis()
        } else {
            System.currentTimeMillis()
        }
        val normalizedJpegBytes = if (isJpeg) {
            rawBytes
        } else {
            normalizeNonJpegToUprightJpeg(rawBytes)
        }
        val importedFrame = CapturedFrame(
            jpegBytes = normalizedJpegBytes,
            rotationDegrees = 0,
            capturedAtMillis = capturedAt,
        )
        return processAndSave(
            frame = importedFrame,
            config = config.copy(aiRecipe = null),
            saveFolder = saveFolder,
            processingMode = processingMode,
            geminiApiKey = geminiApiKey,
            geminiModel = geminiModel,
        )
    }

    private fun readContainedSidecarBytes(path: String?): ByteArray? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!RecentShotsStore.isContainedInDirectory(file, mediaStoreSaver.originalsDirectory)) return null
        if (!file.exists() || !file.isFile) return null
        val cached = lastCachedOriginal
        if (cached != null && cached.first == path) {
            return cached.second
        }
        return runCatching { file.readBytes() }.getOrNull()?.also { bytes ->
            lastCachedOriginal = path to bytes
        }
    }

    private fun readBoundedUriBytes(uri: Uri): ByteArray {
        if (!ExternalPhotoIntentParser.isAllowedImportScheme(uri.scheme)) {
            throw SecurityException("Only content:// photo URIs are permitted for import.")
        }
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

    private fun extractExifDateTakenMillis(jpegBytes: ByteArray): Long? {
        return runCatching {
            val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
            val rawDate = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                ?: return@runCatching null
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(rawDate)?.time
        }.getOrNull()
    }

    private fun ensureOriginalExifOrientation(jpegBytes: ByteArray, rotationDegrees: Int): ByteArray {
        val normRot = ((rotationDegrees % 360) + 360) % 360
        if (normRot == 0 || jpegBytes.isEmpty()) return jpegBytes
        val existingOrientation = runCatching {
            ExifInterface(ByteArrayInputStream(jpegBytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)

        if (existingOrientation != ExifInterface.ORIENTATION_UNDEFINED &&
            existingOrientation != ExifInterface.ORIENTATION_NORMAL
        ) {
            return jpegBytes
        }

        val targetOrientation = when (normRot) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> return jpegBytes
        }

        val tmp = File(appContext.cacheDir, "orig_orient_${System.nanoTime()}.tmp.jpg")
        return try {
            tmp.writeBytes(jpegBytes)
            val exif = ExifInterface(tmp.absolutePath)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, targetOrientation.toString())
            exif.saveAttributes()
            tmp.readBytes()
        } catch (_: Throwable) {
            jpegBytes
        } finally {
            tmp.delete()
        }
    }

    private fun normalizeNonJpegToUprightJpeg(rawBytes: ByteArray): ByteArray {
        return executeWithOomFallback(buildRetryPixelCeilings()) { maxPixels ->
            val decoded = BitmapOrientationDecoder.decodeUprightArgb8888(
                jpegBytes = rawBytes,
                fallbackRotationDegrees = 0,
                maxPixels = maxPixels,
            )
            // Composite transparent PNG/WebP cleanly over white rather than harsh black.
            val opaque = if (decoded.hasAlpha()) {
                val flattened = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(flattened)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(decoded, 0f, 0f, null)
                decoded.recycle()
                flattened
            } else {
                decoded
            }
            try {
                val baos = ByteArrayOutputStream()
                val ok = opaque.compress(Bitmap.CompressFormat.JPEG, 95, baos)
                if (!ok) throw IOException("Could not convert imported image.")
                baos.toByteArray()
            } finally {
                if (!opaque.isRecycled) opaque.recycle()
            }
        }
    }

    private fun tryRenderTrueColorGpu(
        decodedBitmap: Bitmap,
        rgbInput: com.daylight.colorengine.RgbImage,
        config: DaylightConfig,
    ): RenderedBitmap? {
        if (config.aiRecipe != null) return null
        val plan = DaylightEngine.prepareTrueColorGpuPlan(rgbInput, config)
        if (plan.needsCpuFallback) return null
        val uniforms = plan.uniforms ?: return null
        val report = plan.report ?: return null
        val gpuBitmap = gpuRenderer.render(
            sourceBitmap = decodedBitmap,
            uniforms = uniforms,
            skinField = plan.skinField,
            skinFieldWidth = plan.skinFieldWidth,
            skinFieldHeight = plan.skinFieldHeight,
        ) ?: return null
        return RenderedBitmap(
            bitmap = gpuBitmap,
            report = report,
            autoControls = plan.autoControls,
        )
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
        return try {
            val rgbInput = RgbImageBridge.toRgbImage(decodedBitmap)
            val gpuRendered = tryRenderTrueColorGpu(decodedBitmap, rgbInput, config)
            if (gpuRendered != null) {
                gpuRendered
            } else {
                val result = DaylightEngine.processInPlace(rgbInput, config)
                RenderedBitmap(
                    bitmap = RgbImageBridge.toBitmap(result.image),
                    report = result.report,
                    autoControls = result.autoControls,
                )
            }
        } finally {
            if (!decodedBitmap.isRecycled) {
                decodedBitmap.recycle()
            }
        }
    }

    private fun renderAdjustedFrame(
        sourceBytes: ByteArray,
        hasOriginalSidecar: Boolean,
        config: DaylightConfig,
        delta: GooglePhotosControls,
        previousControls: GooglePhotosControls,
        maxPixels: Long,
    ): RenderedBitmap {
        val decoded = BitmapOrientationDecoder.decodeUprightArgb8888(
            jpegBytes = sourceBytes,
            maxPixels = maxPixels,
        )
        return try {
            val rgbInput = RgbImageBridge.toRgbImage(decoded)
            if (hasOriginalSidecar && delta.isZero() && config.aiRecipe == null) {
                val gpuRendered = tryRenderTrueColorGpu(decoded, rgbInput, config)
                if (gpuRendered != null) {
                    val mergedControls = if (previousControls.isZero()) {
                        gpuRendered.autoControls
                    } else {
                        CumulativeAdjustMath.combine(previousControls, delta)
                    }
                    return gpuRendered.copy(autoControls = mergedControls)
                }
            }
            val (outputRgb, report, controls) = if (hasOriginalSidecar) {
                val baseRes = DaylightEngine.processWithAdjustmentsInPlace(rgbInput, config, delta)
                // If user already had cumulative adjustments saved, apply delta cleanly on top when needed.
                val mergedControls = if (previousControls.isZero()) baseRes.autoControls else CumulativeAdjustMath.combine(previousControls, delta)
                Triple(baseRes.image, baseRes.report, mergedControls)
            } else {
                val adjusted = if (delta.isZero()) rgbInput else DaylightEngine.applyControlDelta(rgbInput, delta, inPlace = true)
                Triple(adjusted, RuleReport(emptyList()), CumulativeAdjustMath.combine(previousControls, delta))
            }
            RenderedBitmap(
                bitmap = RgbImageBridge.toBitmap(outputRgb),
                report = report,
                autoControls = controls,
            )
        } finally {
            if (!decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    companion object {
        private const val INSTANT_THUMB_DECODE_MAX_PIXELS: Long = 160_000L
        private const val MAX_IMPORT_BYTES: Long = 50L * 1024L * 1024L
        private const val MAX_CACHED_MODE_FILES: Int = 12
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
