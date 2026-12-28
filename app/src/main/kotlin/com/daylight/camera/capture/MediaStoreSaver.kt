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
 * Persists processed Daylight JPEGs directly into `DCIM/Camera` (default — automatically
 * discovered & backed up by Google Photos on every Android device!) or `DCIM/Daylight`
 * via scoped MediaStore `IS_PENDING` on API 29+, preserves full camera EXIF metadata
 * (`Software = Daylight`, upright orientation), and stores bounded private original +
 * [RuleReport]/[GooglePhotosControls] sidecars for Last-Photo Review.
 */
class MediaStoreSaver(private val appContext: Context) {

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
            FileOutputStream(tempFile).use { out ->
                val ok = processedBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
                if (!ok) throw IOException("Failed to encode processed JPEG.")
            }

            copyExifMetadata(
                sourceJpegBytes = originalJpegBytes,
                destinationFile = tempFile,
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

            return SavedPhoto(
                contentUri = contentUri,
                displayName = displayName,
                originalSidecarPath = originalSidecar?.absolutePath,
                reportSidecarPath = reportSidecar?.absolutePath,
            )
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Deletes a saved photo from MediaStore and cleans up its private original + report sidecars.
     */
    fun deletePhoto(
        contentUri: Uri,
        originalSidecarPath: String?,
        reportSidecarPath: String?,
    ): Boolean {
        val deletedRows = try {
            appContext.contentResolver.delete(contentUri, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to delete MediaStore entry $contentUri", t)
            return false
        }
        originalSidecarPath?.let { path ->
            runCatching { File(path).delete() }
        }
        reportSidecarPath?.let { path ->
            runCatching { File(path).delete() }
        }
        return deletedRows > 0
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
            val dir = File(appContext.filesDir, ORIGINALS_DIR).apply { mkdirs() }
            val originalFile = if (originalJpegBytes != null && originalJpegBytes.isNotEmpty()) {
                File(dir, displayName).also { it.writeBytes(originalJpegBytes) }
            } else {
                null
            }

            val reportFile = RuleReportSidecar.reportFileFor(dir, displayName)
            RuleReportSidecar.writeWithControls(reportFile, report, autoControls)

            RuleReportSidecar.pruneSidecars(dir, maxOriginals = MAX_PRIVATE_SIDECARS)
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
        private const val ORIGINALS_DIR = "originals"
        private const val MAX_PRIVATE_SIDECARS = 20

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
)
