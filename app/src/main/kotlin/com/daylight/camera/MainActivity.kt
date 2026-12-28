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
import com.daylight.camera.ui.CameraScreen
import com.daylight.camera.ui.CameraViewModel
import com.daylight.camera.ui.PermissionScreen
import com.daylight.camera.ui.ReviewScreen
import com.daylight.camera.ui.theme.DaylightTheme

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
                        BackHandler(enabled = showReview) {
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
                                    onSaveAdjustments = { delta, onSaved ->
                                        cameraViewModel.onSaveAdjustedPhoto(delta, onSaved)
                                    },
                                    onBack = cameraViewModel::onCloseReview,
                                    onDelete = cameraViewModel::onDeleteLastPhoto,
                                )
                            }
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
