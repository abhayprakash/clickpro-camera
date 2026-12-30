package com.daylight.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylight.camera.photos.ExternalPhotoIntentParser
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
    private val pendingSharedPhotoUri = mutableStateOf<Uri?>(null)
    private val volumeShutterToken = mutableLongStateOf(0L)
    private var launchedWithExternalPhotoIntent: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        if (savedInstanceState == null) {
            ExternalPhotoIntentParser.extractImageUri(intent, contentResolver)?.let { uri ->
                launchedWithExternalPhotoIntent = true
                pendingSharedPhotoUri.value = uri
            }
        }

        setContent {
            DaylightTheme {
                val lifecycleOwner = LocalLifecycleOwner.current
                val uiState by cameraViewModel.uiState.collectAsStateWithLifecycle()
                val sharedUri by pendingSharedPhotoUri
                val volToken by volumeShutterToken

                var hasCameraPermission by rememberSaveable {
                    mutableStateOf(isCameraPermissionGranted())
                }
                var hasRequestedOnce by rememberSaveable { mutableStateOf(false) }
                var permanentlyDenied by rememberSaveable { mutableStateOf(false) }

                val photoPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia(),
                ) { pickedUri ->
                    if (pickedUri != null) {
                        cameraViewModel.onImportExternalPhoto(pickedUri)
                    }
                }
                val launchPhotoPicker: () -> Unit = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                }

                // Consume external Share / Edit photo intents cleanly.
                LaunchedEffect(sharedUri) {
                    val uri = sharedUri ?: return@LaunchedEffect
                    pendingSharedPhotoUri.value = null
                    cameraViewModel.onImportExternalPhoto(uri)
                }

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

                // Cold-start Share/Edit NEVER triggers Camera permission over the imported photo!
                LaunchedEffect(Unit) {
                    if (!hasCameraPermission && !hasRequestedOnce && !launchedWithExternalPhotoIntent) {
                        hasRequestedOnce = true
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                }

                val reviewUri = uiState.lastPhotoUri
                val showReview = uiState.isReviewOpen && reviewUri != null

                BackHandler(enabled = uiState.isAiSetupOpen) {
                    cameraViewModel.onCloseAiSetup()
                }
                BackHandler(enabled = showReview && !uiState.isAiSetupOpen) {
                    cameraViewModel.onCloseReview()
                }

                val permissionBannerText = when {
                    uiState.errorMessageRes != null -> stringResource(uiState.errorMessageRes!!)
                    !uiState.statusMessageText.isNullOrBlank() -> uiState.statusMessageText
                    uiState.statusMessageRes != null -> stringResource(uiState.statusMessageRes!!)
                    else -> null
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (hasCameraPermission) {
                        CameraScreen(
                            viewModel = cameraViewModel,
                            onPickExternalPhoto = launchPhotoPicker,
                            volumeShutterToken = volToken,
                        )
                    } else {
                        PermissionScreen(
                            permanentlyDenied = permanentlyDenied,
                            onRequestPermission = {
                                permissionLauncher.launch(Manifest.permission.CAMERA)
                            },
                            onOpenSettings = {
                                val settingsIntent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null),
                                )
                                startActivity(settingsIntent)
                            },
                            onPickExternalPhoto = launchPhotoPicker,
                            bannerText = permissionBannerText,
                            onDismissBanner = {
                                cameraViewModel.onDismissError()
                                cameraViewModel.onDismissStatusMessage()
                            },
                        )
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
                                photoRevision = uiState.photoRevision,
                                recentShots = uiState.recentShots,
                                selectedShotId = uiState.selectedShotId,
                                isSavingOriginal = uiState.isSavingOriginal,
                                pendingDeleteShot = uiState.pendingDeleteShot,
                                processingMode = uiState.processingMode,
                                hasApiKey = uiState.hasGeminiApiKey,
                                disabledRules57 = uiState.disabledRules57,
                                aiStrength = uiState.aiStrength,
                                isReprocessing = uiState.isReprocessing,
                                reprocessingMessageRes = uiState.reprocessingMessageRes,
                                isImportingPhoto = uiState.isImportingPhoto,
                                statusMessageRes = uiState.statusMessageRes,
                                statusMessageText = uiState.statusMessageText,
                                errorMessageRes = uiState.errorMessageRes,
                                onDismissBanner = {
                                    cameraViewModel.onDismissStatusMessage()
                                    cameraViewModel.onDismissError()
                                },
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
                                onPickExternalPhoto = launchPhotoPicker,
                                onSelectRecentShot = cameraViewModel::onSelectRecentShot,
                                onSaveOriginal = cameraViewModel::onSaveOriginalToGallery,
                                onUndoDelete = cameraViewModel::onUndoDelete,
                                onSaveAdjustments = { delta, onSaved ->
                                    cameraViewModel.onSaveAdjustedPhoto(delta, onSaved)
                                },
                                onBack = cameraViewModel::onCloseReview,
                                onDelete = cameraViewModel::onDeleteLastPhoto,
                            )
                        }
                    }

                    // Calm smoked-glass indicator while opening & enhancing an external photo from viewfinder/intent.
                    AnimatedVisibility(
                        visible = uiState.isImportingPhoto && !showReview,
                        enter = fadeIn(tween(160)),
                        exit = fadeOut(tween(180)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 64.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(DaylightPalette.RichGlassScrim)
                                .border(1.dp, DaylightPalette.WarmGoldSoft, RoundedCornerShape(999.dp))
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.review_importing_photo),
                                style = MaterialTheme.typography.labelLarge,
                                color = DaylightPalette.SoftWhite,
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
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.cd_close)) {
                                    cameraViewModel.onCloseAiSetup()
                                },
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
                            onTryOfflinePreview = if (showReview) {
                                {
                                    cameraViewModel.onCloseAiSetup()
                                    cameraViewModel.onReprocessLastPhoto(
                                        targetMode = ProcessingMode.AI_DARKROOM,
                                        allowOfflinePreview = true,
                                    )
                                }
                            } else {
                                null
                            },
                            onDismiss = cameraViewModel::onCloseAiSetup,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ExternalPhotoIntentParser.extractImageUri(intent, contentResolver)?.let { uri ->
            launchedWithExternalPhotoIntent = true
            pendingSharedPhotoUri.value = uri
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val st = cameraViewModel.uiState.value
            if (isCameraPermissionGranted() && !st.isReviewOpen && !st.isAiSetupOpen) {
                volumeShutterToken.longValue = System.nanoTime()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun isCameraPermissionGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
