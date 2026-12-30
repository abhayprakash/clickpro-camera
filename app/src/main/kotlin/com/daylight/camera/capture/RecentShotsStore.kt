package com.daylight.camera.capture

import java.io.File

/**
 * Tri-state result for verifying whether a MediaStore URI still exists.
 * Distinguishes confirmed external deletion (`FileNotFoundException`) from transient errors
 * (`SecurityException`, unmounted storage) so transient failures NEVER wipe private originals.
 */
enum class UriPresenceStatus {
    EXISTS,
    CONFIRMED_MISSING,
    TRANSIENT_ERROR,
}

/**
 * Persisted metadata entry for a photo processed by ClickPro (either captured via camera or
 * imported via Edit Any Photo / Share -> ClickPro).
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
 * Hardening guarantees:
 * - Enforces `min(100 shots, 400 MB)` dual FIFO cap with graceful aging (`originalSidecarPath = null`).
 * - Sanitizes `displayName` to basename-only and enforces canonical vault containment before ALL
 *   file reads and deletes (blocks path traversal).
 * - Never holds the manifest lock across binder/ContentResolver I/O during external-delete sync,
 *   and ONLY deletes private files on [UriPresenceStatus.CONFIRMED_MISSING].
 */
class RecentShotsStore(
    val originalsDir: File,
    private val maxShots: Int = MAX_ORIGINALS_COUNT,
    private val maxOriginalBytes: Long = MAX_ORIGINALS_BYTES,
) {
    private val manifestLock = Any()
    private val manifestFile: File = File(originalsDir, MANIFEST_FILENAME)
    val thumbsDir: File = File(originalsDir, THUMBS_SUBDIR)

    fun loadAll(): List<RecentShotRecord> = synchronized(manifestLock) {
        loadAllLocked()
    }

    fun upsert(record: RecentShotRecord): List<RecentShotRecord> = synchronized(manifestLock) {
        val cleanRecord = sanitizeRecordPaths(record)
        val current = loadAllLocked().toMutableList()
        val existingIdx = current.indexOfFirst { it.id == cleanRecord.id || it.contentUri == cleanRecord.contentUri }
        if (existingIdx >= 0) {
            val previous = current[existingIdx]
            if (previous.originalSidecarPath != null && previous.originalSidecarPath != cleanRecord.originalSidecarPath) {
                deleteIfContained(previous.originalSidecarPath)
            }
            if (previous.reportSidecarPath != null && previous.reportSidecarPath != cleanRecord.reportSidecarPath) {
                deleteIfContained(previous.reportSidecarPath)
            }
            if (previous.thumbnailPath != null && previous.thumbnailPath != cleanRecord.thumbnailPath) {
                deleteIfContained(previous.thumbnailPath)
            }
            current[existingIdx] = cleanRecord
        } else {
            current.add(0, cleanRecord)
        }

        val sorted = current.sortedByDescending { it.capturedAtMillis }
        val bounded = enforceDualCapLocked(sorted)
        writeManifestAtomicallyLocked(bounded)
        bounded
    }

    fun remove(shotId: String, deletePrivateFiles: Boolean = true): List<RecentShotRecord> =
        synchronized(manifestLock) {
            val current = loadAllLocked()
            val target = current.firstOrNull { it.id == shotId } ?: return@synchronized current
            if (deletePrivateFiles) {
                deleteRecordPrivateFilesLocked(target)
            }
            val remaining = current.filterNot { it.id == shotId }
            writeManifestAtomicallyLocked(remaining)
            remaining
        }

    /**
     * Backward-compatible boolean presence sync. Runs [existsCheck] OUTSIDE [manifestLock] so
     * concurrent captures/re-edits are never blocked on ContentResolver binder IPC.
     */
    fun pruneDeletedEntries(existsCheck: (String) -> Boolean): List<RecentShotRecord> {
        return pruneDeletedEntriesByStatus { uri ->
            if (runCatching { existsCheck(uri) }.getOrDefault(false)) {
                UriPresenceStatus.EXISTS
            } else {
                UriPresenceStatus.CONFIRMED_MISSING
            }
        }
    }

    /**
     * Lock-free binder sync: snapshots records under lock, checks MediaStore presence OUTSIDE lock,
     * and ONLY evicts records confirmed missing ([UriPresenceStatus.CONFIRMED_MISSING]). Any
     * record added/updated concurrently while binder I/O ran is preserved safely.
     */
    fun pruneDeletedEntriesByStatus(statusCheck: (String) -> UriPresenceStatus): List<RecentShotRecord> {
        val snapshot = loadAll()
        if (snapshot.isEmpty()) return emptyList()

        val confirmedMissingIds = mutableSetOf<String>()
        for (record in snapshot) {
            val status = runCatching { statusCheck(record.contentUri) }
                .getOrDefault(UriPresenceStatus.TRANSIENT_ERROR)
            if (status == UriPresenceStatus.CONFIRMED_MISSING) {
                confirmedMissingIds += record.id
            }
        }

        return synchronized(manifestLock) {
            val latest = loadAllLocked()
            if (confirmedMissingIds.isEmpty()) {
                return@synchronized latest
            }
            val surviving = mutableListOf<RecentShotRecord>()
            var changed = false
            for (record in latest) {
                if (record.id in confirmedMissingIds) {
                    deleteRecordPrivateFilesLocked(record)
                    changed = true
                } else {
                    surviving += record
                }
            }
            val bounded = enforceDualCapLocked(surviving)
            if (changed || bounded != latest) {
                writeManifestAtomicallyLocked(bounded)
            }
            bounded
        }
    }

    fun thumbnailFileFor(displayName: String): File {
        thumbsDir.mkdirs()
        return File(thumbsDir, sanitizeDisplayName(displayName))
    }

    fun isContainedInVault(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return isContainedInDirectory(File(path), originalsDir)
    }

    private fun loadAllLocked(): List<RecentShotRecord> {
        if (!manifestFile.exists() || !manifestFile.isFile) return emptyList()
        val parsed = runCatching {
            deserialize(manifestFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
        return parsed
            .map { sanitizeMissingFilesLocked(sanitizeRecordPaths(it)) }
            .sortedByDescending { it.capturedAtMillis }
    }

    private fun enforceDualCapLocked(sortedNewestFirst: List<RecentShotRecord>): List<RecentShotRecord> {
        val keepLimit = maxShots.coerceAtLeast(1)
        val kept = sortedNewestFirst.take(keepLimit).toMutableList()
        val evicted = if (sortedNewestFirst.size > keepLimit) {
            sortedNewestFirst.subList(keepLimit, sortedNewestFirst.size)
        } else {
            emptyList()
        }
        evicted.forEach { deleteRecordPrivateFilesLocked(it) }

        var totalOriginalBytes = kept.sumOf { originalFileSize(it.originalSidecarPath) }
        var idx = kept.lastIndex
        while (totalOriginalBytes > maxOriginalBytes && idx >= 0) {
            val rec = kept[idx]
            val origPath = rec.originalSidecarPath
            if (!origPath.isNullOrBlank()) {
                val file = File(origPath)
                val size = if (isContainedInVault(origPath) && file.exists() && file.isFile) file.length() else 0L
                deleteIfContained(origPath)
                totalOriginalBytes = (totalOriginalBytes - size).coerceAtLeast(0L)
                kept[idx] = rec.copy(originalSidecarPath = null)
            }
            idx--
        }

        return kept
    }

    private fun sanitizeRecordPaths(record: RecentShotRecord): RecentShotRecord {
        val cleanName = sanitizeDisplayName(record.displayName)
        val safeOrig = record.originalSidecarPath?.takeIf { isContainedInVault(it) }
        val safeRep = record.reportSidecarPath?.takeIf { isContainedInVault(it) }
        val safeThumb = record.thumbnailPath?.takeIf { isContainedInVault(it) }
        return if (
            cleanName == record.displayName &&
            safeOrig == record.originalSidecarPath &&
            safeRep == record.reportSidecarPath &&
            safeThumb == record.thumbnailPath
        ) {
            record
        } else {
            record.copy(
                displayName = cleanName,
                originalSidecarPath = safeOrig,
                reportSidecarPath = safeRep,
                thumbnailPath = safeThumb,
            )
        }
    }

    private fun sanitizeMissingFilesLocked(record: RecentShotRecord): RecentShotRecord {
        val orig = record.originalSidecarPath?.takeIf { isContainedInVault(it) && File(it).isFile }
        val rep = record.reportSidecarPath?.takeIf { isContainedInVault(it) && File(it).isFile }
        val thumb = record.thumbnailPath?.takeIf { isContainedInVault(it) && File(it).isFile }
        return if (orig == record.originalSidecarPath && rep == record.reportSidecarPath && thumb == record.thumbnailPath) {
            record
        } else {
            record.copy(originalSidecarPath = orig, reportSidecarPath = rep, thumbnailPath = thumb)
        }
    }

    private fun originalFileSize(path: String?): Long {
        if (!isContainedInVault(path)) return 0L
        val file = File(path!!)
        return if (file.exists() && file.isFile) file.length() else 0L
    }

    private fun deleteRecordPrivateFilesLocked(record: RecentShotRecord) {
        deleteIfContained(record.originalSidecarPath)
        deleteIfContained(record.reportSidecarPath)
        deleteIfContained(record.thumbnailPath)
    }

    private fun deleteIfContained(path: String?) {
        if (path.isNullOrBlank()) return
        if (!isContainedInVault(path)) return
        runCatching { File(path).delete() }
    }

    private fun writeManifestAtomicallyLocked(records: List<RecentShotRecord>) {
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

        /**
         * Strips directory separators and traversal segments so filenames stay strictly single-level basenames.
         */
        fun sanitizeDisplayName(rawName: String): String {
            val base = rawName
                .replace('\\', '/')
                .substringAfterLast('/')
                .replace("..", "")
                .trim()
                .filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
            return if (base.isEmpty() || base == ".") "CLICKPRO_PHOTO.jpg" else base
        }

        fun isContainedInDirectory(candidate: File, rootDir: File): Boolean {
            return runCatching {
                val rootPath = rootDir.canonicalFile.path
                val candidatePath = candidate.canonicalFile.path
                candidatePath.startsWith(rootPath + File.separator)
            }.getOrDefault(false)
        }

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
