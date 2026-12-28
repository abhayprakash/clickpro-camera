package com.daylight.camera.capture

import com.daylight.colorengine.AppliedRule
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.RuleReport
import java.io.File
import java.util.Locale

data class SidecarMetadata(
    val report: RuleReport,
    val autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
)

/**
 * Lightweight, zero-dependency JSON persistence for [RuleReport] + [GooglePhotosControls]
 * sidecars paired with each saved Daylight photo. Backward-compatible with legacy report-only JSON.
 */
object RuleReportSidecar {

    private const val REPORT_SUFFIX = ".report.json"

    fun reportFileFor(originalsDir: File, displayName: String): File {
        return File(originalsDir, "$displayName$REPORT_SUFFIX")
    }

    fun write(targetFile: File, report: RuleReport) {
        writeWithControls(targetFile, report, GooglePhotosControls.ZERO)
    }

    fun writeWithControls(
        targetFile: File,
        report: RuleReport,
        autoControls: GooglePhotosControls,
    ) {
        targetFile.parentFile?.mkdirs()
        targetFile.writeText(serialize(report, autoControls), Charsets.UTF_8)
    }

    fun read(sourceFile: File): RuleReport? = readWithControls(sourceFile)?.report

    fun readWithControls(sourceFile: File): SidecarMetadata? {
        if (!sourceFile.exists() || !sourceFile.isFile) return null
        return runCatching { deserializeWithControls(sourceFile.readText(Charsets.UTF_8)) }.getOrNull()
    }

    /**
     * Keeps the most recent [maxOriginals] image sidecars in [originalsDir] and removes
     * any older image files along with their matching `.report.json` sidecars.
     */
    fun pruneSidecars(originalsDir: File, maxOriginals: Int = 20) {
        val imageFiles = originalsDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(REPORT_SUFFIX) }
            ?.sortedByDescending { it.lastModified() }
            ?: return

