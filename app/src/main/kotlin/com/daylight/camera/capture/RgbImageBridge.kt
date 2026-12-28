package com.daylight.camera.capture

import android.graphics.Bitmap
import com.daylight.colorengine.RgbImage

/**
 * Zero-copy-overhead ARGB_8888 bridge between Android [Bitmap] and pure-JVM [RgbImage].
 * Always honors [RgbImage.width] and [RgbImage.height] on conversion back so future
 * horizon auto-level crops work seamlessly.
 */
object RgbImageBridge {

    fun toRgbImage(bitmap: Bitmap): RgbImage {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return RgbImage(width = width, height = height, argb = pixels)
    }

    fun toBitmap(rgbImage: RgbImage): Bitmap {
        return Bitmap.createBitmap(
            rgbImage.argb,
            rgbImage.width,
            rgbImage.height,
            Bitmap.Config.ARGB_8888,
        )
    }
}
