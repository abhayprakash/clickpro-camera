package com.daylight.camera.capture

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.daylight.camera.data.SaveFolder
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.RuleReport
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists processed ClickPro JPEGs directly into `DCIM/Camera` (default — automatically
 * discovered & backed up by Google Photos on every Android device!) or `DCIM/ClickPro`
 * via scoped MediaStore `IS_PENDING` on API 29+, preserves full camera EXIF metadata
 * (`Software = ClickPro`, upright orientation), supports in-place overwrite on re-edits
 * (zero duplicate spam in Google Photos), on-demand `Save original` export to
 * `Pictures/ClickPro Originals`, and compact private thumbnails + originals managed by
 * [RecentShotsStore] under the `min(100 shots, 400 MB)` dual FIFO cap.
 */
class MediaStoreSaver(private val appContext: Context) {

    val originalsDirectory: File
        get() = File(appContext.filesDir, ORIGINALS_DIR)

    fun saveProcessedPhoto(
        processedBitmap: Bitmap,
        originalJpegBytes: ByteArray?,
        capturedAtMillis: Long,
        report: RuleReport,
        autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
        jpegQuality: Int = 95,
    ): SavedPhoto {
        val displayName = buildDisplayName(capturedAtMillis)
        val tempFile = File(appContext.cacheDir, "$displayName.tmp.jpg")

        try {
            encodeBitmapWithExif(
                processedBitmap = processedBitmap,
                originalJpegBytes = originalJpegBytes,
                destinationFile = tempFile,
                jpegQuality = jpegQuality,
            )

            val contentUri = writeToMediaStore(
                encodedFile = tempFile,
                displayName = displayName,
                capturedAtMillis = capturedAtMillis,
                saveFolder = saveFolder,
            )
            val (originalSidecar, reportSidecar) = savePrivateSidecars(
                displayName = displayName,
                originalJpegBytes = originalJpegBytes,
                report = report,
                autoControls = autoControls,
            )
            val thumbPath = saveCompactThumbnailFile(processedBitmap, displayName)

            return SavedPhoto(
                contentUri = contentUri,
                displayName = displayName,
                originalSidecarPath = originalSidecar?.absolutePath,
                reportSidecarPath = reportSidecar?.absolutePath,
                thumbnailPath = thumbPath,
            )
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Overwrites an existing ClickPro MediaStore entry in-place (`openOutputStream(uri, "wt")`)
     * so re-edits (57 Rules <-> AI or Adjust sliders) produce ZERO duplicate spam in Google Photos.
     * Falls back cleanly to [saveProcessedPhoto] only if the existing URI was moved/deleted or
     * write access was revoked externally.
     */
    fun overwriteProcessedPhoto(
        existingUri: Uri,
        displayName: String,
        processedBitmap: Bitmap,
        originalJpegBytes: ByteArray?,
        existingOriginalPath: String?,
        capturedAtMillis: Long,
        report: RuleReport,
        autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
        jpegQuality: Int = 95,
    ): SavedPhoto {
        val tempFile = File(appContext.cacheDir, "$displayName.overwrite.tmp.jpg")
        try {
            encodeBitmapWithExif(
                processedBitmap = processedBitmap,
                originalJpegBytes = originalJpegBytes,
                destinationFile = tempFile,
                jpegQuality = jpegQuality,
            )

            val overwritten = tryOverwriteMediaStoreUri(existingUri, tempFile)
            if (!overwritten) {
                return saveProcessedPhoto(
                    processedBitmap = processedBitmap,
                    originalJpegBytes = originalJpegBytes,
                    capturedAtMillis = capturedAtMillis,
                    report = report,
                    autoControls = autoControls,
                    saveFolder = saveFolder,
                    jpegQuality = jpegQuality,
                )
            }

            // Preserve existing private original untouched; update `.report.json` & compact thumbnail.
            val dir = originalsDirectory.apply { mkdirs() }
            val resolvedOriginalPath = when {
                !existingOriginalPath.isNullOrBlank() && File(existingOriginalPath).isFile -> existingOriginalPath
                originalJpegBytes != null && originalJpegBytes.isNotEmpty() ->
                    File(dir, displayName).also { it.writeBytes(originalJpegBytes) }.absolutePath
                else -> null
            }
            val reportFile = RuleReportSidecar.reportFileFor(dir, displayName)
            runCatching { RuleReportSidecar.writeWithControls(reportFile, report, autoControls) }
            val thumbPath = saveCompactThumbnailFile(processedBitmap, displayName)

            return SavedPhoto(
                contentUri = existingUri,
                displayName = displayName,
                originalSidecarPath = resolvedOriginalPath,
                reportSidecarPath = reportFile.absolutePath,
                thumbnailPath = thumbPath,
            )
        } finally {
            tempFile.delete()
        }
    }

    /**
     * On-demand export of a shot's clean private original JPEG into `Pictures/ClickPro Originals`
     * (outside `DCIM/Camera` auto-backup) with 100% original bytes and EXIF preserved.
     */
    fun exportOriginalToGallery(
        originalSidecarPath: String,
        displayName: String,
        capturedAtMillis: Long,
    ): Uri {
        val sourceFile = File(originalSidecarPath)
        if (!sourceFile.exists() || !sourceFile.isFile) {
            throw IOException("Original photo is no longer available on this device.")
        }
        val exportName = if (displayName.startsWith("ORIGINAL_")) displayName else "ORIGINAL_$displayName"
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, exportName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.DATE_TAKEN, capturedAtMillis)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, ORIGINALS_EXPORT_RELATIVE_PATH)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore rejected original photo export.")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            } ?: throw IOException("Unable to open MediaStore output stream for original export.")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, publish, null, null)
            }
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    /**
     * Checks whether a persisted MediaStore [Uri] still exists on device (used for silent sync
     * when the user deletes a photo externally inside Google Photos).
     */
    fun uriExists(uri: Uri): Boolean {
        return try {
            appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Deletes a saved photo from MediaStore and cleans up its private original, report, and thumbnail.
     */
    fun deletePhoto(
        contentUri: Uri,
        originalSidecarPath: String?,
        reportSidecarPath: String?,
        thumbnailPath: String? = null,
    ): Boolean {
        val deletedRows = try {
            appContext.contentResolver.delete(contentUri, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to delete MediaStore entry $contentUri", t)
            return false
        }
        originalSidecarPath?.let { path -> runCatching { File(path).delete() } }
        reportSidecarPath?.let { path -> runCatching { File(path).delete() } }
        thumbnailPath?.let { path -> runCatching { File(path).delete() } }
        return deletedRows > 0
    }

    fun saveCompactThumbnailFile(sourceBitmap: Bitmap, displayName: String): String? {
        return runCatching {
            val thumbsDir = File(originalsDirectory, RecentShotsStore.THUMBS_SUBDIR).apply { mkdirs() }
            val thumbFile = File(thumbsDir, displayName)
            val thumbBmp = BitmapOrientationDecoder.createThumbnail(
                source = sourceBitmap,
                maxEdgePx = RecentShotsStore.THUMBNAIL_MAX_EDGE_PX,
            )
            try {
                FileOutputStream(thumbFile).use { out ->
                    thumbBmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                }
            } finally {
                if (!thumbBmp.isRecycled) thumbBmp.recycle()
            }
            thumbFile.absolutePath
        }.getOrNull()
    }

    private fun tryOverwriteMediaStoreUri(existingUri: Uri, encodedFile: File): Boolean {
        val resolver = appContext.contentResolver
        var markedPending = false
        var succeeded = false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                markedPending = runCatching {
                    resolver.update(
                        existingUri,
                        ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 1) },
                        null,
                        null,
                    ) > 0
                }.getOrDefault(false)
            }
            val stream = resolver.openOutputStream(existingUri, "wt")
                ?: throw IOException("Unable to open MediaStore URI for in-place write.")
            stream.use { out ->
                encodedFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            val nowSeconds = System.currentTimeMillis() / 1000L
            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.DATE_MODIFIED, nowSeconds)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
            }
            runCatching { resolver.update(existingUri, publishValues, null, null) }
            succeeded = true
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "In-place MediaStore overwrite denied for $existingUri; falling back to new entry", se)
            false
        } catch (io: IOException) {
            Log.w(TAG, "In-place MediaStore overwrite failed for $existingUri; falling back to new entry", io)
            false
        } catch (iae: IllegalArgumentException) {
            Log.w(TAG, "In-place MediaStore overwrite rejected URI $existingUri; falling back to new entry", iae)
            false
        } finally {
            if (markedPending && !succeeded && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    resolver.update(
                        existingUri,
                        ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                        null,
                        null,
                    )
                }
            }
        }
    }

    private fun encodeBitmapWithExif(
        processedBitmap: Bitmap,
        originalJpegBytes: ByteArray?,
        destinationFile: File,
        jpegQuality: Int,
    ) {
        FileOutputStream(destinationFile).use { out ->
            val ok = processedBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
            if (!ok) throw IOException("Failed to encode processed JPEG.")
        }
        copyExifMetadata(
            sourceJpegBytes = originalJpegBytes,
            destinationFile = destinationFile,
        )
    }

    private fun writeToMediaStore(
        encodedFile: File,
        displayName: String,
        capturedAtMillis: Long,
        saveFolder: SaveFolder,
    ): Uri {
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.DATE_TAKEN, capturedAtMillis)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // DCIM/Camera is automatically indexed & backed up by Google Photos.
                put(MediaStore.Images.Media.RELATIVE_PATH, saveFolder.relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore rejected new photo entry.")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                encodedFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            } ?: throw IOException("Unable to open MediaStore output stream.")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, publish, null, null)
            }
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    private fun copyExifMetadata(sourceJpegBytes: ByteArray?, destinationFile: File) {
        try {
            val dst = ExifInterface(destinationFile.absolutePath)
            if (sourceJpegBytes != null && sourceJpegBytes.isNotEmpty()) {
                val src = ExifInterface(ByteArrayInputStream(sourceJpegBytes))
                for (tag in PRESERVED_EXIF_TAGS) {
                    val value = src.getAttribute(tag)
                    if (!value.isNullOrEmpty()) {
                        dst.setAttribute(tag, value)
                    }
                }
            }
            dst.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            dst.setAttribute(ExifInterface.TAG_SOFTWARE, "ClickPro")
            dst.saveAttributes()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to preserve EXIF metadata for ${destinationFile.name}", t)
        }
    }

    private fun savePrivateSidecars(
        displayName: String,
        originalJpegBytes: ByteArray?,
        report: RuleReport,
        autoControls: GooglePhotosControls,
    ): Pair<File?, File?> {
        return try {
            val dir = originalsDirectory.apply { mkdirs() }
            val originalFile = if (originalJpegBytes != null && originalJpegBytes.isNotEmpty()) {
                File(dir, displayName).also { it.writeBytes(originalJpegBytes) }
            } else {
                null
            }

            val reportFile = RuleReportSidecar.reportFileFor(dir, displayName)
            RuleReportSidecar.writeWithControls(reportFile, report, autoControls)
            originalFile to reportFile
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to write private review sidecars for $displayName", t)
            null to null
        }
    }

    private fun buildDisplayName(timestampMillis: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
        return "CLICKPRO_${formatter.format(Date(timestampMillis))}.jpg"
    }

    companion object {
        private const val TAG = "MediaStoreSaver"
        const val ORIGINALS_DIR = "originals"
        const val ORIGINALS_EXPORT_RELATIVE_PATH = "Pictures/ClickPro Originals"

        private val PRESERVED_EXIF_TAGS = listOf(
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_APERTURE_VALUE,
            ExifInterface.TAG_SHUTTER_SPEED_VALUE,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_METERING_MODE,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
        )
    }
}

data class SavedPhoto(
    val contentUri: Uri,
    val displayName: String,
    val originalSidecarPath: String?,
    val reportSidecarPath: String?,
    val thumbnailPath: String? = null,
)
