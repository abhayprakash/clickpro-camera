package com.daylight.camera.ui

import android.content.Intent
import android.net.Uri
import android.view.HapticFeedbackConstants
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.data.AiPreferencesCodec
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.ProcessingMode

/**
 * Quiet secondary segmented toggle used strictly inside Review (NEVER on the live viewfinder).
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
            .heightIn(min = 44.dp)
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
        val trueColorLabel = stringResource(R.string.mode_rules_57)
        Box(
            modifier = Modifier
                .heightIn(min = 38.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (!isAi) DaylightPalette.DarkroomElevated else DaylightPalette.PureBlack.copy(alpha = 0f))
                .border(
                    width = if (!isAi) 1.dp else 0.dp,
                    color = if (!isAi) DaylightPalette.HairlineWhite else DaylightPalette.PureBlack.copy(alpha = 0f),
                    shape = RoundedCornerShape(999.dp),
                )
                .clickable(role = Role.RadioButton, onClickLabel = trueColorLabel) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onSelectMode(ProcessingMode.RULES_57)
                }
                .semantics {
                    contentDescription = trueColorLabel
                    stateDescription = if (!isAi) trueColorLabel else ""
                }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = trueColorLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (!isAi) DaylightPalette.PureWhite else DaylightPalette.MutedWhite,
            )
        }

        val aiLabel = stringResource(R.string.mode_ai)
        Row(
            modifier = Modifier
                .heightIn(min = 38.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (isAi) DaylightPalette.WarmGold else DaylightPalette.PureBlack.copy(alpha = 0f))
                .clickable(role = Role.RadioButton, onClickLabel = aiLabel) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (isAi) {
                        onConfigureAi()
                    } else {
                        onSelectMode(ProcessingMode.AI_DARKROOM)
                    }
                }
                .semantics {
                    contentDescription = aiLabel
                    stateDescription = if (isAi) aiLabel else ""
                }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SparkleGlyph(
                tint = if (isAi) DaylightPalette.PureBlack else DaylightPalette.WarmGold,
                modifier = Modifier.size(11.dp),
            )
            Text(
                text = aiLabel,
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
 * Calm, welcoming optional AI Second Opinion sheet:
 * - Zero brick wall: prominently offers 1-tap "Try Offline Preview" with zero key needed.
 * - Optional free Google AI Studio BYOK with 1-tap Paste from clipboard, Show/Hide eye toggle,
 *   plain "Free in Google AI Studio · No credit card" reassurance, and paid models tucked behind
 *   a collapsed "Advanced model" drawer.
 */
