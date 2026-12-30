package com.daylight.camera.ui

import android.content.Intent
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.ProcessingMode

/**
 * Whisper-quiet darkroom segmented toggle switching between:
 * - `57 Rules` (100% offline deterministic 57-rule photography engine)
 * - `AI` (Gemini Helium Human Darkroom + all 57 photography rules)
 */
@Composable
fun ProcessingModeTogglePill(
    mode: ProcessingMode,
    hasApiKey: Boolean,
    onSelectMode: (ProcessingMode) -> Unit,
    onConfigureAi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val cd = stringResource(R.string.cd_mode_toggle)
    val isAi = mode == ProcessingMode.AI_DARKROOM

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(DaylightPalette.RichGlassScrim)
            .border(
                width = 1.dp,
                color = if (isAi) DaylightPalette.WarmGoldSoft else DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(999.dp),
            )
            .semantics { contentDescription = cd }
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Offline All 57 Rules segment
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (!isAi) DaylightPalette.DarkroomElevated else DaylightPalette.PureBlack.copy(alpha = 0f))
                .border(
                    width = if (!isAi) 1.dp else 0.dp,
                    color = if (!isAi) DaylightPalette.HairlineWhite else DaylightPalette.PureBlack.copy(alpha = 0f),
                    shape = RoundedCornerShape(999.dp),
                )
                .clickable(role = Role.RadioButton) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onSelectMode(ProcessingMode.RULES_57)
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.mode_rules_57),
                style = MaterialTheme.typography.labelSmall,
                color = if (!isAi) DaylightPalette.PureWhite else DaylightPalette.MutedWhite,
            )
        }

        // Gemini Helium AI + 57 Rules segment
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (isAi) DaylightPalette.WarmGold else DaylightPalette.PureBlack.copy(alpha = 0f))
                .clickable(role = Role.RadioButton) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (isAi) {
                        onConfigureAi()
                    } else {
                        onSelectMode(ProcessingMode.AI_DARKROOM)
                    }
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SparkleGlyph(
                tint = if (isAi) DaylightPalette.PureBlack else DaylightPalette.WarmGold,
                modifier = Modifier.size(11.dp),
            )
            Text(
                text = stringResource(R.string.mode_ai),
                style = MaterialTheme.typography.labelSmall,
                color = if (isAi) DaylightPalette.PureBlack else DaylightPalette.SoftWhite,
            )
            if (isAi && hasApiKey) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(DaylightPalette.PureBlack.copy(alpha = 0.65f)),
                )
            }
        }
    }
}

/**
 * Clean on-device Gemini AI setup sheet: lets the user save their free Gemini API key locally,
 * choose Gemini Helium (default) or another Gemini vision model, or stay offline on 57 Rules.
 */
@Composable
fun AiSetupSheet(
    currentApiKey: String,
    currentModel: String,
    onSave: (apiKey: String, model: String) -> Unit,
    onClearKey: () -> Unit,
    onUseRulesOffline: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var apiKeyText by remember(currentApiKey) { mutableStateOf(currentApiKey) }
    var selectedModel by remember(currentModel) { mutableStateOf(currentModel) }
    var showEmptyKeyHint by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.98f))
            .border(
                width = 1.dp,
                color = DaylightPalette.WarmGoldSoft,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            )
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SparkleGlyph(tint = DaylightPalette.WarmGold, modifier = Modifier.size(16.dp))
                Text(
                    text = stringResource(R.string.ai_setup_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = DaylightPalette.PureWhite,
                )
            }
            Text(
                text = "✕",
                style = MaterialTheme.typography.titleMedium,
                color = DaylightPalette.MutedWhite,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }

        Text(
            text = stringResource(R.string.ai_setup_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = DaylightPalette.SoftWhite,
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ai_key_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.MutedWhite,
                )
                Text(
                    text = stringResource(R.string.ai_get_free_key),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.WarmGold,
                    modifier = Modifier.clickable(role = Role.Button) {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                        runCatching { context.startActivity(intent) }
                    },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(DaylightPalette.PureBlack)
                    .border(
                        width = 1.dp,
                        color = if (showEmptyKeyHint) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (apiKeyText.isEmpty()) {
                    Text(
                        text = stringResource(R.string.ai_key_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = DaylightPalette.MutedWhite.copy(alpha = 0.6f),
                    )
                }
                BasicTextField(
                    value = apiKeyText,
                    onValueChange = {
                        apiKeyText = it
                        if (it.isNotBlank()) showEmptyKeyHint = false
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = DaylightPalette.PureWhite),
                    cursorBrush = SolidColor(DaylightPalette.WarmGold),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (showEmptyKeyHint) {
                Text(
                    text = stringResource(R.string.ai_key_required_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.WarmGold,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.ai_model_label),
                style = MaterialTheme.typography.labelSmall,
                color = DaylightPalette.MutedWhite,
            )
            AiDirectorProtocol.SUPPORTED_MODELS.forEach { option ->
                val active = selectedModel == option.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) DaylightPalette.DarkroomElevated else DaylightPalette.PureBlack.copy(alpha = 0.5f))
                        .border(
                            width = 1.dp,
                            color = if (active) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable(role = Role.RadioButton) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            selectedModel = option.id
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) DaylightPalette.WarmGold else DaylightPalette.PureWhite,
                    )
                    Text(
                        text = option.tierNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.MutedWhite,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.WarmGold)
                    .clickable(role = Role.Button) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        val trimmed = apiKeyText.trim()
                        if (trimmed.isEmpty()) {
                            showEmptyKeyHint = true
                        } else {
                            onSave(trimmed, selectedModel)
                        }
                    }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.ai_save_key),
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.PureBlack,
                )
            }

            if (currentApiKey.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.DarkroomElevated)
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            apiKeyText = ""
                            onClearKey()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.ai_clear_key),
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onUseRulesOffline()
                }
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.ai_use_rules_offline),
                style = MaterialTheme.typography.labelMedium,
                color = DaylightPalette.SoftWhite,
            )
        }
    }
}
