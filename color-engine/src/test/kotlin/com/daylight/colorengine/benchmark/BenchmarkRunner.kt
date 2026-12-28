package com.daylight.colorengine.benchmark

import com.daylight.colorengine.DaylightConfig
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.HorizonLeveler
import com.daylight.colorengine.Look
import com.daylight.colorengine.RgbImage
import com.daylight.colorengine.RuleReport
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.FileImageOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * JVM CLI benchmark harness invoked by `gradle :color-engine:renderBenchmarks -Piter=iterN`.
 *
 * Generates:
 * - `after/<basename>.jpg` (JPEG quality 0.95)
 * - `sheets/compare_<basename>.jpg` (crisp darkroom side-by-side "Original" | "Daylight — True Bright")
 * - `sheets/zoom_04_skin.jpg` & `sheets/zoom_02_horizon.jpg` (200% magnification audit crop strips)
 * - `contact_sheet.jpg` (3x2 grid of all 6 side-by-side pairs for fast executive review)
 * - `metrics.json` (complete before & after quantitative colorimetry, skin, sky, halo & horizon metrics)
 * - `report.json` (`RuleReport` per photo)
 */
object BenchmarkRunner {

    @JvmStatic
    fun main(args: Array<String>) {
        System.setProperty("java.awt.headless", "true")

        val inputDir = File(args.getOrNull(0) ?: "test-photos")
        val outputDir = File(args.getOrNull(1) ?: "iterations/iter2")
        val iterName = args.getOrNull(2) ?: "iter2"

        require(inputDir.isDirectory) { "Input test-photos directory not found: ${inputDir.absolutePath}" }
        val photoFiles = inputDir.listFiles { f ->
            f.isFile && (f.name.endsWith(".jpg", ignoreCase = true) || f.name.endsWith(".jpeg", ignoreCase = true))
        }?.sortedBy { it.name } ?: emptyList()

        require(photoFiles.isNotEmpty()) { "No .jpg files found in ${inputDir.absolutePath}" }

        val afterDir = File(outputDir, "after").apply { mkdirs() }
        val sheetsDir = File(outputDir, "sheets").apply { mkdirs() }
        outputDir.mkdirs()

        val config = DaylightConfig(
            look = Look.TRUE_BRIGHT,
            brilliance = 0f,
            autoLevelHorizon = true,
        )

        // Warm up JIT once on a small slice so elapsed_ms reflects steady-state CPU timing
        val warmupImg = decodeToRgbImage(photoFiles.first())
        DaylightEngine.process(
            RgbImage(64, 64, IntArray(64 * 64) { i -> warmupImg.argb[i % warmupImg.pixelCount] }),
            config,
        )

        data class BenchmarkEntry(
            val fileName: String,
            val stem: String,
            val beforeBuffered: BufferedImage,
            val afterBuffered: BufferedImage,
            val beforeMetrics: PhotoMetrics,
            val afterMetrics: PhotoMetrics,
            val report: RuleReport,
            val autoControls: com.daylight.colorengine.GooglePhotosControls,
            val sheetImage: BufferedImage,
        )

        val entries = ArrayList<BenchmarkEntry>(photoFiles.size)

        println("=== Daylight Color Engine Benchmark ($iterName, Look=${config.look.label}) ===")
        for (file in photoFiles) {
            val stem = file.nameWithoutExtension
            val beforeRgb = decodeToRgbImage(file)
            val beforeMetrics = BenchmarkMetrics.measure(beforeRgb, elapsedMs = 0.0)

            val t0 = System.nanoTime()
            val result = DaylightEngine.process(beforeRgb, config)
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0

            // When M6 rotated & cropped the frame, align `before` with identical geometry for pixel-accurate ΔE_OK & halo audit
            val alignedBefore = if (abs(result.report.horizonAngleDeg) >= 0.5f) {
                HorizonLeveler.rotateAndInscribedCrop(beforeRgb, result.report.horizonAngleDeg)
            } else {
                beforeRgb
            }

            val afterMetrics = BenchmarkMetrics.measure(
                image = result.image,
                elapsedMs = elapsedMs,
                alignedBefore = alignedBefore,
                beforeMeanC = beforeMetrics.mean_C,
            )

            // 1. Save after/<stem>.jpg at quality 0.95
            val afterBuffered = rgbImageToBufferedRgb(result.image)
            val afterFile = File(afterDir, "$stem.jpg")
            writeJpeg(afterBuffered, afterFile, quality = 0.95f)

            // 2. Render & save sheets/compare_<stem>.jpg
            val beforeBuffered = rgbImageToBufferedRgb(beforeRgb)
            val compareSheet = renderComparisonSheet(
                before = beforeBuffered,
                after = afterBuffered,
                lookLabel = config.look.label,
            )
            val sheetFile = File(sheetsDir, "compare_$stem.jpg")
            writeJpeg(compareSheet, sheetFile, quality = 0.95f)

            // 2B. Render 200% zoom inspection strips for 01 (jacket+pavement+face), 02 (horizon), and 04 (dark skin & jacket)
            if (stem.startsWith("01_")) {
                val zoomJacket = renderZoomComparisonSheet(
                    before = beforeBuffered,
                    after = afterBuffered,
                    normX0 = 0.42f,
                    normY0 = 0.34f,
                    normX1 = 0.98f,
                    normY1 = 0.84f,
                    zoomFactor = 2.0f,
                    titleRight = "Daylight — ${config.look.label} (200% Face, Jacket & Pavement Check)",
                    drawLevelGuide = false,
                )
                writeJpeg(zoomJacket, File(sheetsDir, "zoom_01_jacket.jpg"), quality = 0.95f)
            }
            if (stem.startsWith("02_")) {
                val zoomHorizon = renderZoomComparisonSheet(
                    before = beforeBuffered,
                    after = afterBuffered,
                    normX0 = 0.30f,
                    normY0 = 0.33f,
                    normX1 = 0.96f,
                    normY1 = 0.59f,
                    zoomFactor = 2.0f,
                    titleRight = "Daylight — ${config.look.label} (200% Horizon Level Check)",
                    drawLevelGuide = true,
                )
                writeJpeg(zoomHorizon, File(sheetsDir, "zoom_02_horizon.jpg"), quality = 0.95f)
            }
            if (stem.startsWith("04_")) {
                val zoomSkin = renderZoomComparisonSheet(
                    before = beforeBuffered,
                    after = afterBuffered,
                    normX0 = 0.27f,
                    normY0 = 0.20f,
                    normX1 = 0.73f,
                    normY1 = 0.78f,
                    zoomFactor = 2.0f,
                    titleRight = "Daylight — ${config.look.label} (200% Dark Skin & Jacket Check)",
                    drawLevelGuide = false,
                )
                writeJpeg(zoomSkin, File(sheetsDir, "zoom_04_skin.jpg"), quality = 0.95f)
            }

            entries += BenchmarkEntry(
                fileName = file.name,
                stem = stem,
                beforeBuffered = beforeBuffered,
                afterBuffered = afterBuffered,
                beforeMetrics = beforeMetrics,
                afterMetrics = afterMetrics,
                report = result.report,
                autoControls = result.autoControls,
                sheetImage = compareSheet,
            )

            println(
                String.format(
                    Locale.US,
                    "  %-24s | p1_L: %.3f->%.3f (Y<5:%4.2f%%) | p50_L: %.3f->%.3f | C: %.4f->%.4f (%+5.1f%%) | dE:%.3f | hor:%5.2f°->%4.2f° | %.0fms",
                    file.name,
                    beforeMetrics.p1_L,
                    afterMetrics.p1_L,
                    afterMetrics.pct_luma8_below_5,
                    beforeMetrics.p50_L,
                    afterMetrics.p50_L,
                    beforeMetrics.mean_C,
                    afterMetrics.mean_C,
                    afterMetrics.mean_C_gain_pct,
                    afterMetrics.mean_delta_e_ok,
                    beforeMetrics.horizon_detected_deg,
                    afterMetrics.residual_horizon_deg,
                    afterMetrics.elapsed_ms,
                ),
            )
        }

        // 3. Render 3x2 executive contact_sheet.jpg
        val contactSheet = renderContactSheet(entries.map { it.stem to it.sheetImage }, iterName, config.look.label)
        writeJpeg(contactSheet, File(outputDir, "contact_sheet.jpg"), quality = 0.93f)

        // 4. Multi-Look renders (Golden & Crisp), trio_showcase.jpg, and GLSL==Kotlin parity_report.json for iter4+
        val extraLookSummaries = LinkedHashMap<String, List<Pair<String, PhotoMetrics>>>()
        if (iterName !in setOf("iter1", "iter2", "iter3")) {
            val goldenAfters = LinkedHashMap<String, BufferedImage>()
            val crispAfters = LinkedHashMap<String, BufferedImage>()
            for (extraLook in listOf(Look.GOLDEN, Look.CRISP)) {
                val slug = extraLook.name.lowercase(Locale.US)
                val lookDir = File(outputDir, "looks/$slug").apply { mkdirs() }
                val lookCfg = DaylightConfig(look = extraLook, brilliance = 0f, autoLevelHorizon = true)
                val lookSheets = ArrayList<Pair<String, BufferedImage>>(entries.size)
                val lookMetricsList = ArrayList<Pair<String, PhotoMetrics>>(entries.size)

                println("=== Rendering Look=${extraLook.label} ($iterName) ===")
                for (entry in entries) {
                    val file = photoFiles.first { it.name == entry.fileName }
                    val beforeRgb = decodeToRgbImage(file)
                    val t0 = System.nanoTime()
                    val res = DaylightEngine.process(beforeRgb, lookCfg)
                    val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
                    val alignedBefore = if (abs(res.report.horizonAngleDeg) >= 0.5f) {
                        HorizonLeveler.rotateAndInscribedCrop(beforeRgb, res.report.horizonAngleDeg)
                    } else {
                        beforeRgb
                    }
                    val lookMetrics = BenchmarkMetrics.measure(
                        image = res.image,
                        elapsedMs = elapsedMs,
                        alignedBefore = alignedBefore,
                        beforeMeanC = entry.beforeMetrics.mean_C,
                    )
                    val outBuf = rgbImageToBufferedRgb(res.image)
                    writeJpeg(outBuf, File(lookDir, "${entry.stem}.jpg"), quality = 0.95f)
                    if (extraLook == Look.GOLDEN) goldenAfters[entry.stem] = outBuf else crispAfters[entry.stem] = outBuf

                    val comp = renderComparisonSheet(entry.beforeBuffered, outBuf, extraLook.label)
                    lookSheets += entry.stem to comp
                    lookMetricsList += entry.fileName to lookMetrics
                    println(
                        String.format(
                            Locale.US,
                            "  %-24s | p1_L: %.3f | p50_L: %.3f | C: %.4f (%+5.1f%%) | clip:%.3f%% | R/B:%.3f",
                            entry.fileName,
                            lookMetrics.p1_L,
                            lookMetrics.p50_L,
                            lookMetrics.mean_C,
                            lookMetrics.mean_C_gain_pct,
                            lookMetrics.clipped_pct,
                            lookMetrics.mean_r_over_b,
                        ),
                    )
                }
                val lookContact = renderContactSheet(lookSheets, iterName, extraLook.label)
                writeJpeg(lookContact, File(outputDir, "contact_sheet_$slug.jpg"), quality = 0.93f)
                extraLookSummaries[extraLook.label] = lookMetricsList
            }

            // Trio showcase: 4 columns per row (Original | True Bright | Golden | Crisp)
            val trioRows = entries.map { entry ->
                TrioRow(
                    stem = entry.stem,
                    original = entry.beforeBuffered,
                    trueBright = entry.afterBuffered,
                    golden = goldenAfters.getValue(entry.stem),
                    crisp = crispAfters.getValue(entry.stem),
                )
            }
            val trioShowcase = renderTrioShowcase(trioRows, iterName)
            writeJpeg(trioShowcase, File(outputDir, "looks/trio_showcase.jpg"), quality = 0.93f)

            // GLSL == Kotlin parity report across all 6 photos x 3 looks
            println("=== Computing GLSL == Kotlin Parity Report ($iterName) ===")
            val parityPairs = ShaderParityEvaluator.evaluateAll(photoFiles)
            val parityJson = ShaderParityEvaluator.buildParityReportJson(iterName, parityPairs)
            File(outputDir, "parity_report.json").writeText(parityJson)
            val maxMean00 = parityPairs.maxOf { it.meanDeltaE00 }
            val maxP9900 = parityPairs.maxOf { it.p99DeltaE00 }
            val maxMeanOk = parityPairs.maxOf { it.meanDeltaEOk }
            println(
                String.format(
                    Locale.US,
                    "  Parity (18 pairs): maxMean_dE00=%.3f (<=1.0), maxP99_dE00=%.3f (<=2.5), maxMean_dE_OK=%.5f (<=0.006)",
                    maxMean00,
                    maxP9900,
                    maxMeanOk,
                ),
            )

            if (iterName !in setOf("iter4", "iter5")) {
                val recipesJson = buildGooglePhotosRecipesJson(
                    iterName = iterName,
                    lookLabel = config.look.label,
                    entries = entries.map { it.fileName to it.autoControls },
                )
                File(outputDir, "google_photos_recipes.json").writeText(recipesJson)
            }
        }

        // 5. Write metrics.json
        val metricsJson = buildMetricsJson(
            iterName = iterName,
            lookLabel = config.look.label,
            entries = entries.map { Triple(it.fileName, it.beforeMetrics, it.afterMetrics) },
            extraLooks = extraLookSummaries,
        )
        File(outputDir, "metrics.json").writeText(metricsJson)

        // 6. Write report.json
        val reportJson = buildReportJson(
            iterName = iterName,
            lookLabel = config.look.label,
            entries = entries.map { it.fileName to it.report },
        )
        File(outputDir, "report.json").writeText(reportJson)

        println("Saved artifacts to ${outputDir.absolutePath}")
    }

