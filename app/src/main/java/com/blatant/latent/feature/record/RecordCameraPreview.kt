package com.blatant.latent.feature.record

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
internal fun CameraPreview(
    modifier: Modifier = Modifier,
    previewSuspended: Boolean = false,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Plain holders, not snapshot state: touched only from callbacks/effects.
    val pending = remember { Ref<Job?>(null) }
    val attached = remember { Ref(false) }
    val started = remember { Ref(false) }
    val suspended = remember { Ref(false) }
    val off = rememberUpdatedState(previewSuspended)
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
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val surface = remember(previewView) { previewView.surfaceProvider }

    fun cancelPending() {
        pending.value?.cancel()
        pending.value = null
    }

    fun attach(immediate: Boolean) {
        cancelPending()
        if (attached.value) return
        if (immediate) {
            attached.value = true
            CameraRecorder.attachPreview(surface)
        } else {
            pending.value = scope.launch {
                // one laid-out frame first, then a short settle
                withFrameNanos { }
                delay(PREVIEW_WARMUP_MS)
                pending.value = null
                if (!attached.value && started.value && !off.value) {
                    attached.value = true
                    CameraRecorder.attachPreview(surface)
                }
            }
        }
    }

    fun detach() {
        cancelPending()
        attached.value = false
        CameraRecorder.detachPreview(surface)
    }

    DisposableEffect(lifecycle, previewView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    started.value = true
                    if (!off.value) attach(immediate = false)
                }
                Lifecycle.Event.ON_STOP -> {
                    started.value = false
                    detach()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            started.value = false
            cancelPending()
            lifecycle.removeObserver(observer)
            attached.value = false
            CameraRecorder.detachPreview(surface)
        }
    }

    LaunchedEffect(previewSuspended) {
        if (previewSuspended) {
            cancelPending()
            if (attached.value) {
                attached.value = false
                CameraRecorder.suspendPreview(surface)
            }
            suspended.value = true
        } else {
            val wasSuspended = suspended.value
            suspended.value = false
            if (wasSuspended && started.value && !attached.value) {
                attach(immediate = true)
            }
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}
