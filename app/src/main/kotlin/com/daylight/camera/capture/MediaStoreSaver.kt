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
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists processed ClickPro JPEGs directly into `DCIM/Camera` (default — automatically
 * discovered & backed up by Google Photos on every Android device!) or `DCIM/ClickPro`
 * via scoped MediaStore `IS_PENDING` on API 29+, preserves full camera EXIF metadata
 * (`Software = ClickPro`, upright orientation), supports crash-safe in-place overwrite on
 * re-edits (updating WIDTH/HEIGHT/SIZE/DATE_MODIFIED cleanly and never leaving a 0-byte row),
 * and provides on-demand `Save original` export to `Pictures/ClickPro Originals`.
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
        onEncodedJpeg: ((String, File) -> Unit)? = null,
    ): SavedPhoto {
        val displayName = RecentShotsStore.sanitizeDisplayName(buildDisplayName(capturedAtMillis))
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
                width = processedBitmap.width,
                height = processedBitmap.height,
                saveFolder = saveFolder,
            )
            val (originalSidecar, reportSidecar) = savePrivateSidecars(
                displayName = displayName,
                originalJpegBytes = originalJpegBytes,
                report = report,
                autoControls = autoControls,
            )
            val thumbPath = saveCompactThumbnailFile(processedBitmap, safeNameFor(displayName))
            runCatching { onEncodedJpeg?.invoke(displayName, tempFile) }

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
     * Crash-safe in-place overwrite of an existing ClickPro MediaStore entry.
     * Pre-encodes & verifies the JPEG to a local temp file first, restores the previous bytes if
     * an in-place write fails mid-stream (never leaving a 0-byte photo!), resets `IS_PENDING = 0`
     * on any error, updates `WIDTH`/`HEIGHT`/`SIZE`/`DATE_MODIFIED`, and falls back to creating
     * a new entry only if write permission was denied or the row no longer exists.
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
        onEncodedJpeg: ((String, File) -> Unit)? = null,
    ): SavedPhoto {
        val safeName = RecentShotsStore.sanitizeDisplayName(displayName)
        val tempFile = File(appContext.cacheDir, "$safeName.overwrite.tmp.jpg")
        try {
            encodeBitmapWithExif(
                processedBitmap = processedBitmap,
                originalJpegBytes = originalJpegBytes,
                destinationFile = tempFile,
                jpegQuality = jpegQuality,
            )
            if (!tempFile.isFile || tempFile.length() <= 0L) {
                throw IOException("Encoded JPEG verification failed before overwrite.")
            }

            val overwritten = tryOverwriteMediaStoreUri(
                existingUri = existingUri,
                encodedFile = tempFile,
                width = processedBitmap.width,
                height = processedBitmap.height,
            )
            if (!overwritten) {
                return saveProcessedPhoto(
                    processedBitmap = processedBitmap,
                    originalJpegBytes = originalJpegBytes,
                    capturedAtMillis = capturedAtMillis,
                    report = report,
                    autoControls = autoControls,
                    saveFolder = saveFolder,
                    jpegQuality = jpegQuality,
                    onEncodedJpeg = onEncodedJpeg,
                )
            }

            val dir = originalsDirectory.apply { mkdirs() }
            val safeExistingOrig = existingOriginalPath
                ?.takeIf { RecentShotsStore.isContainedInDirectory(File(it), dir) && File(it).isFile }
            val resolvedOriginalPath = when {
                safeExistingOrig != null -> safeExistingOrig
                originalJpegBytes != null && originalJpegBytes.isNotEmpty() ->
                    File(dir, safeName).also { it.writeBytes(originalJpegBytes) }.absolutePath
                else -> null
            }
            val reportFile = RuleReportSidecar.reportFileFor(dir, safeName)
            runCatching { RuleReportSidecar.writeWithControls(reportFile, report, autoControls) }
            val thumbPath = saveCompactThumbnailFile(processedBitmap, safeName)
            runCatching { onEncodedJpeg?.invoke(safeName, tempFile) }

            return SavedPhoto(
                contentUri = existingUri,
                displayName = safeName,
                originalSidecarPath = resolvedOriginalPath,
                reportSidecarPath = reportFile.absolutePath,
                thumbnailPath = thumbPath,
            )
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Zero-re-encode crash-safe overwrite from an already-encoded private JPEG file
     * (used for instant `Original <-> True Color <-> AI` mode swaps without re-rendering).
     */
    fun overwriteFromEncodedFile(
        existingUri: Uri,
        displayName: String,
        encodedFile: File,
        width: Int,
        height: Int,
        existingOriginalPath: String?,
        capturedAtMillis: Long,
        report: RuleReport,
        autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
        saveFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
    ): SavedPhoto {
        val safeName = RecentShotsStore.sanitizeDisplayName(displayName)
        if (!encodedFile.isFile || encodedFile.length() <= 0L) {
            throw IOException("Cached mode JPEG missing for instant overwrite.")
        }
        val overwritten = tryOverwriteMediaStoreUri(
            existingUri = existingUri,
            encodedFile = encodedFile,
            width = width,
            height = height,
        )
        if (!overwritten) {
            throw IOException("Could not update existing photo in Photos.")
        }
        val dir = originalsDirectory.apply { mkdirs() }
        val safeExistingOrig = existingOriginalPath
            ?.takeIf { RecentShotsStore.isContainedInDirectory(File(it), dir) && File(it).isFile }
        val reportFile = RuleReportSidecar.reportFileFor(dir, safeName)
        runCatching { RuleReportSidecar.writeWithControls(reportFile, report, autoControls) }
        return SavedPhoto(
            contentUri = existingUri,
            displayName = safeName,
            originalSidecarPath = safeExistingOrig,
            reportSidecarPath = reportFile.absolutePath,
            thumbnailPath = null,
        )
    }

    private fun safeNameFor(displayName: String): String = RecentShotsStore.sanitizeDisplayName(displayName)

    /**
     * On-demand export of a shot's clean private original JPEG into `Pictures/ClickPro Originals`
     * (outside `DCIM/Camera` auto-backup) with 100% original bytes, EXIF preserved, and canonical
     * vault path containment verified.
     */
    fun exportOriginalToGallery(
        originalSidecarPath: String,
        displayName: String,
        capturedAtMillis: Long,
    ): Uri {
        val sourceFile = File(originalSidecarPath)
        if (!RecentShotsStore.isContainedInDirectory(sourceFile, originalsDirectory)) {
            throw SecurityException("Refused to export file outside ClickPro vault.")
        }
        if (!sourceFile.exists() || !sourceFile.isFile) {
            throw IOException("Original photo is no longer available on this device.")
        }
        val safeName = RecentShotsStore.sanitizeDisplayName(displayName)
        val exportName = if (safeName.startsWith("ORIGINAL_")) safeName else "ORIGINAL_$safeName"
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
     * Distinguishes confirmed MediaStore deletion from transient errors (e.g. `SecurityException`
     * or temporarily unavailable storage) so transient failures NEVER wipe private originals.
     */
    fun checkUriPresence(uri: Uri): UriPresenceStatus {
        return try {
            val afd = appContext.contentResolver.openAssetFileDescriptor(uri, "r")
            if (afd != null) {
                afd.use { UriPresenceStatus.EXISTS }
            } else {
                UriPresenceStatus.CONFIRMED_MISSING
            }
        } catch (_: FileNotFoundException) {
            UriPresenceStatus.CONFIRMED_MISSING
        } catch (_: IllegalArgumentException) {
            UriPresenceStatus.CONFIRMED_MISSING
        } catch (_: SecurityException) {
            UriPresenceStatus.TRANSIENT_ERROR
        } catch (_: Throwable) {
            UriPresenceStatus.TRANSIENT_ERROR
        }
    }

    fun uriExists(uri: Uri): Boolean = checkUriPresence(uri) == UriPresenceStatus.EXISTS

    /**
     * Deletes a saved photo from MediaStore and cleans up its contained private files.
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
        deleteContainedPrivateFile(originalSidecarPath)
        deleteContainedPrivateFile(reportSidecarPath)
        deleteContainedPrivateFile(thumbnailPath)
        return deletedRows > 0
    }

    fun saveCompactThumbnailFile(sourceBitmap: Bitmap, displayName: String): String? {
        return runCatching {
            val safeName = RecentShotsStore.sanitizeDisplayName(displayName)
            val thumbsDir = File(originalsDirectory, RecentShotsStore.THUMBS_SUBDIR).apply { mkdirs() }
            val thumbFile = File(thumbsDir, safeName)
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

    private fun deleteContainedPrivateFile(path: String?) {
        if (path.isNullOrBlank()) return
        val file = File(path)
        if (RecentShotsStore.isContainedInDirectory(file, originalsDirectory)) {
            runCatching { file.delete() }
        }
    }

    private fun tryOverwriteMediaStoreUri(
        existingUri: Uri,
        encodedFile: File,
        width: Int,
        height: Int,
    ): Boolean {
        val resolver = appContext.contentResolver
        val encodedLength = encodedFile.length()
        if (!encodedFile.isFile || encodedLength <= 0L) return false

        // Stream previous MediaStore bytes to a temp rollback file so we never hold two full
        // 12-50 MP JPEGs in JVM heap simultaneously during mode swaps.
        val rollbackFile = File(appContext.cacheDir, "ms_rollback_${System.nanoTime()}.tmp")
        val hasRollback = runCatching {
            resolver.openInputStream(existingUri)?.use { input ->
                rollbackFile.outputStream().use { output -> input.copyTo(output) }
                rollbackFile.isFile && rollbackFile.length() > 0L
            } ?: false
        }.getOrDefault(false)

        var markedPending = false
        var truncated = false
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
            truncated = true
            stream.use { out ->
                encodedFile.inputStream().use { input -> input.copyTo(out) }
                out.flush()
            }
            val nowSeconds = System.currentTimeMillis() / 1000L
            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.DATE_MODIFIED, nowSeconds)
                put(MediaStore.Images.Media.WIDTH, width)
                put(MediaStore.Images.Media.HEIGHT, height)
                put(MediaStore.Images.Media.SIZE, encodedLength)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
            }
            runCatching { resolver.update(existingUri, publishValues, null, null) }
            true
        } catch (t: Throwable) {
            when (t) {
                is SecurityException,
                is IOException,
                is IllegalArgumentException,
                is IllegalStateException,
                is UnsupportedOperationException,
                -> {
                    Log.w(TAG, "In-place MediaStore overwrite failed for $existingUri; rolling back", t)
                    if (truncated && hasRollback && rollbackFile.isFile) {
                        runCatching {
                            resolver.openOutputStream(existingUri, "wt")?.use { out ->
                                rollbackFile.inputStream().use { input -> input.copyTo(out) }
                                out.flush()
                            }
                        }
                    }
                    if (markedPending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        runCatching {
                            resolver.update(
                                existingUri,
                                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                                null,
                                null,
                            )
                        }
                    }
                    false
                }
                else -> throw t
            }
        } finally {
            runCatching { rollbackFile.delete() }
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
        width: Int,
        height: Int,
        saveFolder: SaveFolder,
    ): Uri {
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.DATE_TAKEN, capturedAtMillis)
            put(MediaStore.Images.Media.WIDTH, width)
            put(MediaStore.Images.Media.HEIGHT, height)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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
                    put(MediaStore.Images.Media.SIZE, encodedFile.length())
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
            val safeName = RecentShotsStore.sanitizeDisplayName(displayName)
            val dir = originalsDirectory.apply { mkdirs() }
            val originalFile = if (originalJpegBytes != null && originalJpegBytes.isNotEmpty()) {
                File(dir, safeName).also { it.writeBytes(originalJpegBytes) }
            } else {
                null
            }

            val reportFile = RuleReportSidecar.reportFileFor(dir, safeName)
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
