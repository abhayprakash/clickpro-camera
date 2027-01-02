package com.daylight.camera

import androidx.camera.core.ImageCapture
import com.daylight.camera.camera.CameraControlsMath
import com.daylight.camera.guidance.CoachingCue
import com.daylight.camera.guidance.GuidanceEngine
import com.daylight.camera.guidance.GuidanceInput
import com.daylight.camera.ui.CameraStateReducer
import com.daylight.camera.ui.CameraUiState
import com.daylight.camera.ui.FlashOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClickProEssentialsTest {

    @Test
    fun `flash cycles cleanly Off Auto On Off and maps to CameraX flash modes`() {
        val base = CameraUiState(hasFlashUnit = true, flashOption = FlashOption.OFF)
        val auto = CameraStateReducer.cycleFlash(base)
        assertEquals(FlashOption.AUTO, auto.flashOption)
        assertEquals(ImageCapture.FLASH_MODE_AUTO, CameraControlsMath.toCameraXFlashMode(auto.flashOption))

        val on = CameraStateReducer.cycleFlash(auto)
        assertEquals(FlashOption.ON, on.flashOption)
        assertEquals(ImageCapture.FLASH_MODE_ON, CameraControlsMath.toCameraXFlashMode(on.flashOption))

        val off = CameraStateReducer.cycleFlash(on)
        assertEquals(FlashOption.OFF, off.flashOption)
        assertEquals(ImageCapture.FLASH_MODE_OFF, CameraControlsMath.toCameraXFlashMode(off.flashOption))

        // Lenses without hardware flash stay safely OFF
        val noFlash = CameraStateReducer.onCameraBound(on, canSwitch = true, hasFlashUnit = false)
        assertEquals(FlashOption.OFF, noFlash.flashOption)
        assertEquals(FlashOption.OFF, CameraStateReducer.cycleFlash(noFlash).flashOption)
    }

    @Test
    fun `pinch zoom clamps cleanly within hardware bounds and ignores invalid scale factors`() {
        val bound = CameraStateReducer.onCameraBound(
            CameraUiState(),
            canSwitch = true,
            minZoomRatio = 0.6f,
            maxZoomRatio = 8.0f,
        )
        val zoomed = CameraStateReducer.updateZoom(bound, CameraControlsMath.applyPinchZoom(1.0f, 2.5f, 0.6f, 8.0f))
        assertEquals(2.5f, zoomed.zoomRatio, 1e-4f)

        val clampedMax = CameraStateReducer.updateZoom(zoomed, 20.0f)
        assertEquals(8.0f, clampedMax.zoomRatio, 1e-4f)

        val clampedMin = CameraStateReducer.updateZoom(zoomed, 0.1f)
        assertEquals(0.6f, clampedMin.zoomRatio, 1e-4f)

        // NaN or zero pinch factor never corrupts zoom ratio
        assertEquals(2.5f, CameraControlsMath.applyPinchZoom(2.5f, Float.NaN, 0.6f, 8.0f), 1e-4f)
        assertEquals(2.5f, CameraControlsMath.applyPinchZoom(2.5f, 0f, 0.6f, 8.0f), 1e-4f)
    }

    @Test
    fun `tap to focus clamps normalized coordinates and clears reticle cleanly`() {
        val focused = CameraStateReducer.onFocusTapped(CameraUiState(), normalizedX = 1.4f, normalizedY = -0.3f, token = 99L)
        assertNotNull(focused.focusReticle)
        assertEquals(0.98f, focused.focusReticle!!.normalizedX, 1e-5f)
        assertEquals(0.02f, focused.focusReticle!!.normalizedY, 1e-5f)
        assertEquals(99L, focused.focusReticle!!.token)

        val cleared = CameraStateReducer.clearFocusReticle(focused)
        assertNull(cleared.focusReticle)
    }

    @Test
    fun `looking room prefers trailing third power point and emits Room ahead anti nag cue when crammed`() {
        // Looking right (+0.6) -> left trailing third (x < 0.5) so open room sits ahead of gaze
        val leftThird = GuidanceEngine.preferredPowerPoint(x = 0.52f, y = 0.35f, gazeBiasX = 0.6f)
        assertTrue("Facing right must prefer left trailing third (x < 0.5), got ${leftThird.x}", leftThird.x < 0.5f)

        // Looking left (-0.6) -> right trailing third (x > 0.5)
        val rightThird = GuidanceEngine.preferredPowerPoint(x = 0.48f, y = 0.35f, gazeBiasX = -0.6f)
        assertTrue("Facing left must prefer right trailing third (x > 0.5), got ${rightThird.x}", rightThird.x > 0.5f)

        // Subject crammed near right edge while looking right -> "Room ahead" cue fires!
        val engine = GuidanceEngine()
        val crammedRight = GuidanceInput(
            subjectX = 0.72f,
            subjectY = 0.40f,
            subjectConfidence = 0.85f,
            gazeBiasX = 0.65f,
        )
        val out1 = engine.update(crammedRight, nowMs = 1000L)
        assertEquals(CoachingCue.ROOM_AHEAD, out1.activeCue?.cue)
        assertTrue(out1.powerPoint.visible)
        assertTrue(out1.powerPoint.target.x < 0.5f)

        // Reframing subject to left trailing third resolves the cue immediately!
        val outResolved = engine.update(crammedRight.copy(subjectX = 0.35f), nowMs = 1300L)
        assertNull(outResolved.activeCue)

        // Anti-nag: respects 4s spacing even if crammed again immediately
        assertNull(engine.update(crammedRight, nowMs = 3000L).activeCue)

        // Allowed again after 4s spacing
        assertEquals(CoachingCue.ROOM_AHEAD, engine.update(crammedRight, nowMs = 5400L).activeCue?.cue)
    }

    @Test
    fun `android 16 Google Play release config meets large screen R8 and lean dependency gates`() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml").readText()
        assertFalse(
            "Android 16 Play Store adaptive compliance forbids portrait orientation lock",
            manifest.contains("screenOrientation"),
        )
        assertTrue("Manifest must retain <queries> for Google Photos", manifest.contains("com.google.android.apps.photos"))
        assertTrue("Manifest must enable largeHeap for high-resolution camera processing", manifest.contains("android:largeHeap=\"true\""))
        assertTrue("Manifest must declare INTERNET permission for optional Gemini AI mode", manifest.contains("android.permission.INTERNET"))
        assertTrue("Manifest must support Android Share -> ClickPro for external photos", manifest.contains("android.intent.action.SEND"))
        assertTrue("Manifest must support Android Edit -> ClickPro for external photos", manifest.contains("android.intent.action.EDIT"))
        assertTrue("Manifest must use singleTop launchMode for clean external intent delivery", manifest.contains("android:launchMode=\"singleTop\""))

        assertTrue("Manifest must disable Auto Backup so API keys and private vault never leak to Drive", manifest.contains("android:allowBackup=\"false\""))
        assertTrue("Manifest must wire dataExtractionRules", manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue("Manifest must wire fullBackupContent", manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
        assertTrue("Manifest must declare scoped FileProvider for Before/After share cards", manifest.contains("androidx.core.content.FileProvider"))

        val gradle = resolveAppFile("build.gradle.kts").readText()
        assertTrue(gradle.contains("applicationId = \"com.abhayprakash.clickpro\""))
        assertTrue(gradle.contains("compileSdk = 36"))
        assertTrue(gradle.contains("targetSdk = 36"))
        assertTrue(gradle.contains("versionCode = 34"))
        assertTrue(gradle.contains("versionName = \"2.16.0\""))
        assertTrue(gradle.contains("isMinifyEnabled = true"))
        assertTrue(gradle.contains("isShrinkResources = true"))
        assertFalse(
            "material-icons-extended must be removed to keep release AAB lean",
            gradle.contains("material.icons.extended"),
        )
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val fromRoot = File("app", relativePath)
        if (fromRoot.exists()) return fromRoot
        return direct
    }
}
