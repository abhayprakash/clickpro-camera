package com.daylight.camera.guidance

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Closed micro-pill coaching vocabulary — strictly <= 2 plain human words each.
 */
enum class CoachingCue(val text: String) {
    LEVEL("Level"),
    MORE_LIGHT("More light"),
    CLEAN_FRAME("Clean frame"),
    HOLD_STEADY("Hold steady"),
    ROOM_AHEAD("Room ahead"),
}

enum class LevelLinePhase {
    HIDDEN,
    ACTIVE_TILTED,
    MAGNETIC_SNAP,
    GOLD_PULSE,
}

data class LevelIndicatorState(
    val phase: LevelLinePhase = LevelLinePhase.HIDDEN,
    val displayAngleDeg: Float = 0f,
    val alpha: Float = 0f,
    val showSubtleCropFrame: Boolean = false,
)

data class PowerPoint(val x: Float, val y: Float)

data class PowerPointTargetState(
    val visible: Boolean = false,
    val target: PowerPoint = PowerPoint(1f / 3f, 1f / 3f),
    val alpha: Float = 0f,
)

data class ActiveCueState(
    val cue: CoachingCue,
    val shownAtMs: Long,
)

data class GuidanceInput(
    val rollDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val angularVelocityRadPerSec: Float = 0f,
    val sensorAvailable: Boolean = false,
    val subjectX: Float = 0.5f,
    val subjectY: Float = 0.5f,
    val subjectConfidence: Float = 0f,
    /** Gaze direction bias in [-1, +1]: negative = looking left, positive = looking right, 0 = front/unknown. */
    val gazeBiasX: Float = 0f,
    val isBacklitDimSubject: Boolean = false,
    val hasEdgeClutter: Boolean = false,
    val isUserTouching: Boolean = false,
    val isShutterActive: Boolean = false,
)

data class GuidanceOutput(
    val level: LevelIndicatorState = LevelIndicatorState(),
    val powerPoint: PowerPointTargetState = PowerPointTargetState(),
    val activeCue: ActiveCueState? = null,
    val hapticSnapToken: Long = 0L,
    val hapticGoldToken: Long = 0L,
)

/**
 * Pure, deterministic state machine governing ClickPro's whisper-quiet live guidance:
 * 1. Magnetic horizon level line (hides >35° pitch, snaps within ±0.4°, gold pulse on 250ms dwell
 *    at ±0.3°, fades over 400ms, 3s cooldown).
 * 2. Single Rule-of-Thirds / Phi power-point ring with Looking Room gaze preference (only when
 *    subject confidence >= 0.6 and steady, dissolves within 4% of power-point, 6s cooldown).
 * 3. Micro-pill coaching cue (closed <=2-word vocabulary incl. "Room ahead", max 1 visible,
 *    1.8s duration, >=4s spacing, <=3x per cue type per session, suppressed during touch/shutter).
 */
class GuidanceEngine {

    private var levelVisible = false
    private var wasWithinSnap = false
    private var levelDwellStartMs: Long = NO_TIME
    private var goldPulseStartMs: Long = NO_TIME
    private var levelCooldownUntilMs: Long = NO_TIME
    private var hapticSnapToken: Long = 0L
    private var hapticGoldToken: Long = 0L

    private var activePowerPoint: PowerPoint? = null
    private var powerPointCooldownUntilMs: Long = NO_TIME

    private var activeCue: ActiveCueState? = null
    private var lastCueDismissedAtMs: Long = NO_TIME
    private val sessionCueCounts = mutableMapOf<CoachingCue, Int>()

    fun update(input: GuidanceInput, nowMs: Long): GuidanceOutput {
        val levelState = evaluateLevelLine(input, nowMs)
        val powerPointState = evaluatePowerPoint(input, nowMs)
        val cueState = evaluateCoachingCue(input, levelState, nowMs)

        return GuidanceOutput(
            level = levelState,
            powerPoint = powerPointState,
            activeCue = cueState,
            hapticSnapToken = hapticSnapToken,
            hapticGoldToken = hapticGoldToken,
        )
    }

    fun resetSession() {
        levelVisible = false
        wasWithinSnap = false
        levelDwellStartMs = NO_TIME
        goldPulseStartMs = NO_TIME
        levelCooldownUntilMs = NO_TIME
        activePowerPoint = null
        powerPointCooldownUntilMs = NO_TIME
        activeCue = null
        lastCueDismissedAtMs = NO_TIME
        sessionCueCounts.clear()
    }

