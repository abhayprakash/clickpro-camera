package com.daylight.camera.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
 * Interactive All-57 Photography Rules & Human Darkroom AI Inspector Sheet inside Last-Photo Review.
 * Lets the user inspect & toggle every single one of the 57 rules across all 7 disciplines, review
 * Gemini Helium's non-generative edit plan, adjust Edit Strength, and switch 57 Rules <-> AI mode.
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
    var selectedCategory by remember { mutableStateOf("ALL") }

    val summary = report?.summary57
    val allEvals = remember(report, disabledRules57) {
        val fromReport = report?.rules57.orEmpty()
        if (fromReport.size == 57) {
            fromReport.map { ev ->
                val isEnabled = ev.id !in disabledRules57
                ev.copy(enabled = isEnabled)
            }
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
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        // Header row: Title + Polish Score + Close
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource(R.string.review_57_rules_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = DaylightPalette.PureWhite,
                )
                val statsLine = if (summary != null) {
                    "${summary.appliedCount} applied · ${summary.verifiedCount} verified · ${summary.standbyCount} standby"
                } else {
                    "${57 - disabledRules57.size} of 57 active"
                }
                Text(
                    text = statsLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.MutedWhite,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (summary != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.WarmGold)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "Polish ${summary.gaspScore}/100",
                            style = MaterialTheme.typography.labelSmall,
                            color = DaylightPalette.PureBlack,
                        )
                    }
                }
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.titleMedium,
                    color = DaylightPalette.MutedWhite,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClose)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Quick AI Darkroom card (shows AI edit plan, rulebook codes, Edit Strength slider & 1-tap triggers)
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
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        text = if (report?.usedAiDarkroom == true) {
                            "${stringResource(R.string.review_ai_plan_title)} · ${report.aiModel ?: "Gemini"}"
                        } else {
                            stringResource(R.string.ai_setup_title)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.WarmGold,
                    )
                }

                Text(
                    text = stringResource(R.string.review_ai_setup_btn),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.SoftWhite,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClick = onOpenAiSetup)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            if (!report?.aiSummary.isNullOrBlank()) {
                Text(
                    text = report!!.aiSummary!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = DaylightPalette.PureWhite,
                )
            }

            if (!report?.aiAppliedRules.isNullOrEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    report!!.aiAppliedRules.forEach { r ->
                        val label = if (r.ruleId.isNotEmpty()) "${r.ruleId} · ${r.rule}" else r.rule
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(DaylightPalette.PureBlack.copy(alpha = 0.65f))
                                .border(1.dp, DaylightPalette.WarmGoldSoft, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = DaylightPalette.WarmGold,
                            )
                        }
                    }
                }
            }

            if (report?.usedAiDarkroom == true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${stringResource(R.string.review_ai_strength)} ${(aiStrength * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.SoftWhite,
                    )
                    Slider(
                        value = aiStrength,
                        onValueChange = onAiStrengthChange,
                        valueRange = 0f..1f,
                        steps = 19,
                        colors = SliderDefaults.colors(
                            thumbColor = DaylightPalette.WarmGold,
                            activeTrackColor = DaylightPalette.WarmGold,
                            inactiveTrackColor = DaylightPalette.HairlineWhite,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 10.dp)
                            .height(26.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.WarmGold)
                        .clickable(enabled = !isReprocessing, role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            if (hasApiKey) onRunAiLive() else onOpenAiSetup()
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            isReprocessing -> stringResource(R.string.review_reprocessing)
                            hasApiKey -> stringResource(R.string.review_ai_run_live)
                            else -> stringResource(R.string.review_ai_add_key)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = DaylightPalette.PureBlack,
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.DarkroomSurface)
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .clickable(enabled = !isReprocessing, role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onRunRules57()
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.mode_rules_57),
                        style = MaterialTheme.typography.labelMedium,
                        color = DaylightPalette.PureWhite,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 7-Discipline Category Filter Chips + All 57 On reset
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CategoryChip("All 57", selectedCategory == "ALL") { selectedCategory = "ALL" }
            RulesCatalog57.CATEGORIES_7.forEach { cat ->
                CategoryChip("${cat.id} (${cat.count})", selectedCategory == cat.id) {
                    selectedCategory = cat.id
                }
            }
            if (disabledRules57.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.review_all_57_on),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.WarmGold,
                    modifier = Modifier
                        .clickable(role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onAll57On()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Scrollable 57-rule checklist
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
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
                    .background(if (processingMode == ProcessingMode.AI_DARKROOM) DaylightPalette.WarmGold else DaylightPalette.PureWhite)
                    .clickable(enabled = !isReprocessing, role = Role.Button) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        if (processingMode == ProcessingMode.AI_DARKROOM) {
                            if (hasApiKey) onRunAiLive() else onOpenAiSetup()
                        } else {
                            onRunRules57()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (isReprocessing) stringResource(R.string.review_reprocessing) else stringResource(R.string.review_apply_rules),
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
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) DaylightPalette.WarmGoldSoft.copy(alpha = 0.22f) else DaylightPalette.DarkroomElevated)
            .border(
                width = 1.dp,
                color = if (active) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(999.dp),
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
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
        Rule57Status.VERIFIED -> Triple(Color(0xFF1A3A28), Color(0xFF8CE5A6), "Verified")
        Rule57Status.STANDBY -> Triple(Color(0xFF232732), DaylightPalette.MutedWhite, "Standby")
        Rule57Status.OFF -> Triple(Color(0xFF3A1F24), Color(0xFFF87171), "Off")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DaylightPalette.DarkroomElevated.copy(alpha = 0.72f))
            .border(1.dp, DaylightPalette.HairlineWhite.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 8.dp),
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
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = rule.id,
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.WarmGold,
                    )
                    Text(
                        text = rule.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = DaylightPalette.PureWhite,
                    )
                }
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
