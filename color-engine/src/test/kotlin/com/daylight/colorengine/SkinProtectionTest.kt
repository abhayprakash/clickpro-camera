package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinProtectionTest {

    @Test
    fun `fair and olive skin hues stay locked within 3 degrees and never over-saturate`() {
        val adj = SkinProtection.adjustSkin(
            lIn = 0.58f,
            cIn = 0.042f,
            hDeg = 34.0f,
            lMapped = 0.61f,
            baseChromaScale = 1.35f,
            spatialSkinWeight = 0.90f,
        )

        assertTrue(adj.skinWeight > 0.6f, "Expected high skinWeight for fair/olive cheek, got ${adj.skinWeight}")
        assertTrue(adj.chromaScale in 1.00f..1.14f, "Expected capped skin chromaScale <= 1.14, got ${adj.chromaScale}")
        assertTrue(
            adj.hueDeg >= 33.5f && adj.hueDeg <= 37.0f,
            "Skin hue must never cool (<33.5°) or drift >3°: got ${adj.hueDeg}°",
        )
        assertEquals(0.61f, adj.lOut, 1e-5f, "SkinProtection must never inject competing luminance jumps")
    }

    @Test
    fun `ashy backlit deep melanin skin warms naturally and sky-glare forehead rotates out of magenta without pink overshoot`() {
        // 1. Backlit deep skin cheek (L=0.53, depleted C=0.034, cool-reddish h=30°)
        val cheek = SkinProtection.adjustSkin(
            lIn = 0.53f,
            cIn = 0.034f,
            hDeg = 30.0f,
            lMapped = 0.56f,
            baseChromaScale = 1.40f,
            spatialSkinWeight = 0.90f,
        )
        val cheekOutC = 0.034f * cheek.chromaScale
        assertTrue(cheekOutC in 0.044f..0.068f, "Expected natural dark-skin melanin C in [0.044, 0.068], got $cheekOutC")
        assertTrue(cheek.hueDeg in 34.0f..44.0f, "Expected warm melanin hue in [34°, 44°], got ${cheek.hueDeg}°")
        assertEquals(0.56f, cheek.lOut, 1e-5f)

        // 2. Sky-glare forehead (L=0.684, C=0.0228, magenta-grey h=0.4°) inside strong face interior
        val forehead = SkinProtection.adjustSkin(
            lIn = 0.684f,
            cIn = 0.0228f,
            hDeg = 0.4f,
            lMapped = 0.705f,
            baseChromaScale = 1.32f,
            spatialSkinWeight = 0.85f,
        )
        val foreheadOutC = 0.0228f * forehead.chromaScale
        assertEquals(0.705f, forehead.lOut, 1e-5f, "Forehead L must remain smoothly tone-mapped without competing darkening")
        assertTrue(
            foreheadOutC <= 0.0228f + 0.020f,
            "Forehead C must NOT overshoot into pink plate (+0.02 cap): got $foreheadOutC",
        )
        assertTrue(
            forehead.hueDeg in 32f..46f,
            "Expected magenta forehead rotated cleanly into warm bronze [32°, 46°], got ${forehead.hueDeg}°",
        )
    }

    @Test
    fun `neutral pavement and high-chroma terracotta jacket receive zero skin mask bleed`() {
        // Grey concrete pavement right beside 01 jacket sleeve (C=0.005, L=0.65) even with mild residual spatial field
        val concrete = SkinProtection.adjustSkin(
            lIn = 0.65f,
            cIn = 0.005f,
            hDeg = 34.0f,
            lMapped = 0.70f,
            baseChromaScale = 1.02f,
            spatialSkinWeight = 0.35f,
        )
        assertEquals(0f, concrete.skinWeight, 1e-5f, "Grey concrete must receive ZERO skin weight")
        assertEquals(1.02f, concrete.chromaScale, 1e-5f)

        // High-chroma terracotta jacket (C=0.078, h=28°, L=0.52) with spatial=0.25
        val jacket = SkinProtection.adjustSkin(
            lIn = 0.52f,
            cIn = 0.078f,
            hDeg = 28.0f,
            lMapped = 0.55f,
            baseChromaScale = 1.25f,
            spatialSkinWeight = 0.25f,
        )
        assertTrue(jacket.skinWeight < 0.08f, "Terracotta jacket must not trigger skin mask: got ${jacket.skinWeight}")
    }

    @Test
    fun `non-skin sky and foliage hues receive zero skin interference`() {
        val sky = SkinProtection.adjustSkin(0.75f, 0.05f, 245f, 0.76f, 1.40f, spatialSkinWeight = 0f)
        assertEquals(0f, sky.skinWeight, 1e-5f)
        assertEquals(1.40f, sky.chromaScale, 1e-5f)

        val foliage = SkinProtection.adjustSkin(0.50f, 0.06f, 128f, 0.54f, 1.38f, spatialSkinWeight = 0f)
        assertEquals(0f, foliage.skinWeight, 1e-5f)
        assertEquals(1.38f, foliage.chromaScale, 1e-5f)
    }
}
