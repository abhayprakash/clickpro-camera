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

    /** Default safe working resolution ceiling (~13.5 MP — full 12.5 MP Pixel/Samsung capture without OOM). */
    const val DEFAULT_MAX_PIXELS: Long = 13_500_000L

    /** Ultra-high-res sensor threshold (48 MP+) capped cleanly to ~12.5–13.5 MP. */
    const val ULTRA_HIGH_RES_THRESHOLD: Long = 48_000_000L

    private const val MB: Long = 1024L * 1024L

    /**
     * Selects a memory-safe working pixel budget based on the current ART heap ceiling.
     * With `android:largeHeap="true"` (typically 384–512 MB), preserves native 12.5 MP (`4080x3072`)
     * flagship captures while keeping constrained 192–256 MB devices safely below heap limits.
     */
    fun computeSafeMaxPixels(maxHeapBytes: Long = Runtime.getRuntime().maxMemory()): Long {
        return when {
            maxHeapBytes >= 384L * MB -> 13_500_000L
            maxHeapBytes >= 240L * MB -> 9_000_000L
            else -> 5_500_000L
        }
    }

    fun decodeUprightArgb8888(
        jpegBytes: ByteArray,
        fallbackRotationDegrees: Int = 0,
        maxPixels: Long = computeSafeMaxPixels(),
    ): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Invalid JPEG payload: could not read image dimensions.")
        }

        val exifOrientation = readExifOrientation(jpegBytes)
        val matrix = buildOrientationMatrix(exifOrientation, fallbackRotationDegrees)
        var sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxPixels)
        var lastOom: OutOfMemoryError? = null

        repeat(4) {
            var rawBitmap: Bitmap? = null
            var oriented: Bitmap? = null
            try {
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = false
                }
                rawBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, options)
                    ?: throw IOException("Failed to decode JPEG payload into Bitmap.")

                oriented = if (!matrix.isIdentity) {
                    val rotated = Bitmap.createBitmap(
                        rawBitmap,
                        0,
                        0,
                        rawBitmap.width,
                        rawBitmap.height,
                        matrix,
                        true,
                    )
                    if (rotated !== rawBitmap) {
                        rawBitmap.recycle()
                    }
                    rawBitmap = null
                    rotated
                } else {
                    val same = rawBitmap
                    rawBitmap = null
                    same
                }

                if (oriented.config == Bitmap.Config.ARGB_8888) {
                    return oriented
                }
                val converted = oriented.copy(Bitmap.Config.ARGB_8888, false)
                    ?: throw IOException("Failed to convert Bitmap to ARGB_8888.")
                oriented.recycle()
                oriented = null
                return converted
            } catch (oom: OutOfMemoryError) {
                rawBitmap?.let { if (!it.isRecycled) it.recycle() }
                oriented?.let { if (!it.isRecycled) it.recycle() }
                lastOom = oom
                System.gc()
                sampleSize *= 2
            } catch (t: Throwable) {
                rawBitmap?.let { if (!it.isRecycled) it.recycle() }
                oriented?.let { if (!it.isRecycled) it.recycle() }
                throw t
            }
        }
        throw lastOom ?: IOException("Failed to decode JPEG payload under memory pressure.")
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
            minOf(maxPixels, DEFAULT_MAX_PIXELS)
        } else {
            maxPixels
        }
        while (total / (sample.toLong() * sample.toLong()) > effectiveCeiling) {
            sample *= 2
        }
        return max(1, sample)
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