    private fun evaluateLevelLine(input: GuidanceInput, nowMs: Long): LevelIndicatorState {
        if (!input.sensorAvailable || abs(input.pitchDeg) > MAX_PITCH_FOR_HORIZON_DEG) {
            levelVisible = false
            wasWithinSnap = false
            levelDwellStartMs = NO_TIME
            goldPulseStartMs = NO_TIME
            return LevelIndicatorState(phase = LevelLinePhase.HIDDEN, displayAngleDeg = 0f, alpha = 0f)
        }

        val absRoll = abs(input.rollDeg)

        if (goldPulseStartMs != NO_TIME) {
            val elapsed = nowMs - goldPulseStartMs
            if (elapsed < GOLD_FADE_MS) {
                val fadeAlpha = (1f - (elapsed.toFloat() / GOLD_FADE_MS.toFloat())).coerceIn(0f, 1f)
                return LevelIndicatorState(
                    phase = LevelLinePhase.GOLD_PULSE,
                    displayAngleDeg = 0f,
                    alpha = fadeAlpha,
                    showSubtleCropFrame = false,
                )
            } else {
                goldPulseStartMs = NO_TIME
                levelVisible = false
                wasWithinSnap = false
                levelDwellStartMs = NO_TIME
                levelCooldownUntilMs = nowMs + LEVEL_COOLDOWN_MS
                return LevelIndicatorState(phase = LevelLinePhase.HIDDEN, displayAngleDeg = 0f, alpha = 0f)
            }
        }

        if (absRoll > MAX_VISIBLE_ROLL_DEG) {
            levelVisible = false
            wasWithinSnap = false
            levelDwellStartMs = NO_TIME
            return LevelIndicatorState(phase = LevelLinePhase.HIDDEN, displayAngleDeg = 0f, alpha = 0f)
        }

        if (!levelVisible) {
            if (levelCooldownUntilMs != NO_TIME && nowMs < levelCooldownUntilMs) {
                return LevelIndicatorState(phase = LevelLinePhase.HIDDEN, displayAngleDeg = 0f, alpha = 0f)
            }
            if (absRoll <= LEVEL_LOCK_DEG) {
                return LevelIndicatorState(phase = LevelLinePhase.HIDDEN, displayAngleDeg = 0f, alpha = 0f)
            }
            levelVisible = true
            wasWithinSnap = absRoll <= MAGNETIC_SNAP_DEG
        }

        val withinSnap = absRoll <= MAGNETIC_SNAP_DEG
        if (withinSnap && !wasWithinSnap) {
            hapticSnapToken++
        }
        wasWithinSnap = withinSnap

        val withinLock = absRoll <= LEVEL_LOCK_DEG
        if (withinLock) {
            if (levelDwellStartMs == NO_TIME) {
                levelDwellStartMs = nowMs
            }
            if (nowMs - levelDwellStartMs >= GOLD_DWELL_MS) {
                goldPulseStartMs = nowMs
                hapticGoldToken++
                return LevelIndicatorState(
                    phase = LevelLinePhase.GOLD_PULSE,
                    displayAngleDeg = 0f,
                    alpha = 1f,
                    showSubtleCropFrame = false,
                )
            }
            return LevelIndicatorState(
                phase = LevelLinePhase.MAGNETIC_SNAP,
                displayAngleDeg = 0f,
                alpha = 0.78f,
                showSubtleCropFrame = false,
            )
        } else {
            levelDwellStartMs = NO_TIME
        }

        val displayAngle = if (withinSnap) 0f else input.rollDeg
        val phase = if (withinSnap) LevelLinePhase.MAGNETIC_SNAP else LevelLinePhase.ACTIVE_TILTED
        val showCropHint = absRoll in AUTO_LEVEL_MIN_DEG..AUTO_LEVEL_MAX_DEG

        return LevelIndicatorState(
            phase = phase,
            displayAngleDeg = displayAngle,
            alpha = if (withinSnap) 0.75f else 0.60f,
            showSubtleCropFrame = showCropHint,
        )
    }

