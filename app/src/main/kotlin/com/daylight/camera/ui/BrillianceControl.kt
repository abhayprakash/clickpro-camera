package com.daylight.camera.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.ui.theme.DaylightPalette
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure math helpers for the silent unitless Brilliance hairline control.
 * Unit-tested independently of Android / Compose.
 */
object BrillianceMath {
    const val MIN_VALUE: Float = -1f
    const val MAX_VALUE: Float = 1f
    const val CENTER_DEAD_ZONE: Float = 0.035f
    const val MAX_SENSOR_BIAS_STOPS: Float = 0.7f
    const val IDLE_FADE_DELAY_MS: Long = 1500L

    /**
     * Converts vertical drag delta (negative deltaPx = upward = brighter) into
     * a clamped brilliance value in [-1f, +1f].
     */
    fun applyDragDelta(current: Float, deltaPx: Float, trackHeightPx: Float): Float {
        if (trackHeightPx <= 0f) return current.coerceIn(MIN_VALUE, MAX_VALUE)
        val deltaNormalized = (-deltaPx / trackHeightPx) * 2f
        return (current + deltaNormalized).coerceIn(MIN_VALUE, MAX_VALUE)
    }

    /**
     * Applies a subtle magnetic snap to 0f when within [deadZone] so returning to
     * natural neutral feels effortless without numeric readouts.
     */
    fun applyCenterSnap(value: Float, deadZone: Float = CENTER_DEAD_ZONE): Float {
        val clamped = value.coerceIn(MIN_VALUE, MAX_VALUE)
        return if (abs(clamped) <= deadZone) 0f else clamped
    }

    /**
     * Returns true when dragging moves onto or across the center neutral detent.
     */
    fun crossedCenterDetent(previous: Float, next: Float): Boolean {
        if (previous == next) return false
        return (previous < 0f && next >= 0f) || (previous > 0f && next <= 0f)
    }

    /**
     * Maps unitless brilliance [-1, +1] to a gentle Camera2 exposure-compensation step
     * bounded within +/- 0.7 stops so hardware metering cooperates with the perceptual curve.
     */
    fun mapBrillianceToExposureIndex(
        brilliance: Float,
        minIndex: Int,
        maxIndex: Int,
        stepSize: Float,
    ): Int {
        if (stepSize <= 0f || minIndex >= maxIndex) return 0
        val clamped = brilliance.coerceIn(MIN_VALUE, MAX_VALUE)
        if (abs(clamped) < 0.01f) return 0
        val targetStops = clamped * MAX_SENSOR_BIAS_STOPS
        return (targetStops / stepSize).roundToInt().coerceIn(minIndex, maxIndex)
    }
}

/**
 * Silent, unitless Brilliance hairline slider along the edge of the viewfinder.
 * Zero numbers, zero units, subtle center detent + haptic tick, double-tap reset to neutral,
 * and gentle auto-fade after 1.5 s of idle time.
 */
