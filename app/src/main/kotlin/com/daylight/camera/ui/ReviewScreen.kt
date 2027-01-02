package com.daylight.camera.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.capture.BeforeAfterShareCard
import com.daylight.camera.capture.BitmapOrientationDecoder
import com.daylight.camera.capture.RecentShotRecord
import com.daylight.camera.capture.RgbImageBridge
import com.daylight.camera.photos.GooglePhotosBridge
import com.daylight.camera.photos.PhotosLaunchOutcome
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.RgbImage
import com.daylight.colorengine.RuleReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure JVM-testable geometry & detent math for the interactive 60fps Before/After wipe.
 */
object BeforeAfterWipeMath {
    const val MIN_FRACTION: Float = 0.04f
    const val MAX_FRACTION: Float = 0.96f
    const val CENTER_FRACTION: Float = 0.50f
    const val REVEAL_START_FRACTION: Float = 0.24f
    const val CENTER_SNAP_DEAD_ZONE: Float = 0.025f
    const val HOLD_TO_PEEK_DELAY_MS: Long = 180L

    fun clampFraction(fraction: Float): Float = fraction.coerceIn(MIN_FRACTION, MAX_FRACTION)

    fun applyDrag(currentFraction: Float, deltaPx: Float, containerWidthPx: Float): Float {
        if (containerWidthPx <= 0f) return clampFraction(currentFraction)
        return clampFraction(currentFraction + deltaPx / containerWidthPx)
    }

    fun applyCenterSnap(fraction: Float, deadZone: Float = CENTER_SNAP_DEAD_ZONE): Float {
        val clamped = clampFraction(fraction)
        return if (abs(clamped - CENTER_FRACTION) <= deadZone) CENTER_FRACTION else clamped
    }

    fun crossedCenter(previous: Float, next: Float): Boolean {
        if (previous == next) return false
        return (previous < CENTER_FRACTION && next >= CENTER_FRACTION) ||
            (previous > CENTER_FRACTION && next <= CENTER_FRACTION)
    }
}

/**
 * Full-screen Last-Photo Review screen (v1.5.0 Reset):
 * - Instant parallel bitmap decode + lazy Adjust RGB prep + zero UI `Bitmap.recycle()` crashes.
 * - One-shot 600ms "The Reveal" auto-wipe (`0.24 -> 0.50`) honoring system animator scale.
 * - Sacred 60fps Before/After wipe with 180ms hold-to-peek + TalkBack slider actions.
 * - Focused Review Dock: "What we did", quiet "AI" second opinion, "Adjust", and hero "Share"
 *   (Share Photo / Share Before-After 4:5 Card / Edit in Google Photos).
 * - Slim 48dp Recent filmstrip (>1 shot) + 7-second Delete Undo bar + canvas-anchored shimmer.
 */