    fun decodeToRgbImage(file: File): RgbImage {
        val buffered = ImageIO.read(file)
            ?: error("Failed to decode image: ${file.absolutePath}")
        val w = buffered.width
        val h = buffered.height
        val argb = IntArray(w * h)
        buffered.getRGB(0, 0, w, h, argb, 0, w)
        for (i in argb.indices) {
            argb[i] = argb[i] or -0x1000000
        }
        return RgbImage(w, h, argb)
    }

    private fun rgbImageToBufferedRgb(image: RgbImage): BufferedImage {
        val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        val rgb = IntArray(image.pixelCount) { i -> image.argb[i] and 0x00FFFFFF }
        out.setRGB(0, 0, image.width, image.height, rgb, 0, image.width)
        return out
    }

    private fun renderComparisonSheet(
        before: BufferedImage,
        after: BufferedImage,
        lookLabel: String,
    ): BufferedImage {
        val panelH = max(before.height, after.height)
        val beforeW = (before.width.toDouble() * panelH / before.height).roundToInt()
        val afterW = (after.width.toDouble() * panelH / after.height).roundToInt()

        val outerPad = 28
        val gutter = 20
        val headerH = 48

        val totalW = outerPad * 2 + beforeW + gutter + afterW
        val totalH = outerPad + headerH + panelH + outerPad

        val canvas = BufferedImage(totalW, totalH, BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            g.color = Color(0x0E, 0x0E, 0x10)
            g.fillRect(0, 0, totalW, totalH)

            val imgY = outerPad + headerH
            val leftX = outerPad
            val rightX = outerPad + beforeW + gutter

            g.drawImage(before, leftX, imgY, beforeW, panelH, null)
            g.drawImage(after, rightX, imgY, afterW, panelH, null)

            g.stroke = BasicStroke(1.5f)
            g.color = Color(0x28, 0x28, 0x2E)
            g.drawRect(leftX, imgY, beforeW - 1, panelH - 1)
            g.color = Color(0x3C, 0x35, 0x28)
            g.drawRect(rightX, imgY, afterW - 1, panelH - 1)

            g.font = Font(Font.SANS_SERIF, Font.PLAIN, 20)
            val fm = g.fontMetrics
            val baselineY = outerPad + headerH - 16

            g.color = Color(0x9A, 0x9A, 0xA4)
            g.drawString("Original", leftX + 4, baselineY)

            g.font = Font(Font.SANS_SERIF, Font.BOLD, 20)
            g.color = Color(0xEA, 0xCA, 0x86)
            val rightTitle = "Daylight — $lookLabel"
            val titleW = fm.stringWidth(rightTitle)
            g.drawString(rightTitle, max(rightX + 4, rightX + (afterW - titleW).coerceAtMost(8)), baselineY)
        } finally {
            g.dispose()
        }
        return canvas
    }

