package com.daylight.camera

import android.content.Intent
import com.daylight.camera.photos.GooglePhotosBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GooglePhotosBridgeTest {

    @Test
    fun `edit intent spec targets Google Photos with read and write URI grants when installed`() {
        val uri = "content://media/external/images/media/42"
        val spec = GooglePhotosBridge.buildEditSpec(uri, photosInstalled = true)

        assertEquals(Intent.ACTION_EDIT, spec.action)
        assertEquals(uri, spec.uriString)
        assertEquals("image/jpeg", spec.mimeType)
        assertEquals("com.google.android.apps.photos", spec.targetPackage)
        assertTrue(spec.grantReadUriPermission)
        assertTrue(spec.grantWriteUriPermission)
        assertFalse(spec.wrapInChooser)
    }

    @Test
    fun `edit intent spec falls back cleanly to system chooser when Google Photos is absent`() {
        val uri = "content://media/external/images/media/42"
        val spec = GooglePhotosBridge.buildEditSpec(uri, photosInstalled = false)

        assertEquals(Intent.ACTION_EDIT, spec.action)
        assertEquals("image/jpeg", spec.mimeType)
        assertNull(spec.targetPackage)
        assertTrue(spec.grantReadUriPermission)
        assertTrue(spec.grantWriteUriPermission)
        assertTrue(spec.wrapInChooser)
    }

    @Test
    fun `view intent spec opens Google Photos read only and falls back when absent`() {
        val uri = "content://media/external/images/media/99"
        val direct = GooglePhotosBridge.buildViewSpec(uri, photosInstalled = true)
        assertEquals(Intent.ACTION_VIEW, direct.action)
        assertEquals("com.google.android.apps.photos", direct.targetPackage)
        assertTrue(direct.grantReadUriPermission)
        assertFalse(direct.grantWriteUriPermission)
        assertFalse(direct.wrapInChooser)

        val fallback = GooglePhotosBridge.buildViewSpec(uri, photosInstalled = false)
        assertNull(fallback.targetPackage)
        assertTrue(fallback.wrapInChooser)
    }

    @Test
    fun `manifest declares API 30+ queries for Google Photos package and image jpeg EDIT and VIEW intents`() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifest.exists())
        val xml = manifest.readText()

        assertTrue("Manifest must declare <queries>", xml.contains("<queries>"))
        assertTrue("Manifest must query com.google.android.apps.photos", xml.contains("com.google.android.apps.photos"))
        assertTrue("Manifest must query ACTION_EDIT", xml.contains("android.intent.action.EDIT"))
        assertTrue("Manifest must query ACTION_VIEW", xml.contains("android.intent.action.VIEW"))
        assertTrue("Manifest must declare image/jpeg mimeType", xml.contains("image/jpeg"))
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val fromRoot = File("app", relativePath)
        if (fromRoot.exists()) return fromRoot
        return direct
    }
}
