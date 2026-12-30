package com.daylight.camera

import com.daylight.camera.ai.GeminiPhotoDirectorClient
import com.daylight.camera.data.AiPreferencesCodec
import com.daylight.camera.data.InMemoryAiPreferencesStore
import com.daylight.camera.ui.CameraStateReducer
import com.daylight.camera.ui.CameraUiState
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.RulesCatalog57
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Rules57AndAiToggleTest {

    @Test
    fun `default phone state runs all 57 rules offline and toggles cleanly to AI mode`() {
        val initial = CameraUiState()
        assertEquals(ProcessingMode.RULES_57, initial.processingMode)
        assertFalse(initial.hasGeminiApiKey)
        assertTrue(initial.toEngineConfig().enable57Rules)
        assertEquals(57, initial.toEngineConfig().rule57Enabled.size)
        assertTrue(initial.toEngineConfig().rule57Enabled.values.all { it })

        // Toggling to AI without a key keeps mode cleanly on offline 57 Rules and immediately opens Gemini AI Setup sheet
        val aiNoKey = CameraStateReducer.toggleProcessingMode(initial)
        assertEquals(ProcessingMode.RULES_57, aiNoKey.processingMode)
        assertTrue(aiNoKey.isAiSetupOpen)

        // Closing setup without saving a key leaves mode cleanly on 57 Rules
        val dismissed = CameraStateReducer.closeAiSetup(aiNoKey)
        assertEquals(ProcessingMode.RULES_57, dismissed.processingMode)
        assertFalse(dismissed.isAiSetupOpen)

        // Saving a Gemini key closes setup and enables AI mode on Gemini Helium
        val aiSaved = CameraStateReducer.saveAiSettings(aiNoKey, "AIzaTestKey123", "gemini-helium")
        assertTrue(aiSaved.hasGeminiApiKey)
        assertEquals("gemini-helium", aiSaved.geminiModel)
        assertEquals(ProcessingMode.AI_DARKROOM, aiSaved.processingMode)
        assertFalse(aiSaved.isAiSetupOpen)

        // Toggling back returns cleanly to offline 57 Rules without clearing the saved key
        val backToRules = CameraStateReducer.toggleProcessingMode(aiSaved)
        assertEquals(ProcessingMode.RULES_57, backToRules.processingMode)
        assertTrue(backToRules.hasGeminiApiKey)

        // Clearing key resets safely to offline 57 Rules
        val cleared = CameraStateReducer.clearAiKey(aiSaved)
        assertFalse(cleared.hasGeminiApiKey)
        assertEquals(ProcessingMode.RULES_57, cleared.processingMode)
    }

    @Test
    fun `individual 57-rule toggles and AI strength persist and map cleanly to DaylightConfig`() {
        val base = CameraUiState()
        val t6Off = CameraStateReducer.toggleRule57(base, "T6")
        assertTrue("T6" in t6Off.disabledRules57)
        assertEquals(false, t6Off.toEngineConfig().rule57Enabled["T6"])
        assertEquals(true, t6Off.toEngineConfig().rule57Enabled["C12"])

        val c1Off = CameraStateReducer.toggleRule57(t6Off, "C1")
        assertFalse(c1Off.toEngineConfig().autoLevelHorizon)

        val allOn = CameraStateReducer.setAllRules57(c1Off, true)
        assertTrue(allOn.disabledRules57.isEmpty())
        assertTrue(allOn.toEngineConfig().autoLevelHorizon)

        val dialed = CameraStateReducer.updateAiStrength(allOn, 0.65f)
        assertEquals(0.65f, dialed.aiStrength, 1e-4f)
        assertEquals(1f, CameraStateReducer.updateAiStrength(allOn, 2.5f).aiStrength, 1e-4f)
    }

    @Test
    fun `AI preferences codec and store handle defaults, persistence, and corrupt values safely`() {
        assertEquals(ProcessingMode.RULES_57, AiPreferencesCodec.decodeMode(null))
        assertEquals(ProcessingMode.RULES_57, AiPreferencesCodec.decodeMode("BROKEN"))
        assertEquals(ProcessingMode.AI_DARKROOM, AiPreferencesCodec.decodeMode("AI_DARKROOM"))
        assertEquals(AiDirectorProtocol.DEFAULT_MODEL, AiPreferencesCodec.decodeModel("unknown-model"))
        assertEquals("gemini-4-neon", AiPreferencesCodec.decodeModel("gemini-4-neon"))

        val decodedDisabled = AiPreferencesCodec.decodeDisabledRules("T6,INVALID,C12,T6")
        assertEquals(setOf("T6", "C12"), decodedDisabled)

        val store = InMemoryAiPreferencesStore()
        store.saveMode(ProcessingMode.AI_DARKROOM)
        store.saveApiKey("  AIzaSample  ")
        store.saveModel("gemini-3.5-flash-lite")
        store.saveDisabledRules(setOf("D5"))
        assertEquals(ProcessingMode.AI_DARKROOM, store.loadMode())
        assertEquals("AIzaSample", store.loadApiKey())
        assertEquals("gemini-3.5-flash-lite", store.loadModel())
        assertEquals(setOf("D5"), store.loadDisabledRules())
        assertEquals(57, RulesCatalog57.RULES_57.size)
    }

    @Test
    fun `Gemini client HTTP error mapper surfaces helpful 1-minute key activation and fallback advice`() {
        assertTrue(GeminiPhotoDirectorClient.mapHttpError(401, "").contains("1 minute"))
        assertTrue(GeminiPhotoDirectorClient.mapHttpError(402, "").contains("billing credits"))
        assertTrue(GeminiPhotoDirectorClient.mapHttpError(402, "").contains("True Color"))
        assertTrue(GeminiPhotoDirectorClient.mapHttpError(429, "").contains("True Color"))
        assertTrue(GeminiPhotoDirectorClient.mapHttpError(500, "").contains("True Color"))
    }

    @Test
    fun `external photo intent parser and import state reducer handle Share, Edit, and non-JPEG inputs safely`() {
        assertTrue(com.daylight.camera.photos.ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "image/jpeg"))
        assertTrue(com.daylight.camera.photos.ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "image/png"))
        assertTrue(com.daylight.camera.photos.ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.EDIT", "image/*"))
        assertFalse(com.daylight.camera.photos.ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.MAIN", "image/jpeg"))
        assertFalse(com.daylight.camera.photos.ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "text/plain"))
        assertFalse(com.daylight.camera.photos.ExternalPhotoIntentParser.isSupportedImageIntent("android.intent.action.SEND", "video/mp4"))

        // JPEG magic header detection vs PNG/WebP/empty
        assertTrue(com.daylight.camera.photos.ExternalPhotoIntentParser.isJpegBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertFalse(com.daylight.camera.photos.ExternalPhotoIntentParser.isJpegBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        assertFalse(com.daylight.camera.photos.ExternalPhotoIntentParser.isJpegBytes(byteArrayOf()))

        // Pure state transitions for external import
        val importing = CameraStateReducer.startImportingPhoto(CameraUiState(errorMessageRes = R.string.error_save_failed))
        assertTrue(importing.isImportingPhoto)
        assertEquals(null, importing.errorMessageRes)

        val errored = CameraStateReducer.finishImportingPhotoError(importing, R.string.error_import_failed)
        assertFalse(errored.isImportingPhoto)
        assertEquals(R.string.error_import_failed, errored.errorMessageRes)
    }
}