    private fun evaluatePowerPoint(input: GuidanceInput, nowMs: Long): PowerPointTargetState {
        val isPanning = input.angularVelocityRadPerSec > PANNING_RAD_PER_SEC
        if (input.subjectConfidence < MIN_SUBJECT_CONFIDENCE || isPanning) {
            activePowerPoint = null
            return PowerPointTargetState(visible = false)
        }

        val preferred = preferredPowerPoint(input.subjectX, input.subjectY, input.gazeBiasX)
        val candidate = if (abs(input.gazeBiasX) > GAZE_BIAS_THRESHOLD) {
            // Gaze direction overrides any stale opposite-side anchor to preserve Looking Room.
            preferred
        } else {
            activePowerPoint ?: preferred
        }
        val dist = hypot(input.subjectX - candidate.x, input.subjectY - candidate.y)

        if (dist <= POWER_POINT_SATISFIED_RADIUS) {
            if (activePowerPoint != null) {
                activePowerPoint = null
                powerPointCooldownUntilMs = nowMs + POWER_POINT_COOLDOWN_MS
            }
            return PowerPointTargetState(visible = false, target = candidate, alpha = 0f)
        }

        if (activePowerPoint == null) {
            if (powerPointCooldownUntilMs != NO_TIME && nowMs < powerPointCooldownUntilMs) {
                return PowerPointTargetState(visible = false, target = candidate, alpha = 0f)
            }
            activePowerPoint = candidate
        } else {
            activePowerPoint = candidate
        }

        return PowerPointTargetState(
            visible = true,
            target = candidate,
            alpha = 0.55f,
        )
    }

    private fun evaluateCoachingCue(
        input: GuidanceInput,
        levelState: LevelIndicatorState,
        nowMs: Long,
    ): ActiveCueState? {
        if (input.isUserTouching || input.isShutterActive) {
            if (activeCue != null) {
                activeCue = null
                lastCueDismissedAtMs = nowMs
            }
            return null
        }

        val current = activeCue
        if (current != null) {
            val expired = nowMs - current.shownAtMs >= CUE_DISPLAY_MS
            val conditionResolved = !isConditionActive(current.cue, input, levelState)
            if (expired || conditionResolved) {
                activeCue = null
                lastCueDismissedAtMs = nowMs
            } else {
                return current
            }
        }

        if (lastCueDismissedAtMs != NO_TIME && nowMs - lastCueDismissedAtMs < CUE_MIN_SPACING_MS) {
            return null
        }

        val candidate = selectEligibleCue(input, levelState) ?: return null
        val count = sessionCueCounts[candidate] ?: 0
        if (count >= MAX_CUES_PER_TYPE_PER_SESSION) {
            return null
        }

        sessionCueCounts[candidate] = count + 1
        val created = ActiveCueState(cue = candidate, shownAtMs = nowMs)
        activeCue = created
        return created
    }

    private fun selectEligibleCue(input: GuidanceInput, levelState: LevelIndicatorState): CoachingCue? {
        val candidates = listOf(
            CoachingCue.HOLD_STEADY,
            CoachingCue.LEVEL,
            CoachingCue.MORE_LIGHT,
            CoachingCue.ROOM_AHEAD,
            CoachingCue.CLEAN_FRAME,
        )
        return candidates.firstOrNull { cue ->
            (sessionCueCounts[cue] ?: 0) < MAX_CUES_PER_TYPE_PER_SESSION &&
                isConditionActive(cue, input, levelState)
        }
    }

    private fun isConditionActive(
        cue: CoachingCue,
        input: GuidanceInput,
        levelState: LevelIndicatorState,
    ): Boolean {
        return when (cue) {
            CoachingCue.HOLD_STEADY ->
                input.angularVelocityRadPerSec >= MOTION_BLUR_RAD_PER_SEC

            CoachingCue.LEVEL -> {
                val absRoll = abs(input.rollDeg)
                input.sensorAvailable &&
                    abs(input.pitchDeg) <= MAX_PITCH_FOR_HORIZON_DEG &&
                    absRoll in AUTO_LEVEL_MIN_DEG..AUTO_LEVEL_MAX_DEG &&
                    input.angularVelocityRadPerSec < PANNING_RAD_PER_SEC &&
                    levelState.phase != LevelLinePhase.GOLD_PULSE
            }

            CoachingCue.MORE_LIGHT ->
                input.isBacklitDimSubject

            CoachingCue.ROOM_AHEAD ->
                input.subjectConfidence >= MIN_SUBJECT_CONFIDENCE &&
                    input.angularVelocityRadPerSec < PANNING_RAD_PER_SEC &&
                    needsLookingRoom(input.subjectX, input.gazeBiasX)

            CoachingCue.CLEAN_FRAME ->
                input.hasEdgeClutter
        }
    }

