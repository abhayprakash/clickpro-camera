package com.daylight.camera.capture

import java.io.File

/**
 * Persisted metadata entry for a photo processed by ClickPro (either captured via camera or
 * imported via Edit Any Photo / Share -> ClickPro).
 *
 * Google Photos (`DCIM/Camera`) holds ONLY the final processed photo; this private vault entry
 * links it to ClickPro's bounded private original JPEG, `.report.json`, and compact thumbnail
 * so Before/After wipe, 57-rule inspection, and non-destructive re-edits survive app restarts.
 */
data class RecentShotRecord(
    val id: String,
    val contentUri: String,
    val displayName: String,
    val capturedAtMillis: Long,
    val originalSidecarPath: String?,
    val reportSidecarPath: String?,
    val thumbnailPath: String?,
    val processingMode: String = MODE_RULES_57,
    val hasManualAdjustments: Boolean = false,
    val isImported: Boolean = false,
    val revision: Long = 1L,
) {
    val hasDistinctStyleDot: Boolean
        get() = processingMode == MODE_AI_DARKROOM || hasManualAdjustments

    companion object {
        const val MODE_RULES_57 = "RULES_57"
        const val MODE_AI_DARKROOM = "AI_DARKROOM"
    }
}

/**
 * Zero-dependency, atomic JSON-manifest store for ClickPro's private Recent Shots vault at
 * `filesDir/originals/recent_shots.json`.
 *
 * Enforces a smart dual FIFO cap (`min(100 shots, 400 MB)`):
 * - Total persisted records are bounded at [maxShots] (default 100); evicted oldest records have
 *   their private original JPEG, `.report.json`, and compact thumbnail deleted cleanly.
 * - Total bytes of private original JPEGs are bounded at [maxOriginalBytes] (default 400 MB);
 *   when exceeded, the oldest original JPEG files are deleted first while setting
 *   `originalSidecarPath = null` so the finished photo still appears cleanly in Recent without
 *   any error banner (graceful aging).
 * - [pruneDeletedEntries] silently syncs against external deletions in Google Photos and
 *   immediately reclaims orphaned private files.
 */
