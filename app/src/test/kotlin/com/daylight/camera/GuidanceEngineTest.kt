package com.daylight.camera

import com.daylight.camera.guidance.CoachingCue
import com.daylight.camera.guidance.GuidanceEngine
import com.daylight.camera.guidance.GuidanceInput
import com.daylight.camera.guidance.LevelLinePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidanceEngineTest {

    @Test
    fun `closed cue vocabulary strictly obeys 2-word maximum`() {
        for (cue in CoachingCue.entries) {
            val words = cue.text.trim().split(Regex("\\s+"))
            assertTrue("Cue '${cue.text}' must be 1..2 words", words.size in 1..2)
        }
    }

    @Test
    fun `level line stays hidden when roughly level or when phone pitched steeply over 35 degrees`() {
        val engine = GuidanceEngine()

        // Already level (0.2°) -> never appears
        val levelOut = engine.update(
            GuidanceInput(rollDeg = 0.2f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1000L,
        )
        assertEquals(LevelLinePhase.HIDDEN, levelOut.level.phase)

        // Tilted 3.2° while upright -> appears with subtle crop preview
        val tiltedOut = engine.update(
            GuidanceInput(rollDeg = 3.2f, pitchDeg = 5f, sensorAvailable = true),
            nowMs = 1100L,
        )
        assertEquals(LevelLinePhase.ACTIVE_TILTED, tiltedOut.level.phase)
        assertTrue(tiltedOut.level.showSubtleCropFrame)

        // Pointed steeply down (40° pitch) -> hidden immediately
        val steepOut = engine.update(
            GuidanceInput(rollDeg = 3.2f, pitchDeg = 40f, sensorAvailable = true),
            nowMs = 1200L,
        )
        assertEquals(LevelLinePhase.HIDDEN, steepOut.level.phase)

        // Wildly tilted (>15°) -> hidden
        val wildOut = engine.update(
            GuidanceInput(rollDeg = 22f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1300L,
        )
        assertEquals(LevelLinePhase.HIDDEN, wildOut.level.phase)
    }

    @Test
    fun `level line snaps magnetically at 0_4 deg turns gold after 250ms dwell fades in 400ms and respects 3s cooldown`() {
        val engine = GuidanceEngine()

        // Start tilted at 2.5°
        val t0 = engine.update(
            GuidanceInput(rollDeg = 2.5f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1000L,
        )
        assertEquals(LevelLinePhase.ACTIVE_TILTED, t0.level.phase)
        assertEquals(0L, t0.hapticSnapToken)

        // Enter magnetic snap zone (+/-0.4°) -> haptic tick + snapped display angle 0°
        val t1 = engine.update(
            GuidanceInput(rollDeg = 0.38f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1100L,
        )
        assertEquals(LevelLinePhase.MAGNETIC_SNAP, t1.level.phase)
        assertEquals(0f, t1.level.displayAngleDeg, 1e-5f)
        assertEquals(1L, t1.hapticSnapToken)

        // Enter 0.0° (+/-0.3°) lock band -> dwell starts at 1200ms
        val t2 = engine.update(
            GuidanceInput(rollDeg = 0.15f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1200L,
        )
        assertEquals(LevelLinePhase.MAGNETIC_SNAP, t2.level.phase)
        assertEquals(0L, t2.hapticGoldToken)

        // After 250ms dwell -> GOLD_PULSE + haptic gold tick
        val t3 = engine.update(
            GuidanceInput(rollDeg = 0.1f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1450L,
        )
        assertEquals(LevelLinePhase.GOLD_PULSE, t3.level.phase)
        assertEquals(1f, t3.level.alpha, 1e-4f)
        assertEquals(1L, t3.hapticGoldToken)

        // Mid-fade (200ms into 400ms fade) -> half alpha
        val t4 = engine.update(
            GuidanceInput(rollDeg = 0.1f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1650L,
        )
        assertEquals(LevelLinePhase.GOLD_PULSE, t4.level.phase)
        assertEquals(0.5f, t4.level.alpha, 1e-3f)

        // After 400ms fade -> HIDDEN and enters 3000ms cooldown (until 4850ms)
        val t5 = engine.update(
            GuidanceInput(rollDeg = 2.0f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 1850L,
        )
        assertEquals(LevelLinePhase.HIDDEN, t5.level.phase)

        // Still hidden during 3s cooldown even if tilted
        val t6 = engine.update(
            GuidanceInput(rollDeg = 2.5f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 4000L,
        )
        assertEquals(LevelLinePhase.HIDDEN, t6.level.phase)

        // Re-triggers cleanly once 3s cooldown expires
        val t7 = engine.update(
            GuidanceInput(rollDeg = 2.5f, pitchDeg = 0f, sensorAvailable = true),
            nowMs = 4900L,
        )
        assertEquals(LevelLinePhase.ACTIVE_TILTED, t7.level.phase)
    }

    @Test
    fun `power point ring requires high confidence steady camera dissolves within 4 percent and obeys 6s cooldown`() {
        val engine = GuidanceEngine()

        // Low confidence -> hidden
        assertFalse(
            engine.update(
                GuidanceInput(subjectX = 0.25f, subjectY = 0.25f, subjectConfidence = 0.4f),
                nowMs = 1000L,
            ).powerPoint.visible,
        )

        // High confidence but panning fast -> hidden
        assertFalse(
            engine.update(
                GuidanceInput(
                    subjectX = 0.25f,
                    subjectY = 0.25f,
                    subjectConfidence = 0.85f,
                    angularVelocityRadPerSec = 0.5f,
                ),
                nowMs = 1100L,
            ).powerPoint.visible,
        )

        // High confidence & steady -> single ring on nearest power-point (1/3, 1/3)
        val shown = engine.update(
            GuidanceInput(subjectX = 0.25f, subjectY = 0.25f, subjectConfidence = 0.85f),
            nowMs = 1200L,
        )
        assertTrue(shown.powerPoint.visible)
        assertEquals(1f / 3f, shown.powerPoint.target.x, 1e-4f)
        assertEquals(1f / 3f, shown.powerPoint.target.y, 1e-4f)

        // Move subject within 4% of (1/3, 1/3) -> dissolves immediately & enters 6s cooldown
        val dissolved = engine.update(
            GuidanceInput(subjectX = 0.34f, subjectY = 0.33f, subjectConfidence = 0.85f),
            nowMs = 1500L,
        )
        assertFalse(dissolved.powerPoint.visible)

        // Move away during 6s cooldown -> stays hidden
        assertFalse(
            engine.update(
                GuidanceInput(subjectX = 0.20f, subjectY = 0.20f, subjectConfidence = 0.85f),
                nowMs = 6000L,
            ).powerPoint.visible,
        )

        // After 6s cooldown -> allowed again
        assertTrue(
            engine.update(
                GuidanceInput(subjectX = 0.20f, subjectY = 0.20f, subjectConfidence = 0.85f),
                nowMs = 7600L,
            ).powerPoint.visible,
        )
    }

    @Test
    fun `micro pill coaching cues enforce 1_8s duration 4s spacing max 3x per session and touch suppression`() {
        val engine = GuidanceEngine()
        val tiltedSteady = GuidanceInput(rollDeg = 2.0f, pitchDeg = 0f, sensorAvailable = true)

        // 1st appearance at t = 1000ms
        val c1 = engine.update(tiltedSteady, nowMs = 1000L)
        assertEquals(CoachingCue.LEVEL, c1.activeCue?.cue)

        // Still visible at t = 2700ms (< 1800ms)
        assertEquals(CoachingCue.LEVEL, engine.update(tiltedSteady, nowMs = 2700L).activeCue?.cue)

        // Dismissed at t = 2800ms (1800ms elapsed)
        assertNull(engine.update(tiltedSteady, nowMs = 2800L).activeCue)

        // Suppressed during 4000ms spacing window (even for a different cue!)
        assertNull(
            engine.update(
                GuidanceInput(isBacklitDimSubject = true),
                nowMs = 6500L,
            ).activeCue,
        )

        // 2nd LEVEL cue allowed after 4s spacing (t = 6900ms)
        assertEquals(CoachingCue.LEVEL, engine.update(tiltedSteady, nowMs = 6900L).activeCue?.cue)
        // Touch suppresses immediately and starts spacing timer
        assertNull(engine.update(tiltedSteady.copy(isUserTouching = true), nowMs = 7200L).activeCue)

        // 3rd LEVEL cue allowed after 4s spacing (t = 11300ms)
        assertEquals(CoachingCue.LEVEL, engine.update(tiltedSteady, nowMs = 11300L).activeCue?.cue)
        // Condition resolved (leveled) -> vanishes immediately!
        assertNull(
            engine.update(
                GuidanceInput(rollDeg = 0.0f, pitchDeg = 0f, sensorAvailable = true),
                nowMs = 11500L,
            ).activeCue,
        )

        // 4th LEVEL cue blocked forever for this session (<= 3x per cue type)
        assertNull(engine.update(tiltedSteady, nowMs = 20000L).activeCue)

        // A different cue type (MORE_LIGHT) is still eligible once spacing elapsed!
        val otherCue = engine.update(
            GuidanceInput(isBacklitDimSubject = true),
            nowMs = 20100L,
        )
        assertNotNull(otherCue.activeCue)
        assertEquals(CoachingCue.MORE_LIGHT, otherCue.activeCue?.cue)
    }
}