    private fun renderZoomComparisonSheet(
        before: BufferedImage,
        after: BufferedImage,
        normX0: Float,
        normY0: Float,
        normX1: Float,
        normY1: Float,
        zoomFactor: Float,
        titleRight: String,
        drawLevelGuide: Boolean,
    ): BufferedImage {
        fun cropNormalized(src: BufferedImage): BufferedImage {
            val x0 = (normX0 * src.width).roundToInt().coerceIn(0, src.width - 2)
            val y0 = (normY0 * src.height).roundToInt().coerceIn(0, src.height - 2)
            val x1 = (normX1 * src.width).roundToInt().coerceIn(x0 + 2, src.width)
            val y1 = (normY1 * src.height).roundToInt().coerceIn(y0 + 2, src.height)
            return src.getSubimage(x0, y0, x1 - x0, y1 - y0)
        }

        val bCrop = cropNormalized(before)
        val aCrop = cropNormalized(after)

        val panelW = (bCrop.width * zoomFactor).roundToInt()
        val panelH = (bCrop.height * zoomFactor).roundToInt()

        val outerPad = 28
        val gutter = 24
        val headerH = 48
        val totalW = outerPad * 2 + panelW * 2 + gutter
        val totalH = outerPad + headerH + panelH + outerPad

        val canvas = BufferedImage(totalW, totalH, BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            g.color = Color(0x0E, 0x0E, 0x10)
            g.fillRect(0, 0, totalW, totalH)

            val imgY = outerPad + headerH
            val leftX = outerPad
            val rightX = outerPad + panelW + gutter

            g.drawImage(bCrop, leftX, imgY, panelW, panelH, null)
            g.drawImage(aCrop, rightX, imgY, panelW, panelH, null)

            if (drawLevelGuide) {
                // Subtle true-horizontal darkroom reference hairline across both panels to verify 0.0° level horizon
                val guideY = imgY + (panelH * 0.44f).roundToInt()
                g.stroke = BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(8f, 6f), 0f)
                g.color = Color(0xEA, 0xCA, 0x86, 150)
                g.drawLine(leftX, guideY, leftX + panelW - 1, guideY)
                g.drawLine(rightX, guideY, rightX + panelW - 1, guideY)
            }

            g.stroke = BasicStroke(1.5f)
            g.color = Color(0x28, 0x28, 0x2E)
            g.drawRect(leftX, imgY, panelW - 1, panelH - 1)
            g.color = Color(0x3C, 0x35, 0x28)
            g.drawRect(rightX, imgY, panelW - 1, panelH - 1)

            val baselineY = outerPad + headerH - 16
            g.font = Font(Font.SANS_SERIF, Font.PLAIN, 20)
            g.color = Color(0x9A, 0x9A, 0xA4)
            g.drawString("Original (200% Zoom)", leftX + 4, baselineY)

            g.font = Font(Font.SANS_SERIF, Font.BOLD, 20)
            g.color = Color(0xEA, 0xCA, 0x86)
            g.drawString(titleRight, rightX + 4, baselineY)
        } finally {
            g.dispose()
        }
        return canvas
    }

    private fun renderContactSheet(
        sheets: List<Pair<String, BufferedImage>>,
        iterName: String,
        lookLabel: String,
    ): BufferedImage {
        val cols = 3
        val rows = (sheets.size + cols - 1) / cols
        val cellW = 1180
        val cellH = 740
        val pad = 28
        val titleH = 64
        val captionH = 32

        val totalW = pad + cols * (cellW + pad)
        val totalH = titleH + pad + rows * (cellH + captionH + pad)

        val canvas = BufferedImage(totalW, totalH, BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            g.color = Color(0x0A, 0x0A, 0x0C)
            g.fillRect(0, 0, totalW, totalH)

            g.font = Font(Font.SANS_SERIF, Font.BOLD, 26)
            g.color = Color(0xEA, 0xCA, 0x86)
            g.drawString("Daylight — $lookLabel ($iterName)", pad, 44)

            sheets.forEachIndexed { i, (stem, sheet) ->
                val col = i % cols
                val row = i / cols
                val cellX = pad + col * (cellW + pad)
                val cellY = titleH + pad + row * (cellH + captionH + pad)

                g.color = Color(0x13, 0x13, 0x17)
                g.fillRoundRect(cellX, cellY, cellW, cellH + captionH, 10, 10)

                val scale = min(
                    (cellW - 16).toDouble() / sheet.width,
                    (cellH - 16).toDouble() / sheet.height,
                )
                val drawW = (sheet.width * scale).roundToInt()
                val drawH = (sheet.height * scale).roundToInt()
                val drawX = cellX + (cellW - drawW) / 2
                val drawY = cellY + (cellH - drawH) / 2

                val scaled = multiStepResize(sheet, drawW, drawH)
                g.drawImage(scaled, drawX, drawY, null)

                g.font = Font(Font.SANS_SERIF, Font.PLAIN, 16)
                g.color = Color(0xB4, 0xB4, 0xBE)
                g.drawString(stem, cellX + 14, cellY + cellH + 20)
            }
        } finally {
            g.dispose()
        }
        return canvas
    }

    private fun multiStepResize(src: BufferedImage, targetW: Int, targetH: Int): BufferedImage {
        var curr = src
        var w = src.width
        var h = src.height
        while (w / 2 >= targetW && h / 2 >= targetH) {
            w = max(targetW, w / 2)
            h = max(targetH, h / 2)
            val tmp = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g2 = tmp.createGraphics()
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g2.drawImage(curr, 0, 0, w, h, null)
            g2.dispose()
            curr = tmp
        }
        if (w != targetW || h != targetH) {
            val out = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB)
            val g2 = out.createGraphics()
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g2.drawImage(curr, 0, 0, targetW, targetH, null)
            g2.dispose()
            curr = out
        }
        return curr
    }

    private fun writeJpeg(image: BufferedImage, file: File, quality: Float) {
        val writers = ImageIO.getImageWritersByFormatName("jpeg")
        check(writers.hasNext()) { "No JPEG ImageIO writer available in JVM" }
        val writer = writers.next()
        try {
            val param = writer.defaultWriteParam
            if (param.canWriteCompressed()) {
                param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                param.compressionQuality = quality.coerceIn(0.1f, 1.0f)
            }
            file.parentFile?.mkdirs()
            if (file.exists()) file.delete()
            FileImageOutputStream(file).use { out ->
                writer.output = out
                writer.write(null, IIOImage(image, null, null), param)
            }
        } finally {
            writer.dispose()
        }
    }

    private data class TrioRow(
        val stem: String,
        val original: BufferedImage,
        val trueBright: BufferedImage,
        val golden: BufferedImage,
        val crisp: BufferedImage,
    )

    private fun renderTrioShowcase(rows: List<TrioRow>, iterName: String): BufferedImage {
        val cols = 4
        val panelW = 540
        val panelH = 420
        val pad = 22
        val gutter = 14
        val titleH = 64
        val colHeaderH = 30
        val captionH = 26

        val totalW = pad * 2 + cols * panelW + (cols - 1) * gutter
        val totalH = titleH + colHeaderH + pad + rows.size * (panelH + captionH + pad)
        val canvas = BufferedImage(totalW, totalH, BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            g.color = Color(0x0A, 0x0A, 0x0C)
            g.fillRect(0, 0, totalW, totalH)

            g.font = Font(Font.SANS_SERIF, Font.BOLD, 26)
            g.color = Color(0xEA, 0xCA, 0x86)
            g.drawString("Daylight — 3 Natural Looks Showcase ($iterName)", pad, 42)

            val headers = listOf("Original", "True Bright (Default)", "Golden", "Crisp")
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 17)
            headers.forEachIndexed { c, label ->
                val x = pad + c * (panelW + gutter)
                g.color = if (c == 0) Color(0x9A, 0x9A, 0xA4) else Color(0xEA, 0xCA, 0x86)
                g.drawString(label, x + 6, titleH + 18)
            }

            rows.forEachIndexed { r, row ->
                val yBase = titleH + colHeaderH + pad + r * (panelH + captionH + pad)
                val imgs = listOf(row.original, row.trueBright, row.golden, row.crisp)
                imgs.forEachIndexed { c, src ->
                    val cellX = pad + c * (panelW + gutter)
                    g.color = Color(0x13, 0x13, 0x17)
                    g.fillRoundRect(cellX, yBase, panelW, panelH, 8, 8)
                    val scale = min((panelW - 8).toDouble() / src.width, (panelH - 8).toDouble() / src.height)
                    val dw = (src.width * scale).roundToInt()
                    val dh = (src.height * scale).roundToInt()
                    val dx = cellX + (panelW - dw) / 2
                    val dy = yBase + (panelH - dh) / 2
                    g.drawImage(multiStepResize(src, dw, dh), dx, dy, null)
                }
                g.font = Font(Font.SANS_SERIF, Font.PLAIN, 15)
                g.color = Color(0xB4, 0xB4, 0xBE)
                g.drawString(row.stem, pad + 6, yBase + panelH + 19)
            }
        } finally {
            g.dispose()
        }
        return canvas
    }

    private fun buildMetricsJson(
        iterName: String,
        lookLabel: String,
        entries: List<Triple<String, PhotoMetrics, PhotoMetrics>>,
        extraLooks: Map<String, List<Pair<String, PhotoMetrics>>> = emptyMap(),
    ): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"iteration\": \"").append(escapeJson(iterName)).append("\",\n")
        sb.append("  \"look\": \"").append(escapeJson(lookLabel)).append("\",\n")
        sb.append("  \"photos\": {\n")
        entries.forEachIndexed { idx, (name, before, after) ->
            sb.append("    \"").append(escapeJson(name)).append("\": {\n")
            sb.append("      \"before\": ").append(formatMetricsObject(before, "      ")).append(",\n")
            sb.append("      \"after\": ").append(formatMetricsObject(after, "      ")).append("\n")
            sb.append("    }").append(if (idx < entries.lastIndex) "," else "").append("\n")
        }
        if (extraLooks.isEmpty()) {
            sb.append("  }\n")
        } else {
            sb.append("  },\n")
            sb.append("  \"looks\": {\n")
            val lookEntries = extraLooks.entries.toList()
            lookEntries.forEachIndexed { lIdx, (lookName, list) ->
                sb.append("    \"").append(escapeJson(lookName)).append("\": {\n")
                list.forEachIndexed { pIdx, (photoName, m) ->
                    sb.append("      \"").append(escapeJson(photoName)).append("\": ")
                        .append(formatMetricsObject(m, "      "))
                        .append(if (pIdx < list.lastIndex) "," else "").append("\n")
                }
                sb.append("    }").append(if (lIdx < lookEntries.lastIndex) "," else "").append("\n")
            }
            sb.append("  }\n")
        }
        sb.append("}\n")
        return sb.toString()
    }

    private fun formatMetricsObject(m: PhotoMetrics, indent: String): String {
        val inner = "$indent  "
        return buildString {
            append("{\n")
            append(inner).append("\"p1_L\": ").append(fmt4(m.p1_L)).append(",\n")
            append(inner).append("\"p5_L\": ").append(fmt4(m.p5_L)).append(",\n")
            append(inner).append("\"p50_L\": ").append(fmt4(m.p50_L)).append(",\n")
            append(inner).append("\"p95_L\": ").append(fmt4(m.p95_L)).append(",\n")
            append(inner).append("\"p99_L\": ").append(fmt4(m.p99_L)).append(",\n")
            append(inner).append("\"pct_L_below_008\": ").append(fmt2(m.pct_L_below_008)).append(",\n")
            append(inner).append("\"pct_luma8_below_5\": ").append(fmt2(m.pct_luma8_below_5)).append(",\n")
            append(inner).append("\"pct_grey_haze\": ").append(fmt2(m.pct_grey_haze)).append(",\n")
            append(inner).append("\"mean_C\": ").append(fmt4(m.mean_C)).append(",\n")
            append(inner).append("\"p90_C\": ").append(fmt4(m.p90_C)).append(",\n")
            append(inner).append("\"p99_C\": ").append(fmt4(m.p99_C)).append(",\n")
            append(inner).append("\"mean_C_gain_pct\": ").append(fmt2(m.mean_C_gain_pct)).append(",\n")
            append(inner).append("\"mean_delta_e_ok\": ").append(fmt4(m.mean_delta_e_ok)).append(",\n")
            append(inner).append("\"clipped_pct\": ").append(fmt3(m.clipped_pct)).append(",\n")
            append(inner).append("\"wb_cct\": ").append(fmt1(m.wb_cct)).append(",\n")
            append(inner).append("\"wb_duv\": ").append(fmt4(m.wb_duv)).append(",\n")
            append(inner).append("\"bright_neutral_mean_b\": ").append(fmt4(m.bright_neutral_mean_b)).append(",\n")
            append(inner).append("\"skin_median_C\": ").append(fmt4(m.skin_median_C)).append(",\n")
            append(inner).append("\"skin_median_h\": ").append(fmt2(m.skin_median_h)).append(",\n")
            append(inner).append("\"skin_median_L\": ").append(fmt4(m.skin_median_L)).append(",\n")
            append(inner).append("\"sky_median_L\": ").append(fmt4(m.sky_median_L)).append(",\n")
            append(inner).append("\"sky_median_C\": ").append(fmt4(m.sky_median_C)).append(",\n")
            append(inner).append("\"sky_median_h\": ").append(fmt2(m.sky_median_h)).append(",\n")
            append(inner).append("\"horizon_detected_deg\": ").append(fmt2(m.horizon_detected_deg)).append(",\n")
            append(inner).append("\"residual_horizon_deg\": ").append(fmt2(m.residual_horizon_deg)).append(",\n")
            append(inner).append("\"halo_overshoot_pct\": ").append(fmt2(m.halo_overshoot_pct)).append(",\n")
            append(inner).append("\"elapsed_ms\": ").append(String.format(Locale.US, "%.2f", m.elapsed_ms)).append(",\n")
            append(inner).append("\"crushed_pct\": ").append(fmt3(m.crushed_pct)).append(",\n")
            append(inner).append("\"p1_luma8\": ").append(fmt1(m.p1_luma8)).append(",\n")
            append(inner).append("\"p50_luma8\": ").append(fmt1(m.p50_luma8)).append(",\n")
            append(inner).append("\"p99_luma8\": ").append(fmt1(m.p99_luma8)).append(",\n")
            append(inner).append("\"mean_r_over_b\": ").append(fmt4(m.mean_r_over_b)).append("\n")
            append(indent).append("}")
        }
    }

    private fun buildReportJson(
        iterName: String,
        lookLabel: String,
        entries: List<Pair<String, RuleReport>>,
    ): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"iteration\": \"").append(escapeJson(iterName)).append("\",\n")
        sb.append("  \"look\": \"").append(escapeJson(lookLabel)).append("\",\n")
        sb.append("  \"reports\": {\n")
        entries.forEachIndexed { idx, (name, report) ->
            sb.append("    \"").append(escapeJson(name)).append("\": {\n")
            sb.append("      \"horizonAngleDeg\": ").append(fmt2(report.horizonAngleDeg)).append(",\n")
            sb.append("      \"rules\": [\n")
            report.rules.forEachIndexed { rIdx, rule ->
                sb.append("        {\"id\": \"").append(escapeJson(rule.id))
                    .append("\", \"label\": \"").append(escapeJson(rule.label))
                    .append("\", \"strength\": ").append(fmt3(rule.strength)).append("}")
                    .append(if (rIdx < report.rules.lastIndex) "," else "").append("\n")
            }
            sb.append("      ],\n")
            sb.append("      \"sceneSummary\": {\n")
            val summaryEntries = report.sceneSummary.entries.toList()
            summaryEntries.forEachIndexed { sIdx, (k, v) ->
                sb.append("        \"").append(escapeJson(k)).append("\": ").append(fmt4(v))
                    .append(if (sIdx < summaryEntries.lastIndex) "," else "").append("\n")
            }
            sb.append("      }\n")
            sb.append("    }").append(if (idx < entries.lastIndex) "," else "").append("\n")
        }
        sb.append("  }\n")
        sb.append("}\n")
        return sb.toString()
    }

    private fun buildGooglePhotosRecipesJson(
        iterName: String,
        lookLabel: String,
        entries: List<Pair<String, com.daylight.colorengine.GooglePhotosControls>>,
    ): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"iteration\": \"").append(escapeJson(iterName)).append("\",\n")
        sb.append("  \"look\": \"").append(escapeJson(lookLabel)).append("\",\n")
        sb.append("  \"recipes\": {\n")
        entries.forEachIndexed { idx, (name, c) ->
            sb.append("    \"").append(escapeJson(name)).append("\": {\n")
            sb.append("      \"lighting\": {\n")
            sb.append("        \"brightness\": ").append(c.brightness).append(",\n")
            sb.append("        \"contrast\": ").append(c.contrast).append(",\n")
            sb.append("        \"blackPoint\": ").append(c.blackPoint).append(",\n")
            sb.append("        \"whitePoint\": ").append(c.whitePoint).append(",\n")
            sb.append("        \"highlights\": ").append(c.highlights).append(",\n")
            sb.append("        \"shadows\": ").append(c.shadows).append(",\n")
            sb.append("        \"vignette\": ").append(c.vignette).append("\n")
            sb.append("      },\n")
            sb.append("      \"color\": {\n")
            sb.append("        \"saturation\": ").append(c.saturation).append(",\n")
            sb.append("        \"warmth\": ").append(c.warmth).append(",\n")
            sb.append("        \"tint\": ").append(c.tint).append(",\n")
            sb.append("        \"skinTone\": ").append(c.skinTone).append(",\n")
            sb.append("        \"blueTone\": ").append(c.blueTone).append("\n")
            sb.append("      },\n")
            sb.append("      \"detailAndGeometry\": {\n")
            sb.append("        \"pop\": ").append(c.pop).append(",\n")
            sb.append("        \"straightenDeg\": ").append(fmt2(c.straightenDeg)).append("\n")
            sb.append("      }\n")
            sb.append("    }").append(if (idx < entries.lastIndex) "," else "").append("\n")
        }
        sb.append("  }\n")
        sb.append("}\n")
        return sb.toString()
    }

    private fun fmt1(v: Float): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Float): String = String.format(Locale.US, "%.2f", v)
    private fun fmt3(v: Float): String = String.format(Locale.US, "%.3f", v)
    private fun fmt4(v: Float): String = String.format(Locale.US, "%.4f", v)

    private fun escapeJson(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
