package com.daylight.camera.ui

import android.view.HapticFeedbackConstants
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.GooglePhotosControls
import kotlin.math.abs
import kotlin.math.roundToInt

enum class AdjustTab(@StringRes val labelRes: Int) {
    LIGHTING(R.string.adjust_tab_lighting),
    COLOR(R.string.adjust_tab_color),
    DETAIL(R.string.adjust_tab_detail),
}

enum class AdjustControlId(
    val tab: AdjustTab,
    @StringRes val labelRes: Int,
    val minValue: Float,
    val maxValue: Float,
    val isDegrees: Boolean = false,
) {
    BRIGHTNESS(AdjustTab.LIGHTING, R.string.adjust_brightness, -100f, 100f),
    CONTRAST(AdjustTab.LIGHTING, R.string.adjust_contrast, -100f, 100f),
    BLACK_POINT(AdjustTab.LIGHTING, R.string.adjust_black_point, -100f, 100f),
    WHITE_POINT(AdjustTab.LIGHTING, R.string.adjust_white_point, -100f, 100f),
    HIGHLIGHTS(AdjustTab.LIGHTING, R.string.adjust_highlights, -100f, 100f),
    SHADOWS(AdjustTab.LIGHTING, R.string.adjust_shadows, -100f, 100f),
    VIGNETTE(AdjustTab.LIGHTING, R.string.adjust_vignette, -100f, 100f),
    SATURATION(AdjustTab.COLOR, R.string.adjust_saturation, -100f, 100f),
    WARMTH(AdjustTab.COLOR, R.string.adjust_warmth, -100f, 100f),
    TINT(AdjustTab.COLOR, R.string.adjust_tint, -100f, 100f),
    SKIN_TONE(AdjustTab.COLOR, R.string.adjust_skin_tone, -100f, 100f),
    BLUE_TONE(AdjustTab.COLOR, R.string.adjust_blue_tone, -100f, 100f),
    POP(AdjustTab.DETAIL, R.string.adjust_pop, 0f, 100f),
    STRAIGHTEN(AdjustTab.DETAIL, R.string.adjust_straighten, -15f, 15f, isDegrees = true),
}

/**
 * Pure JVM-testable state machine for Google Photos-style Lighting / Color / Detail controls.
 *
 * Sliders start pre-populated at [autoControls] (Daylight's automatic recipe), while
 * [userDelta] records only the user's offset from that recipe so `DaylightEngine.applyControlDelta`
 * and `DaylightEngine.processWithAdjustments` produce zero double-application and exact Reset!
 */
data class AdjustSessionState(
    val autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
    val userDelta: GooglePhotosControls = GooglePhotosControls.ZERO,
    val activeTab: AdjustTab = AdjustTab.LIGHTING,
    val isSaving: Boolean = false,
) {
    val hasChanges: Boolean
        get() = !userDelta.isZero()

    fun displayedValue(id: AdjustControlId): Float {
        val raw = autoValue(id) + deltaValue(id)
        return raw.coerceIn(id.minValue, id.maxValue)
    }

    fun autoValue(id: AdjustControlId): Float = readField(autoControls, id)

    fun deltaValue(id: AdjustControlId): Float = readField(userDelta, id)

    companion object {
        fun readField(c: GooglePhotosControls, id: AdjustControlId): Float = when (id) {
            AdjustControlId.BRIGHTNESS -> c.brightness.toFloat()
            AdjustControlId.CONTRAST -> c.contrast.toFloat()
            AdjustControlId.BLACK_POINT -> c.blackPoint.toFloat()
            AdjustControlId.WHITE_POINT -> c.whitePoint.toFloat()
            AdjustControlId.HIGHLIGHTS -> c.highlights.toFloat()
            AdjustControlId.SHADOWS -> c.shadows.toFloat()
            AdjustControlId.VIGNETTE -> c.vignette.toFloat()
            AdjustControlId.SATURATION -> c.saturation.toFloat()
            AdjustControlId.WARMTH -> c.warmth.toFloat()
            AdjustControlId.TINT -> c.tint.toFloat()
            AdjustControlId.SKIN_TONE -> c.skinTone.toFloat()
            AdjustControlId.BLUE_TONE -> c.blueTone.toFloat()
            AdjustControlId.POP -> c.pop.toFloat()
            AdjustControlId.STRAIGHTEN -> c.straightenDeg
        }
    }
}

