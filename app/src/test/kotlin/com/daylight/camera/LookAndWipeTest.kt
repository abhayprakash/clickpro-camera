package com.daylight.camera

import com.daylight.camera.data.InMemoryLookStore
import com.daylight.camera.data.LookStorageCodec
import com.daylight.camera.ui.BeforeAfterWipeMath
import com.daylight.camera.ui.LookNavigationMath
import com.daylight.colorengine.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookAndWipeTest {

    @Test
    fun `look persistence codec round trips all 3 looks and falls back safely to True Bright`() {
        for (look in Look.entries) {
            assertEquals(look, LookStorageCodec.decode(LookStorageCodec.encode(look)))
        }
        assertEquals(Look.TRUE_BRIGHT, LookStorageCodec.decode(null))
        assertEquals(Look.TRUE_BRIGHT, LookStorageCodec.decode(""))
        assertEquals(Look.TRUE_BRIGHT, LookStorageCodec.decode("UNKNOWN_LEGACY_FILTER"))

        val store = InMemoryLookStore()
        assertEquals(Look.TRUE_BRIGHT, store.load())
        store.save(Look.GOLDEN)
        assertEquals(Look.GOLDEN, store.load())
        store.save(Look.CRISP)
        assertEquals(Look.CRISP, store.load())
    }

    @Test
    fun `horizontal viewfinder swipe steps cleanly across True Bright Golden Crisp and respects edges`() {
        // Below threshold -> no change
        assertNull(LookNavigationMath.resolveSwipe(Look.TRUE_BRIGHT, totalDragX = -40f))
        assertNull(LookNavigationMath.resolveSwipe(Look.GOLDEN, totalDragX = 50f))

        // Swipe left advances forward
        assertEquals(Look.GOLDEN, LookNavigationMath.resolveSwipe(Look.TRUE_BRIGHT, totalDragX = -90f))
        assertEquals(Look.CRISP, LookNavigationMath.resolveSwipe(Look.GOLDEN, totalDragX = -90f))
        assertNull(LookNavigationMath.resolveSwipe(Look.CRISP, totalDragX = -120f))

        // Swipe right steps back
        assertEquals(Look.GOLDEN, LookNavigationMath.resolveSwipe(Look.CRISP, totalDragX = 90f))
        assertEquals(Look.TRUE_BRIGHT, LookNavigationMath.resolveSwipe(Look.GOLDEN, totalDragX = 90f))
        assertNull(LookNavigationMath.resolveSwipe(Look.TRUE_BRIGHT, totalDragX = 120f))
    }

    @Test
    fun `before after wipe clamps within visible bounds snaps to 50 percent and detects center crossing`() {
        assertEquals(BeforeAfterWipeMath.MIN_FRACTION, BeforeAfterWipeMath.clampFraction(-0.5f), 1e-6f)
        assertEquals(BeforeAfterWipeMath.MAX_FRACTION, BeforeAfterWipeMath.clampFraction(1.4f), 1e-6f)

        val draggedRight = BeforeAfterWipeMath.applyDrag(0.50f, deltaPx = 250f, containerWidthPx = 1000f)
        assertEquals(0.75f, draggedRight, 1e-5f)

        val draggedLeft = BeforeAfterWipeMath.applyDrag(0.50f, deltaPx = -250f, containerWidthPx = 1000f)
        assertEquals(0.25f, draggedLeft, 1e-5f)

        // Magnetic center snap within +/- 2.5%
        assertEquals(0.50f, BeforeAfterWipeMath.applyCenterSnap(0.485f), 1e-6f)
        assertEquals(0.50f, BeforeAfterWipeMath.applyCenterSnap(0.520f), 1e-6f)
        assertEquals(0.65f, BeforeAfterWipeMath.applyCenterSnap(0.65f), 1e-6f)

        assertTrue(BeforeAfterWipeMath.crossedCenter(0.45f, 0.50f))
        assertTrue(BeforeAfterWipeMath.crossedCenter(0.55f, 0.50f))
        assertTrue(BeforeAfterWipeMath.crossedCenter(0.48f, 0.52f))
        assertFalse(BeforeAfterWipeMath.crossedCenter(0.60f, 0.70f))
        assertFalse(BeforeAfterWipeMath.crossedCenter(0.50f, 0.50f))
    }
}
