package com.daylight.camera

import com.daylight.camera.capture.CumulativeAdjustMath
import com.daylight.camera.capture.RecentShotRecord
import com.daylight.camera.capture.RecentShotsStore
import com.daylight.camera.capture.UriPresenceStatus
import com.daylight.camera.data.AesGcmKeyCipher
import com.daylight.camera.data.AiPreferencesCodec
import com.daylight.camera.photos.ExternalPhotoIntentParser
import com.daylight.camera.ui.CameraStateReducer
import com.daylight.camera.ui.CameraUiState
import com.daylight.colorengine.GooglePhotosControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class SecurityAndResetHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `external photo intent parser blocks file URIs and validates wildcard MIME cleanly`() {
        assertTrue(ExternalPhotoIntentParser.isAllowedImportScheme("content"))
        assertTrue(ExternalPhotoIntentParser.isAllowedImportScheme("CONTENT"))
        assertFalse("file:// must be blocked to prevent vault exfiltration", ExternalPhotoIntentParser.isAllowedImportScheme("file"))
        assertFalse(ExternalPhotoIntentParser.isAllowedImportScheme("http"))
        assertFalse(ExternalPhotoIntentParser.isAllowedImportScheme(null))

        assertTrue(ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "*/*", "image/jpeg"))
        assertTrue(ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "*/*", "image/heic"))
        assertFalse(ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "*/*", "application/pdf"))
        assertFalse(ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "*/*", null))
    }

    @Test
    fun `AES-GCM key cipher encrypts with unique IV decrypts cleanly and rejects tampered data`() {
        val secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = AesGcmKeyCipher(keyProvider = { secretKey })

        val sampleKey = "AIzaSyD-ExampleTestKey1234567890abcdef"
        val enc1 = cipher.encrypt(sampleKey)
        val enc2 = cipher.encrypt(sampleKey)

        assertTrue(enc1.startsWith(AesGcmKeyCipher.ENCRYPTED_PREFIX))
        assertFalse("Ciphertext must never contain plaintext key", enc1.contains("AIza"))
        assertNotEquals("Each encryption must use a fresh random IV", enc1, enc2)
        assertEquals(sampleKey, cipher.decrypt(enc1))
        assertEquals(sampleKey, cipher.decrypt(enc2))

        // Legacy plaintext migrates smoothly
        assertEquals(sampleKey, cipher.decrypt(sampleKey))

        // Tampered ciphertext fails safely to empty string
        val tampered = enc1.dropLast(4) + "AAAA"
        assertEquals("", cipher.decrypt(tampered))

        // Clipboard AIza key extraction
        assertEquals(sampleKey, AiPreferencesCodec.extractPlausibleApiKey("  $sampleKey  "))
        assertNull(AiPreferencesCodec.extractPlausibleApiKey("hello world"))
        assertNull(AiPreferencesCodec.extractPlausibleApiKey("AIzaShort"))
    }

    @Test
    fun `vault sanitizes filenames blocks path traversal and preserves files on transient errors`() {
        assertEquals("passwd", RecentShotsStore.sanitizeDisplayName("../../etc/passwd"))
        assertEquals("shot_1.jpg", RecentShotsStore.sanitizeDisplayName("nested/dir/shot_1.jpg"))

        val root = tempFolder.newFolder("vault_sec")
        val inside = File(root, "CLICKPRO_1.jpg").apply { writeBytes(ByteArray(128)) }
        val outside = File(root.parentFile, "escape.jpg").apply { writeBytes(ByteArray(128)) }

        assertTrue(RecentShotsStore.isContainedInDirectory(inside, root))
        assertFalse(RecentShotsStore.isContainedInDirectory(outside, root))

        val store = RecentShotsStore(root)
        store.upsert(
            RecentShotRecord(
                id = "s1",
                contentUri = "content://media/1",
                displayName = "CLICKPRO_1.jpg",
                capturedAtMillis = 100L,
                originalSidecarPath = inside.absolutePath,
                reportSidecarPath = null,
                thumbnailPath = null,
            ),
        )

        // Transient SecurityException / IO error MUST NOT wipe the shot or private original!
        val afterTransient = store.pruneDeletedEntriesByStatus { UriPresenceStatus.TRANSIENT_ERROR }
        assertEquals(1, afterTransient.size)
        assertTrue("Original must survive transient errors", inside.exists())

        // Confirmed FileNotFoundException DOES prune cleanly
        val afterConfirmed = store.pruneDeletedEntriesByStatus { UriPresenceStatus.CONFIRMED_MISSING }
        assertTrue(afterConfirmed.isEmpty())
        assertFalse("Original must be deleted when confirmed missing", inside.exists())
    }

    @Test
    fun `cumulative adjust math preserves prior adjustments and clamps safely`() {
        val base = GooglePhotosControls(brightness = 10, contrast = 15, blackPoint = 20, pop = 24)
        val edit1 = GooglePhotosControls(brightness = 12, warmth = 14)
        val after1 = CumulativeAdjustMath.combine(base, edit1)
        assertEquals(22, after1.brightness)
        assertEquals(15, after1.contrast)
        assertEquals(14, after1.warmth)

        val edit2 = GooglePhotosControls(contrast = 18, brightness = 90)
        val after2 = CumulativeAdjustMath.combine(after1, edit2)
        assertEquals(100, after2.brightness) // clamped cleanly at +100
        assertEquals(33, after2.contrast)
        assertEquals(14, after2.warmth) // preserved from edit1!
    }

    @Test
    fun `delete undo stages removal cleanly and restores shot immediately on Undo`() {
        val s2 = RecentShotRecord("s2", "content://m/2", "CLICKPRO_2.jpg", 200L, null, null, null)
        val s1 = RecentShotRecord("s1", "content://m/1", "CLICKPRO_1.jpg", 100L, null, null, null)
        val initial = CameraStateReducer.hydrateRecentShots(CameraUiState(isReviewOpen = true), listOf(s2, s1))

        val staged = CameraStateReducer.stageDeleteWithUndo(initial, "s2")
        assertNotNull(staged.pendingDeleteShot)
        assertEquals("s2", staged.pendingDeleteShot!!.id)
        assertEquals(listOf("s1"), staged.recentShots.map { it.id })
        assertEquals("s1", staged.selectedShotId)
        assertTrue(staged.isReviewOpen)

        val restored = CameraStateReducer.undoPendingDelete(staged)
        assertNull(restored.pendingDeleteShot)
        assertEquals(listOf("s2", "s1"), restored.recentShots.map { it.id })
        assertEquals("s2", restored.selectedShotId)
        assertTrue(restored.isReviewOpen)
    }

    @Test
    fun `pure glass viewfinder removes AI and workflow clutter and enables TalkBack shutter`() {
        val cameraScreen = resolveAppFile("src/main/kotlin/com/daylight/camera/ui/CameraScreen.kt").readText()
        assertFalse("ProcessingModeTogglePill must be removed from live viewfinder", cameraScreen.contains("ProcessingModeTogglePill"))
        assertFalse("WorkflowModePill must be removed from live viewfinder", cameraScreen.contains("WorkflowModePill"))
        assertTrue("Shutter must expose TalkBack onClick action", cameraScreen.contains("onClick(label = cd)"))
        assertTrue("CameraScreen must pause analysis when Review is open", cameraScreen.contains("previewAnalyzer.paused = uiState.isReviewOpen"))

        val reviewScreen = resolveAppFile("src/main/kotlin/com/daylight/camera/ui/ReviewScreen.kt").readText()
        assertFalse("ReviewScreen must never call .recycle() on Compose UI bitmaps", reviewScreen.contains("processedBitmap?.recycle()"))
        assertFalse("ReviewScreen must never call .recycle() on Compose UI bitmaps", reviewScreen.contains("originalBitmap?.recycle()"))
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val fromRoot = File("app", relativePath)
        if (fromRoot.exists()) return fromRoot
        return direct
    }
}