object AdjustSessionReducer {

    fun updateDisplayedValue(
        state: AdjustSessionState,
        id: AdjustControlId,
        newDisplayedValue: Float,
    ): AdjustSessionState {
        val clampedDisplay = newDisplayedValue.coerceIn(id.minValue, id.maxValue)
        val autoVal = state.autoValue(id)
        val rawDelta = clampedDisplay - autoVal
        val updatedDelta = when (id) {
            AdjustControlId.BRIGHTNESS -> state.userDelta.copy(brightness = rawDelta.roundToInt())
            AdjustControlId.CONTRAST -> state.userDelta.copy(contrast = rawDelta.roundToInt())
            AdjustControlId.BLACK_POINT -> state.userDelta.copy(blackPoint = rawDelta.roundToInt())
            AdjustControlId.WHITE_POINT -> state.userDelta.copy(whitePoint = rawDelta.roundToInt())
            AdjustControlId.HIGHLIGHTS -> state.userDelta.copy(highlights = rawDelta.roundToInt())
            AdjustControlId.SHADOWS -> state.userDelta.copy(shadows = rawDelta.roundToInt())
            AdjustControlId.VIGNETTE -> state.userDelta.copy(vignette = rawDelta.roundToInt())
            AdjustControlId.SATURATION -> state.userDelta.copy(saturation = rawDelta.roundToInt())
            AdjustControlId.WARMTH -> state.userDelta.copy(warmth = rawDelta.roundToInt())
            AdjustControlId.TINT -> state.userDelta.copy(tint = rawDelta.roundToInt())
            AdjustControlId.SKIN_TONE -> state.userDelta.copy(skinTone = rawDelta.roundToInt())
            AdjustControlId.BLUE_TONE -> state.userDelta.copy(blueTone = rawDelta.roundToInt())
            AdjustControlId.POP -> state.userDelta.copy(pop = rawDelta.roundToInt())
            AdjustControlId.STRAIGHTEN -> state.userDelta.copy(straightenDeg = (rawDelta * 10f).roundToInt() / 10f)
        }.clamped()
        return state.copy(userDelta = updatedDelta)
    }

    fun selectTab(state: AdjustSessionState, tab: AdjustTab): AdjustSessionState {
        return state.copy(activeTab = tab)
    }

    fun resetToAuto(state: AdjustSessionState): AdjustSessionState {
        return state.copy(userDelta = GooglePhotosControls.ZERO)
    }
}

/**
 * Sleek darkroom bottom drawer inside Review exposing Google Photos' Lighting, Color, and Detail
 * sliders pre-populated with Daylight's automatic recipe, live preview, Reset, and Save to Photos.
 */
