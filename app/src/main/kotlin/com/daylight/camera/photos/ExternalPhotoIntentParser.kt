package com.daylight.camera.photos

import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * Parses incoming Android `ACTION_SEND` (Share -> ClickPro) and `ACTION_EDIT` (Edit in ClickPro)
 * intents so photos taken in any other camera app or saved in Google Photos can be processed
 * directly with ClickPro's 57 photography rules or Gemini AI Darkroom.
 */
object ExternalPhotoIntentParser {

    /**
     * Pure JVM-testable check for whether an intent action + MIME type represents an editable image.
     */
    fun isSupportedImageIntent(action: String?, mimeType: String?): Boolean {
        val validAction = action == Intent.ACTION_SEND || action == Intent.ACTION_EDIT
        if (!validAction) return false
        return mimeType == null || mimeType.startsWith("image/", ignoreCase = true)
    }

    /**
     * Pure JVM-testable JPEG SOI magic-byte check (`0xFF 0xD8`).
     */
    fun isJpegBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0xD8
    }

    /**
     * Extracts the shared/edited image [Uri] from an incoming Android [Intent], or `null`
     * when the intent is a normal launcher launch or non-image payload.
     */
    fun extractImageUri(intent: Intent?): Uri? {
        if (intent == null) return null
        if (!isSupportedImageIntent(intent.action, intent.type)) return null

        val directUri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            Intent.ACTION_EDIT -> intent.data
            else -> null
        }
        if (directUri != null) return directUri

        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) {
            return clip.getItemAt(0)?.uri
        }
        return null
    }
}