        val keepNames = imageFiles.take(maxOriginals).map { it.name }.toSet()
        originalsDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val baseName = file.name.removeSuffix(REPORT_SUFFIX)
            if (baseName !in keepNames) {
                file.delete()
            }
        }
    }

    internal fun serialize(
        report: RuleReport,
        autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
    ): String {
        val sb = StringBuilder(512)
        sb.append("{\n")
        sb.append("  \"horizonAngleDeg\": ")
            .append(String.format(Locale.US, "%.4f", report.horizonAngleDeg))
            .append(",\n")
        sb.append("  \"rules\": [")
        if (report.rules.isNotEmpty()) sb.append("\n")
        report.rules.forEachIndexed { idx, rule ->
            sb.append("    {\"id\": \"")
                .append(escapeJson(rule.id))
                .append("\", \"label\": \"")
                .append(escapeJson(rule.label))
                .append("\", \"strength\": ")
                .append(String.format(Locale.US, "%.4f", rule.strength))
                .append("}")
            if (idx < report.rules.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append(if (report.rules.isNotEmpty()) "  ],\n" else "],\n")
        sb.append("  \"autoControls\": {\n")
        sb.append("    \"brightness\": ").append(autoControls.brightness).append(",\n")
        sb.append("    \"contrast\": ").append(autoControls.contrast).append(",\n")
        sb.append("    \"blackPoint\": ").append(autoControls.blackPoint).append(",\n")
        sb.append("    \"whitePoint\": ").append(autoControls.whitePoint).append(",\n")
        sb.append("    \"highlights\": ").append(autoControls.highlights).append(",\n")
        sb.append("    \"shadows\": ").append(autoControls.shadows).append(",\n")
        sb.append("    \"vignette\": ").append(autoControls.vignette).append(",\n")
        sb.append("    \"saturation\": ").append(autoControls.saturation).append(",\n")
        sb.append("    \"warmth\": ").append(autoControls.warmth).append(",\n")
        sb.append("    \"tint\": ").append(autoControls.tint).append(",\n")
        sb.append("    \"skinTone\": ").append(autoControls.skinTone).append(",\n")
        sb.append("    \"blueTone\": ").append(autoControls.blueTone).append(",\n")
        sb.append("    \"pop\": ").append(autoControls.pop).append(",\n")
        sb.append("    \"straightenDeg\": ")
            .append(String.format(Locale.US, "%.3f", autoControls.straightenDeg))
            .append("\n")
        sb.append("  },\n")
        sb.append("  \"sceneSummary\": {")
        val entries = report.sceneSummary.entries.sortedBy { it.key }
        if (entries.isNotEmpty()) sb.append("\n")
        entries.forEachIndexed { idx, (k, v) ->
            sb.append("    \"")
                .append(escapeJson(k))
                .append("\": ")
                .append(String.format(Locale.US, "%.5f", v))
            if (idx < entries.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append(if (entries.isNotEmpty()) "  }\n}" else "}\n}")
        return sb.toString()
    }

    internal fun deserialize(json: String): RuleReport = deserializeWithControls(json).report

    internal fun deserializeWithControls(json: String): SidecarMetadata {
        val horizonMatch = Regex("\"horizonAngleDeg\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(json)
        val horizonDeg = horizonMatch?.groupValues?.get(1)?.toFloatOrNull() ?: 0f

        val rules = mutableListOf<AppliedRule>()
        val rulesBlock = extractSection(json, "\"rules\"", '[', ']')
        if (rulesBlock != null) {
            val ruleObjRegex = Regex(
                """\{\s*"id"\s*:\s*"((?:[^"\\]|\\.)*)"\s*,\s*"label"\s*:\s*"((?:[^"\\]|\\.)*)"\s*,\s*"strength"\s*:\s*(-?[0-9]+(?:\.[0-9]+)?)\s*\}""",
            )
            ruleObjRegex.findAll(rulesBlock).forEach { m ->
                val id = unescapeJson(m.groupValues[1])
                val label = unescapeJson(m.groupValues[2])
                val strength = m.groupValues[3].toFloatOrNull() ?: 0f
                rules += AppliedRule(id = id, label = label, strength = strength)
            }
        }

        val controlsBlock = extractSection(json, "\"autoControls\"", '{', '}')
        val autoControls = if (controlsBlock != null) {
            GooglePhotosControls(
                brightness = extractIntField(controlsBlock, "brightness"),
                contrast = extractIntField(controlsBlock, "contrast"),
                blackPoint = extractIntField(controlsBlock, "blackPoint"),
                whitePoint = extractIntField(controlsBlock, "whitePoint"),
                highlights = extractIntField(controlsBlock, "highlights"),
                shadows = extractIntField(controlsBlock, "shadows"),
                vignette = extractIntField(controlsBlock, "vignette"),
                saturation = extractIntField(controlsBlock, "saturation"),
                warmth = extractIntField(controlsBlock, "warmth"),
                tint = extractIntField(controlsBlock, "tint"),
                skinTone = extractIntField(controlsBlock, "skinTone"),
                blueTone = extractIntField(controlsBlock, "blueTone"),
                pop = extractIntField(controlsBlock, "pop"),
                straightenDeg = extractFloatField(controlsBlock, "straightenDeg"),
            ).clamped()
        } else {
            GooglePhotosControls.ZERO
        }

        val summary = linkedMapOf<String, Float>()
        val summaryBlock = extractSection(json, "\"sceneSummary\"", '{', '}')
        if (summaryBlock != null) {
            val entryRegex = Regex(""""((?:[^"\\]|\\.)*)"\s*:\s*(-?[0-9]+(?:\.[0-9]+)?)""")
            entryRegex.findAll(summaryBlock).forEach { m ->
                val key = unescapeJson(m.groupValues[1])
                val value = m.groupValues[2].toFloatOrNull()
                if (value != null) {
                    summary[key] = value
                }
            }
        }

        return SidecarMetadata(
            report = RuleReport(
                rules = rules,
                horizonAngleDeg = horizonDeg,
                sceneSummary = summary,
            ),
            autoControls = autoControls,
        )
    }

    private fun extractIntField(block: String, key: String): Int {
        val m = Regex("\"$key\"\\s*:\\s*(-?[0-9]+)").find(block)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun extractFloatField(block: String, key: String): Float {
        val m = Regex("\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(block)
        return m?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
    }

    private fun extractSection(json: String, keyToken: String, open: Char, close: Char): String? {
        val keyIdx = json.indexOf(keyToken)
        if (keyIdx < 0) return null
        val start = json.indexOf(open, startIndex = keyIdx + keyToken.length)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until json.length) {
            val c = json[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return json.substring(start + 1, i)
                    }
                }
            }
        }
        return null
    }

    private fun escapeJson(value: String): String {
        val out = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun unescapeJson(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    '\\' -> out.append('\\')
                    '"' -> out.append('"')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    else -> out.append(next)
                }
                i += 2
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }
}