class RecentShotsStore(
    val originalsDir: File,
    private val maxShots: Int = MAX_ORIGINALS_COUNT,
    private val maxOriginalBytes: Long = MAX_ORIGINALS_BYTES,
) {
    private val manifestFile: File = File(originalsDir, MANIFEST_FILENAME)
    val thumbsDir: File = File(originalsDir, THUMBS_SUBDIR)

    @Synchronized
    fun loadAll(): List<RecentShotRecord> {
        if (!manifestFile.exists() || !manifestFile.isFile) return emptyList()
        val parsed = runCatching {
            deserialize(manifestFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
        return parsed
            .map { sanitizeMissingFiles(it) }
            .sortedByDescending { it.capturedAtMillis }
    }

    @Synchronized
    fun upsert(record: RecentShotRecord): List<RecentShotRecord> {
        val current = loadAll().toMutableList()
        val existingIdx = current.indexOfFirst { it.id == record.id || it.contentUri == record.contentUri }
        if (existingIdx >= 0) {
            val previous = current[existingIdx]
            // Clean up replaced private files only if paths changed
            if (previous.originalSidecarPath != null && previous.originalSidecarPath != record.originalSidecarPath) {
                runCatching { File(previous.originalSidecarPath).delete() }
            }
            if (previous.reportSidecarPath != null && previous.reportSidecarPath != record.reportSidecarPath) {
                runCatching { File(previous.reportSidecarPath).delete() }
            }
            if (previous.thumbnailPath != null && previous.thumbnailPath != record.thumbnailPath) {
                runCatching { File(previous.thumbnailPath).delete() }
            }
            current[existingIdx] = record
        } else {
            current.add(0, record)
        }

        val sorted = current.sortedByDescending { it.capturedAtMillis }
        val bounded = enforceDualCap(sorted)
        writeManifestAtomically(bounded)
        return bounded
    }

    @Synchronized
    fun remove(shotId: String, deletePrivateFiles: Boolean = true): List<RecentShotRecord> {
        val current = loadAll()
        val target = current.firstOrNull { it.id == shotId } ?: return current
        if (deletePrivateFiles) {
            deleteRecordPrivateFiles(target)
        }
        val remaining = current.filterNot { it.id == shotId }
        writeManifestAtomically(remaining)
        return remaining
    }

    /**
     * Silently removes any persisted record whose MediaStore URI no longer exists (e.g., deleted
     * externally in Google Photos) and immediately deletes its orphaned private original, report,
     * and thumbnail files.
     */
    @Synchronized
    fun pruneDeletedEntries(existsCheck: (String) -> Boolean): List<RecentShotRecord> {
        val current = loadAll()
        if (current.isEmpty()) return emptyList()

        val surviving = mutableListOf<RecentShotRecord>()
        var changed = false
        for (record in current) {
            val exists = runCatching { existsCheck(record.contentUri) }.getOrDefault(false)
            if (exists) {
                surviving += record
            } else {
                deleteRecordPrivateFiles(record)
                changed = true
            }
        }
        val bounded = enforceDualCap(surviving)
        if (changed || bounded != current) {
            writeManifestAtomically(bounded)
        }
        return bounded
    }

    fun thumbnailFileFor(displayName: String): File {
        thumbsDir.mkdirs()
        return File(thumbsDir, displayName)
    }

    private fun enforceDualCap(sortedNewestFirst: List<RecentShotRecord>): List<RecentShotRecord> {
        val keepLimit = maxShots.coerceAtLeast(1)
        val kept = sortedNewestFirst.take(keepLimit).toMutableList()
        val evicted = if (sortedNewestFirst.size > keepLimit) {
            sortedNewestFirst.subList(keepLimit, sortedNewestFirst.size)
        } else {
            emptyList()
        }
        evicted.forEach { deleteRecordPrivateFiles(it) }

        // Enforce 400 MB byte cap across original JPEGs by aging out the oldest originals first
        // while keeping the finished shot's Recent entry intact (originalSidecarPath = null).
        var totalOriginalBytes = kept.sumOf { originalFileSize(it.originalSidecarPath) }
        var idx = kept.lastIndex
        while (totalOriginalBytes > maxOriginalBytes && idx >= 0) {
            val rec = kept[idx]
            val origPath = rec.originalSidecarPath
            if (!origPath.isNullOrBlank()) {
                val file = File(origPath)
                val size = if (file.exists() && file.isFile) file.length() else 0L
                runCatching { file.delete() }
                totalOriginalBytes = (totalOriginalBytes - size).coerceAtLeast(0L)
                kept[idx] = rec.copy(originalSidecarPath = null)
            }
            idx--
        }

        return kept
    }

    private fun sanitizeMissingFiles(record: RecentShotRecord): RecentShotRecord {
        val orig = record.originalSidecarPath?.takeIf { File(it).isFile }
        val rep = record.reportSidecarPath?.takeIf { File(it).isFile }
        val thumb = record.thumbnailPath?.takeIf { File(it).isFile }
        return if (orig == record.originalSidecarPath && rep == record.reportSidecarPath && thumb == record.thumbnailPath) {
            record
        } else {
            record.copy(originalSidecarPath = orig, reportSidecarPath = rep, thumbnailPath = thumb)
        }
    }

    private fun originalFileSize(path: String?): Long {
        if (path.isNullOrBlank()) return 0L
        val file = File(path)
        return if (file.exists() && file.isFile) file.length() else 0L
    }

    private fun deleteRecordPrivateFiles(record: RecentShotRecord) {
        record.originalSidecarPath?.let { runCatching { File(it).delete() } }
        record.reportSidecarPath?.let { runCatching { File(it).delete() } }
        record.thumbnailPath?.let { runCatching { File(it).delete() } }
    }

    private fun writeManifestAtomically(records: List<RecentShotRecord>) {
        originalsDir.mkdirs()
        val tempFile = File(originalsDir, "$MANIFEST_FILENAME.tmp")
        tempFile.writeText(serialize(records), Charsets.UTF_8)
        if (!tempFile.renameTo(manifestFile)) {
            manifestFile.writeText(serialize(records), Charsets.UTF_8)
            tempFile.delete()
        }
    }

    companion object {
        const val MANIFEST_FILENAME = "recent_shots.json"
        const val THUMBS_SUBDIR = "thumbs"
        const val MAX_ORIGINALS_COUNT = 100
        const val MAX_ORIGINALS_BYTES = 400L * 1024L * 1024L
        const val THUMBNAIL_MAX_EDGE_PX = 160

        internal fun serialize(records: List<RecentShotRecord>): String {
            val sb = StringBuilder(records.size * 240 + 32)
            sb.append("{\n  \"version\": 1,\n  \"shots\": [")
            if (records.isNotEmpty()) sb.append("\n")
            records.forEachIndexed { idx, r ->
                sb.append("    {\n")
                sb.append("      \"id\": \"").append(escapeJson(r.id)).append("\",\n")
                sb.append("      \"contentUri\": \"").append(escapeJson(r.contentUri)).append("\",\n")
                sb.append("      \"displayName\": \"").append(escapeJson(r.displayName)).append("\",\n")
                sb.append("      \"capturedAtMillis\": ").append(r.capturedAtMillis).append(",\n")
                sb.append("      \"originalSidecarPath\": ").append(nullableJsonString(r.originalSidecarPath)).append(",\n")
                sb.append("      \"reportSidecarPath\": ").append(nullableJsonString(r.reportSidecarPath)).append(",\n")
                sb.append("      \"thumbnailPath\": ").append(nullableJsonString(r.thumbnailPath)).append(",\n")
                sb.append("      \"processingMode\": \"").append(escapeJson(r.processingMode)).append("\",\n")
                sb.append("      \"hasManualAdjustments\": ").append(r.hasManualAdjustments).append(",\n")
                sb.append("      \"isImported\": ").append(r.isImported).append(",\n")
                sb.append("      \"revision\": ").append(r.revision).append("\n")
                sb.append("    }")
                if (idx < records.lastIndex) sb.append(",")
                sb.append("\n")
            }
            sb.append(if (records.isNotEmpty()) "  ]\n}\n" else "]\n}\n")
            return sb.toString()
        }

        internal fun deserialize(json: String): List<RecentShotRecord> {
            val arrayBody = extractArraySection(json, "\"shots\"") ?: return emptyList()
            val objects = splitTopLevelObjects(arrayBody)
            return objects.mapNotNull { obj ->
                val id = extractStringField(obj, "id") ?: return@mapNotNull null
                val uri = extractStringField(obj, "contentUri") ?: return@mapNotNull null
                val name = extractStringField(obj, "displayName") ?: return@mapNotNull null
                RecentShotRecord(
                    id = id,
                    contentUri = uri,
                    displayName = name,
                    capturedAtMillis = extractLongField(obj, "capturedAtMillis", 0L),
                    originalSidecarPath = extractStringField(obj, "originalSidecarPath"),
                    reportSidecarPath = extractStringField(obj, "reportSidecarPath"),
                    thumbnailPath = extractStringField(obj, "thumbnailPath"),
                    processingMode = extractStringField(obj, "processingMode") ?: RecentShotRecord.MODE_RULES_57,
                    hasManualAdjustments = extractBoolField(obj, "hasManualAdjustments", false),
                    isImported = extractBoolField(obj, "isImported", false),
                    revision = extractLongField(obj, "revision", 1L),
                )
            }
        }

        private fun nullableJsonString(value: String?): String =
            if (value == null) "null" else "\"${escapeJson(value)}\""

        private fun extractArraySection(json: String, keyToken: String): String? {
            val keyIdx = json.indexOf(keyToken)
            if (keyIdx < 0) return null
            val start = json.indexOf('[', startIndex = keyIdx + keyToken.length)
            if (start < 0) return null
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until json.length) {
                val c = json[i]
                if (inString) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == '"') inString = false
                } else {
                    when (c) {
                        '"' -> inString = true
                        '[' -> depth++
                        ']' -> {
                            depth--
                            if (depth == 0) return json.substring(start + 1, i)
                        }
                    }
                }
            }
            return null
        }

        private fun splitTopLevelObjects(body: String): List<String> {
            val results = mutableListOf<String>()
            var depth = 0
            var start = -1
            var inString = false
            var escaped = false
            for (i in body.indices) {
                val c = body[i]
                if (inString) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == '"') inString = false
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> {
                            if (depth == 0) start = i
                            depth++
                        }
                        '}' -> {
                            depth--
                            if (depth == 0 && start >= 0) {
                                results += body.substring(start, i + 1)
                                start = -1
                            }
                        }
                    }
                }
            }
            return results
        }

        private fun extractStringField(obj: String, key: String): String? {
            val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(null|\"((?:[^\"\\\\]|\\\\.)*)\")")
            val m = regex.find(obj) ?: return null
            if (m.groupValues[1] == "null") return null
            return unescapeJson(m.groupValues[2])
        }

        private fun extractLongField(obj: String, key: String, default: Long): Long {
            val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?[0-9]+)")
            return regex.find(obj)?.groupValues?.get(1)?.toLongOrNull() ?: default
        }

        private fun extractBoolField(obj: String, key: String, default: Boolean): Boolean {
            val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(true|false)")
            return regex.find(obj)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: default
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
}
