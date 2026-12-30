package com.daylight.camera

import com.daylight.camera.capture.RecentShotRecord
import com.daylight.camera.capture.RecentShotsStore
import com.daylight.camera.ui.CameraStateReducer
import com.daylight.camera.ui.CameraUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecentShotsVaultTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `recent shots store persists full record metadata atomically across reloads`() {
        val dir = tempFolder.newFolder("originals")
        val store = RecentShotsStore(dir)

        val orig1 = File(dir, "CLICKPRO_001.jpg").apply { writeBytes(ByteArray(1024) { 1 }) }
        val rep1 = File(dir, "CLICKPRO_001.jpg.report.json").apply { writeText("{}") }
        val thumb1 = store.thumbnailFileFor("CLICKPRO_001.jpg").apply { writeBytes(ByteArray(256) { 2 }) }

        val orig2 = File(dir, "CLICKPRO_002.jpg").apply { writeBytes(ByteArray(1024) { 3 }) }
        val rep2 = File(dir, "CLICKPRO_002.jpg.report.json").apply { writeText("{}") }
        val thumb2 = store.thumbnailFileFor("CLICKPRO_002.jpg").apply { writeBytes(ByteArray(256) { 4 }) }

        val older = RecentShotRecord(
            id = "shot-1",
            contentUri = "content://media/external/images/media/101",
            displayName = "CLICKPRO_001.jpg",
            capturedAtMillis = 1_700_000_001_000L,
            originalSidecarPath = orig1.absolutePath,
            reportSidecarPath = rep1.absolutePath,
            thumbnailPath = thumb1.absolutePath,
            processingMode = RecentShotRecord.MODE_RULES_57,
            hasManualAdjustments = false,
            isImported = false,
            revision = 1L,
        )
        val newer = RecentShotRecord(
            id = "shot-2",
            contentUri = "content://media/external/images/media/102",
            displayName = "CLICKPRO_002.jpg",
            capturedAtMillis = 1_700_000_005_000L,
            originalSidecarPath = orig2.absolutePath,
            reportSidecarPath = rep2.absolutePath,
            thumbnailPath = thumb2.absolutePath,
            processingMode = RecentShotRecord.MODE_AI_DARKROOM,
            hasManualAdjustments = true,
            isImported = true,
            revision = 3L,
        )

        store.upsert(older)
        store.upsert(newer)

        // Fresh store instance simulating cold restart
        val reloaded = RecentShotsStore(dir).loadAll()
        assertEquals(2, reloaded.size)
        assertEquals("shot-2", reloaded[0].id)
        assertEquals("shot-1", reloaded[1].id)
        assertEquals(RecentShotRecord.MODE_AI_DARKROOM, reloaded[0].processingMode)
        assertTrue(reloaded[0].hasManualAdjustments)
        assertTrue(reloaded[0].isImported)
        assertTrue(reloaded[0].hasDistinctStyleDot)
        assertEquals(3L, reloaded[0].revision)
        assertFalse(reloaded[1].hasDistinctStyleDot)
        assertEquals(orig2.absolutePath, reloaded[0].originalSidecarPath)
        assertEquals(thumb1.absolutePath, reloaded[1].thumbnailPath)
    }

    @Test
    fun `dual FIFO cap ages out oldest originals past byte cap while keeping records and enforces count cap`() {
        val dir = tempFolder.newFolder("vault_cap")
        // Verify production defaults match locked spec: min(100 shots, 400 MB)
        assertEquals(100, RecentShotsStore.MAX_ORIGINALS_COUNT)
        assertEquals(400L * 1024L * 1024L, RecentShotsStore.MAX_ORIGINALS_BYTES)

        // Deterministic small cap: maxShots = 4, maxOriginalBytes = 2500 bytes (each original = 1000 bytes)
        val store = RecentShotsStore(dir, maxShots = 4, maxOriginalBytes = 2_500L)
        val files = mutableMapOf<Int, Triple<File, File, File>>()

        for (i in 1..5) {
            val orig = File(dir, "CLICKPRO_00$i.jpg").apply { writeBytes(ByteArray(1_000) { i.toByte() }) }
            val rep = File(dir, "CLICKPRO_00$i.jpg.report.json").apply { writeText("{}") }
            val thumb = store.thumbnailFileFor("CLICKPRO_00$i.jpg").apply { writeBytes(ByteArray(120) { i.toByte() }) }
            files[i] = Triple(orig, rep, thumb)
            store.upsert(
                RecentShotRecord(
                    id = "shot-$i",
                    contentUri = "content://media/external/images/media/$i",
                    displayName = "CLICKPRO_00$i.jpg",
                    capturedAtMillis = 1_000L * i,
                    originalSidecarPath = orig.absolutePath,
                    reportSidecarPath = rep.absolutePath,
                    thumbnailPath = thumb.absolutePath,
                ),
            )
        }

        val records = store.loadAll()
        // Count cap = 4 -> shot-1 evicted completely (original, report, and thumb deleted!)
        assertEquals(listOf("shot-5", "shot-4", "shot-3", "shot-2"), records.map { it.id })
        assertFalse("Evicted shot-1 original must be deleted", files[1]!!.first.exists())
        assertFalse("Evicted shot-1 report must be deleted", files[1]!!.second.exists())
        assertFalse("Evicted shot-1 thumb must be deleted", files[1]!!.third.exists())

        // Byte cap = 2500 -> only newest 2 originals (2000 bytes <= 2500) survive;
        // shot-2 and shot-3 age out gracefully (original deleted & path set to null, record + thumb kept!)
        assertNotNull(records.first { it.id == "shot-5" }.originalSidecarPath)
        assertNotNull(records.first { it.id == "shot-4" }.originalSidecarPath)
        assertNull(records.first { it.id == "shot-3" }.originalSidecarPath)
        assertNull(records.first { it.id == "shot-2" }.originalSidecarPath)
        assertTrue(files[5]!!.first.exists())
        assertTrue(files[4]!!.first.exists())
        assertFalse(files[3]!!.first.exists())
        assertFalse(files[2]!!.first.exists())
        assertTrue("Aged-out shot-2 keeps its filmstrip thumbnail", files[2]!!.third.exists())
    }

    @Test
    fun `silent external delete sync removes missing URIs and deletes orphaned private files`() {
        val dir = tempFolder.newFolder("vault_sync")
        val store = RecentShotsStore(dir)

        val origA = File(dir, "A.jpg").apply { writeBytes(ByteArray(512)) }
        val repA = File(dir, "A.jpg.report.json").apply { writeText("{}") }
        val thumbA = store.thumbnailFileFor("A.jpg").apply { writeBytes(ByteArray(64)) }

        val origB = File(dir, "B.jpg").apply { writeBytes(ByteArray(512)) }
        val repB = File(dir, "B.jpg.report.json").apply { writeText("{}") }
        val thumbB = store.thumbnailFileFor("B.jpg").apply { writeBytes(ByteArray(64)) }

        store.upsert(
            RecentShotRecord(
                id = "a",
                contentUri = "content://media/external/images/media/1",
                displayName = "A.jpg",
                capturedAtMillis = 100L,
                originalSidecarPath = origA.absolutePath,
                reportSidecarPath = repA.absolutePath,
                thumbnailPath = thumbA.absolutePath,
            ),
        )
        store.upsert(
            RecentShotRecord(
                id = "b",
                contentUri = "content://media/external/images/media/2",
                displayName = "B.jpg",
                capturedAtMillis = 200L,
                originalSidecarPath = origB.absolutePath,
                reportSidecarPath = repB.absolutePath,
                thumbnailPath = thumbB.absolutePath,
            ),
        )

        // Simulate user deleting media/1 externally inside Google Photos
        val surviving = store.pruneDeletedEntries { uri -> uri.endsWith("/2") }
        assertEquals(listOf("b"), surviving.map { it.id })
        assertFalse(origA.exists())
        assertFalse(repA.exists())
        assertFalse(thumbA.exists())
        assertTrue(origB.exists())
        assertTrue(repB.exists())
        assertTrue(thumbB.exists())

        // Reload confirms manifest was persisted after pruning
        assertEquals(listOf("b"), RecentShotsStore(dir).loadAll().map { it.id })
    }

    @Test
    fun `camera state reducer hydrates selects upserts without duplicates and steps on delete`() {
        val shot3 = RecentShotRecord(
            id = "s3",
            contentUri = "content://media/3",
            displayName = "CLICKPRO_3.jpg",
            capturedAtMillis = 300L,
            originalSidecarPath = "/tmp/o3.jpg",
            reportSidecarPath = "/tmp/r3.json",
            thumbnailPath = "/tmp/t3.jpg",
            revision = 1L,
        )
        val shot2 = shot3.copy(
            id = "s2",
            contentUri = "content://media/2",
            displayName = "CLICKPRO_2.jpg",
            capturedAtMillis = 200L,
            originalSidecarPath = "/tmp/o2.jpg",
            reportSidecarPath = "/tmp/r2.json",
            thumbnailPath = "/tmp/t2.jpg",
        )
        val shot1 = shot3.copy(
            id = "s1",
            contentUri = "content://media/1",
            displayName = "CLICKPRO_1.jpg",
            capturedAtMillis = 100L,
            originalSidecarPath = null,
            reportSidecarPath = "/tmp/r1.json",
            thumbnailPath = "/tmp/t1.jpg",
        )

        // 1. Cold-start hydration picks newest shot (s3)
        val hydrated = CameraStateReducer.hydrateRecentShots(CameraUiState(), listOf(shot3, shot2, shot1))
        assertEquals(3, hydrated.recentShots.size)
        assertEquals("s3", hydrated.selectedShotId)
        assertEquals("/tmp/o3.jpg", hydrated.lastOriginalSidecarPath)
        assertEquals(1L, hydrated.photoRevision)

        // 2. Filmstrip tap selects s2 cleanly
        val selected = CameraStateReducer.selectRecentShot(hydrated.copy(isReviewOpen = true), "s2")
        assertEquals("s2", selected.selectedShotId)
        assertEquals("/tmp/o2.jpg", selected.lastOriginalSidecarPath)
        assertTrue(selected.isReviewOpen)

        // 3. In-place re-edit upserts s2 with revision=2 without duplicating list entries
        val editedS2 = shot2.copy(
            processingMode = RecentShotRecord.MODE_AI_DARKROOM,
            hasManualAdjustments = true,
            revision = 2L,
        )
        val upserted = CameraStateReducer.upsertRecentShot(selected, editedS2, selectRecord = true)
        assertEquals(3, upserted.recentShots.size)
        assertEquals(listOf("s3", "s2", "s1"), upserted.recentShots.map { it.id })
        assertEquals(2L, upserted.photoRevision)
        assertTrue(upserted.activeShot!!.hasDistinctStyleDot)

        // 4. Deleting middle shot s2 steps smoothly to adjacent shot s1 while staying in Review!
        val afterDelMiddle = CameraStateReducer.removeShotAndStepToAdjacent(upserted, "s2")
        assertTrue("Review must remain open while shots remain", afterDelMiddle.isReviewOpen)
        assertEquals(listOf("s3", "s1"), afterDelMiddle.recentShots.map { it.id })
        assertEquals("s1", afterDelMiddle.selectedShotId)
        assertNull("Aged-out s1 has null originalSidecarPath", afterDelMiddle.lastOriginalSidecarPath)

        // 5. Deleting tail shot s1 steps back to s3 while staying in Review
        val afterDelTail = CameraStateReducer.removeShotAndStepToAdjacent(afterDelMiddle, "s1")
        assertTrue(afterDelTail.isReviewOpen)
        assertEquals(listOf("s3"), afterDelTail.recentShots.map { it.id })
        assertEquals("s3", afterDelTail.selectedShotId)

        // 6. Deleting final shot s3 closes Review cleanly when 0 shots remain
        val empty = CameraStateReducer.removeShotAndStepToAdjacent(afterDelTail, "s3")
        assertFalse("Review must close when 0 shots remain", empty.isReviewOpen)
        assertTrue(empty.recentShots.isEmpty())
        assertNull(empty.selectedShotId)
        assertNull(empty.lastPhotoUri)
    }
}
