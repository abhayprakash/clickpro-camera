package com.daylight.camera.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.Look

/**
 * Pure navigation math for stepping smoothly across the 3 natural Daylight Looks
 * via horizontal viewfinder swipe.
 */
object LookNavigationMath {
    val ORDERED_LOOKS: List<Look> = listOf(Look.TRUE_BRIGHT, Look.GOLDEN, Look.CRISP)
    const val SWIPE_THRESHOLD_PX: Float = 72f

    /**
     * Swiping left (negative totalDragX) moves forward (`True Bright -> Golden -> Crisp`);
     * swiping right (positive totalDragX) moves backward (`Crisp -> Golden -> True Bright`).
     * Returns `null` if drag is below threshold or already at the boundary.
     */
    fun resolveSwipe(
        current: Look,
        totalDragX: Float,
        thresholdPx: Float = SWIPE_THRESHOLD_PX,
    ): Look? {
        if (kotlin.math.abs(totalDragX) < thresholdPx) return null
        val index = ORDERED_LOOKS.indexOf(current).takeIf { it >= 0 } ?: 0
        val nextIndex = if (totalDragX < 0f) index + 1 else index - 1
        return ORDERED_LOOKS.getOrNull(nextIndex)
    }
}

/**
 * Ultra-slim 3-Look natural strip (`True Bright`, `Golden`, `Crisp`).
 * Zero filter thumbnails, zero carousel bloat, anchored in darkroom restraint.
 */
@Composable
fun LookStrip(
    selectedLook: Look,
    onSelectLook: (Look) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(DaylightPalette.RichGlassScrim)
            .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LookNavigationMath.ORDERED_LOOKS.forEach { look ->
            val isSelected = look == selectedLook
            val textColor by animateColorAsState(
                targetValue = if (isSelected) DaylightPalette.PureWhite else DaylightPalette.LookUnselectedWhite,
                animationSpec = tween(durationMillis = 160),
                label = "lookChipText",
            )
            val dotColor by animateColorAsState(
                targetValue = if (isSelected) DaylightPalette.WarmGold else DaylightPalette.PureBlack.copy(alpha = 0f),
                animationSpec = tween(durationMillis = 160),
                label = "lookChipDot",
            )

            val labelText = stringResource(lookStringRes(look))
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (isSelected) DaylightPalette.PureWhite.copy(alpha = 0.12f)
                        else DaylightPalette.PureBlack.copy(alpha = 0f),
                    )
                    .semantics {
                        selected = isSelected
                    }
                    .clickable(role = Role.Tab, onClickLabel = labelText) {
                        if (!isSelected) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        onSelectLook(look)
                    }
                    .padding(
                        horizontal = DaylightLayoutSpec.LOOK_CHIP_HORIZONTAL_PADDING_DP.dp,
                        vertical = 10.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = textColor,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .size(3.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
            }
        }
    }
}

private fun lookStringRes(look: Look): Int = when (look) {
    Look.TRUE_BRIGHT -> R.string.look_true_bright
    Look.GOLDEN -> R.string.look_golden
    Look.CRISP -> R.string.look_crisp
}
