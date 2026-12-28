package com.daylight.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import com.daylight.camera.ui.AiSetupSheet
import com.daylight.camera.ui.CameraScreen
import com.daylight.camera.ui.CameraViewModel
import com.daylight.camera.ui.PermissionScreen
import com.daylight.camera.ui.ReviewScreen
import com.daylight.camera.ui.theme.DaylightPalette
import com.daylight.camera.ui.theme.DaylightTheme
import com.daylight.colorengine.ProcessingMode

class MainActivity : ComponentActivity() {

    private val cameraViewModel: CameraViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        setContent {
            DaylightTheme {
                val lifecycleOwner = LocalLifecycleOwner.current
                val uiState by cameraViewModel.uiState.collectAsStateWithLifecycle()

                var hasCameraPermission by rememberSaveable {
                    mutableStateOf(isCameraPermissionGranted())
                }
                var hasRequestedOnce by rememberSaveable { mutableStateOf(false) }
                var permanentlyDenied by rememberSaveable { mutableStateOf(false) }

                // Re-check camera permission smoothly when returning from system Settings.
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            val granted = isCameraPermissionGranted()
                            hasCameraPermission = granted
                            if (granted) permanentlyDenied = false
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    hasCameraPermission = granted
                    hasRequestedOnce = true
                    permanentlyDenied = !granted && !ActivityCompat.shouldShowRequestPermissionRationale(
                        this@MainActivity,
                        Manifest.permission.CAMERA,
                    )
                }

                LaunchedEffect(Unit) {
                    if (!hasCameraPermission && !hasRequestedOnce) {
                        hasRequestedOnce = true
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                }

                if (hasCameraPermission) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        CameraScreen(viewModel = cameraViewModel)

                        val reviewUri = uiState.lastPhotoUri
                        val showReview = uiState.isReviewOpen && reviewUri != null
                        BackHandler(enabled = uiState.isAiSetupOpen) {
                            cameraViewModel.onCloseAiSetup()
                        }
                        BackHandler(enabled = showReview && !uiState.isAiSetupOpen) {
                            cameraViewModel.onCloseReview()
                        }

                        AnimatedVisibility(
                            visible = showReview,
                            enter = fadeIn(tween(180)),
                            exit = fadeOut(tween(160)),
                        ) {
                            if (reviewUri != null) {
                                ReviewScreen(
                                    photoUri = reviewUri,
                                    originalSidecarPath = uiState.lastOriginalSidecarPath,
                                    fallbackThumbnail = uiState.lastThumbnail,
                                    report = uiState.lastReport,
                                    autoControls = uiState.lastAutoControls,
                                    isSavingAdjustment = uiState.isSavingAdjustment,
                                    processingMode = uiState.processingMode,
                                    hasApiKey = uiState.hasGeminiApiKey,
                                    disabledRules57 = uiState.disabledRules57,
                                    aiStrength = uiState.aiStrength,
                                    isReprocessing = uiState.isReprocessing,
                                    onToggleRule57 = cameraViewModel::onToggleRule57,
                                    onAllRules57On = { cameraViewModel.onSetAllRules57(true) },
                                    onAiStrengthChange = cameraViewModel::onAiStrengthChanged,
                                    onSwitchProcessingMode = { nextMode, allowPreview ->
                                        cameraViewModel.onReprocessLastPhoto(
                                            targetMode = nextMode,
                                            allowOfflinePreview = allowPreview,
                                            forceRefreshAi = nextMode == ProcessingMode.AI_DARKROOM && !allowPreview && uiState.lastAiRecipe?.isPreviewFallback == true,
                                        )
                                    },
                                    onOpenAiSetup = cameraViewModel::onOpenAiSetup,
                                    onSaveAdjustments = { delta, onSaved ->
                                        cameraViewModel.onSaveAdjustedPhoto(delta, onSaved)
                                    },
                                    onBack = cameraViewModel::onCloseReview,
                                    onDelete = cameraViewModel::onDeleteLastPhoto,
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = uiState.isAiSetupOpen,
                            enter = fadeIn(tween(160)),
                            exit = fadeOut(tween(160)),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(DaylightPalette.PureBlack.copy(alpha = 0.62f))
                                    .clickable { cameraViewModel.onCloseAiSetup() },
                            )
                        }

                        AnimatedVisibility(
                            visible = uiState.isAiSetupOpen,
                            enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
                            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(150)),
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            AiSetupSheet(
                                currentApiKey = uiState.geminiApiKey,
                                currentModel = uiState.geminiModel,
                                onSave = cameraViewModel::onSaveAiSettings,
                                onClearKey = cameraViewModel::onClearAiKey,
                                onUseRulesOffline = {
                                    cameraViewModel.onSelectProcessingMode(ProcessingMode.RULES_57)
                                    cameraViewModel.onCloseAiSetup()
                                },
                                onDismiss = cameraViewModel::onCloseAiSetup,
                            )
                        }
                    }
                } else {
                    PermissionScreen(
                        permanentlyDenied = permanentlyDenied,
                        onRequestPermission = {
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onOpenSettings = {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null),
                            )
                            startActivity(intent)
                        },
                    )
                }
            }
        }
    }

    private fun isCameraPermissionGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
