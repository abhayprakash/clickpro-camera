package com.daylight.camera

import com.daylight.camera.capture.RuleReportSidecar
import com.daylight.camera.data.CaptureWorkflow
import com.daylight.camera.data.InMemoryPhotosWorkflowStore
import com.daylight.camera.data.PhotosWorkflowCodec
import com.daylight.camera.data.SaveFolder
import com.daylight.camera.ui.AdjustControlId
import com.daylight.camera.ui.AdjustSessionReducer
import com.daylight.camera.ui.AdjustSessionState
import com.daylight.camera.ui.AdjustTab
import com.daylight.camera.ui.CameraStateReducer
import com.daylight.camera.ui.CameraUiState
import com.daylight.colorengine.AppliedRule
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.RuleReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GooglePhotosWorkflowTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `workflow preferences default to Auto save in DCIM Camera and persist cleanly`() {
        assertEquals(CaptureWorkflow.AUTO_SAVE, PhotosWorkflowCodec.decodeWorkflow(null))
        assertEquals(CaptureWorkflow.AUTO_SAVE, PhotosWorkflowCodec.decodeWorkflow("CORRUPT"))
        assertEquals(SaveFolder.DCIM_CAMERA, PhotosWorkflowCodec.decodeFolder(null))
        assertEquals(SaveFolder.DCIM_CLICKPRO, PhotosWorkflowCodec.decodeFolder("DCIM_DAYLIGHT"))
        assertEquals("DCIM/Camera", SaveFolder.DCIM_CAMERA.relativePath)
        assertEquals("DCIM/ClickPro", SaveFolder.DCIM_CLICKPRO.relativePath)

        val store = InMemoryPhotosWorkflowStore()
        assertEquals(CaptureWorkflow.AUTO_SAVE, store.loadWorkflow())
        assertEquals(SaveFolder.DCIM_CAMERA, store.loadSaveFolder())

        store.saveWorkflow(CaptureWorkflow.GOOGLE_PHOTOS_EDIT)
        store.saveSaveFolder(SaveFolder.DCIM_CLICKPRO)
        assertEquals(CaptureWorkflow.GOOGLE_PHOTOS_EDIT, store.loadWorkflow())
        assertEquals(SaveFolder.DCIM_CLICKPRO, store.loadSaveFolder())

        val toggled = CameraStateReducer.toggleWorkflow(CameraUiState())
        assertEquals(CaptureWorkflow.GOOGLE_PHOTOS_EDIT, toggled.captureWorkflow)
        assertEquals(CaptureWorkflow.AUTO_SAVE, CameraStateReducer.toggleWorkflow(toggled).captureWorkflow)
    }

    @Test
    fun `adjust session pre populates Daylight auto recipe tracks deltas and resets cleanly`() {
        val autoRecipe = GooglePhotosControls(
            brightness = 12,
            contrast = 18,
            blackPoint = 26,
            whitePoint = 14,
            highlights = -6,
            shadows = 10,
            vignette = 8,
            saturation = 15,
            warmth = 9,
            tint = -3,
            skinTone = 14,
            blueTone = 22,
            pop = 24,
            straightenDeg = 3.6f,
        )

        val initial = AdjustSessionState(autoControls = autoRecipe)
        assertFalse(initial.hasChanges)
        assertEquals(26f, initial.displayedValue(AdjustControlId.BLACK_POINT), 1e-4f)
        assertEquals(22f, initial.displayedValue(AdjustControlId.BLUE_TONE), 1e-4f)
        assertEquals(24f, initial.displayedValue(AdjustControlId.POP), 1e-4f)
        assertEquals(3.6f, initial.displayedValue(AdjustControlId.STRAIGHTEN), 1e-3f)

        // Dragging Black point from 26 -> 40 creates a +14 user delta
        val step1 = AdjustSessionReducer.updateDisplayedValue(initial, AdjustControlId.BLACK_POINT, 40f)
        assertTrue(step1.hasChanges)
        assertEquals(14, step1.userDelta.blackPoint)
        assertEquals(40f, step1.displayedValue(AdjustControlId.BLACK_POINT), 1e-4f)

        // Dragging Warmth from 9 -> -11 creates a -20 user delta
        val step2 = AdjustSessionReducer.updateDisplayedValue(step1, AdjustControlId.WARMTH, -11f)
        assertEquals(-20, step2.userDelta.warmth)
        assertEquals(-11f, step2.displayedValue(AdjustControlId.WARMTH), 1e-4f)

        // Switching tabs preserves deltas
        val colorTab = AdjustSessionReducer.selectTab(step2, AdjustTab.COLOR)
        assertEquals(AdjustTab.COLOR, colorTab.activeTab)
        assertEquals(14, colorTab.userDelta.blackPoint)

        // Reset returns delta to ZERO and restores Daylight's auto recipe
        val reset = AdjustSessionReducer.resetToAuto(colorTab)
        assertFalse(reset.hasChanges)
        assertTrue(reset.userDelta.isZero())
        assertEquals(26f, reset.displayedValue(AdjustControlId.BLACK_POINT), 1e-4f)
        assertEquals(9f, reset.displayedValue(AdjustControlId.WARMTH), 1e-4f)
    }

    @Test
    fun `sidecar persists full autoControls and remains backward compatible with legacy report json`() {
        val dir = tempFolder.newFolder("sidecars")
        val reportFile = RuleReportSidecar.reportFileFor(dir, "DAYLIGHT_20261227_150000_000.jpg")
        val report = RuleReport(
            rules = listOf(
                AppliedRule("M1", "True color", 0.9f),
                AppliedRule("M2", "Deep blacks", 0.8f),
                AppliedRule("M6", "Horizon leveled", 1.0f),
            ),
            horizonAngleDeg = -3.61f,
            sceneSummary = mapOf("p1_L" to 0.102f),
        )
        val controls = GooglePhotosControls(
            brightness = 10,
            contrast = 15,
            blackPoint = 28,
            whitePoint = 12,
            highlights = -5,
            shadows = 8,
            vignette = 6,
            saturation = 14,
            warmth = 11,
            tint = -2,
            skinTone = 12,
            blueTone = 19,
            pop = 25,
            straightenDeg = 3.6f,
        )

        RuleReportSidecar.writeWithControls(reportFile, report, controls)
        val restored = RuleReportSidecar.readWithControls(reportFile)
        assertNotNull(restored)
        assertEquals(3, restored!!.report.rules.size)
        assertEquals(controls.brightness, restored.autoControls.brightness)
        assertEquals(controls.blackPoint, restored.autoControls.blackPoint)
        assertEquals(controls.skinTone, restored.autoControls.skinTone)
        assertEquals(controls.blueTone, restored.autoControls.blueTone)
        assertEquals(controls.pop, restored.autoControls.pop)
        assertEquals(controls.straightenDeg, restored.autoControls.straightenDeg, 1e-2f)

        // Legacy JSON without autoControls still decodes cleanly with GooglePhotosControls.ZERO
        val legacyFile = File(dir, "LEGACY.jpg.report.json")
        legacyFile.writeText(
            """{"horizonAngleDeg": 0.0, "rules": [{"id": "M1", "label": "True color", "strength": 0.7}], "sceneSummary": {}}""",
        )
        val legacyRestored = RuleReportSidecar.readWithControls(legacyFile)
        assertNotNull(legacyRestored)
        assertEquals(1, legacyRestored!!.report.rules.size)
        assertTrue(legacyRestored.autoControls.isZero())
    }
}