@Composable
fun ReviewScreen(
    photoUri: Uri,
    originalSidecarPath: String?,
    fallbackThumbnail: Bitmap?,
    report: RuleReport?,
    autoControls: GooglePhotosControls,
    isSavingAdjustment: Boolean,
    photoRevision: Long = 0L,
    recentShots: List<RecentShotRecord> = emptyList(),
    selectedShotId: String? = null,
    isSavingOriginal: Boolean = false,
    pendingDeleteShot: RecentShotRecord? = null,
    processingMode: ProcessingMode = ProcessingMode.RULES_57,
    hasApiKey: Boolean = false,
    disabledRules57: Set<String> = emptySet(),
    aiStrength: Float = 1f,
    isReprocessing: Boolean = false,
    reprocessingMessageRes: Int? = null,
    isImportingPhoto: Boolean = false,
    statusMessageRes: Int? = null,
    statusMessageText: String? = null,
    errorMessageRes: Int? = null,
    onDismissBanner: () -> Unit = {},
    onToggleRule57: (String) -> Unit = {},
    onAllRules57On: () -> Unit = {},
    onAiStrengthChange: (Float) -> Unit = {},
    isShowingOriginal: Boolean = false,
    onShowOriginal: () -> Unit = {},
    onSwitchProcessingMode: (ProcessingMode, Boolean) -> Unit = { _, _ -> },
    onOpenAiSetup: () -> Unit = {},
    hasCachedAi: Boolean = false,
    onPickExternalPhoto: () -> Unit = {},
    onSelectRecentShot: (String) -> Unit = {},
    onSaveOriginal: () -> Unit = {},
    onUndoDelete: () -> Unit = {},
    onSaveAdjustments: (GooglePhotosControls, () -> Unit) -> Unit,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()

    val activeDisplayMode = if (report?.usedAiDarkroom == true) {
        ProcessingMode.AI_DARKROOM
    } else {
        ProcessingMode.RULES_57
    }
    val shotCacheKey = selectedShotId ?: photoUri.toString()
    val modeBitmaps = remember(shotCacheKey) { androidx.compose.runtime.mutableStateMapOf<ProcessingMode, Bitmap>() }
    var processedBitmap by remember(photoUri, photoRevision) { mutableStateOf<Bitmap?>(null) }
    var originalBitmap by remember(photoUri, originalSidecarPath) { mutableStateOf<Bitmap?>(null) }

    var rulesSheetOpen by remember(photoUri) { mutableStateOf(false) }
    var shareSheetOpen by remember(photoUri) { mutableStateOf(false) }
    var isCreatingShareCard by remember { mutableStateOf(false) }
    var reviewBannerRes by remember { mutableStateOf<Int?>(null) }

    var isPeekingOriginal by remember { mutableStateOf(false) }
    var compareWipeActive by remember(photoUri) { mutableStateOf(false) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var wipeFraction by remember(photoUri) { mutableFloatStateOf(BeforeAfterWipeMath.CENTER_FRACTION) }
    var rawDragFraction by remember(photoUri) { mutableFloatStateOf(BeforeAfterWipeMath.CENTER_FRACTION) }
    var isDraggingWipe by remember { mutableStateOf(false) }

    LaunchedEffect(reviewBannerRes) {
        if (reviewBannerRes != null) {
            delay(3200L)
            reviewBannerRes = null
        }
    }

    // Parallel load: processed photo displays IMMEDIATELY while original loads concurrently.
    // If this shot+mode already has a cached bitmap in memory, reuse it without reloading!
    LaunchedEffect(photoUri, photoRevision, originalSidecarPath, activeDisplayMode, isShowingOriginal) {
        if (isShowingOriginal) {
            if (originalBitmap == null || originalBitmap?.isRecycled == true) {
                originalBitmap = withContext(Dispatchers.IO) {
                    loadOriginalSidecarBitmap(originalSidecarPath)
                }
            }
            return@LaunchedEffect
        }
        coroutineScope {
            val cachedModeBmp = modeBitmaps[activeDisplayMode]?.takeIf { !it.isRecycled }
            val processedDeferred = if (cachedModeBmp == null) {
                async(Dispatchers.IO) {
                    loadReviewBitmap(context, photoUri, maxPixels = 1_400_000L)
                }
            } else {
                null
            }
            val originalDeferred = if (originalBitmap == null || originalBitmap?.isRecycled == true) {
                async(Dispatchers.IO) {
                    loadOriginalSidecarBitmap(originalSidecarPath)
                }
            } else {
                null
            }
            val loadedProcessed = cachedModeBmp ?: processedDeferred?.await()
            if (loadedProcessed != null && !loadedProcessed.isRecycled) {
                processedBitmap = loadedProcessed
                modeBitmaps[activeDisplayMode] = loadedProcessed
            }
            if (originalDeferred != null) {
                originalBitmap = originalDeferred.await()
            }
        }
    }

    val displayProcessed = if (isShowingOriginal && originalBitmap != null && !originalBitmap!!.isRecycled) {
        originalBitmap
    } else {
        modeBitmaps[activeDisplayMode]?.takeIf { !it.isRecycled }
            ?: processedBitmap
            ?: fallbackThumbnail
    }
    val anySheetOpen = rulesSheetOpen || shareSheetOpen
    val canCompare = !isShowingOriginal &&
        displayProcessed != null &&
        !displayProcessed.isRecycled &&
        originalBitmap != null &&
        !originalBitmap!!.isRecycled &&
        !anySheetOpen

    val isAiRunning = isReprocessing && processingMode == ProcessingMode.AI_DARKROOM
    val isBlockingBusy = isImportingPhoto || isCreatingShareCard

    val effectiveFraction by animateFloatAsState(
        targetValue = if (isPeekingOriginal) 1f else wipeFraction,
        animationSpec = tween(durationMillis = if (isDraggingWipe) 0 else 110),
        label = "wipeFraction",
    )

    val originalPeekAlpha by animateFloatAsState(
        targetValue = if (isPeekingOriginal && canCompare && !compareWipeActive) 1f else 0f,
        animationSpec = tween(durationMillis = 80),
        label = "originalPeekAlpha",
    )

    // Never dim the photo while AI Enhance runs asynchronously — user keeps playing with True Color!
    val photoDimAlpha by animateFloatAsState(
        targetValue = if (isBlockingBusy) 0.60f else 1f,
        animationSpec = tween(durationMillis = 200),
        label = "busyDimAlpha",
    )

    val compareCd = stringResource(R.string.cd_compare_divider)
    val showOrigLabel = stringResource(R.string.a11y_show_original)
    val showClickProLabel = stringResource(R.string.a11y_show_clickpro)
    val centerSplitLabel = stringResource(R.string.a11y_center_split)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DaylightPalette.PureBlack)
            .semantics { isTraversalGroup = true }
            .onSizeChanged { containerSize = it },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(photoDimAlpha)
                .semantics {
                    if (canCompare) {
                        contentDescription = compareCd
                        role = Role.Button
                        customActions = listOf(
                            CustomAccessibilityAction(showOrigLabel) {
                                if (compareWipeActive) {
                                    wipeFraction = BeforeAfterWipeMath.MAX_FRACTION
                                    rawDragFraction = wipeFraction
                                } else {
                                    isPeekingOriginal = true
                                }
                                true
                            },
                            CustomAccessibilityAction(showClickProLabel) {
                                if (compareWipeActive) {
                                    wipeFraction = BeforeAfterWipeMath.MIN_FRACTION
                                    rawDragFraction = wipeFraction
                                } else {
                                    isPeekingOriginal = false
                                }
                                true
                            },
                            CustomAccessibilityAction(centerSplitLabel) {
                                compareWipeActive = true
                                wipeFraction = BeforeAfterWipeMath.CENTER_FRACTION
                                rawDragFraction = wipeFraction
                                true
                            },
                        )
                    }
                }
                .pointerInput(canCompare, compareWipeActive) {
                    if (!canCompare) return@pointerInput
                    detectTapGestures(
                        onPress = {
                            val holdJob = coroutineScope.launch {
                                delay(if (compareWipeActive) BeforeAfterWipeMath.HOLD_TO_PEEK_DELAY_MS else 120L)
                                if (!isDraggingWipe) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    isPeekingOriginal = true
                                }
                            }
                            tryAwaitRelease()
                            holdJob.cancel()
                            if (isPeekingOriginal) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            isPeekingOriginal = false
                        },
                    )
                }
                .pointerInput(canCompare, compareWipeActive, containerSize.width) {
                    if (!canCompare || !compareWipeActive || containerSize.width <= 0) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = {
                            isDraggingWipe = true
                            isPeekingOriginal = false
                            rawDragFraction = wipeFraction
                        },
                        onDragEnd = { isDraggingWipe = false },
                        onDragCancel = { isDraggingWipe = false },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val prevSnapped = BeforeAfterWipeMath.applyCenterSnap(rawDragFraction)
                            val updatedRaw = BeforeAfterWipeMath.applyDrag(
                                currentFraction = rawDragFraction,
                                deltaPx = dragAmount,
                                containerWidthPx = containerSize.width.toFloat(),
                            )
                            val nextSnapped = BeforeAfterWipeMath.applyCenterSnap(updatedRaw)
                            if (BeforeAfterWipeMath.crossedCenter(prevSnapped, nextSnapped)) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            rawDragFraction = updatedRaw
                            wipeFraction = nextSnapped
                        },
                    )
                },
        ) {
            if (displayProcessed != null && !displayProcessed.isRecycled) {
                Image(
                    bitmap = displayProcessed.asImageBitmap(),
                    contentDescription = stringResource(R.string.review_clickpro),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (canCompare) {
                val orig = originalBitmap!!
                if (compareWipeActive) {
                    Image(
                        bitmap = orig.asImageBitmap(),
                        contentDescription = stringResource(R.string.review_original),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                val splitX = size.width * effectiveFraction
                                clipRect(left = 0f, top = 0f, right = splitX, bottom = size.height) {
                                    this@drawWithContent.drawContent()
                                }
                            },
                    )

                    if (!isPeekingOriginal && containerSize.width > 0 && containerSize.height > 0) {
                        val splitX = containerSize.width * effectiveFraction
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val lineX = size.width * effectiveFraction
                            val lineTop = 108.dp.toPx().coerceAtMost(size.height * 0.25f)
                            val lineBottom = (size.height - 140.dp.toPx()).coerceAtLeast(size.height * 0.72f)
                            drawLine(
                                color = DaylightPalette.PureBlack.copy(alpha = 0.40f),
                                start = Offset(lineX, lineTop),
                                end = Offset(lineX, lineBottom),
                                strokeWidth = 3.5.dp.toPx(),
                            )
                            drawLine(
                                color = DaylightPalette.PureWhite.copy(alpha = 0.85f),
                                start = Offset(lineX, lineTop),
                                end = Offset(lineX, lineBottom),
                                strokeWidth = 1.5.dp.toPx(),
                            )
                        }

                        val handleSizePx = with(density) {
                            DaylightLayoutSpec.REVIEW_WIPE_HANDLE_DP.dp.toPx()
                        }
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        x = (splitX - handleSizePx / 2f).roundToInt(),
                                        y = ((containerSize.height - handleSizePx) / 2f).roundToInt(),
                                    )
                                }
                                .size(DaylightLayoutSpec.REVIEW_WIPE_HANDLE_DP.dp)
                                .clip(CircleShape)
                                .background(DaylightPalette.ScrimDark)
                                .border(
                                    width = if (isDraggingWipe) 1.5.dp else 1.dp,
                                    color = if (isDraggingWipe) DaylightPalette.WarmGold else DaylightPalette.PureWhite.copy(alpha = 0.78f),
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            WipeChevronsGlyph(
                                tint = if (isDraggingWipe) DaylightPalette.WarmGold else DaylightPalette.PureWhite,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(top = 72.dp, start = 20.dp, end = 20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WipeSideTag(
                            text = stringResource(R.string.review_original),
                            highlighted = isPeekingOriginal,
                            modifier = Modifier.alpha(if (isPeekingOriginal || effectiveFraction > 0.18f) 0.92f else 0f),
                        )
                        WipeSideTag(
                            text = if (report?.usedAiDarkroom == true) {
                                "${stringResource(R.string.review_clickpro)} · ${stringResource(R.string.mode_ai)}"
                            } else {
                                stringResource(R.string.review_clickpro)
                            },
                            highlighted = true,
                            modifier = Modifier.alpha(if (!isPeekingOriginal && effectiveFraction < 0.82f) 0.92f else 0f),
                        )
                    }
                } else {
                    Image(
                        bitmap = orig.asImageBitmap(),
                        contentDescription = stringResource(R.string.review_original),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(originalPeekAlpha),
                    )

                    // Quiet floating "Original" pill visible ONLY while press-and-holding to peek
                    AnimatedVisibility(
                        visible = isPeekingOriginal,
                        enter = fadeIn(tween(80)),
                        exit = fadeOut(tween(120)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 72.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(DaylightPalette.PureBlack.copy(alpha = 0.60f))
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.review_original),
                                style = MaterialTheme.typography.labelMedium,
                                color = DaylightPalette.PureWhite,
                            )
                        }
                    }
                }
            }
        }

        // Canvas-anchored warm-gold shimmer progress badge only for blocking Import / Share Card work.
        AnimatedVisibility(
            visible = isBlockingBusy,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val shimmer = rememberInfiniteTransition(label = "busyPulse")
            val pulseAlpha by shimmer.animateFloat(
                initialValue = 0.65f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 720),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "busyPulseAlpha",
            )
            val loadingText = when {
                isCreatingShareCard -> stringResource(R.string.share_creating_card)
                isImportingPhoto -> stringResource(R.string.review_importing_photo)
                else -> stringResource(reprocessingMessageRes ?: R.string.review_reprocessing)
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.94f))
                    .border(1.dp, DaylightPalette.WarmGold.copy(alpha = pulseAlpha), RoundedCornerShape(999.dp))
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SparkleGlyph(
                    tint = DaylightPalette.WarmGold.copy(alpha = pulseAlpha),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = loadingText,
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.PureWhite,
                )
            }
        }

        // Minimal floating 48dp top controls: Back | Import + Open in Photos + Delete (7s Undo).
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReviewIconButton(
                contentDescription = stringResource(R.string.cd_back),
                onClick = {
                    when {
                        rulesSheetOpen -> rulesSheetOpen = false
                        shareSheetOpen -> shareSheetOpen = false
                        else -> onBack()
                    }
                },
            ) {
                BackArrowGlyph(modifier = Modifier.size(20.dp))
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReviewActionPill(
                    label = stringResource(R.string.review_top_import),
                    contentDescription = stringResource(R.string.review_import_photo),
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onPickExternalPhoto()
                    },
                ) {}

                ReviewActionPill(
                    label = stringResource(R.string.review_top_photos),
                    contentDescription = stringResource(R.string.review_view_in_photos),
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        when (GooglePhotosBridge.launchViewInGooglePhotos(context, photoUri)) {
                            PhotosLaunchOutcome.OPENED_GOOGLE_PHOTOS -> Unit
                            PhotosLaunchOutcome.OPENED_FALLBACK_APP ->
                                reviewBannerRes = R.string.info_photos_fallback
                            PhotosLaunchOutcome.NO_APP_AVAILABLE ->
                                reviewBannerRes = R.string.error_no_editor
                        }
                    },
                ) {
                    ExternalOpenGlyph(modifier = Modifier.size(15.dp))
                }

                ReviewIconButton(
                    contentDescription = stringResource(R.string.cd_delete),
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onDelete()
                    },
                ) {
                    TrashCanGlyph(modifier = Modifier.size(20.dp))
                }
            }
        }

        // Persist errors >= 6.5 s (or tap to dismiss); status banners 3.2 s.
        LaunchedEffect(errorMessageRes, statusMessageText, statusMessageRes) {
            if (errorMessageRes != null) {
                delay(6500L)
                onDismissBanner()
            } else if (!statusMessageText.isNullOrBlank() || statusMessageRes != null) {
                delay(3200L)
                onDismissBanner()
            }
        }

        // 7-second Delete Undo banner OR calm status/error capsule.
        val activeBannerText: String? = when {
            isBlockingBusy -> null
            errorMessageRes != null -> stringResource(errorMessageRes)
            !statusMessageText.isNullOrBlank() -> statusMessageText
            statusMessageRes != null -> stringResource(statusMessageRes)
            reviewBannerRes != null -> stringResource(reviewBannerRes!!)
            else -> null
        }

        AnimatedVisibility(
            visible = pendingDeleteShot != null || activeBannerText != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 68.dp, start = 20.dp, end = 20.dp),
        ) {
            if (pendingDeleteShot != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.96f))
                        .border(1.dp, DaylightPalette.WarmGoldSoft, RoundedCornerShape(999.dp))
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.delete_undo_banner),
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.WarmGold)
                            .clickable(role = Role.Button) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onUndoDelete()
                            }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.delete_undo_action),
                            style = MaterialTheme.typography.labelLarge,
                            color = DaylightPalette.PureBlack,
                        )
                    }
                }
            } else if (activeBannerText != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.RichGlassScrim)
                        .border(1.dp, DaylightPalette.WarmGoldSoft, RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) {
                            reviewBannerRes = null
                            onDismissBanner()
                        }
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = activeBannerText,
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                }
            }
        }

        // Focused Review Bottom Dock (all buttons >= 48dp touch height!):
        // Row 1: "What we did" + subtle "✦ AI" second opinion
        // Row 2: "Adjust" + warm-gold hero "Share" (Photo / Before-After Card / Edit in Photos)
        // Row 3: Slim 48dp Recent filmstrip (only when >1 shot)
        AnimatedVisibility(
            visible = !anySheetOpen,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Subtle utility row: quiet "What we did" pill (left) + Compare slider toggle (right)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.RichGlassScrim)
                            .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                rulesSheetOpen = true
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.review_what_we_did),
                            style = MaterialTheme.typography.labelMedium,
                            color = DaylightPalette.SoftWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ChevronGlyph(pointingUp = true, modifier = Modifier.size(13.dp))
                    }

                    if (originalBitmap != null && originalBitmap?.isRecycled == false && !isShowingOriginal) {
                        val compareToggleCd = stringResource(R.string.cd_compare_toggle)
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(DaylightPalette.RichGlassScrim)
                                .border(
                                    width = 1.dp,
                                    color = if (compareWipeActive) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                                    shape = CircleShape,
                                )
                                .clickable(role = Role.Button, onClickLabel = compareToggleCd) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    compareWipeActive = !compareWipeActive
                                    isPeekingOriginal = false
                                    if (compareWipeActive) {
                                        wipeFraction = BeforeAfterWipeMath.CENTER_FRACTION
                                        rawDragFraction = BeforeAfterWipeMath.CENTER_FRACTION
                                    }
                                }
                                .semantics {
                                    contentDescription = compareToggleCd
                                    this.selected = compareWipeActive
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            WipeChevronsGlyph(
                                tint = if (compareWipeActive) DaylightPalette.WarmGold else DaylightPalette.LookUnselectedWhite,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.size(48.dp))
                    }
                }

                // Centered 3-way non-destructive selector: Original | True Color | ✦ AI
                val isAiActive = !isShowingOriginal && report?.usedAiDarkroom == true
                val isTrueColorActive = !isShowingOriginal && !isAiActive
                val hasOriginalSidecar = originalBitmap != null && originalBitmap?.isRecycled == false

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.92f))
                            .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                            .selectableGroup()
                            .padding(horizontal = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasOriginalSidecar) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .selectable(
                                        selected = isShowingOriginal,
                                        enabled = !isBlockingBusy,
                                        role = Role.RadioButton,
                                        onClick = {
                                            if (!isShowingOriginal) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                compareWipeActive = false
                                                isPeekingOriginal = false
                                                onShowOriginal()
                                            }
                                        },
                                    )
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            if (isShowingOriginal) DaylightPalette.DarkroomElevated else Color.Transparent,
                                        )
                                        .border(
                                            width = if (isShowingOriginal) 1.dp else 0.dp,
                                            color = if (isShowingOriginal) DaylightPalette.SoftWhite else Color.Transparent,
                                            shape = RoundedCornerShape(999.dp),
                                        )
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.review_mode_original),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isShowingOriginal) DaylightPalette.PureWhite else DaylightPalette.LookUnselectedWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .selectable(
                                    selected = isTrueColorActive,
                                    enabled = !isBlockingBusy,
                                    role = Role.RadioButton,
                                    onClick = {
                                        if (!isTrueColorActive || isAiRunning) {
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            onSwitchProcessingMode(ProcessingMode.RULES_57, false)
                                        }
                                    },
                                )
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (isTrueColorActive) DaylightPalette.DarkroomElevated else Color.Transparent,
                                    )
                                    .border(
                                        width = if (isTrueColorActive) 1.dp else 0.dp,
                                        color = if (isTrueColorActive) DaylightPalette.PureWhite else Color.Transparent,
                                        shape = RoundedCornerShape(999.dp),
                                    )
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.review_mode_true_color),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isTrueColorActive) DaylightPalette.PureWhite else DaylightPalette.LookUnselectedWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .selectable(
                                    selected = isAiActive,
                                    enabled = !isBlockingBusy && !isAiRunning,
                                    role = Role.RadioButton,
                                    onClick = {
                                        if (!isAiActive && !isAiRunning) {
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            onSwitchProcessingMode(ProcessingMode.AI_DARKROOM, false)
                                        }
                                    },
                                )
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val aiPillPulse = if (isAiRunning) {
                                val inf = rememberInfiniteTransition(label = "aiPillPulse")
                                inf.animateFloat(
                                    initialValue = 0.45f,
                                    targetValue = 1.0f,
                                    animationSpec = infiniteRepeatable(
                                        animation = tween(durationMillis = 650),
                                        repeatMode = RepeatMode.Reverse,
                                    ),
                                    label = "aiPillPulseAlpha",
                                ).value
                            } else {
                                1f
                            }
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (isAiActive || isAiRunning) DaylightPalette.WarmGoldSoft.copy(alpha = 0.24f)
                                        else Color.Transparent,
                                    )
                                    .border(
                                        width = if (isAiActive || isAiRunning) 1.dp else 0.dp,
                                        color = if (isAiActive || isAiRunning) DaylightPalette.WarmGold.copy(alpha = aiPillPulse) else Color.Transparent,
                                        shape = RoundedCornerShape(999.dp),
                                    )
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                SparkleGlyph(
                                    tint = DaylightPalette.WarmGold.copy(alpha = aiPillPulse),
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = stringResource(R.string.mode_ai),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isAiActive || isAiRunning) DaylightPalette.WarmGold else DaylightPalette.LookUnselectedWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Calm live confirmation so grandma knows her selected photo is saved in Google Photos
                    val savedCaptionRes = when {
                        isAiRunning && isShowingOriginal -> R.string.review_updating_saved_original
                        isAiRunning -> R.string.review_updating_saved_true_color
                        isShowingOriginal -> R.string.review_saved_original
                        isAiActive -> R.string.review_saved_ai
                        else -> R.string.review_saved_true_color
                    }
                    Text(
                        text = stringResource(savedCaptionRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isAiActive) DaylightPalette.WarmGold.copy(alpha = 0.90f) else DaylightPalette.SoftWhite.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.92f))
                            .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                            .clickable(enabled = !isBlockingBusy, role = Role.Button) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                rulesSheetOpen = false
                                when (GooglePhotosBridge.launchEditInGooglePhotos(context, photoUri)) {
                                    PhotosLaunchOutcome.OPENED_GOOGLE_PHOTOS -> Unit
                                    PhotosLaunchOutcome.OPENED_FALLBACK_APP ->
                                        reviewBannerRes = R.string.info_photos_fallback
                                    PhotosLaunchOutcome.NO_APP_AVAILABLE ->
                                        reviewBannerRes = R.string.error_no_editor
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ExternalOpenGlyph(tint = DaylightPalette.PureWhite, modifier = Modifier.size(16.dp))
                        Text(
                            text = stringResource(R.string.review_edit_in_photos),
                            style = MaterialTheme.typography.labelLarge,
                            color = DaylightPalette.PureWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Primary hero CTA: Share (keeps ClickPro the star; offers Photo, Before/After Card, or Edit in Photos)
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.WarmGold)
                            .clickable(enabled = !isBlockingBusy, role = Role.Button) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                shareSheetOpen = true
                            }
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ShareGlyph(tint = DaylightPalette.PureBlack, modifier = Modifier.size(16.dp))
                        Text(
                            text = stringResource(R.string.review_share),
                            style = MaterialTheme.typography.labelLarge,
                            color = DaylightPalette.PureBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (recentShots.size > 1) {
                    RecentShotsFilmstrip(
                        shots = recentShots,
                        selectedShotId = selectedShotId,
                        onSelectShot = { shotId ->
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSelectRecentShot(shotId)
                        },
                    )
                }
            }
        }

        // Dimmed tap-to-dismiss scrim behind Review bottom sheets (also isolates modal focus).
        AnimatedVisibility(
            visible = anySheetOpen,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DaylightPalette.PureBlack.copy(alpha = 0.56f))
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.cd_close)) {
                        rulesSheetOpen = false
                        shareSheetOpen = false
                    },
            )
        }

        AnimatedVisibility(
            visible = rulesSheetOpen,
            enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Rules57Sheet(
                report = report,
                processingMode = processingMode,
                hasApiKey = hasApiKey,
                disabledRules57 = disabledRules57,
                aiStrength = aiStrength,
                isReprocessing = isReprocessing,
                hasCachedAi = hasCachedAi,
                hasOriginalAvailable = !originalSidecarPath.isNullOrBlank(),
                isSavingOriginal = isSavingOriginal,
                onSaveOriginal = onSaveOriginal,
                onToggleRule = onToggleRule57,
                onAll57On = onAllRules57On,
                onAiStrengthChange = onAiStrengthChange,
                onRunRules57 = {
                    onSwitchProcessingMode(ProcessingMode.RULES_57, false)
                },
                onRunAiLive = {
                    onSwitchProcessingMode(ProcessingMode.AI_DARKROOM, false)
                },
                onOpenAiSetup = onOpenAiSetup,
                onClose = { rulesSheetOpen = false },
            )
        }


        // Clean Share / Export choice sheet: Share Photo, Share Before/After 4:5 Card, Edit in Google Photos.
        AnimatedVisibility(
            visible = shareSheetOpen,
            enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            ShareOptionsSheet(
                hasBeforeAfterOriginal = originalBitmap != null && displayProcessed != null,
                onSharePhoto = {
                    shareSheetOpen = false
                    sharePhoto(context, photoUri)
                },
                onShareBeforeAfter = {
                    val orig = originalBitmap
                    val proc = displayProcessed
                    shareSheetOpen = false
                    if (orig != null && proc != null && !orig.isRecycled && !proc.isRecycled) {
                        isCreatingShareCard = true
                        coroutineScope.launch {
                            val cardUri = withContext(Dispatchers.Default) {
                                runCatching { BeforeAfterShareCard.renderAndShareUri(context, orig, proc) }.getOrNull()
                            }
                            isCreatingShareCard = false
                            if (cardUri != null) {
                                sharePhoto(context, cardUri)
                            } else {
                                reviewBannerRes = R.string.error_save_failed
                            }
                        }
                    }
                },
                onEditInGooglePhotos = {
                    shareSheetOpen = false
                    when (GooglePhotosBridge.launchEditInGooglePhotos(context, photoUri)) {
                        PhotosLaunchOutcome.OPENED_GOOGLE_PHOTOS -> Unit
                        PhotosLaunchOutcome.OPENED_FALLBACK_APP ->
                            reviewBannerRes = R.string.info_photos_fallback
                        PhotosLaunchOutcome.NO_APP_AVAILABLE ->
                            reviewBannerRes = R.string.error_no_editor
                    }
                },
                onClose = { shareSheetOpen = false },
            )
        }
    }
}

