package com.daylight.camera.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaActionSound
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.Color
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.daylight.camera.gl.DaylightGlRenderer
import com.daylight.camera.gl.DaylightGlViewfinder
import com.daylight.camera.guidance.GuidanceEngine
import com.daylight.camera.guidance.GuidanceInput
import com.daylight.camera.guidance.GuidanceOutput
import com.daylight.camera.guidance.HorizonSensorTracker
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.colorengine.Look
import com.daylight.colorengine.PreviewAnalysis
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

/**
 * Pure darkroom, 100% offline True Color viewfinder:
 * - Zero AI toggles, zero workflow switches, zero settings gears, zero Material 3 chrome.
 * - Real-time 60 fps OpenGL ES 3.0 shader parity + whisper-quiet guidance (incl. Looking Room).
 * - Top-left minimal 48dp Flash toggle, Tap-to-Focus with dark-haloed warm-gold reticle,
 *   Pinch-to-Zoom + 1×/2× quick chips, silent Brilliance edge rail, slim 3-Look bar, and
 *   accessible bottom dock (Last Photo + visible Import button | Tactile Shutter | Flip).
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    onPickExternalPhoto: () -> Unit = {},
    volumeShutterToken: Long = 0L,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val latestConfig by rememberUpdatedState(uiState.toEngineConfig())
    val latestLook by rememberUpdatedState(uiState.selectedLook)
    val latestZoom by rememberUpdatedState(uiState.zoomRatio)
    val latestMinZoom by rememberUpdatedState(uiState.minZoomRatio)
    val latestMaxZoom by rememberUpdatedState(uiState.maxZoomRatio)
    val latestIsRecording by rememberUpdatedState(uiState.isRecordingVideo)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val density = LocalDensity.current
    val touchSlopPx = LocalViewConfiguration.current.touchSlop
    val lookSwipeThresholdPx = with(density) { 42.dp.toPx() }

    val cameraController = remember(context) { CameraController(context.applicationContext) }
    val sensorTracker = remember(context) { HorizonSensorTracker(context.applicationContext) }
    val guidanceEngine = remember { GuidanceEngine() }
    val shutterSound = remember {
        runCatching { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }.getOrNull()
    }
    DisposableEffect(shutterSound) {
        onDispose { runCatching { shutterSound?.release() } }
    }

    val orientation by sensorTracker.reading.collectAsStateWithLifecycle()
    var latestAnalysis by remember { mutableStateOf<PreviewAnalysis?>(null) }
    var guidanceOutput by remember { mutableStateOf(GuidanceOutput()) }
    var isShutterPressed by remember { mutableStateOf(false) }
    var isBrillianceDragging by remember { mutableStateOf(false) }
    var isViewfinderGesturing by remember { mutableStateOf(false) }

    var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
    var zoomPillVisible by remember { mutableStateOf(false) }
    var zoomPillToken by remember { mutableLongStateOf(0L) }
    var isLookPickerOpen by remember { mutableStateOf(false) }

    var glRenderer by remember { mutableStateOf<DaylightGlRenderer?>(null) }
    var glSurfaceView by remember { mutableStateOf<GLSurfaceView?>(null) }
    val videoEffect = remember { com.daylight.camera.gl.DaylightVideoEffect(com.daylight.camera.gl.UniformSmoother()) }
    DisposableEffect(videoEffect) {
        onDispose { videoEffect.release() }
    }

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
                videoEffect.updateTargetUniforms(analysis.uniforms)
                videoEffect.updateSkinField(
                    bytes = analysis.skinField,
                    width = analysis.skinFieldWidth,
                    height = analysis.skinFieldHeight,
                )
            },
        )
    }

    // Pause background camera analysis & GL rendering cleanly while Review is open.
    LaunchedEffect(uiState.isReviewOpen, glSurfaceView) {
        previewAnalyzer.paused = uiState.isReviewOpen
        if (uiState.isReviewOpen) {
            glSurfaceView?.onPause()
        } else {
            glSurfaceView?.onResume()
            previewAnalyzer.requestImmediateNextFrame()
        }
    }

    // Request optional microphone permission once when entering Video mode (records silently if denied).
    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* If denied, CameraController gracefully records silent video */ }

    val triggerPrimaryCapture: () -> Unit = {
        isLookPickerOpen = false
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (uiState.captureMode == CaptureMode.VIDEO) {
            if (uiState.isRecordingVideo) {
                runCatching { shutterSound?.play(MediaActionSound.STOP_VIDEO_RECORDING) }
                cameraController.stopVideoRecording()
            } else {
                runCatching { shutterSound?.play(MediaActionSound.START_VIDEO_RECORDING) }
                cameraController.startVideoRecording(
                    onStarted = { viewModel.onVideoRecordingStarted() },
                    onDurationSeconds = { secs -> viewModel.onVideoDurationTick(secs) },
                    onFinalized = { res -> viewModel.onVideoRecordingFinalized(res) },
                )
            }
        } else {
            runCatching { shutterSound?.play(MediaActionSound.SHUTTER_CLICK) }
            viewModel.onShutterPressed { cameraController.captureJpeg() }
        }
    }

    // Hardware Volume Up / Volume Down shutter & video record trigger.
    LaunchedEffect(volumeShutterToken) {
        if (volumeShutterToken > 0L && !uiState.isReviewOpen) {
            triggerPrimaryCapture()
        }
    }

    LaunchedEffect(uiState.selectedLook) {
        previewAnalyzer.requestImmediateNextFrame()
    }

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
                    cameraController.stopVideoRecording()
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

    LaunchedEffect(glRenderer, glSurfaceView, uiState.lensFacing, uiState.captureMode, lifecycleOwner) {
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
                captureMode = uiState.captureMode,
                videoEffect = videoEffect.cameraEffect,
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
        videoEffect.updateBrillianceImmediate(uiState.brilliance)
        cameraController.applyBrillianceExposureHint(uiState.brilliance)
    }

    LaunchedEffect(uiState.focusReticle?.token) {
        if (uiState.focusReticle != null) {
            delay(900L)
            viewModel.onClearFocusReticle()
        }
    }

    LaunchedEffect(zoomPillToken) {
        if (zoomPillToken > 0L) {
            zoomPillVisible = true
            delay(1500L)
            zoomPillVisible = false
        }
    }

    // Drive Whisper-Quiet Guidance loop (~20 Hz) ONLY while live viewfinder is visible.
    LaunchedEffect(guidanceEngine, uiState.isReviewOpen) {
        if (uiState.isReviewOpen) return@LaunchedEffect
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

    // Keep error banners readable for >= 6 s (or tap to dismiss); status banners 3 s.
    LaunchedEffect(uiState.errorMessageRes) {
        if (uiState.errorMessageRes != null) {
            delay(6500L)
            viewModel.onDismissError()
        }
    }
    LaunchedEffect(uiState.statusMessageRes, uiState.statusMessageText) {
        if (uiState.statusMessageRes != null || !uiState.statusMessageText.isNullOrBlank()) {
            delay(3200L)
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DaylightPalette.PureBlack)
            .onSizeChanged { viewfinderSize = it }
            .pointerInput(touchSlopPx, lookSwipeThresholdPx) {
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
                                if (abs(totalDx) > touchSlopPx || abs(totalDy) > touchSlopPx) {
                                    movedBeyondTap = true
                                }
                                if (!latestIsRecording && !swipedLook && abs(totalDx) > abs(totalDy) * 1.2f) {
                                    val nextLook = LookNavigationMath.resolveSwipe(
                                        current = latestLook,
                                        totalDragX = totalDx,
                                        thresholdPx = lookSwipeThresholdPx,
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
                            if (isLookPickerOpen) {
                                isLookPickerOpen = false
                            } else {
                                val nx = downPos.x / viewfinderSize.width.toFloat()
                                val ny = downPos.y / viewfinderSize.height.toFloat()
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                cameraController.tapToFocusAndMeter(nx, ny)
                                viewModel.onFocusTapped(nx, ny)
                            }
                        }
                    } finally {
                        isViewfinderGesturing = false
                    }
                }
            },
    ) {
        DaylightGlViewfinder(
            onRendererReady = { renderer, viewRef ->
                glRenderer = renderer
                glSurfaceView = viewRef
            },
            modifier = Modifier.fillMaxSize(),
        )

        GuidanceOverlay(
            guidance = guidanceOutput,
            suppressCueForError = uiState.errorMessageRes != null ||
                uiState.statusMessageRes != null ||
                !uiState.statusMessageText.isNullOrBlank() ||
                zoomPillVisible ||
                isLookPickerOpen,
            modifier = Modifier.fillMaxSize(),
        )

        uiState.focusReticle?.let { reticle ->
            FocusReticleOverlay(
                reticle = reticle,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (flashAlpha.value > 0.001f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DaylightPalette.PureBlack.copy(alpha = flashAlpha.value)),
            )
        }

        // Top-left minimal 48dp Flash toggle.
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
                    .padding(top = 12.dp, start = 11.dp),
            )
        }

        // Top-right text-only Import pill (same home on both CameraScreen and ReviewScreen).
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 12.dp, end = 16.dp)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.cd_add_photo)) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onPickExternalPhoto()
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.RichGlassScrim)
                    .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.review_top_import),
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.PureWhite,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }

        BrillianceControl(
            value = uiState.brilliance,
            onValueChange = viewModel::onBrillianceChanged,
            onReset = viewModel::onBrillianceReset,
            onInteractingChanged = { dragging -> isBrillianceDragging = dragging },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = DaylightLayoutSpec.BRILLIANCE_END_PADDING_DP.dp),
        )

        // Top-center slot: red recording timer while recording, zoom readout while pinching,
        // else a quiet LookChip matching Flash & Import height (expands LookStrip on tap).
        val bannerText = when {
            uiState.errorMessageRes != null -> stringResource(uiState.errorMessageRes!!)
            !uiState.statusMessageText.isNullOrBlank() -> uiState.statusMessageText
            uiState.statusMessageRes != null -> stringResource(uiState.statusMessageRes!!)
            else -> null
        }

        LaunchedEffect(uiState.isRecordingVideo, uiState.isReviewOpen, zoomPillVisible) {
            if (uiState.isRecordingVideo || uiState.isReviewOpen || zoomPillVisible) {
                isLookPickerOpen = false
            }
        }

        AnimatedVisibility(
            visible = !uiState.isRecordingVideo && !zoomPillVisible,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 84.dp, end = 84.dp),
        ) {
            LookChip(
                selectedLook = uiState.selectedLook,
                expanded = isLookPickerOpen,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (!isLookPickerOpen && bannerText != null) {
                        viewModel.onDismissStatusMessage()
                        viewModel.onDismissError()
                    }
                    isLookPickerOpen = !isLookPickerOpen
                },
            )
        }

        // Expandable 3-Look bar shown strictly on demand below the top bar.
        AnimatedVisibility(
            visible = isLookPickerOpen && !uiState.isRecordingVideo && !zoomPillVisible,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp),
        ) {
            LookStrip(
                selectedLook = uiState.selectedLook,
                onSelectLook = { look ->
                    viewModel.onSelectLook(look)
                    isLookPickerOpen = false
                },
            )
        }

        // Live recording elapsed timer pill (48dp wrapper matches Flash/LookChip/Import center).
        AnimatedVisibility(
            visible = uiState.isRecordingVideo,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp),
        ) {
            val mins = uiState.recordingDurationSeconds / 60L
            val secs = uiState.recordingDurationSeconds % 60L
            Box(
                modifier = Modifier.heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.RichGlassScrim)
                        .border(1.dp, Color(0xFFFF3B30).copy(alpha = 0.7f), RoundedCornerShape(999.dp))
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFF3B30)),
                    )
                    Text(
                        text = String.format(Locale.US, "%02d:%02d", mins, secs),
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.PureWhite,
                    )
                }
            }
        }

        // Smoked-glass zoom readout shown ONLY while pinching (48dp wrapper prevents 5dp jump).
        AnimatedVisibility(
            visible = zoomPillVisible && !uiState.isRecordingVideo,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(260)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp),
        ) {
            Box(
                modifier = Modifier.heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.RichGlassScrim)
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1f×", uiState.zoomRatio),
                        style = MaterialTheme.typography.labelSmall,
                        color = DaylightPalette.WarmGold,
                    )
                }
            }
        }

        // Gentle error/status capsule with TalkBack liveRegion and tap-to-dismiss.
        AnimatedVisibility(
            visible = bannerText != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp, start = 24.dp, end = 24.dp),
        ) {
            bannerText?.let { msg ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DaylightPalette.RichGlassScrim)
                        .border(1.dp, DaylightPalette.HairlineWhite, RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) {
                            viewModel.onDismissError()
                            viewModel.onDismissStatusMessage()
                        }
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelLarge,
                        color = DaylightPalette.SoftWhite,
                    )
                }
            }
        }

        // Bottom minimalist chrome (zero stacked pill bars):
        // Optional floating 1× / 2× circles + Thumbnail | Shutter | Flip + quiet text-only PHOTO / VIDEO strip.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = DaylightLayoutSpec.DOCK_BOTTOM_PADDING_DP.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (uiState.maxZoomRatio >= 2f) {
                QuickZoomDots(
                    currentZoom = uiState.zoomRatio,
                    onSelectZoom = { target ->
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        val applied = cameraController.setZoomRatio(target)
                        viewModel.onZoomRatioChanged(applied)
                        zoomPillToken = System.nanoTime()
                    },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DaylightLayoutSpec.DOCK_HORIZONTAL_PADDING_DP.dp),
            ) {
                val lastThumb = uiState.lastThumbnail
                val isProcessingShot = uiState.pendingCaptures > 0 || uiState.isImportingPhoto
                val hasValidThumb = lastThumb != null && !lastThumb.isRecycled
                if (!uiState.isRecordingVideo && (hasValidThumb || isProcessingShot)) {
                    LastPhotoThumbnail(
                        thumbnail = if (hasValidThumb) lastThumb else null,
                        isProcessing = isProcessingShot,
                        onOpenReview = viewModel::onOpenReview,
                        onPickExternalPhoto = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onPickExternalPhoto()
                        },
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                } else {
                    Spacer(
                        modifier = Modifier
                            .size(DaylightLayoutSpec.THUMBNAIL_DP.dp)
                            .align(Alignment.CenterStart),
                    )
                }

                TactileShutterButton(
                    captureMode = uiState.captureMode,
                    isRecording = uiState.isRecordingVideo,
                    onPressChanged = { pressed -> isShutterPressed = pressed },
                    onCapture = {
                        isLookPickerOpen = false
                        triggerPrimaryCapture()
                    },
                    modifier = Modifier.align(Alignment.Center),
                )

                if (uiState.canSwitchCamera && !uiState.isRecordingVideo) {
                    CameraFlipButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            viewModel.onFlipCamera()
                        },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                } else {
                    Spacer(
                        modifier = Modifier
                            .size(DaylightLayoutSpec.FLIP_BUTTON_DP.dp)
                            .align(Alignment.CenterEnd),
                    )
                }
            }

            AnimatedVisibility(
                visible = !uiState.isRecordingVideo,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(120)),
            ) {
                CaptureModeTextStrip(
                    mode = uiState.captureMode,
                    onSelectMode = { nextMode ->
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        isLookPickerOpen = false
                        if (nextMode == CaptureMode.VIDEO) {
                            val hasAudio = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!hasAudio) {
                                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        viewModel.onSelectCaptureMode(nextMode)
                    },
                )
            }
        }
    }
}

