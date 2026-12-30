package com.daylight.camera.ai

import android.graphics.Bitmap
import android.util.Base64
import com.daylight.camera.capture.BitmapOrientationDecoder
import com.daylight.camera.capture.RgbImageBridge
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.AiPhotoRecipe
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.SceneTelemetry57
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class AiDirectorException(
    message: String,
    val httpStatus: Int = 0,
    cause: Throwable? = null,
) : IOException(message, cause)

interface AiPhotoDirector {
    fun requestRecipeFromJpeg(
        jpegBytes: ByteArray,
        rotationDegrees: Int = 0,
        apiKey: String,
        model: String = AiDirectorProtocol.DEFAULT_MODEL,
    ): AiPhotoRecipe
}

/**
 * Lean, zero-dependency HTTPS client calling Gemini Helium (`gemini-helium`) directly from Android
 * with a compact `<= 768px` JPEG preview + complete 57-Rule CV telemetry.
 * Strictly non-generative: returns only structured optical/framing/mask recipes executed locally.
 */
class GeminiPhotoDirectorClient(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
) : AiPhotoDirector {

    override fun requestRecipeFromJpeg(
        jpegBytes: ByteArray,
        rotationDegrees: Int,
        apiKey: String,
        model: String,
    ): AiPhotoRecipe {
        val cleanKey = apiKey.trim()
        val useManagedProxy = cleanKey.isEmpty()

        // Decode a compact ~640x480 preview (< 1.5 MB RAM, ~45 KB upload) for fast Gemini response
        val previewBitmap = BitmapOrientationDecoder.decodeUprightArgb8888(
            jpegBytes = jpegBytes,
            fallbackRotationDegrees = rotationDegrees,
            maxPixels = AI_PREVIEW_MAX_PIXELS,
        )
        val previewWidth = previewBitmap.width
        val previewHeight = previewBitmap.height
        val telemetry: SceneTelemetry57
        val jpegBase64: String
        try {
            val rgbProxy = RgbImageBridge.toRgbImage(previewBitmap)
            telemetry = DaylightEngine.analyzeForAi57(rgbProxy)
            val baos = ByteArrayOutputStream(48 * 1024)
            previewBitmap.compress(Bitmap.CompressFormat.JPEG, 78, baos)
            jpegBase64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        } finally {
            if (!previewBitmap.isRecycled) {
                previewBitmap.recycle()
            }
        }

        val cleanModel = if (useManagedProxy) {
            AiDirectorProtocol.DEFAULT_MODEL
        } else {
            model.trim().ifEmpty { AiDirectorProtocol.DEFAULT_MODEL }
        }
        val requestBody = AiDirectorProtocol.buildGeminiRequestBody(
            jpegBase64 = jpegBase64,
            sceneSummary = telemetry.sceneSummary,
            signals57 = telemetry.signals57,
            imageWidth = previewWidth,
            imageHeight = previewHeight,
        )

        val t0 = System.currentTimeMillis()
        val url = URL(
            if (useManagedProxy) MANAGED_PROXY_URL
            else AiDirectorProtocol.buildEndpointUrl(cleanModel),
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (!useManagedProxy) {
                setRequestProperty("x-goog-api-key", cleanKey)
            }
        }

        try {
            conn.outputStream.use { out ->
                out.write(requestBody.toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val elapsedMs = System.currentTimeMillis() - t0

            if (code !in 200..299) {
                throw AiDirectorException(mapHttpError(code, body), httpStatus = code)
            }
            return AiDirectorProtocol.parseAndSanitizeGeminiResponse(
                responseJson = body,
                model = cleanModel,
                elapsedMs = elapsedMs,
            )
        } catch (e: AiDirectorException) {
            throw e
        } catch (e: Exception) {
            throw AiDirectorException("AI connection unavailable. Saved with all 57 rules.", cause = e)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        // ~640x480 ~= 307k-380k pixels -> fast ~45 KB JPEG upload and < 1.5 MB RAM during AI analysis
        private const val AI_PREVIEW_MAX_PIXELS: Long = 380_000L
        const val MANAGED_PROXY_URL: String = "https://clickpro-ai-proxy-1081902975782.us-east1.run.app/api/direct"

        internal fun mapHttpError(statusCode: Int, responseBody: String): String {
            val sanitizedDetail = Regex("\"message\"\\s*:\\s*\"([^\"]{1,120})\"")
                .find(responseBody)?.groupValues?.getOrNull(1)
                ?.replace(Regex("AIza[0-9A-Za-z_-]{10,}"), "[key]")
                ?.trim()
                .orEmpty()
            val detailSuffix = if (sanitizedDetail.isNotEmpty()) " ($sanitizedDetail)" else ""
            if (statusCode == 400 && (responseBody.contains("API_KEY_INVALID", ignoreCase = true) ||
                    responseBody.contains("API key not valid", ignoreCase = true))
            ) {
                return "Invalid Gemini API key$detailSuffix. Create a new key in AI Studio — saved with all 57 rules."
            }
            return when (statusCode) {
                401, 403 -> "Gemini key rejected ($statusCode)$detailSuffix. Create a fresh Authorization key in AI Studio (older unrestricted keys are blocked) and wait ~1 minute."
                402 -> "AI Second Opinion is temporarily unavailable. Your photo is safely saved with all 57 rules."
                429 -> "AI is taking a short break. Try again shortly — your photo is safely saved with all 57 rules."
                404 -> "Selected Gemini model unavailable on this key$detailSuffix. Try Gemini Helium."
                else -> "AI Second Opinion couldn't run ($statusCode). Your photo is safely saved with all 57 rules."
            }
        }
    }
}