@Composable
fun GooglePhotosAdjustSheet(
    state: AdjustSessionState,
    onSelectTab: (AdjustTab) -> Unit,
    onChangeControl: (AdjustControlId, Float) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val controlsForTab = remember(state.activeTab) {
        AdjustControlId.entries.filter { it.tab == state.activeTab }
    }

    val closeCd = stringResource(R.string.cd_close)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.96f))
            .border(
                width = 1.dp,
                color = DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
            )
            .semantics { isTraversalGroup = true }
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(onClose) {
                    var dragY = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragY = 0f },
                        onVerticalDrag = { _, dy ->
                            dragY += dy
                            if (dragY > 84f) onClose()
                        },
                    )
                }
                .clickable(role = Role.Button, onClickLabel = closeCd, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.HairlineWhite),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Header: Reset | Tab selector (Lighting · Color · Detail) | Save (all >=48dp touch height)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(enabled = state.hasChanges && !state.isSaving, role = Role.Button) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onReset()
                    }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.adjust_reset),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (state.hasChanges) DaylightPalette.WarmGold else DaylightPalette.MutedWhite,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AdjustTab.entries.forEach { tab ->
                    val selected = tab == state.activeTab
                    val tabLabel = stringResource(tab.labelRes)
                    Box(
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (selected) DaylightPalette.PureWhite.copy(alpha = 0.14f)
                                else DaylightPalette.PureBlack.copy(alpha = 0f),
                            )
                            .clickable(role = Role.Tab, onClickLabel = tabLabel) {
                                if (!selected) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSelectTab(tab)
                                }
                            }
                            .semantics { stateDescription = if (selected) tabLabel else "" }
                            .padding(horizontal = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tabLabel,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) DaylightPalette.PureWhite else DaylightPalette.LookUnselectedWhite,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (state.hasChanges && !state.isSaving) DaylightPalette.WarmGold
                        else DaylightPalette.DarkroomElevated,
                    )
                    .clickable(enabled = state.hasChanges && !state.isSaving, role = Role.Button) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSave()
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (state.isSaving) R.string.adjust_saving else R.string.adjust_save),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (state.hasChanges && !state.isSaving) DaylightPalette.PureBlack else DaylightPalette.MutedWhite,
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Responsive scrollable sliders list for active tab (safe at 2x font & landscape)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            controlsForTab.forEach { control ->
                val displayVal = state.displayedValue(control)
                val autoVal = state.autoValue(control)
                val isModified = abs(state.deltaValue(control)) > if (control.isDegrees) 0.05f else 0.5f

                AdjustSliderRow(
                    label = stringResource(control.labelRes),
                    value = displayVal,
                    autoValue = autoVal,
                    minValue = control.minValue,
                    maxValue = control.maxValue,
                    isDegrees = control.isDegrees,
                    isModified = isModified,
                    onValueChange = { updated -> onChangeControl(control, updated) },
                )
            }
        }
    }
}

@Composable
private fun AdjustSliderRow(
    label: String,
    value: Float,
    autoValue: Float,
    minValue: Float,
    maxValue: Float,
    isDegrees: Boolean,
    isModified: Boolean,
    onValueChange: (Float) -> Unit,
) {
    val formattedValue = if (isDegrees) {
        val rounded = (value * 10f).roundToInt() / 10f
        if (rounded > 0f) "+$rounded°" else "$rounded°"
    } else {
        val rounded = value.roundToInt()
        if (rounded > 0) "+$rounded" else "$rounded"
    }

    var wasAtAuto by remember { mutableStateOf(!isModified) }
    val view = LocalView.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isModified) DaylightPalette.PureWhite else DaylightPalette.SoftWhite,
                )
                if (abs(autoValue) > 0.5f && !isModified) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(DaylightPalette.WarmGold),
                    )
                }
            }
            Text(
                text = formattedValue,
                style = MaterialTheme.typography.labelSmall,
                color = if (isModified) DaylightPalette.WarmGold else DaylightPalette.LookUnselectedWhite,
            )
        }

        Slider(
            value = value,
            onValueChange = { next ->
                val nearAuto = abs(next - autoValue) < (if (isDegrees) 0.3f else 2f)
                val snapped = if (nearAuto) autoValue else next
                if (nearAuto && !wasAtAuto) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                wasAtAuto = nearAuto
                onValueChange(snapped)
            },
            valueRange = minValue..maxValue,
            colors = SliderDefaults.colors(
                thumbColor = if (isModified) DaylightPalette.WarmGold else DaylightPalette.PureWhite,
                activeTrackColor = DaylightPalette.WarmGold,
                inactiveTrackColor = DaylightPalette.HairlineWhite,
            ),
            modifier = Modifier.height(28.dp),
        )
    }
}