@Composable
fun AiSetupSheet(
    currentApiKey: String,
    currentModel: String,
    onSave: (apiKey: String, model: String) -> Unit,
    onClearKey: () -> Unit,
    onUseRulesOffline: () -> Unit,
    onDismiss: () -> Unit,
    onTryOfflinePreview: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var apiKeyText by remember(currentApiKey) { mutableStateOf(currentApiKey) }
    var selectedModel by remember(currentModel) { mutableStateOf(currentModel) }
    var showKeyPlaintext by remember { mutableStateOf(false) }
    var showAdvancedModels by remember { mutableStateOf(false) }
    var showEmptyKeyHint by remember { mutableStateOf(false) }
    val closeCd = stringResource(R.string.cd_close)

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
            .semantics { isTraversalGroup = true }
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Drag-to-dismiss grab handle (48dp touch area)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(onDismiss) {
                    var dragY = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragY = 0f },
                        onVerticalDrag = { _, dy ->
                            dragY += dy
                            if (dragY > 84f) {
                                onDismiss()
                            }
                        },
                    )
                }
                .clickable(role = Role.Button, onClickLabel = closeCd, onClick = onDismiss),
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
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = closeCd, onClick = onDismiss)
                    .semantics { contentDescription = closeCd },
                contentAlignment = Alignment.Center,
            ) {
                CloseGlyph(tint = DaylightPalette.SoftWhite, modifier = Modifier.size(18.dp))
            }
        }

        Text(
            text = stringResource(R.string.ai_setup_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = DaylightPalette.SoftWhite,
        )

        // Instant zero-key local preview CTA so users NEVER hit a brick wall!
        if (onTryOfflinePreview != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.WarmGold)
                    .clickable(role = Role.Button) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onTryOfflinePreview()
                    }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.review_ai_try_offline),
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.PureBlack,
                )
            }
        }

        // Optional free Google AI Studio BYOK section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(DaylightPalette.DarkroomElevated.copy(alpha = 0.72f))
                .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_byok_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.PureWhite,
                    )
                    Text(
                        text = stringResource(R.string.ai_free_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.WarmGold,
                    )
                }
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                            runCatching { context.startActivity(intent) }
                        }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.ai_get_free_key),
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.WarmGold,
                    )
                }
            }

            // Input row with 1-tap Paste from clipboard + 48dp Show/Hide Eye toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(DaylightPalette.PureBlack)
                    .border(
                        width = 1.dp,
                        color = if (showEmptyKeyHint) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp),
                ) {
                    if (apiKeyText.isEmpty()) {
                        Text(
                            text = stringResource(R.string.ai_key_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = DaylightPalette.MutedWhite.copy(alpha = 0.65f),
                        )
                    }
                    BasicTextField(
                        value = apiKeyText,
                        onValueChange = {
                            apiKeyText = it
                            if (it.isNotBlank()) showEmptyKeyHint = false
                        },
                        singleLine = true,
                        visualTransformation = if (showKeyPlaintext) VisualTransformation.None else PasswordVisualTransformation(),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = DaylightPalette.PureWhite),
                        cursorBrush = SolidColor(DaylightPalette.WarmGold),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            val rawClip = clipboard.getText()?.text
                            val detected = AiPreferencesCodec.extractPlausibleApiKey(rawClip) ?: rawClip?.trim()
                            if (!detected.isNullOrBlank()) {
                                apiKeyText = detected
                                showEmptyKeyHint = false
                            }
                        }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.ai_paste_clipboard),
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.WarmGold,
                    )
                }

                val eyeCd = stringResource(if (showKeyPlaintext) R.string.cd_hide_key else R.string.cd_show_key)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = eyeCd) {
                            showKeyPlaintext = !showKeyPlaintext
                        }
                        .semantics { contentDescription = eyeCd },
                    contentAlignment = Alignment.Center,
                ) {
                    EyeGlyph(visible = showKeyPlaintext, modifier = Modifier.size(18.dp))
                }
            }

            if (showEmptyKeyHint) {
                Text(
                    text = stringResource(R.string.ai_key_required_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.WarmGold,
                )
            }

            // Collapsible Advanced model picker (hides paid model codenames by default!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { showAdvancedModels = !showAdvancedModels }
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ai_model_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.MutedWhite,
                )
                ChevronGlyph(pointingUp = showAdvancedModels, modifier = Modifier.size(14.dp))
            }

            if (showAdvancedModels) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AiDirectorProtocol.SUPPORTED_MODELS.forEach { option ->
                        val active = selectedModel == option.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) DaylightPalette.DarkroomSurface else DaylightPalette.PureBlack.copy(alpha = 0.5f))
                                .border(
                                    width = 1.dp,
                                    color = if (active) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable(role = Role.RadioButton) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    selectedModel = option.id
                                }
                                .semantics {
                                    contentDescription = "${option.label}, ${option.tierNote}"
                                    stateDescription = if (active) option.label else ""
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
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (onTryOfflinePreview == null) DaylightPalette.WarmGold else DaylightPalette.PureWhite)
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
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.DarkroomSurface)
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
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(999.dp))
                .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onUseRulesOffline()
                }
                .padding(vertical = 12.dp),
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
