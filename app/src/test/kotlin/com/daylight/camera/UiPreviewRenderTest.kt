package com.daylight.camera

import com.daylight.camera.ui.DaylightLayoutSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies ClickPro's pure-glass layout ratios from [DaylightLayoutSpec] and invokes the
 * headless JDK 21 [UiPreviewRenderer] to generate pixel-accurate 1080x2340 Play Store
 * screenshots directly into `docs/play-store/assets/`.
 */
class UiPreviewRenderTest {

    @Test
    fun `viewfinder layout preserves pure glass ratio and zero control overlap`() {
        val screenHeightDp = 780f
        val bottomChromeHeightDp = DaylightLayoutSpec.DOCK_BOTTOM_PADDING_DP +
            DaylightLayoutSpec.SHUTTER_TOUCH_DP +
            DaylightLayoutSpec.LOOK_BAR_BOTTOM_GAP_DP +
            DaylightLayoutSpec.LOOK_BAR_HEIGHT_DP

        val glassRatio = (screenHeightDp - bottomChromeHeightDp) / screenHeightDp
        assertTrue(
            "Pure glass viewfinder ratio ($glassRatio) must stay >= 0.78",
            glassRatio >= 0.78f,
        )
        assertTrue(
            "Shutter outer ring must remain centered inside touch target",
            DaylightLayoutSpec.SHUTTER_RING_DP <= DaylightLayoutSpec.SHUTTER_TOUCH_DP,
        )
        assertTrue(
            "Shutter inner disc must fit crisply inside outer ring",
            DaylightLayoutSpec.SHUTTER_DISC_DP < DaylightLayoutSpec.SHUTTER_RING_DP,
        )
    }

    @Test
    fun `renders fresh ClickPro Play Store screenshots to docs play-store assets`() {
        val repoRoot = resolveRepoRoot()
        val assetsDir = File(repoRoot, "docs/play-store/assets").apply { mkdirs() }
        val rendererJava = File(repoRoot, "app/tools/UiPreviewRenderer.java")
        assertTrue("UiPreviewRenderer.java must exist at ${rendererJava.absolutePath}", rendererJava.exists())

        val after01 = firstExisting(
            File(repoRoot, "iterations/iter6/after/01_portrait_cafe.jpg"),
            File(repoRoot, "iterations/iter5/after/01_portrait_cafe.jpg"),
            File(repoRoot, "test-photos/01_portrait_cafe.jpg"),
        )
        val after02 = firstExisting(
            File(repoRoot, "iterations/iter6/after/02_coastal_sunset.jpg"),
            File(repoRoot, "iterations/iter5/after/02_coastal_sunset.jpg"),
            File(repoRoot, "test-photos/02_coastal_sunset.jpg"),
        )
        val orig02 = File(repoRoot, "test-photos/02_coastal_sunset.jpg")

        val viewfinderOut = File(assetsDir, "screenshot_1_viewfinder.png")
        val reviewOut = File(assetsDir, "screenshot_2_review_wipe.png")
        val adjustOut = File(assetsDir, "screenshot_3_adjust_controls.png")

        val javaBin = File(System.getProperty("java.home"), "bin/java").absolutePath
        val cmd = listOf(
            javaBin,
            "-Djava.awt.headless=true",
            rendererJava.absolutePath,
            "after01=${after01?.absolutePath.orEmpty()}",
            "after02=${after02?.absolutePath.orEmpty()}",
            "orig02=${orig02.absolutePath}",
            "viewfinderOut=${viewfinderOut.absolutePath}",
            "reviewOut=${reviewOut.absolutePath}",
            "adjustOut=${adjustOut.absolutePath}",
            "cBlack=${DaylightLayoutSpec.COLOR_PURE_BLACK}",
            "cGold=${DaylightLayoutSpec.COLOR_WARM_GOLD}",
            "cWhite=${DaylightLayoutSpec.COLOR_PURE_WHITE}",
            "cSoftWhite=${DaylightLayoutSpec.COLOR_SOFT_WHITE}",
            "cLookUnselected=${DaylightLayoutSpec.COLOR_LOOK_UNSELECTED_WHITE}",
            "cHairline=${DaylightLayoutSpec.COLOR_HAIRLINE_WHITE}",
            "cScrim=${DaylightLayoutSpec.COLOR_SCRIM_DARK}",
            "cRichGlass=${DaylightLayoutSpec.COLOR_RICH_GLASS_SCRIM}",
            "shutterTouchDp=${DaylightLayoutSpec.SHUTTER_TOUCH_DP}",
            "shutterRingDp=${DaylightLayoutSpec.SHUTTER_RING_DP}",
            "shutterStrokeDp=${DaylightLayoutSpec.SHUTTER_RING_STROKE_DP}",
            "shutterDiscDp=${DaylightLayoutSpec.SHUTTER_DISC_DP}",
            "thumbDp=${DaylightLayoutSpec.THUMBNAIL_DP}",
            "thumbRadiusDp=${DaylightLayoutSpec.THUMBNAIL_RADIUS_DP}",
            "flipDp=${DaylightLayoutSpec.FLIP_BUTTON_DP}",
            "dockHorizPadDp=${DaylightLayoutSpec.DOCK_HORIZONTAL_PADDING_DP}",
            "dockBottomPadDp=${DaylightLayoutSpec.DOCK_BOTTOM_PADDING_DP}",
            "lookBarGapDp=${DaylightLayoutSpec.LOOK_BAR_BOTTOM_GAP_DP}",
            "lookBarHeightDp=${DaylightLayoutSpec.LOOK_BAR_HEIGHT_DP}",
            "lookChipPadDp=${DaylightLayoutSpec.LOOK_CHIP_HORIZONTAL_PADDING_DP}",
            "brillianceTrackDp=${DaylightLayoutSpec.BRILLIANCE_TRACK_HEIGHT_DP}",
            "brillianceEndPadDp=${DaylightLayoutSpec.BRILLIANCE_END_PADDING_DP}",
            "reviewIconDp=${DaylightLayoutSpec.REVIEW_ICON_DP}",
            "reviewTopHorizDp=${DaylightLayoutSpec.REVIEW_TOP_HORIZONTAL_PADDING_DP}",
            "reviewTopVertDp=${DaylightLayoutSpec.REVIEW_TOP_VERTICAL_PADDING_DP}",
            "wipeHandleDp=${DaylightLayoutSpec.REVIEW_WIPE_HANDLE_DP}",
            "reviewPillBottomDp=${DaylightLayoutSpec.REVIEW_PILL_BOTTOM_PADDING_DP}",
        )

        val process = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        assertEquals("UiPreviewRenderer failed: $output", 0, exitCode)

        assertTrue("screenshot_1_viewfinder.png must exist", viewfinderOut.exists() && viewfinderOut.length() > 10_000L)
        assertTrue("screenshot_2_review_wipe.png must exist", reviewOut.exists() && reviewOut.length() > 10_000L)
        assertTrue("screenshot_3_adjust_controls.png must exist", adjustOut.exists() && adjustOut.length() > 10_000L)
    }

    private fun firstExisting(vararg files: File): File? = files.firstOrNull { it.exists() }

    private fun resolveRepoRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return if (cwd.name == "app") cwd.parentFile ?: cwd else cwd
    }
}