@Composable
private fun ShareOptionsSheet(
    hasBeforeAfterOriginal: Boolean,
    onSharePhoto: () -> Unit,
    onShareBeforeAfter: () -> Unit,
    onEditInGooglePhotos: () -> Unit,
    onClose: () -> Unit,
) {
    val closeCd = stringResource(R.string.cd_close)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.98f))
            .border(
                width = 1.dp,
                color = DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            )
            .semantics { isTraversalGroup = true }
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.review_share),
                style = MaterialTheme.typography.titleMedium,
                color = DaylightPalette.PureWhite,
            )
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

        // 1. Share finished photo
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(DaylightPalette.WarmGold)
                .clickable(role = Role.Button, onClick = onSharePhoto)
                .padding(horizontal = 20.dp, vertical = 13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.share_option_photo),
                style = MaterialTheme.typography.labelLarge,
                color = DaylightPalette.PureBlack,
            )
        }

        // 2. Viral 4:5 Before / After split card (offline, zero cloud)
        if (hasBeforeAfterOriginal) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.DarkroomElevated)
                    .border(1.dp, DaylightPalette.WarmGoldSoft, RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button, onClick = onShareBeforeAfter)
                    .padding(horizontal = 20.dp, vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.share_option_before_after),
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.PureWhite,
                )
            }
        }

        // 3. Secondary handoff: Edit in Google Photos
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(999.dp))
                .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onEditInGooglePhotos)
                .padding(horizontal = 20.dp, vertical = 13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.review_edit_in_photos),
                style = MaterialTheme.typography.labelLarge,
                color = DaylightPalette.SoftWhite,
            )
        }
    }
}

