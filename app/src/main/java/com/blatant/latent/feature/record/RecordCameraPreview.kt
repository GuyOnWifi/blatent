package com.blatant.latent.feature.record

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.blatant.latent.record.CameraRecorder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the screen settles before CameraX is allowed to bind its buffers. */
private const val PREVIEW_WARMUP_MS = 220L

/** A mutable holder that never takes part in snapshot observation. */
private class Ref<T>(var value: T)

/**
 * The live camera. CameraX itself lives in [CameraRecorder] so recording can
 * outlive this view; here we only lend it a surface while we're on screen.
 *
 * Binding is deferred by [PREVIEW_WARMUP_MS] after the screen's first frame.
 * CameraX allocates and starts filling buffers on bind, and doing that in the
 * same beat as the nav transition is what froze entering Record for ~370ms:
 * PerformTraversals stayed at 0.02ms while RenderThread waited 6-66ms on
 * SwapBuffers and 33ms on DequeueBuffer. The ink background and the controls
 * paint immediately; the preview fills in a moment later.
 */
@Composable
internal fun CameraPreview(modifier: Modifier = Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Plain holder, not snapshot state: touched only from the lifecycle callback.
    val pending = remember { Ref<Job?>(null) }
    val previewView = remember {
        PreviewView(context).apply {
            // The phone is the frame: fill the screen, cropping the overflow like
            // the iPhone does, instead of FIT_CENTER's letterbox. Aspect ratio is
            // preserved (no stretch) and the lens stays at its 1.0x zoom.
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // SurfaceView, not TextureView: the camera's buffers go straight to
            // the compositor instead of through HWUI every frame. On the entry
            // transition the TextureView path was the one stalling RenderThread
            // on SyncStart/SwapBuffers for 20-70ms per frame.
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }
    DisposableEffect(lifecycle, previewView) {
        val surface = previewView.surfaceProvider
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    pending.value?.cancel()
                    pending.value = scope.launch {
                        // one laid-out frame first, then a short settle
                        withFrameNanos { }
                        delay(PREVIEW_WARMUP_MS)
                        CameraRecorder.attachPreview(surface)
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    pending.value?.cancel()
                    pending.value = null
                    CameraRecorder.detachPreview(surface)
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            pending.value?.cancel()
            pending.value = null
            lifecycle.removeObserver(observer)
            CameraRecorder.detachPreview(surface)
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}
