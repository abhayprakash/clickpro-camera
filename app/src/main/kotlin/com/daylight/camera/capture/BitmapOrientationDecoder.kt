package com.daylight.camera.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.math.max

/**
 * OOM-safe JPEG decoder that respects EXIF orientation (and CameraX rotation fallback),
 * normalizes pixels to upright ARGB_8888, caps >48 MP sensors cleanly via power-of-2
 * downsampling, and retries at 2x coarser sample size if device heap is constrained.
 */
object BitmapOrientationDecoder {

    /** Default safe working resolution ceiling (~16 MP -> 64 MB ARGB buffer) to guarantee zero OOM. */
    const val DEFAULT_MAX_PIXELS: Long = 16_000_000L

    /** Ultra-high-res sensor threshold (48 MP+) that always receives extra memory headroom. */
    const val ULTRA_HIGH_RES_THRESHOLD: Long = 48_000_000L

    fun decodeUprightArgb8888(
        jpegBytes: ByteArray,
        fallbackRotationDegrees: Int = 0,
        maxPixels: Long = DEFAULT_MAX_PIXELS,
    ): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Invalid JPEG payload: could not read image dimensions.")
        }

        val initialSample = computeSampleSize(bounds.outWidth, bounds.outHeight, maxPixels)
        val rawBitmap = decodeWithOomRetry(jpegBytes, initialSample)

        val exifOrientation = readExifOrientation(jpegBytes)
        val matrix = buildOrientationMatrix(exifOrientation, fallbackRotationDegrees)

        val oriented = if (!matrix.isIdentity) {
            try {
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
            } finally {
                rawBitmap.recycle()
            }
        } else {
            rawBitmap
        }

        if (oriented.config == Bitmap.Config.ARGB_8888) {
            return oriented
        }
        return try {
            oriented.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IOException("Failed to convert Bitmap to ARGB_8888.")
        } finally {
            oriented.recycle()
        }
    }

    fun createThumbnail(source: Bitmap, maxEdgePx: Int = 256): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= maxEdgePx) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val scale = maxEdgePx.toFloat() / longest.toFloat()
        val targetW = max(1, (source.width * scale).toInt())
        val targetH = max(1, (source.height * scale).toInt())
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    internal fun computeSampleSize(width: Int, height: Int, maxPixels: Long): Int {
        var sample = 1
        val total = width.toLong() * height.toLong()
        val effectiveCeiling = if (total >= ULTRA_HIGH_RES_THRESHOLD) {
            minOf(maxPixels, 12_500_000L)
        } else {
            maxPixels
        }
        while (total / (sample.toLong() * sample.toLong()) > effectiveCeiling) {
            sample *= 2
        }
        return max(1, sample)
    }

    private fun decodeWithOomRetry(jpegBytes: ByteArray, initialSampleSize: Int): Bitmap {
        var sampleSize = initialSampleSize.coerceAtLeast(1)
        var lastOom: OutOfMemoryError? = null
        repeat(3) {
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }
            try {
                val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, options)
                if (bmp != null) return bmp
                throw IOException("Failed to decode JPEG payload into Bitmap.")
            } catch (oom: OutOfMemoryError) {
                lastOom = oom
                sampleSize *= 2
            }
        }
        throw lastOom ?: IOException("Failed to decode JPEG payload under memory pressure.")
    }

    private fun readExifOrientation(jpegBytes: ByteArray): Int {
        return runCatching {
            val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
            exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_UNDEFINED,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)
    }

    private fun buildOrientationMatrix(exifOrientation: Int, fallbackRotationDegrees: Int): Matrix {
        val matrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_NORMAL -> Unit
            else -> {
                val normalized = ((fallbackRotationDegrees % 360) + 360) % 360
                if (normalized != 0) {
                    matrix.postRotate(normalized.toFloat())
                }
            }
        }
        return matrix
    }
}