@Composable
private fun WipeSideTag(
    text: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(DaylightPalette.RichGlassScrim)
            .border(
                width = 1.dp,
                color = if (highlighted) DaylightPalette.WarmGoldSoft else DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) DaylightPalette.PureWhite else DaylightPalette.SoftWhite,
        )
    }
}

@Composable
private fun ReviewIconButton(
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(DaylightPalette.ScrimDark)
                .border(1.dp, DaylightPalette.HairlineWhite, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
private fun ReviewActionPill(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(42.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(DaylightPalette.ScrimDark)
                .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = DaylightPalette.PureWhite,
                maxLines = 1,
            )
        }
    }
}

private fun sharePhoto(context: Context, photoUri: Uri) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, photoUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(
        shareIntent,
        context.getString(R.string.share_chooser_title),
    )
    runCatching { context.startActivity(chooser) }
}

private fun loadReviewBitmap(context: Context, uri: Uri, maxPixels: Long = 1_400_000L): Bitmap? {
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bytes = stream.readBytes()
            BitmapOrientationDecoder.decodeUprightArgb8888(
                jpegBytes = bytes,
                maxPixels = maxPixels,
            )
        }
    }.getOrNull()
}

private fun loadOriginalSidecarBitmap(sidecarPath: String?): Bitmap? {
    if (sidecarPath.isNullOrBlank()) return null
    val file = File(sidecarPath)
    if (!file.exists() || !file.isFile) return null
    return runCatching {
        BitmapOrientationDecoder.decodeUprightArgb8888(
            jpegBytes = file.readBytes(),
            maxPixels = 1_400_000L,
        )
    }.getOrNull()
}

