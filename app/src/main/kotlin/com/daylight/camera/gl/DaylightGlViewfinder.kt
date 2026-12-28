package com.daylight.camera.gl

import android.opengl.GLSurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Lifecycle-safe Jetpack Compose host for the real-time OpenGL ES 3.0 Daylight viewfinder.
 * Manages `GLSurfaceView.onResume` / `onPause` and clean GL thread teardown on disposal.
 */
@Composable
fun DaylightGlViewfinder(
    onRendererReady: (DaylightGlRenderer, GLSurfaceView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var glSurfaceViewRef: GLSurfaceView? = remember { null }
    var rendererRef: DaylightGlRenderer? = remember { null }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glSurfaceViewRef?.onResume()
                Lifecycle.Event.ON_PAUSE -> glSurfaceViewRef?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            val glView = glSurfaceViewRef
            val renderer = rendererRef
            if (glView != null && renderer != null) {
                glView.queueEvent { renderer.releaseGlResources() }
                glView.onPause()
            }
        }
    }

    AndroidView(
        factory = { context ->
            lateinit var glView: GLSurfaceView
            val renderer = DaylightGlRenderer(
                requestRenderCallback = { glView.requestRender() },
            )
            glView = GLSurfaceView(context).apply {
                setEGLContextClientVersion(3)
                preserveEGLContextOnPause = true
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            }
            glSurfaceViewRef = glView
            rendererRef = renderer
            onRendererReady(renderer, glView)
            glView
        },
        modifier = modifier,
    )
}