@Composable
private fun LookChip(
    selectedLook: Look,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(
        when (selectedLook) {
            Look.TRUE_BRIGHT -> R.string.look_true_bright
            Look.GOLDEN -> R.string.look_golden
            Look.CRISP -> R.string.look_crisp
        },
    )
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics {
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 38.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(DaylightPalette.RichGlassScrim)
                .border(
                    width = 1.dp,
                    color = if (expanded) DaylightPalette.WarmGoldSoft else DaylightPalette.HairlineWhite,
                    shape = RoundedCornerShape(999.dp),
                )
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(DaylightPalette.WarmGold),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = DaylightPalette.PureWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp),
            )
            Text(
                text = if (expanded) "▴" else "▾",
                style = MaterialTheme.typography.labelSmall,
                color = DaylightPalette.LookUnselectedWhite,
            )
        }
    }
}

@Composable
private fun QuickZoomDots(
    currentZoom: Float,
    onSelectZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val zoomCd = stringResource(R.string.cd_zoom_preset)
    val presets = listOf(1f to "1×", 2f to "2×")
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        presets.forEach { (ratio, label) ->
            val selected = abs(currentZoom - ratio) < 0.25f
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "$zoomCd $label") {
                        onSelectZoom(ratio)
                    }
                    .semantics {
                        contentDescription = "$zoomCd $label"
                        this.selected = selected
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(DaylightLayoutSpec.ZOOM_DOT_DP.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) DaylightPalette.RichGlassScrim
                            else DaylightPalette.PureBlack.copy(alpha = 0.36f),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (selected) DaylightPalette.WarmGold else DaylightPalette.LookUnselectedWhite,
                    )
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
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick)
            .semantics {
                contentDescription = cd
                stateDescription = cd
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(DaylightPalette.RichGlassScrim)
                .border(
                    width = 1.dp,
                    color = if (mode == FlashOption.ON) DaylightPalette.WarmGoldSoft else DaylightPalette.HairlineWhite,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            FlashBoltGlyph(mode = mode, modifier = Modifier.size(18.dp))
        }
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
        val halo = DaylightPalette.PureBlack.copy(alpha = alpha.value * 0.48f)
        val color = DaylightPalette.WarmGold.copy(alpha = alpha.value)
        val strokePx = 1.5.dp.toPx()
        val haloPx = strokePx + 2.dp.toPx()
        val tick = 5.dp.toPx()

        // Dark outer halo ensures gold reticle remains crisp over bright white skies.
        drawCircle(color = halo, radius = baseRadius, center = Offset(cx, cy), style = Stroke(width = haloPx))
        drawLine(halo, Offset(cx - baseRadius, cy), Offset(cx - baseRadius + tick, cy), haloPx, StrokeCap.Round)
        drawLine(halo, Offset(cx + baseRadius - tick, cy), Offset(cx + baseRadius, cy), haloPx, StrokeCap.Round)
        drawLine(halo, Offset(cx, cy - baseRadius), Offset(cx, cy - baseRadius + tick), haloPx, StrokeCap.Round)
        drawLine(halo, Offset(cx, cy + baseRadius - tick), Offset(cx, cy + baseRadius), haloPx, StrokeCap.Round)

        drawCircle(color = color, radius = baseRadius, center = Offset(cx, cy), style = Stroke(width = strokePx))
        drawLine(color, Offset(cx - baseRadius, cy), Offset(cx - baseRadius + tick, cy), strokePx, StrokeCap.Round)
        drawLine(color, Offset(cx + baseRadius - tick, cy), Offset(cx + baseRadius, cy), strokePx, StrokeCap.Round)
        drawLine(color, Offset(cx, cy - baseRadius), Offset(cx, cy - baseRadius + tick), strokePx, StrokeCap.Round)
        drawLine(color, Offset(cx, cy + baseRadius - tick), Offset(cx, cy + baseRadius), strokePx, StrokeCap.Round)
    }
}