@Composable
fun BrillianceControl(
    value: Float,
    onValueChange: (Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    onInteractingChanged: (Boolean) -> Unit = {},
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val trackHeightDp = 176.dp
    val trackHeightPx = with(density) { trackHeightDp.toPx() }

    var isDragging by remember { mutableStateOf(false) }
    var isAwake by remember { mutableStateOf(false) }
    var lastInteractionToken by remember { mutableLongStateOf(0L) }
    var rawDragValue by remember { mutableFloatStateOf(value) }

    // Keep internal raw accumulator synced when external reset happens.
    LaunchedEffect(value, isDragging) {
        if (!isDragging) {
            rawDragValue = value
        }
    }

    // Auto-fade to whisper-quiet alpha after 1.5 s idle.
    LaunchedEffect(lastInteractionToken, isDragging) {
        if (isDragging) {
            isAwake = true
        } else if (lastInteractionToken > 0L) {
            isAwake = true
            delay(BrillianceMath.IDLE_FADE_DELAY_MS)
            isAwake = false
        }
    }

    val targetAlpha = when {
        isDragging || isAwake -> 0.96f
        abs(value) > 0.01f -> 0.42f
        else -> 0.24f
    }
    val controlAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = if (isDragging) 90 else 360),
        label = "brillianceAlpha",
    )

    val cd = stringResource(R.string.cd_brilliance)
    val brighterLabel = stringResource(R.string.a11y_brighter)
    val darkerLabel = stringResource(R.string.a11y_darker)
    val resetLabel = stringResource(R.string.a11y_reset_brightness)
    val levelDesc = when {
        value > 0.15f -> brighterLabel
        value < -0.15f -> darkerLabel
        else -> resetLabel
    }

    Box(
        modifier = modifier
            .width(48.dp)
            .height(trackHeightDp + 32.dp)
            .systemGestureExclusion()
            .alpha(controlAlpha)
            .semantics {
                contentDescription = cd
                role = Role.Button
                stateDescription = levelDesc
                customActions = listOf(
                    CustomAccessibilityAction(brighterLabel) {
                        val next = (value + 0.25f).coerceIn(BrillianceMath.MIN_VALUE, BrillianceMath.MAX_VALUE)
                        onValueChange(next)
                        lastInteractionToken++
                        true
                    },
                    CustomAccessibilityAction(darkerLabel) {
                        val next = (value - 0.25f).coerceIn(BrillianceMath.MIN_VALUE, BrillianceMath.MAX_VALUE)
                        onValueChange(next)
                        lastInteractionToken++
                        true
                    },
                    CustomAccessibilityAction(resetLabel) {
                        onReset()
                        lastInteractionToken++
                        true
                    },
                )
            }
            .pointerInput(onReset) {
                detectTapGestures(
                    onDoubleTap = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        rawDragValue = 0f
                        lastInteractionToken = System.nanoTime()
                        onReset()
                    },
                )
            }
            .pointerInput(trackHeightPx) {
                detectVerticalDragGestures(
                    onDragStart = {
                        isDragging = true
                        onInteractingChanged(true)
                        rawDragValue = value
                        lastInteractionToken = System.nanoTime()
                    },
                    onDragEnd = {
                        isDragging = false
                        onInteractingChanged(false)
                        lastInteractionToken = System.nanoTime()
                    },
                    onDragCancel = {
                        isDragging = false
                        onInteractingChanged(false)
                        lastInteractionToken = System.nanoTime()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        val previousSnapped = BrillianceMath.applyCenterSnap(rawDragValue)
                        val updatedRaw = BrillianceMath.applyDragDelta(
                            current = rawDragValue,
                            deltaPx = dragAmount,
                            trackHeightPx = trackHeightPx,
                        )
                        val updatedSnapped = BrillianceMath.applyCenterSnap(updatedRaw)
                        if (BrillianceMath.crossedCenterDetent(previousSnapped, updatedSnapped)) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        rawDragValue = updatedRaw
                        lastInteractionToken = System.nanoTime()
                        onValueChange(updatedSnapped)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .width(28.dp)
                .height(trackHeightDp),
        ) {
            val centerX = size.width / 2f
            val topY = 12.dp.toPx()
            val bottomY = size.height - 12.dp.toPx()
            val usableHeight = (bottomY - topY).coerceAtLeast(1f)
            val centerY = topY + usableHeight / 2f
            val thumbY = topY + ((1f - value.coerceIn(-1f, 1f)) * 0.5f) * usableHeight

            // Ultra-thin hairline rail.
            drawLine(
                color = DaylightPalette.HairlineWhite,
                start = Offset(centerX, topY),
                end = Offset(centerX, bottomY),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Subtle warm-gold active fill from center neutral to current light position.
            if (abs(value) > 0.01f) {
                drawLine(
                    color = DaylightPalette.WarmGold,
                    start = Offset(centerX, centerY),
                    end = Offset(centerX, thumbY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // Quiet center detent tick.
            drawLine(
                color = DaylightPalette.SoftWhite,
                start = Offset(centerX - 4.dp.toPx(), centerY),
                end = Offset(centerX + 4.dp.toPx(), centerY),
                strokeWidth = 1.25.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Minimalist unitless light glyph thumb (sun core + 8 delicate rays).
            val glyphColor = if (abs(value) > 0.01f || isDragging) {
                DaylightPalette.WarmGold
            } else {
                DaylightPalette.PureWhite
            }
            val thumbCenter = Offset(centerX, thumbY)
            val coreRadius = 3.2.dp.toPx()
            val rayInner = 5.4.dp.toPx()
            val rayOuter = 7.4.dp.toPx()

            drawCircle(
                color = DaylightPalette.PureBlack.copy(alpha = 0.65f),
                radius = 9.5.dp.toPx(),
                center = thumbCenter,
            )
            drawCircle(
                color = glyphColor,
                radius = coreRadius,
                center = thumbCenter,
            )
            for (i in 0 until 8) {
                val angleRad = Math.toRadians(i * 45.0)
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                drawLine(
                    color = glyphColor,
                    start = Offset(centerX + cosA * rayInner, thumbY + sinA * rayInner),
                    end = Offset(centerX + cosA * rayOuter, thumbY + sinA * rayOuter),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
