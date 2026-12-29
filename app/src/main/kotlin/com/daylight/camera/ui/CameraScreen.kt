package com.daylight.camera.ui

import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import android.view.Surface
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylight.camera.R
import com.daylight.camera.camera.CameraController
import com.daylight.camera.camera.CameraControlsMath
import com.daylight.camera.camera.PreviewAnalyzer
import com.daylight.camera.data.CaptureWorkflow
import com.daylight.camera.gl.DaylightGlRenderer
import com.daylight.camera.gl.DaylightGlViewfinder
import com.daylight.camera.guidance.GuidanceEngine
import com.daylight.camera.guidance.GuidanceInput
import com.daylight.camera.guidance.GuidanceOutput
import com.daylight.camera.guidance.HorizonSensorTracker
import com.daylight.camera.photos.GooglePhotosBridge
import com.daylight.camera.photos.PhotosLaunchOutcome
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.PreviewAnalysis
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

/**
 * Pure darkroom, full-bleed ClickPro viewfinder powered by real-time OpenGL ES 3.0
 * shader parity (`DaylightGlViewfinder`), whisper-quiet guidance (incl. Looking Room),
 * Tap-to-Focus & Meter, Pinch-to-Zoom, Flash toggle, silent Brilliance hairline, and
 * slim 3-Look strip (`True Bright` / `Golden` / `Crisp`).
 * Zero Material 3 top app bars, zero FABs, zero settings gears, zero jargon, zero rule badges.
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    onPickExternalPhoto: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val latestConfig by rememberUpdatedState(uiState.toEngineConfig())
    val latestLook by rememberUpdatedState(uiState.selectedLook)
    val latestZoom by rememberUpdatedState(uiState.zoomRatio)
    val latestMinZoom by rememberUpdatedState(uiState.minZoomRatio)
    val latestMaxZoom by rememberUpdatedState(uiState.maxZoomRatio)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current

    val cameraController = remember(context) { CameraController(context.applicationContext) }
    val sensorTracker = remember(context) { HorizonSensorTracker(context.applicationContext) }
    val guidanceEngine = remember { GuidanceEngine() }

    val orientation by sensorTracker.reading.collectAsStateWithLifecycle()
    var latestAnalysis by remember { mutableStateOf<PreviewAnalysis?>(null) }
    var guidanceOutput by remember { mutableStateOf(GuidanceOutput()) }
    var isShutterPressed by remember { mutableStateOf(false) }
    var isBrillianceDragging by remember { mutableStateOf(false) }
    var isViewfinderGesturing by remember { mutableStateOf(false) }

    var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
    var zoomPillVisible by remember { mutableStateOf(false) }
    var zoomPillToken by remember { mutableLongStateOf(0L) }

    var glRenderer by remember { mutableStateOf<DaylightGlRenderer?>(null) }
    var glSurfaceView by remember { mutableStateOf<GLSurfaceView?>(null) }

    val previewAnalyzer = remember {
        PreviewAnalyzer(
            configProvider = { latestConfig },
            onAnalysis = { analysis ->
                latestAnalysis = analysis
                glRenderer?.updateTargetUniforms(analysis.uniforms)
                glRenderer?.updateSkinField(
                    bytes = analysis.skinField,
                    width = analysis.skinFieldWidth,
                    height = analysis.skinFieldHeight,
                )
            },
        )
    }

    LaunchedEffect(uiState.selectedLook) {
        previewAnalyzer.requestImmediateNextFrame()
    }

    // Lifecycle-safe IMU sensor registration and orientation updates for landscape capture rotation.
    DisposableEffect(lifecycleOwner, sensorTracker, cameraController) {
        val orientationListener = object : OrientationEventListener(context.applicationContext) {
            override fun onOrientationChanged(deg: Int) {
                if (deg == ORIENTATION_UNKNOWN) return
                val targetRotation = when {
                    deg in 45..134 -> Surface.ROTATION_270
                    deg in 135..224 -> Surface.ROTATION_180
                    deg in 225..314 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                cameraController.updateTargetRotation(targetRotation)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    sensorTracker.start()
                    if (orientationListener.canDetectOrientation()) orientationListener.enable()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    sensorTracker.stop()
                    orientationListener.disable()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            sensorTracker.start()
            if (orientationListener.canDetectOrientation()) orientationListener.enable()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sensorTracker.stop()
            orientationListener.disable()
        }
    }

    DisposableEffect(cameraController) {
        onDispose { cameraController.release() }
    }

    // Bind CameraX Preview -> DaylightGlRenderer SurfaceProvider + ImageAnalysis + ImageCapture.
    LaunchedEffect(glRenderer, glSurfaceView, uiState.lensFacing, lifecycleOwner) {
        val renderer = glRenderer ?: return@LaunchedEffect
        val surfaceView = glSurfaceView ?: return@LaunchedEffect
        runCatching {
            val rotation = surfaceView.display?.rotation ?: Surface.ROTATION_0
            val executor = ContextCompat.getMainExecutor(context)
            cameraController.bind(
                lifecycleOwner = lifecycleOwner,
                surfaceProvider = renderer.createSurfaceProvider(executor),
                lensFacing = uiState.lensFacing,
                flashOption = uiState.flashOption,
                analyzer = previewAnalyzer,
                targetRotation = rotation,
            )
        }.onSuccess { info ->
            viewModel.onCameraBound(
                canSwitchCamera = info.canSwitchCamera,
                hasFlashUnit = info.hasFlashUnit,
                minZoomRatio = info.minZoomRatio,
                maxZoomRatio = info.maxZoomRatio,
            )
            cameraController.applyBrillianceExposureHint(uiState.brilliance)
        }.onFailure { error ->
            viewModel.onCameraBindFailed(error)
        }
    }

    LaunchedEffect(uiState.flashOption) {
        cameraController.setFlashOption(uiState.flashOption)
    }

    LaunchedEffect(uiState.brilliance, glRenderer) {
        glRenderer?.updateBrillianceImmediate(uiState.brilliance)
        cameraController.applyBrillianceExposureHint(uiState.brilliance)
    }

    // Auto-dissolve focus reticle after 900ms.
    LaunchedEffect(uiState.focusReticle?.token) {
        if (uiState.focusReticle != null) {
            delay(900L)
            viewModel.onClearFocusReticle()
        }
    }

    // Auto-fade smoked-glass zoom pill 1.5s after pinch release.
    LaunchedEffect(zoomPillToken) {
        if (zoomPillToken > 0L) {
            zoomPillVisible = true
            delay(1500L)
            zoomPillVisible = false
        }
    }

    // Drive Whisper-Quiet Guidance state machine smoothly (~20 Hz) incl. Looking Room gaze bias.
    LaunchedEffect(guidanceEngine) {
        while (true) {
            val reading = sensorTracker.reading.value
            val analysis = latestAnalysis
            val input = GuidanceInput(
                rollDeg = reading.rollDeg,
                pitchDeg = reading.pitchDeg,
                angularVelocityRadPerSec = reading.angularVelocityRadPerSec,
                sensorAvailable = reading.sensorAvailable,
                subjectX = analysis?.subjectX ?: 0.5f,
                subjectY = analysis?.subjectY ?: 0.5f,
                subjectConfidence = analysis?.subjectConfidence ?: 0f,
                gazeBiasX = analysis?.gazeBiasX ?: 0f,
                isBacklitDimSubject = analysis?.isLowLight == true && (analysis.meanLuma < 0.34f),
                hasEdgeClutter = (analysis?.edgeClutterScore ?: 0f) >= 0.72f,
                isUserTouching = isBrillianceDragging || isViewfinderGesturing,
                isShutterActive = isShutterPressed,
            )
            guidanceOutput = guidanceEngine.update(input, SystemClock.elapsedRealtime())
            delay(50L)
        }
    }

    // Auto-handoff to Google Photos Editor when CaptureWorkflow.GOOGLE_PHOTOS_EDIT is selected.
    LaunchedEffect(uiState.pendingPhotosHandoffUri) {
        val uri = uiState.pendingPhotosHandoffUri ?: return@LaunchedEffect
        viewModel.onPhotosHandoffConsumed()
        when (GooglePhotosBridge.launchEditInGooglePhotos(context, uri)) {
            PhotosLaunchOutcome.OPENED_GOOGLE_PHOTOS -> Unit
            PhotosLaunchOutcome.OPENED_FALLBACK_APP ->
                viewModel.onShowStatusMessage(R.string.info_photos_fallback)
            PhotosLaunchOutcome.NO_APP_AVAILABLE ->
                viewModel.onShowStatusMessage(R.string.error_no_editor)
        }
    }

    LaunchedEffect(uiState.errorMessageRes) {
        if (uiState.errorMessageRes != null) {
            delay(3200L)
            viewModel.onDismissError()
        }
    }
    LaunchedEffect(uiState.statusMessageRes, uiState.statusMessageText) {
        if (uiState.statusMessageRes != null || !uiState.statusMessageText.isNullOrBlank()) {
            delay(3000L)
            viewModel.onDismissStatusMessage()
        }
    }

    val flashAlpha = remember { Animatable(0f) }
    LaunchedEffect(uiState.shutterFlashToken) {
        if (uiState.shutterFlashToken != 0L) {
            flashAlpha.snapTo(0.28f)
            flashAlpha.animateTo(0f, animationSpec = tween(durationMillis = 120))
        }
    }

    @Suppress("UNUSED_VARIABLE")
    val sensorActive = orientation.sensorAvailable

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DaylightPalette.PureBlack)
            .onSizeChanged { viewfinderSize = it }
            // Unified multi-touch gesture handler:
            // - 2-finger pinch -> smooth Pinch-to-Zoom
            // - 1-finger horizontal swipe -> step 3 Looks (True Bright / Golden / Crisp)
            // - 1-finger tap -> Tap-to-Focus & Meter with animated warm-gold reticle
            .pointerInput(Unit) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPos = firstDown.position
                    var totalDx = 0f
                    var totalDy = 0f
                    var movedBeyondTap = false
                    var usedMultiTouch = false
                    var swipedLook = false
                    var workingZoom = latestZoom

                    isViewfinderGesturing = true
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val activePointers = event.changes.filter { it.pressed }
                            if (activePointers.isEmpty()) break

                            if (activePointers.size >= 2) {
                                usedMultiTouch = true
                                movedBeyondTap = true
                                val zoomChange = event.calculateZoom()
                                if (abs(zoomChange - 1f) > 0.005f) {
                                    val nextZoom = CameraControlsMath.applyPinchZoom(
                                        currentRatio = workingZoom,
                                        zoomFactor = zoomChange,
                                        minRatio = latestMinZoom,
                                        maxRatio = latestMaxZoom,
                                    )
                                    workingZoom = cameraController.setZoomRatio(nextZoom)
                                    viewModel.onZoomRatioChanged(workingZoom)
                                    zoomPillToken = System.nanoTime()
                                    event.changes.forEach { it.consume() }
                                }
                            } else if (!usedMultiTouch) {
                                val change = activePointers.first()
                                val delta = change.position - change.previousPosition
                                totalDx += delta.x
                                totalDy += delta.y
                                if (abs(totalDx) > 18f || abs(totalDy) > 18f) {
                                    movedBeyondTap = true
                                }
                                if (!swipedLook && abs(totalDx) > abs(totalDy) * 1.2f) {
                                    val nextLook = LookNavigationMath.resolveSwipe(
                                        current = latestLook,
                                        totalDragX = totalDx,
                                    )
                                    if (nextLook != null) {
                                        swipedLook = true
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        viewModel.onSelectLook(nextLook)
                                        change.consume()
                                    }
                                }
                            }
                        }

                        if (!movedBeyondTap && !usedMultiTouch && viewfinderSize.width > 0 && viewfinderSize.height > 0) {
                            val nx = downPos.x / viewfinderSize.width.toFloat()
                            val ny = downPos.y / viewfinderSize.height.toFloat()
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            cameraController.tapToFocusAndMeter(nx, ny)
                            viewModel.onFocusTapped(nx, ny)
                        }
                    } finally {
                        isViewfinderGesturing = false
                    }
                }
            },
    ) {
        // Real-time OpenGL ES 3.0 live viewfinder sharing exact ClickPro color math.
        DaylightGlViewfinder(
            onRendererReady = { renderer, viewRef ->
                glRenderer = renderer
                glSurfaceView = viewRef
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Whisper-quiet live guidance: magnetic level line, Looking Room ring, <=2-word cue.
        GuidanceOverlay(
            guidance = guidanceOutput,
            suppressCueForError = uiState.errorMessageRes != null || uiState.statusMessageRes != null || zoomPillVisible,
            modifier = Modifier.fillMaxSize(),
        )

        // Razor-clean warm-gold Tap-to-Focus reticle (locks smoothly and dissolves after 900ms).
        uiState.focusReticle?.let { reticle ->
            FocusReticleOverlay(
                reticle = reticle,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Subtle shutter curtain pulse.
        if (flashAlpha.value > 0.001f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DaylightPalette.PureBlack.copy(alpha = flashAlpha.value)),
            )
        }

        // Top-left minimal Flash bolt toggle (balanced opposite top-right Auto/Photos pill).
        if (uiState.hasFlashUnit) {
            FlashToggleButton(
                mode = uiState.flashOption,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    viewModel.onCycleFlash()
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(top = 14.dp, start = 18.dp),
            )
        }

        // Top-center whisper-quiet 57 Rules | AI toggle pill (yields cleanly while pinching zoom).
        AnimatedVisibility(
            visible = !zoomPillVisible,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 14.dp),
        ) {
            ProcessingModeTogglePill(
                mode = uiState.processingMode,
                hasApiKey = uiState.hasGeminiApiKey,
                onSelectMode = viewModel::onSelectProcessingMode,
                onConfigureAi = viewModel::onOpenAiSetup,
            )
        }

        // Top-right ultra-minimal floating workflow pill: Auto vs Photos auto-handoff.
        WorkflowModePill(
            workflow = uiState.captureWorkflow,
            onToggle = {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                viewModel.onToggleCaptureWorkflow()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 16.dp, end = 18.dp),
        )

        // Silent unitless Brilliance hairline along right edge (auto-fades after 1.5 s idle).
        BrillianceControl(
            value = uiState.brilliance,
            onValueChange = viewModel::onBrillianceChanged,
            onReset = viewModel::onBrillianceReset,
            onInteractingChanged = { dragging -> isBrillianceDragging = dragging },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = DaylightLayoutSpec.BRILLIANCE_END_PADDING_DP.dp),
        )

        // Smoked-glass zoom ratio badge shown ONLY while pinching (auto-fades 1.5s after release).
        AnimatedVisibility(
            visible = zoomPillVisible,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(260)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 18.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.RichGlassScrim)
                    .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "%.1f×", uiState.zoomRatio),
                    style = MaterialTheme.typography.labelSmall,
                    color = DaylightPalette.WarmGold,
                )
            }
        }

        // Gentle error or status capsule only when relevant.
        val bannerText = when {
            uiState.errorMessageRes != null -> stringResource(uiState.errorMessageRes!!)
            !uiState.statusMessageText.isNullOrBlank() -> uiState.statusMessageText
            uiState.statusMessageRes != null -> stringResource(uiState.statusMessageRes!!)
            else -> null
        }
        AnimatedVisibility(
            visible = bannerText != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 24.dp, end = 24.dp),
        ) {
            bannerText?.let { msg ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.ScrimDark)
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                }
            }
        }

        // Bottom minimalist chrome: ultra-slim 3-Look strip + Last-Photo | Shutter | Flip dock.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = DaylightLayoutSpec.DOCK_BOTTOM_PADDING_DP.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LookStrip(
                selectedLook = uiState.selectedLook,
                onSelectLook = viewModel::onSelectLook,
            )

            Spacer(modifier = Modifier.height(DaylightLayoutSpec.LOOK_BAR_BOTTOM_GAP_DP.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DaylightLayoutSpec.DOCK_HORIZONTAL_PADDING_DP.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LastPhotoThumbnail(
                    thumbnail = uiState.lastThumbnail,
                    isProcessing = uiState.pendingCaptures > 0 || uiState.isImportingPhoto,
                    onOpenReview = viewModel::onOpenReview,
                    onPickExternalPhoto = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onPickExternalPhoto()
                    },
                )

                TactileShutterButton(
                    onPressChanged = { pressed -> isShutterPressed = pressed },
                    onCapture = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        viewModel.onShutterPressed { cameraController.captureJpeg() }
                    },
                )

                if (uiState.canSwitchCamera) {
                    CameraFlipButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            viewModel.onFlipCamera()
                        },
                    )
                } else {
                    Spacer(modifier = Modifier.size(DaylightLayoutSpec.FLIP_BUTTON_DP.dp))
                }
            }
        }
    }
}

@Composable
private fun FlashToggleButton(
    mode: FlashOption,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cd = when (mode) {
        FlashOption.OFF -> stringResource(R.string.cd_flash_off)
        FlashOption.AUTO -> stringResource(R.string.cd_flash_auto)
        FlashOption.ON -> stringResource(R.string.cd_flash_on)
    }

    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(DaylightPalette.RichGlassScrim)
            .border(
                width = 1.dp,
                color = if (mode == FlashOption.ON) DaylightPalette.WarmGoldSoft else DaylightPalette.HairlineWhite,
                shape = CircleShape,
            )
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FlashBoltGlyph(mode = mode, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun FocusReticleOverlay(
    reticle: FocusReticleState,
    modifier: Modifier = Modifier,
) {
    val scale = remember(reticle.token) { Animatable(1.32f) }
    val alpha = remember(reticle.token) { Animatable(0.95f) }

    LaunchedEffect(reticle.token) {
        scale.animateTo(
            targetValue = 1.0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        )
        delay(520L)
        alpha.animateTo(0f, animationSpec = tween(durationMillis = 240))
    }

    Canvas(modifier = modifier) {
        val cx = reticle.normalizedX * size.width
        val cy = reticle.normalizedY * size.height
        val baseRadius = 28.dp.toPx() * scale.value
        val color = DaylightPalette.WarmGold.copy(alpha = alpha.value)

        drawCircle(
            color = color,
            radius = baseRadius,
            center = Offset(cx, cy),
            style = Stroke(width = 1.5.dp.toPx()),
        )
        val tick = 5.dp.toPx()
        drawLine(color, Offset(cx - baseRadius, cy), Offset(cx - baseRadius + tick, cy), 1.5.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(cx + baseRadius - tick, cy), Offset(cx + baseRadius, cy), 1.5.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(cx, cy - baseRadius), Offset(cx, cy - baseRadius + tick), 1.5.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(cx, cy + baseRadius - tick), Offset(cx, cy + baseRadius), 1.5.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun TactileShutterButton(
    onPressChanged: (Boolean) -> Unit,
    onCapture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pressed by remember { mutableStateOf(false) }
    var ringPulseToken by remember { mutableStateOf(0) }

    val innerScale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = if (pressed) {
            tween(durationMillis = 40)
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            )
        },
        label = "shutterInnerScale",
    )

    val ringScale = remember { Animatable(1f) }
    LaunchedEffect(ringPulseToken) {
        if (ringPulseToken > 0) {
            ringScale.snapTo(1.06f)
            ringScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    val cd = stringResource(R.string.cd_shutter)
    Box(
        modifier = modifier
            .size(DaylightLayoutSpec.SHUTTER_TOUCH_DP.dp)
            .semantics {
                contentDescription = cd
            }
            .pointerInput(onCapture) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onPressChanged(true)
                        val released = tryAwaitRelease()
                        pressed = false
                        onPressChanged(false)
                        if (released) {
                            ringPulseToken++
                            onCapture()
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(DaylightLayoutSpec.SHUTTER_RING_DP.dp)
                .scale(ringScale.value)
                .border(
                    width = DaylightLayoutSpec.SHUTTER_RING_STROKE_DP.dp,
                    color = DaylightPalette.PureWhite,
                    shape = CircleShape,
                ),
        )
        Box(
            modifier = Modifier
                .size(DaylightLayoutSpec.SHUTTER_DISC_DP.dp)
                .scale(innerScale)
                .clip(CircleShape)
                .background(DaylightPalette.PureWhite),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LastPhotoThumbnail(
    thumbnail: Bitmap?,
    isProcessing: Boolean,
    onOpenReview: () -> Unit,
    onPickExternalPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reviewCd = stringResource(R.string.cd_last_photo)
    val importCd = stringResource(R.string.cd_import_photo)
    val hasPhoto = thumbnail != null && !thumbnail.isRecycled
    val infiniteTransition = rememberInfiniteTransition(label = "processingRing")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "processingSpin",
    )

    val shape = RoundedCornerShape(DaylightLayoutSpec.THUMBNAIL_RADIUS_DP.dp)
    Box(
        modifier = modifier
            .size(DaylightLayoutSpec.THUMBNAIL_DP.dp)
            .clip(shape)
            .background(DaylightPalette.DarkroomElevated)
            .border(1.dp, DaylightPalette.HairlineWhite, shape)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (hasPhoto) reviewCd else importCd,
                onLongClickLabel = importCd,
                onClick = {
                    if (hasPhoto) onOpenReview() else onPickExternalPhoto()
                },
                onLongClick = onPickExternalPhoto,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = thumbnail,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "thumbnailCrossfade",
        ) { bmp ->
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = reviewCd,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    ImportPhotoGlyph(
                        tint = DaylightPalette.SoftWhite,
                        accent = DaylightPalette.WarmGold,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        if (isProcessing) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                drawArc(
                    color = DaylightPalette.WarmGold,
                    startAngle = spinAngle,
                    sweepAngle = 95f,
                    useCenter = false,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
    }
}

@Composable
private fun CameraFlipButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var targetRotation by remember { mutableFloatStateOf(0f) }
    val animatedRotation by animateFloatAsState(
        targetValue = targetRotation,
        animationSpec = tween(durationMillis = 280),
        label = "flipRotation",
    )
    val cd = stringResource(R.string.cd_flip_camera)

    Box(
        modifier = modifier
            .size(DaylightLayoutSpec.FLIP_BUTTON_DP.dp)
            .clip(CircleShape)
            .background(DaylightPalette.ScrimDark)
            .border(1.dp, DaylightPalette.HairlineWhite, CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = cd,
                onClick = {
                    targetRotation += 180f
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        FlipCameraGlyph(
            modifier = Modifier
                .size(22.dp)
                .rotate(animatedRotation),
        )
    }
}

@Composable
private fun WorkflowModePill(
    workflow: CaptureWorkflow,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPhotosMode = workflow == CaptureWorkflow.GOOGLE_PHOTOS_EDIT
    val cd = stringResource(R.string.cd_workflow_toggle)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(DaylightPalette.RichGlassScrim)
            .border(
                width = 1.dp,
                color = if (isPhotosMode) DaylightPalette.WarmGoldSoft else DaylightPalette.HairlineWhite,
                shape = RoundedCornerShape(999.dp),
            )
            .clickable(role = Role.Switch, onClickLabel = cd, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isPhotosMode) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(DaylightPalette.WarmGold),
            )
        }
        Text(
            text = stringResource(if (isPhotosMode) R.string.workflow_photos else R.string.workflow_auto),
            style = MaterialTheme.typography.labelSmall,
            color = if (isPhotosMode) DaylightPalette.PureWhite else DaylightPalette.SoftWhite,
        )
    }
}
