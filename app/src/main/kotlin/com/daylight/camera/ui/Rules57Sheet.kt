package com.daylight.camera.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.Rule57Evaluation
import com.daylight.colorengine.Rule57Status
import com.daylight.colorengine.RuleReport
import com.daylight.colorengine.RulesCatalog57
import kotlin.math.roundToInt

/**
 * Human-first "What we did" sheet inside Last-Photo Review (single LazyColumn for smooth 2x-font
 * and landscape scrolling):
 * 1. Plain-English 3–5 bullet summary of what actually improved + "On this phone · nothing uploaded".
 * 2. Optional Second Opinion card (Try Offline Preview with zero key OR live Gemini AI).
 * 3. Collapsible "All 57 checks" section tucked cleanly below for enthusiasts.
 * 4. 48dp footer with quiet on-demand "Save original" (when available) + "Apply & Save".
 */
@Composable
fun Rules57Sheet(
    report: RuleReport?,
    processingMode: ProcessingMode,
    hasApiKey: Boolean,
    disabledRules57: Set<String>,
    aiStrength: Float,
    isReprocessing: Boolean,
    onToggleRule: (String) -> Unit,
    onAll57On: () -> Unit,
    onAiStrengthChange: (Float) -> Unit,
    onRunRules57: () -> Unit,
    onRunAiLive: () -> Unit,
    onRunAiPreview: () -> Unit,
    onOpenAiSetup: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    hasOriginalAvailable: Boolean = false,
    isSavingOriginal: Boolean = false,
    onSaveOriginal: () -> Unit = {},
) {
    val view = LocalView.current
    var showAll57Checks by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("ALL") }
    val closeCd = stringResource(R.string.cd_close)

    val humanSummaryBullets = remember(report) {
        report?.rules
            ?.map { it.label.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?.take(6)
            .orEmpty()
    }

    val allEvals = remember(report, disabledRules57) {
        val fromReport = report?.rules57.orEmpty()
        if (fromReport.size == 57) {
            fromReport.map { ev -> ev.copy(enabled = ev.id !in disabledRules57) }
        } else {
            RulesCatalog57.RULES_57.map { def ->
                val isEnabled = def.id !in disabledRules57
                Rule57Evaluation(
                    index = def.index,
                    id = def.id,
                    category = def.category,
                    name = def.name,
                    why = def.why,
                    enabled = isEnabled,
                    status = if (isEnabled) Rule57Status.VERIFIED else Rule57Status.OFF,
                    detail = def.why,
                )
            }
        }
    }

    val filteredRules = remember(allEvals, selectedCategory) {
        if (selectedCategory == "ALL") allEvals else allEvals.filter { it.category == selectedCategory }
    }

    val initialDisabledRules = remember(report) { disabledRules57 }
    val initialAiStrength = remember(report) { aiStrength }
    val hasPendingChanges = (disabledRules57 != initialDisabledRules) ||
        (kotlin.math.abs(aiStrength - initialAiStrength) > 0.01f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight(0.76f)
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.98f))
            .border(
                width = 1.dp,
                color = DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            )
            .semantics { isTraversalGroup = true }
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        // Drag-to-dismiss grab handle
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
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

        // Header: "What we did" + "Already saved to Photos · On this phone" + 48dp CloseGlyph
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.review_what_we_did),
                    style = MaterialTheme.typography.titleMedium,
                    color = DaylightPalette.PureWhite,
                )
                Text(
                    text = stringResource(R.string.review_already_saved_caption),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.MutedWhite,
                )
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = closeCd, onClick = onClose)
                    .semantics { contentDescription = closeCd },
                contentAlignment = Alignment.Center,
            ) {
                CloseGlyph(tint = DaylightPalette.SoftWhite, modifier = Modifier.size(18.dp))
            }
        }

        // Single scrollable LazyColumn so 2x font scale & landscape never clip!
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 1. Plain-English 3–5 bullet summary
            item(key = "human_summary") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(DaylightPalette.DarkroomElevated.copy(alpha = 0.72f))
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (humanSummaryBullets.isEmpty()) {
                        Text(
                            text = stringResource(R.string.review_captured_naturally),
                            style = MaterialTheme.typography.bodyMedium,
                            color = DaylightPalette.SoftWhite,
                        )
                    } else {
                        humanSummaryBullets.forEach { bullet ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(DaylightPalette.WarmGold),
                                )
                                Text(
                                    text = bullet,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = DaylightPalette.PureWhite,
                                )
                            }
                        }
                    }
                }
            }

            // 2. Quiet Optional Second Opinion card (Try Offline Preview + optional Gemini AI)
            item(key = "second_opinion_card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(DaylightPalette.DarkroomElevated)
                        .border(
                            width = 1.dp,
                            color = if (report?.usedAiDarkroom == true) DaylightPalette.WarmGoldSoft else DaylightPalette.HairlineWhite,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SparkleGlyph(tint = DaylightPalette.WarmGold, modifier = Modifier.size(14.dp))
                            Text(
                                text = stringResource(R.string.review_ai_second_opinion),
                                style = MaterialTheme.typography.labelLarge,
                                color = DaylightPalette.PureWhite,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button, onClick = onOpenAiSetup)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.review_ai_setup_btn),
                                style = MaterialTheme.typography.labelSmall,
                                color = DaylightPalette.WarmGold,
                            )
                        }
                    }

                    val aiPlan = report?.aiSummary
                    if (!aiPlan.isNullOrBlank()) {
                        Text(
                            text = aiPlan,
                            style = MaterialTheme.typography.bodySmall,
                            color = DaylightPalette.SoftWhite,
                        )
                    }

                    if (report?.usedAiDarkroom == true) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.review_ai_strength),
                                style = MaterialTheme.typography.labelSmall,
                                color = DaylightPalette.MutedWhite,
                            )
                            Slider(
                                value = aiStrength,
                                onValueChange = onAiStrengthChange,
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = DaylightPalette.WarmGold,
                                    activeTrackColor = DaylightPalette.WarmGold,
                                    inactiveTrackColor = DaylightPalette.HairlineWhite,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${(aiStrength * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = DaylightPalette.WarmGold,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Always-available zero-key offline preview!
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(DaylightPalette.DarkroomSurface)
                                .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                                .clickable(enabled = !isReprocessing, role = Role.Button) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onRunAiPreview()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.review_ai_try_offline),
                                style = MaterialTheme.typography.labelSmall,
                                color = DaylightPalette.SoftWhite,
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(DaylightPalette.WarmGold)
                                .clickable(enabled = !isReprocessing, role = Role.Button) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    if (hasApiKey) onRunAiLive() else onOpenAiSetup()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    if (hasApiKey) R.string.review_ai_run_live else R.string.review_ai_add_key,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = DaylightPalette.PureBlack,
                            )
                        }
                    }
                }
            }

            // 3. Collapsible "All 57 checks" disclosure row (collapsed by default!)
            item(key = "all_57_toggle") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(DaylightPalette.DarkroomElevated.copy(alpha = 0.55f))
                        .border(1.dp, DaylightPalette.HairlineWhite.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            showAll57Checks = !showAll57Checks
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.review_all_57_checks),
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                    ChevronGlyph(pointingUp = showAll57Checks, modifier = Modifier.size(16.dp))
                }
            }

            if (showAll57Checks) {
                item(key = "category_chips") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryChip("All", selectedCategory == "ALL") { selectedCategory = "ALL" }
                        RulesCatalog57.CATEGORIES_7.forEach { cat ->
                            CategoryChip("${cat.label} (${cat.count})", selectedCategory == cat.id) {
                                selectedCategory = cat.id
                            }
                        }
                        if (disabledRules57.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        onAll57On()
                                    }
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.review_all_57_on),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DaylightPalette.WarmGold,
                                )
                            }
                        }
                    }
                }

                items(filteredRules, key = { it.id }) { rule ->
                    Rule57Row(
                        rule = rule,
                        onToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onToggleRule(rule.id)
                        },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Bottom footer: quiet on-demand "Save original" (when available) + "Apply & Save"
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasOriginalAvailable) {
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.DarkroomElevated)
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .clickable(enabled = !isSavingOriginal && !isReprocessing, role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSaveOriginal()
                        }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (isSavingOriginal) R.string.review_saving_original else R.string.review_save_original,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (hasPendingChanges || isReprocessing) DaylightPalette.WarmGold else DaylightPalette.PureWhite)
                    .clickable(enabled = !isReprocessing, role = Role.Button) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        if (!hasPendingChanges) {
                            onClose()
                        } else if (processingMode == ProcessingMode.AI_DARKROOM) {
                            if (hasApiKey) onRunAiLive() else onOpenAiSetup()
                        } else {
                            onRunRules57()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when {
                        isReprocessing -> stringResource(R.string.review_reprocessing)
                        hasPendingChanges -> stringResource(R.string.review_update_photo)
                        else -> stringResource(R.string.review_done)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.PureBlack,
                )
            }
        }
    }
}