    companion object {
        private const val NO_TIME = Long.MIN_VALUE

        const val MAX_PITCH_FOR_HORIZON_DEG: Float = 35f
        const val MAX_VISIBLE_ROLL_DEG: Float = 15f
        const val MAGNETIC_SNAP_DEG: Float = 0.4f
        const val LEVEL_LOCK_DEG: Float = 0.3f
        const val AUTO_LEVEL_MIN_DEG: Float = 0.5f
        const val AUTO_LEVEL_MAX_DEG: Float = 4.5f
        const val GOLD_DWELL_MS: Long = 250L
        const val GOLD_FADE_MS: Long = 400L
        const val LEVEL_COOLDOWN_MS: Long = 3000L

        const val MIN_SUBJECT_CONFIDENCE: Float = 0.6f
        const val POWER_POINT_SATISFIED_RADIUS: Float = 0.04f
        const val POWER_POINT_COOLDOWN_MS: Long = 6000L
        const val PANNING_RAD_PER_SEC: Float = 0.25f
        const val MOTION_BLUR_RAD_PER_SEC: Float = 0.65f

        const val GAZE_BIAS_THRESHOLD: Float = 0.25f
        const val GAZE_CRAMPED_RIGHT_X: Float = 0.62f
        const val GAZE_CRAMPED_LEFT_X: Float = 0.38f

        const val CUE_DISPLAY_MS: Long = 1800L
        const val CUE_MIN_SPACING_MS: Long = 4000L
        const val MAX_CUES_PER_TYPE_PER_SESSION: Int = 3

        private const val PHI_LOW = 0.381966f
        private const val PHI_HIGH = 0.618034f
        private const val THIRD_LOW = 1f / 3f
        private const val THIRD_HIGH = 2f / 3f

        val POWER_POINTS: List<PowerPoint> = listOf(
            PowerPoint(THIRD_LOW, THIRD_LOW),
            PowerPoint(THIRD_HIGH, THIRD_LOW),
            PowerPoint(THIRD_LOW, THIRD_HIGH),
            PowerPoint(THIRD_HIGH, THIRD_HIGH),
            PowerPoint(PHI_LOW, PHI_LOW),
            PowerPoint(PHI_HIGH, PHI_LOW),
            PowerPoint(PHI_LOW, PHI_HIGH),
            PowerPoint(PHI_HIGH, PHI_HIGH),
        )

        fun nearestPowerPoint(x: Float, y: Float): PowerPoint {
            return POWER_POINTS.minBy { pt -> hypot(x - pt.x, y - pt.y) }
        }

        /**
         * Selects the ideal Rule-of-Thirds / Phi power-point respecting Looking Room:
         * - Facing right (`gazeBiasX > 0.25`) -> prefers left trailing third (`x < 0.5`)
         * - Facing left (`gazeBiasX < -0.25`) -> prefers right trailing third (`x > 0.5`)
         */
        fun preferredPowerPoint(x: Float, y: Float, gazeBiasX: Float): PowerPoint {
            val pool = when {
                gazeBiasX > GAZE_BIAS_THRESHOLD -> POWER_POINTS.filter { it.x < 0.5f }
                gazeBiasX < -GAZE_BIAS_THRESHOLD -> POWER_POINTS.filter { it.x > 0.5f }
                else -> POWER_POINTS
            }
            return pool.minBy { pt -> hypot(x - pt.x, y - pt.y) }
        }

        fun needsLookingRoom(subjectX: Float, gazeBiasX: Float): Boolean {
            return (gazeBiasX > GAZE_BIAS_THRESHOLD && subjectX > GAZE_CRAMPED_RIGHT_X) ||
                (gazeBiasX < -GAZE_BIAS_THRESHOLD && subjectX < GAZE_CRAMPED_LEFT_X)
        }
    }
}
