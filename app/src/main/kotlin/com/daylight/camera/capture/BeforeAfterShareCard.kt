package com.daylight.camera.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Generates an offline, crisp 4:5 (1080×1350) Before/After split-comparison JPEG card
 * ("Original" on left vs "ClickPro · Real Light" on right) inside `cacheDir/shared/` and
 * exposes it via ClickPro's strictly scoped `FileProvider` so users can share their transformation
 * in 1 tap without cluttering their camera roll.
 */
object BeforeAfterShareCard {

    private const val CARD_WIDTH = 1080
    private const val CARD_HEIGHT = 1350
    private const val SHARED_DIR = "shared"
    private const val OUTPUT_FILENAME = "clickpro_before_after.jpg"

    fun renderAndShareUri(
        context: Context,
        original: Bitmap,
        processed: Bitmap,
    ): Uri {
        val card = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(card)
            canvas.drawColor(Color.BLACK)

            val splitX = CARD_WIDTH / 2
            val destRect = Rect(0, 0, CARD_WIDTH, CARD_HEIGHT)

            // Left half: Original
            canvas.save()
            canvas.clipRect(0, 0, splitX, CARD_HEIGHT)
            drawCenterCrop(canvas, original, destRect)
            canvas.restore()

            // Right half: ClickPro
            canvas.save()
            canvas.clipRect(splitX, 0, CARD_WIDTH, CARD_HEIGHT)
            drawCenterCrop(canvas, processed, destRect)
            canvas.restore()

            // Crisp white hairline divider with subtle dark halo
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, 0, 0, 0)
                strokeWidth = 6f
            }
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(235, 255, 255, 255)
                strokeWidth = 3f
            }
            canvas.drawLine(splitX.toFloat(), 0f, splitX.toFloat(), CARD_HEIGHT.toFloat(), haloPaint)
            canvas.drawLine(splitX.toFloat(), 0f, splitX.toFloat(), CARD_HEIGHT.toFloat(), linePaint)

            // Corner pills: "Original" (top-left) and "ClickPro · Real Light" (top-right)
            drawPillTag(canvas, "Original", left = 36f, top = 42f, alignRight = false, goldAccent = false)
            drawPillTag(canvas, "ClickPro · Real Light", left = CARD_WIDTH - 36f, top = 42f, alignRight = true, goldAccent = true)

            val sharedDir = File(context.cacheDir, SHARED_DIR).apply { mkdirs() }
            val outFile = File(sharedDir, OUTPUT_FILENAME)
            FileOutputStream(outFile).use { out ->
                if (!card.compress(Bitmap.CompressFormat.JPEG, 93, out)) {
                    throw IOException("Failed to encode Before/After comparison card.")
                }
            }
            val authority = "${context.packageName}.fileprovider"
            return FileProvider.getUriForFile(context, authority, outFile)
        } finally {
            if (!card.isRecycled) card.recycle()
        }
    }

    private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dst: Rect) {
        val bw = bmp.width.coerceAtLeast(1)
        val bh = bmp.height.coerceAtLeast(1)
        val dstAspect = dst.width().toFloat() / dst.height().toFloat()
        val srcAspect = bw.toFloat() / bh.toFloat()
        val src = if (srcAspect > dstAspect) {
            val cropW = (bh * dstAspect).toInt().coerceIn(1, bw)
            val left = (bw - cropW) / 2
            Rect(left, 0, left + cropW, bh)
        } else {
            val cropH = (bw / dstAspect).toInt().coerceIn(1, bh)
            val top = (bh - cropH) / 2
            Rect(0, top, bw, top + cropH)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bmp, src, dst, paint)
    }

    private fun drawPillTag(
        canvas: Canvas,
        text: String,
        left: Float,
        top: Float,
        alignRight: Boolean,
        goldAccent: Boolean,
    ) {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (goldAccent) Color.rgb(0xE9, 0xC4, 0x6A) else Color.argb(230, 255, 255, 255)
            textSize = 32f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val padH = 26f
        val padV = 14f
        val textW = textPaint.measureText(text)
        val fm = textPaint.fontMetrics
        val textH = fm.descent - fm.ascent
        val pillW = textW + padH * 2f
        val pillH = textH + padV * 2f
        val x0 = if (alignRight) left - pillW else left
        val rect = RectF(x0, top, x0 + pillW, top + pillH)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 10, 10, 12)
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (goldAccent) Color.argb(160, 0xE9, 0xC4, 0x6A) else Color.argb(75, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, bgPaint)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, borderPaint)

        val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(text, x0 + padH, baseline, textPaint)
    }
}