@Composable
private fun CategoryChip(
    text: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) DaylightPalette.WarmGoldSoft.copy(alpha = 0.22f) else DaylightPalette.DarkroomElevated)
            .border(
                width = 1.dp,
                color = if (active) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(999.dp),
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = text
                stateDescription = if (active) text else ""
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) DaylightPalette.WarmGold else DaylightPalette.SoftWhite,
        )
    }
}

@Composable
private fun Rule57Row(
    rule: Rule57Evaluation,
    onToggle: () -> Unit,
) {
    val (badgeBg, badgeFg, badgeText) = when (rule.status) {
        Rule57Status.APPLIED -> Triple(DaylightPalette.WarmGold, DaylightPalette.PureBlack, "Applied")
        Rule57Status.VERIFIED -> Triple(Color(0xFF1A3A28), Color(0xFF8CE5A6), "Checked")
        Rule57Status.STANDBY -> Triple(Color(0xFF232732), DaylightPalette.MutedWhite, "Ready")
        Rule57Status.OFF -> Triple(Color(0xFF3A1F24), Color(0xFFF87171), "Off")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(DaylightPalette.DarkroomElevated.copy(alpha = 0.72f))
            .border(1.dp, DaylightPalette.HairlineWhite.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = rule.enabled,
            onCheckedChange = { onToggle() },
            colors = CheckboxDefaults.colors(
                checkedColor = DaylightPalette.WarmGold,
                checkmarkColor = DaylightPalette.PureBlack,
                uncheckedColor = DaylightPalette.MutedWhite,
            ),
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = rule.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = DaylightPalette.PureWhite,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(badgeBg)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                    )
                }
            }
            if (rule.detail.isNotBlank()) {
                Text(
                    text = rule.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.MutedWhite,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}
