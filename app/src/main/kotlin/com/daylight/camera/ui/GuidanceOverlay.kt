package com.daylight.camera.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.guidance.CoachingCue
import com.daylight.camera.guidance.GuidanceOutput
import com.daylight.camera.guidance.LevelLinePhase
import com.daylight.camera.ui.theme.DaylightPalette

/**
 * Whisper-quiet live viewfinder guidance layer:
 * - Magnetic horizon hairline (white 60% alpha -> warm gold pulse at 0.0° -> dissolves)
 * - Single tiny Phi/Thirds target ring ONLY when subject detected & steady (never a full grid)
 * - At most ONE calm <=2-word micro-pill cue at a time (dissolves immediately when satisfied)
 */
@Composable
fun GuidanceOverlay(
    guidance: GuidanceOutput,
    suppressCueForError: Boolean,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current

    // Tactile tick on magnetic snap (+/- 0.4°) and warm-gold lock (0.0°).
    LaunchedEffect(guidance.hapticSnapToken) {
        if (guidance.hapticSnapToken > 0L) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
    LaunchedEffect(guidance.hapticGoldToken) {
        if (guidance.hapticGoldToken > 0L) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    // One-shot subtle pulse scale when level line locks to warm gold.
    val goldPulseScale = remember { Animatable(1f) }
    LaunchedEffect(guidance.hapticGoldToken) {
        if (guidance.hapticGoldToken > 0L) {
            goldPulseScale.snapTo(1.14f)
            goldPulseScale.animateTo(1f, animationSpec = tween(durationMillis = 260))
        }
    }

    val animatedAngle by animateFloatAsState(
        targetValue = guidance.level.displayAngleDeg,
        animationSpec = tween(durationMillis = 80),
        label = "levelAngle",
    )
    val animatedLevelAlpha by animateFloatAsState(
        targetValue = guidance.level.alpha,
        animationSpec = tween(durationMillis = 120),
        label = "levelAlpha",
    )
    val animatedTargetAlpha by animateFloatAsState(
        targetValue = if (guidance.powerPoint.visible) guidance.powerPoint.alpha else 0f,
        animationSpec = tween(durationMillis = 240),
        label = "powerPointAlpha",
    )

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // 1. Subtle auto-level crop preview whisper when tilt is in 0.5°..4.5° band.
            if (guidance.level.showSubtleCropFrame && animatedLevelAlpha > 0.05f) {
                val insetX = size.width * 0.03f
                val insetY = size.height * 0.03f
                drawRect(
                    color = DaylightPalette.PureWhite.copy(alpha = 0.14f * animatedLevelAlpha),
                    topLeft = Offset(insetX, insetY),
                    size = Size(size.width - insetX * 2f, size.height - insetY * 2f),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            // 2. Magnetic horizon hairline.
            if (animatedLevelAlpha > 0.01f) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val isGold = guidance.level.phase == LevelLinePhase.GOLD_PULSE
                val lineColor = if (isGold) {
                    DaylightPalette.WarmGold.copy(alpha = animatedLevelAlpha)
                } else {
                    DaylightPalette.PureWhite.copy(alpha = animatedLevelAlpha)
                }
                val halfLength = (size.width * 0.22f) * (if (isGold) goldPulseScale.value else 1f)
                val gapHalf = 10.dp.toPx()
                val strokeWidth = if (isGold) 1.75.dp.toPx() else 1.15.dp.toPx()

                // Fixed subtle center horizon reference ticks.
                val tickHalf = 5.dp.toPx()
                drawLine(
                    color = lineColor.copy(alpha = animatedLevelAlpha * 0.65f),
                    start = Offset(cx - gapHalf - tickHalf, cy),
                    end = Offset(cx - gapHalf, cy),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = lineColor.copy(alpha = animatedLevelAlpha * 0.65f),
                    start = Offset(cx + gapHalf, cy),
                    end = Offset(cx + gapHalf + tickHalf, cy),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )

                // Rotating horizon hairline with subtle dark outer halo for bright skies.
                val haloColor = DaylightPalette.PureBlack.copy(alpha = animatedLevelAlpha * 0.48f)
                val haloWidth = strokeWidth + 2.dp.toPx()
                rotate(degrees = -animatedAngle, pivot = Offset(cx, cy)) {
                    drawLine(
                        color = haloColor,
                        start = Offset(cx - halfLength, cy),
                        end = Offset(cx - gapHalf, cy),
                        strokeWidth = haloWidth,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = haloColor,
                        start = Offset(cx + gapHalf, cy),
                        end = Offset(cx + halfLength, cy),
                        strokeWidth = haloWidth,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = lineColor,
                        start = Offset(cx - halfLength, cy),
                        end = Offset(cx - gapHalf, cy),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = lineColor,
                        start = Offset(cx + gapHalf, cy),
                        end = Offset(cx + halfLength, cy),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                    if (isGold) {
                        drawCircle(
                            color = haloColor,
                            radius = 3.4.dp.toPx(),
                            center = Offset(cx, cy),
                        )
                        drawCircle(
                            color = lineColor,
                            radius = 2.4.dp.toPx(),
                            center = Offset(cx, cy),
                        )
                    }
                }
            }

            // 3. Single tiny translucent Phi/Thirds power-point ring with subtle dark halo.
            if (animatedTargetAlpha > 0.01f) {
                val px = guidance.powerPoint.target.x * size.width
                val py = guidance.powerPoint.target.y * size.height
                drawCircle(
                    color = DaylightPalette.PureBlack.copy(alpha = animatedTargetAlpha * 0.45f),
                    radius = 7.dp.toPx(),
                    center = Offset(px, py),
                    style = Stroke(width = 3.dp.toPx()),
                )
                drawCircle(
                    color = DaylightPalette.WarmGold.copy(alpha = animatedTargetAlpha),
                    radius = 7.dp.toPx(),
                    center = Offset(px, py),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
                drawCircle(
                    color = DaylightPalette.PureWhite.copy(alpha = animatedTargetAlpha * 0.7f),
                    radius = 1.5.dp.toPx(),
                    center = Offset(px, py),
                )
            }
        }

        // 4. Single calm <=2-word micro-pill cue (never shown when an error capsule is visible).
        val visibleCue = if (suppressCueForError) null else guidance.activeCue?.cue
        AnimatedVisibility(
            visible = visibleCue != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(260)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp),
        ) {
            visibleCue?.let { cue ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.ScrimDark)
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(cueStringRes(cue)),
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                }
            }
        }
    }
}

private fun cueStringRes(cue: CoachingCue): Int = when (cue) {
    CoachingCue.LEVEL -> R.string.cue_level
    CoachingCue.MORE_LIGHT -> R.string.cue_more_light
    CoachingCue.CLEAN_FRAME -> R.string.cue_clean_frame
    CoachingCue.HOLD_STEADY -> R.string.cue_hold_steady
    CoachingCue.ROOM_AHEAD -> R.string.cue_room_ahead
}