@Composable
private fun CaptureModeTextStrip(
    mode: CaptureMode,
    onSelectMode: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.heightIn(min = DaylightLayoutSpec.MODE_STRIP_HEIGHT_DP.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val items = listOf(
            CaptureMode.PHOTO to stringResource(R.string.mode_photo),
            CaptureMode.VIDEO to stringResource(R.string.mode_video),
        )
        items.forEach { (itemMode, label) ->
            val selected = mode == itemMode
            Column(
                modifier = Modifier
                    .widthIn(min = 56.dp)
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onSelectMode(itemMode) },
                    )
                    .semantics {
                        contentDescription = label
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = label.uppercase(Locale.US),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (selected) DaylightPalette.WarmGold else DaylightPalette.LookUnselectedWhite,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Box(
                    modifier = Modifier
                        .size(3.dp)
                        .clip(CircleShape)
                        .background(if (selected) DaylightPalette.WarmGold else Color.Transparent),
                )
            }
        }
    }
}

@Composable
private fun TactileShutterButton(
    captureMode: CaptureMode = CaptureMode.PHOTO,
    isRecording: Boolean = false,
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

    val cd = stringResource(
        when {
            captureMode == CaptureMode.VIDEO && isRecording -> R.string.cd_stop_video
            captureMode == CaptureMode.VIDEO -> R.string.cd_record_video
            else -> R.string.cd_shutter
        },
    )
    val recordRed = Color(0xFFFF3B30)
    Box(
        modifier = modifier
            .size(DaylightLayoutSpec.SHUTTER_TOUCH_DP.dp)
            .semantics {
                contentDescription = cd
                role = Role.Button
                onClick(label = cd) {
                    ringPulseToken++
                    onCapture()
                    true
                }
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
        if (captureMode == CaptureMode.VIDEO && isRecording) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .scale(innerScale)
                    .clip(RoundedCornerShape(8.dp))
                    .background(recordRed),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(DaylightLayoutSpec.SHUTTER_DISC_DP.dp)
                    .scale(innerScale)
                    .clip(CircleShape)
                    .background(if (captureMode == CaptureMode.VIDEO) recordRed else DaylightPalette.PureWhite),
            )
        }
    }
}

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
            .clickable(
                role = Role.Button,
                onClickLabel = if (hasPhoto) reviewCd else importCd,
                onClick = {
                    if (hasPhoto) onOpenReview() else onPickExternalPhoto()
                },
            )
            .semantics {
                contentDescription = if (hasPhoto) reviewCd else importCd
            },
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
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // Quiet darkroom placeholder before the first photo; Import lives consistently at top-right.
                Box(modifier = Modifier.fillMaxSize())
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
            )
            .semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) {
        FlipCameraGlyph(
            modifier = Modifier
                .size(22.dp)
                .rotate(animatedRotation),
        )
    }
}