@Composable
private fun RecentShotsFilmstrip(
    shots: List<RecentShotRecord>,
    selectedShotId: String?,
    onSelectShot: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selectedShotId, shots.size) {
        val idx = shots.indexOfFirst { it.id == selectedShotId }
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
        }
    }

    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        contentPadding = PaddingValues(horizontal = 4.dp),
    ) {
        itemsIndexed(shots, key = { _, rec -> rec.id }) { index, record ->
            RecentShotThumb(
                record = record,
                indexOneBased = index + 1,
                totalCount = shots.size,
                isSelected = record.id == selectedShotId,
                onClick = { onSelectShot(record.id) },
            )
        }
    }
}

@Composable
private fun RecentShotThumb(
    record: RecentShotRecord,
    indexOneBased: Int,
    totalCount: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val baseLabel = stringResource(R.string.cd_recent_shot)
    val thumbCd = "$baseLabel $indexOneBased of $totalCount"
    var thumbBitmap by remember(record.id, record.revision, record.thumbnailPath) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(record.id, record.revision, record.thumbnailPath, record.contentUri) {
        thumbBitmap = withContext(Dispatchers.IO) {
            loadFilmstripThumbBitmap(context, record)
        }
    }

    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .background(DaylightPalette.DarkroomElevated)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) DaylightPalette.WarmGold else DaylightPalette.HairlineWhite,
                shape = shape,
            )
            .clickable(
                role = Role.Button,
                onClickLabel = thumbCd,
                onClick = onClick,
            )
            .semantics {
                contentDescription = thumbCd
                stateDescription = if (isSelected) "selected" else ""
            },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = thumbBitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (record.hasDistinctStyleDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(DaylightPalette.WarmGold),
            )
        }
    }
}

private fun loadFilmstripThumbBitmap(context: Context, record: RecentShotRecord): Bitmap? {
    record.thumbnailPath?.let { path ->
        val file = File(path)
        if (file.isFile) {
            val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            if (decoded != null) return decoded
        }
    }
    val uri = runCatching { Uri.parse(record.contentUri) }.getOrNull() ?: return null
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bmp = BitmapOrientationDecoder.decodeUprightArgb8888(
                jpegBytes = stream.readBytes(),
                maxPixels = 160_000L,
            )
            try {
                BitmapOrientationDecoder.createThumbnail(bmp, maxEdgePx = 160)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }.getOrNull()
}
