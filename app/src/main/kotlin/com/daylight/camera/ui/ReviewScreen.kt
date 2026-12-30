package com.daylight.camera.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.capture.BitmapOrientationDecoder
import com.daylight.camera.capture.RecentShotRecord
import com.daylight.camera.capture.RgbImageBridge
import com.daylight.camera.photos.GooglePhotosBridge
import com.daylight.camera.photos.PhotosLaunchOutcome
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.DaylightEngine
import com.daylight.colorengine.GooglePhotosControls
import com.daylight.colorengine.RgbImage
import com.daylight.colorengine.RuleReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    const val CENTER_SNAP_DEAD_ZONE: Float = 0.025f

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
 * Full-screen Last-Photo Review screen:
 * - Silky 60fps interactive Before/After wipe ("Original" vs "ClickPro") with center 50% haptic
 *   detent + tap-and-hold anywhere to peek full "Original".
 * - Whisper-quiet collapsed "Rules applied" pill (STRICTLY in Review, NEVER on viewfinder).
 * - Google Photos-style "Adjust" drawer pre-populated with ClickPro's automatic recipe.
 * - 1-tap "Edit in Photos" & "Open in Photos" + Share / Delete / Back (all bespoke vector glyphs).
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
    processingMode: com.daylight.colorengine.ProcessingMode = com.daylight.colorengine.ProcessingMode.RULES_57,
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
    onSwitchProcessingMode: (com.daylight.colorengine.ProcessingMode, Boolean) -> Unit = { _, _ -> },
    onOpenAiSetup: () -> Unit = {},
    onPickExternalPhoto: () -> Unit = {},
    onSelectRecentShot: (String) -> Unit = {},
    onSaveOriginal: () -> Unit = {},
    onSaveAdjustments: (GooglePhotosControls, () -> Unit) -> Unit,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current

    var processedBitmap by remember(photoUri, photoRevision) { mutableStateOf<Bitmap?>(null) }
    var previewBaseRgb by remember(photoUri, photoRevision) { mutableStateOf<RgbImage?>(null) }
    var adjustedPreviewBitmap by remember(photoUri, photoRevision) { mutableStateOf<Bitmap?>(null) }
    var originalBitmap by remember(photoUri, originalSidecarPath) { mutableStateOf<Bitmap?>(null) }

    var rulesSheetOpen by remember(photoUri) { mutableStateOf(false) }
    var adjustSheetOpen by remember(photoUri) { mutableStateOf(false) }
    var adjustState by remember(photoUri, photoRevision, autoControls) {
        mutableStateOf(AdjustSessionState(autoControls = autoControls))
    }
    var reviewBannerRes by remember { mutableStateOf<Int?>(null) }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var wipeFraction by remember(photoUri) { mutableFloatStateOf(BeforeAfterWipeMath.CENTER_FRACTION) }
    var rawDragFraction by remember(photoUri) { mutableFloatStateOf(BeforeAfterWipeMath.CENTER_FRACTION) }
    var isDraggingWipe by remember { mutableStateOf(false) }
    var isPeekingOriginal by remember { mutableStateOf(false) }

    LaunchedEffect(isSavingAdjustment) {
        adjustState = adjustState.copy(isSaving = isSavingAdjustment)
    }

    LaunchedEffect(reviewBannerRes) {
        if (reviewBannerRes != null) {
            delay(2600L)
            reviewBannerRes = null
        }
    }

    LaunchedEffect(photoUri, photoRevision, originalSidecarPath) {
        val loadedProcessed = withContext(Dispatchers.IO) {
            loadReviewBitmap(context, photoUri, maxPixels = 1_400_000L)
        }
        val baseRgb = loadedProcessed?.let { bmp ->
            withContext(Dispatchers.Default) { RgbImageBridge.toRgbImage(bmp) }
        }
        val loadedOriginal = withContext(Dispatchers.IO) {
            loadOriginalSidecarBitmap(originalSidecarPath)
        }
        processedBitmap = loadedProcessed
        previewBaseRgb = baseRgb
        originalBitmap = loadedOriginal
    }

    LaunchedEffect(adjustState.userDelta, previewBaseRgb) {
        val base = previewBaseRgb ?: return@LaunchedEffect
        val delta = adjustState.userDelta
        if (delta.isZero()) {
            val prev = adjustedPreviewBitmap
            adjustedPreviewBitmap = null
            prev?.recycle()
            return@LaunchedEffect
        }
        val nextBitmap = withContext(Dispatchers.Default) {
            val adjustedRgb = DaylightEngine.applyControlDelta(base, delta)
            RgbImageBridge.toBitmap(adjustedRgb)
        }
        val prev = adjustedPreviewBitmap
        adjustedPreviewBitmap = nextBitmap
        if (prev != null && prev !== nextBitmap) {
            prev.recycle()
        }
    }

    DisposableEffect(photoUri, photoRevision, originalSidecarPath) {
        onDispose {
            adjustedPreviewBitmap?.recycle()
            adjustedPreviewBitmap = null
            processedBitmap?.recycle()
            processedBitmap = null
            originalBitmap?.recycle()
            originalBitmap = null
            previewBaseRgb = null
        }
    }

    val displayProcessed = adjustedPreviewBitmap ?: processedBitmap ?: fallbackThumbnail
    val canCompare = displayProcessed != null &&
        !displayProcessed.isRecycled &&
        originalBitmap != null &&
        !originalBitmap!!.isRecycled &&
        !adjustSheetOpen &&
        !rulesSheetOpen

    val effectiveFraction by animateFloatAsState(
        targetValue = if (isPeekingOriginal) 1f else wipeFraction,
        animationSpec = tween(durationMillis = if (isDraggingWipe) 0 else 110),
        label = "wipeFraction",
    )

    val compareCd = stringResource(R.string.cd_compare_divider)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DaylightPalette.PureBlack)
            .onSizeChanged { containerSize = it },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics { if (canCompare) contentDescription = compareCd }
                .pointerInput(canCompare) {
                    if (!canCompare) return@pointerInput
                    detectTapGestures(
                        onPress = {
                            isPeekingOriginal = true
                            tryAwaitRelease()
                            isPeekingOriginal = false
                        },
                    )
                }
                .pointerInput(canCompare, containerSize.width) {
                    if (!canCompare || containerSize.width <= 0) return@pointerInput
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
                            color = DaylightPalette.PureWhite.copy(alpha = 0.78f),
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
                                color = if (isDraggingWipe) DaylightPalette.WarmGold else DaylightPalette.PureWhite.copy(alpha = 0.75f),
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

                val photoTopPx = if (containerSize.width > 0 && containerSize.height > 0) {
                    val scale = minOf(
                        containerSize.width.toFloat() / displayProcessed.width.coerceAtLeast(1),
                        containerSize.height.toFloat() / displayProcessed.height.coerceAtLeast(1),
                    )
                    ((containerSize.height - displayProcessed.height * scale) * 0.5f).coerceAtLeast(0f)
                } else {
                    0f
                }
                val minSafeTopPx = with(density) { 104.dp.toPx() }
                val tagAnchorTopDp = with(density) {
                    val idealAbovePhoto = photoTopPx - 38.dp.toPx()
                    idealAbovePhoto.coerceAtLeast(minSafeTopPx).toDp()
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(top = tagAnchorTopDp, start = 20.dp, end = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val leftAlpha = if (isPeekingOriginal || effectiveFraction > 0.18f) 0.92f else 0f
                    val rightAlpha = if (!isPeekingOriginal && effectiveFraction < 0.82f) 0.92f else 0f

                    WipeSideTag(
                        text = stringResource(R.string.review_original),
                        highlighted = isPeekingOriginal,
                        modifier = Modifier.alpha(leftAlpha),
                    )
                    WipeSideTag(
                        text = if (report?.usedAiDarkroom == true) {
                            "${stringResource(R.string.review_clickpro)} · ${stringResource(R.string.mode_ai)}"
                        } else {
                            stringResource(R.string.review_clickpro)
                        },
                        highlighted = true,
                        modifier = Modifier.alpha(rightAlpha),
                    )
                }
            }
        }

        // Minimal floating top controls: Back | Open in Photos + Share + Delete.
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(
                    horizontal = DaylightLayoutSpec.REVIEW_TOP_HORIZONTAL_PADDING_DP.dp,
                    vertical = DaylightLayoutSpec.REVIEW_TOP_VERTICAL_PADDING_DP.dp,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReviewIconButton(
                contentDescription = stringResource(R.string.cd_back),
                onClick = {
                    when {
                        adjustSheetOpen -> adjustSheetOpen = false
                        rulesSheetOpen -> rulesSheetOpen = false
                        else -> onBack()
                    }
                },
            ) {
                BackArrowGlyph(modifier = Modifier.size(20.dp))
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReviewIconButton(
                    contentDescription = stringResource(R.string.review_import_photo),
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onPickExternalPhoto()
                    },
                ) {
                    ImportPhotoGlyph(modifier = Modifier.size(20.dp))
                }

                ReviewIconButton(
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
                    GalleryFrameGlyph(modifier = Modifier.size(20.dp))
                }

                ReviewIconButton(
                    contentDescription = stringResource(R.string.cd_share),
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        sharePhoto(context, photoUri)
                    },
                ) {
                    ShareGlyph(modifier = Modifier.size(19.dp))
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

        LaunchedEffect(errorMessageRes, statusMessageText, statusMessageRes) {
            if (errorMessageRes != null || !statusMessageText.isNullOrBlank() || statusMessageRes != null) {
                delay(3200L)
                onDismissBanner()
            }
        }

        val activeBannerText: String? = when {
            isImportingPhoto -> stringResource(R.string.review_importing_photo)
            isReprocessing -> stringResource(reprocessingMessageRes ?: R.string.review_reprocessing)
            errorMessageRes != null -> stringResource(errorMessageRes)
            !statusMessageText.isNullOrBlank() -> statusMessageText
            statusMessageRes != null -> stringResource(statusMessageRes)
            reviewBannerRes != null -> stringResource(reviewBannerRes!!)
            else -> null
        }

        AnimatedVisibility(
            visible = activeBannerText != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 72.dp, start = 24.dp, end = 24.dp),
        ) {
            activeBannerText?.let { banner ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.RichGlassScrim)
                        .border(1.dp, DaylightPalette.WarmGoldSoft, RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = !adjustSheetOpen && !rulesSheetOpen,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    horizontal = 24.dp,
                    vertical = DaylightLayoutSpec.REVIEW_PILL_BOTTOM_PADDING_DP.dp,
                ),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProcessingModeTogglePill(
                        mode = if (report?.usedAiDarkroom == true) {
                            com.daylight.colorengine.ProcessingMode.AI_DARKROOM
                        } else {
                            processingMode
                        },
                        hasApiKey = hasApiKey,
                        onSelectMode = { nextMode ->
                            if (nextMode == com.daylight.colorengine.ProcessingMode.AI_DARKROOM && !hasApiKey) {
                                onOpenAiSetup()
                            } else {
                                onSwitchProcessingMode(nextMode, false)
                            }
                        },
                        onConfigureAi = onOpenAiSetup,
                    )

                    RulesAppliedPill(
                        report = report,
                        expanded = false,
                        onToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            rulesSheetOpen = true
                        },
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.92f))
                            .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                rulesSheetOpen = false
                                adjustSheetOpen = true
                            }
                            .padding(horizontal = 18.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SlidersTuneGlyph(modifier = Modifier.size(16.dp))
                        Text(
                            text = stringResource(R.string.review_adjust),
                            style = MaterialTheme.typography.labelLarge,
                            color = DaylightPalette.PureWhite,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(DaylightPalette.WarmGold)
                            .clickable(role = Role.Button) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                when (GooglePhotosBridge.launchEditInGooglePhotos(context, photoUri)) {
                                    PhotosLaunchOutcome.OPENED_GOOGLE_PHOTOS -> Unit
                                    PhotosLaunchOutcome.OPENED_FALLBACK_APP ->
                                        reviewBannerRes = R.string.info_photos_fallback
                                    PhotosLaunchOutcome.NO_APP_AVAILABLE ->
                                        reviewBannerRes = R.string.error_no_editor
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SparkleGlyph(
                            tint = DaylightPalette.PureBlack,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = stringResource(R.string.review_edit_in_photos),
                            style = MaterialTheme.typography.labelLarge,
                            color = DaylightPalette.PureBlack,
                        )
                    }
                }

                // Slim whisper-quiet Recent filmstrip (~48dp thumbnails) — shown ONLY when > 1 shot exists.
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
                hasOriginalAvailable = !originalSidecarPath.isNullOrBlank(),
                isSavingOriginal = isSavingOriginal,
                onSaveOriginal = onSaveOriginal,
                onToggleRule = onToggleRule57,
                onAll57On = onAllRules57On,
                onAiStrengthChange = onAiStrengthChange,
                onRunRules57 = {
                    onSwitchProcessingMode(com.daylight.colorengine.ProcessingMode.RULES_57, false)
                },
                onRunAiLive = {
                    onSwitchProcessingMode(com.daylight.colorengine.ProcessingMode.AI_DARKROOM, false)
                },
                onRunAiPreview = {
                    onSwitchProcessingMode(com.daylight.colorengine.ProcessingMode.AI_DARKROOM, true)
                },
                onOpenAiSetup = onOpenAiSetup,
                onClose = { rulesSheetOpen = false },
            )
        }

        AnimatedVisibility(
            visible = adjustSheetOpen,
            enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            GooglePhotosAdjustSheet(
                state = adjustState,
                onSelectTab = { tab ->
                    adjustState = AdjustSessionReducer.selectTab(adjustState, tab)
                },
                onChangeControl = { id, displayed ->
                    adjustState = AdjustSessionReducer.updateDisplayedValue(adjustState, id, displayed)
                },
                onReset = {
                    adjustState = AdjustSessionReducer.resetToAuto(adjustState)
                },
                onSave = {
                    onSaveAdjustments(adjustState.userDelta) {
                        adjustSheetOpen = false
                        adjustState = AdjustSessionReducer.resetToAuto(adjustState)
                    }
                },
                onClose = { adjustSheetOpen = false },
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
            .background(DaylightPalette.ScrimDark)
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
private fun RulesAppliedPill(
    report: RuleReport?,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = remember(report) {
        report?.rules
            ?.map { it.label.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            .orEmpty()
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(DaylightPalette.DarkroomSurface.copy(alpha = 0.92f))
            .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(22.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .animateContentSize(animationSpec = tween(durationMillis = 220))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            SparkleGlyph(
                tint = DaylightPalette.WarmGold,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            val s57 = report?.summary57
            Text(
                text = if (s57 != null) {
                    "${s57.appliedCount}/57 rules"
                } else {
                    stringResource(R.string.review_rules_applied)
                },
                style = MaterialTheme.typography.labelLarge,
                color = DaylightPalette.SoftWhite,
            )
            Spacer(modifier = Modifier.width(4.dp))
            ChevronGlyph(
                pointingUp = !expanded,
                tint = DaylightPalette.MutedWhite,
                modifier = Modifier.size(14.dp),
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(180)) + expandVertically(tween(200)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(180)),
        ) {
            Column(
                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                if (labels.isEmpty()) {
                    Text(
                        text = stringResource(R.string.review_captured_naturally),
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.MutedWhite,
                    )
                } else {
                    labels.forEach { ruleLabel ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(DaylightPalette.WarmGold),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = ruleLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = DaylightPalette.PureWhite,
                            )
                        }
                    }
                }
            }
        }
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
            .size(DaylightLayoutSpec.REVIEW_ICON_DP.dp)
            .clip(CircleShape)
            .background(DaylightPalette.ScrimDark)
            .border(1.dp, DaylightPalette.HairlineWhite, CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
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

private fun loadReviewBitmap(context: Context, uri: Uri, maxPixels: Long = 4_000_000L): Bitmap? {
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
        items(shots, key = { it.id }) { record ->
            RecentShotThumb(
                record = record,
                isSelected = record.id == selectedShotId,
                onClick = { onSelectShot(record.id) },
            )
        }
    }
}

@Composable
private fun RecentShotThumb(
    record: RecentShotRecord,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val cd = stringResource(R.string.cd_recent_shot)
    var thumbBitmap by remember(record.id, record.revision, record.thumbnailPath) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(record.id, record.revision, record.thumbnailPath, record.contentUri) {
        thumbBitmap = withContext(Dispatchers.IO) {
            loadFilmstripThumbBitmap(context, record)
        }
    }

    DisposableEffect(record.id, record.revision, record.thumbnailPath) {
        onDispose {
            thumbBitmap?.recycle()
            thumbBitmap = null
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
                onClickLabel = cd,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = thumbBitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = cd,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Microscopic warm-gold corner dot when AI Darkroom or manual sliders were applied.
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
