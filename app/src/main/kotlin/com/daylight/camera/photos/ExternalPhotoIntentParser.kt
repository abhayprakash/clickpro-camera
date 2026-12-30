package com.daylight.camera.photos

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * Parses incoming Android `ACTION_SEND` (Share -> ClickPro) and `ACTION_EDIT` (Edit in ClickPro)
 * intents securely so photos taken in any other camera app or saved in Google Photos can be
 * processed with ClickPro while strictly rejecting unsafe `file://` URIs (blocking private vault
 * exfiltration).
 */
object ExternalPhotoIntentParser {

    /**
     * Pure JVM-testable check for whether an intent action + MIME type represents an editable image.
     * Supports wildcard MIME `ACTION_SEND` intents when [resolvedContentMimeType] confirms an `image/` payload.
     */
    fun isSupportedImageIntent(
        action: String?,
        mimeType: String?,
        resolvedContentMimeType: String? = null,
    ): Boolean {
        val validAction = action == Intent.ACTION_SEND || action == Intent.ACTION_EDIT
        if (!validAction) return false
        if (mimeType == null) return true
        if (mimeType.startsWith("image/", ignoreCase = true)) return true
        if (mimeType == "*/*" && resolvedContentMimeType?.startsWith("image/", ignoreCase = true) == true) {
            return true
        }
        return false
    }

    /**
     * Security check: ONLY `content://` URIs are accepted for external photo import.
     * Blocks `file://` paths (e.g. `file:///data/data/.../files/originals/...`) from being read
     * and copied into public `DCIM/Camera` via an exported intent.
     */
    fun isAllowedImportScheme(scheme: String?): Boolean {
        return scheme != null && scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)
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
     * Extracts a validated `content://` image [Uri] from an incoming Android [Intent], or `null`
     * when the intent is a normal launcher launch, non-image payload, or uses a blocked URI scheme.
     */
    fun extractImageUri(intent: Intent?, contentResolver: ContentResolver? = null): Uri? {
        if (intent == null) return null

        val candidateUri: Uri = when (intent.action) {
            Intent.ACTION_SEND -> {
                val extra = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                extra ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_EDIT -> {
                intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        } ?: return null

        if (!isAllowedImportScheme(candidateUri.scheme)) return null

        val resolvedMime = runCatching { contentResolver?.getType(candidateUri) }.getOrNull()
        if (!isSupportedImageIntent(intent.action, intent.type, resolvedMime)) return null

        return candidateUri
    }
}
