package com.blatant.latent.feature.record

import android.app.Activity
import android.view.OrientationEventListener
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/*
 * Window, sensor and hardware side effects of the Record screen. Each one is
 * moved out of RecordScreen verbatim; RecordScreen calls them in the same order
 * as before so setup and disposal order are unchanged.
 */

/**
 * Restores whatever orientation the app used before Record when leaving it
 * (Home must be right way up again even with system auto-rotate off).
 */
@Composable
internal fun RestoreOrientationOnExitEffect(hostActivity: Activity?) {
    DisposableEffect(hostActivity) {
        if (hostActivity == null) return@DisposableEffect onDispose { }
        val previous = hostActivity.requestedOrientation
        onDispose {
            hostActivity.requestedOrientation = previous
        }
    }
}

/**
 * Record is full-screen in every orientation: the status and navigation bars
 * step out of the way so the preview reaches every edge, come back on a
 * transient swipe, re-hide on resume, and restore on leaving.
 */
@Composable
internal fun ImmersiveSystemBarsEffect(hostActivity: Activity?) {
    val rootView = LocalView.current
    val windowOwner = LocalLifecycleOwner.current
    DisposableEffect(rootView, hostActivity, windowOwner) {
        val window = hostActivity?.window
        if (window == null) return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, rootView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        fun hideBars() = controller.hide(WindowInsetsCompat.Type.systemBars())
        hideBars()
        // Coming back from another app (or a transient swipe) must not leave the
        // status bar sitting on top of the frame again.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hideBars()
        }
        windowOwner.lifecycle.addObserver(observer)
        onDispose {
            windowOwner.lifecycle.removeObserver(observer)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** Portrait, or reverse portrait when the UI is upside down. */
@Composable
internal fun LockActivityOrientationEffect(hostActivity: Activity?, uiOrientation: Int) {
    DisposableEffect(hostActivity, uiOrientation) {
        if (hostActivity == null) return@DisposableEffect onDispose { }
        hostActivity.requestedOrientation = requestedOrientationFor(uiOrientation)
        onDispose { }
    }
}

/**
 * Physical orientation from the sensors (works with system auto-rotate off),
 * snapped to 0/90/180/270 clockwise from natural, written into [deviceOrientation].
 */
@Composable
internal fun DeviceOrientationListenerEffect(deviceOrientation: MutableIntState) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == OrientationEventListener.ORIENTATION_UNKNOWN) return
                val snapped = snapDeviceOrientation(orientation)
                if (snapped != deviceOrientation.intValue) deviceOrientation.intValue = snapped
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
}

/** Keeps the screen awake for the whole session. */
@Composable
internal fun KeepScreenOnEffect(recording: Boolean) {
    val view = LocalView.current
    DisposableEffect(recording) {
        view.keepScreenOn = recording
        onDispose { view.keepScreenOn = false }
    }
}

/** Hands the backlight back to the system when Record leaves. */
@Composable
internal fun ResetBrightnessOnExitEffect() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        onDispose {
            context.findActivity()?.window?.let { w ->
                w.attributes = w.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }
}

/**
 * True per-pixel dimming on OLED: the panel sits at max(video, clock) (clock
 * rescaled very dim, never above the phone's own brightness), and the black
 * layer + relative alphas put every non-clock pixel at Video Brightness and the
 * clock at Clock Brightness. The preview keeps the panel as it is so the pane
 * stays readable. The backlight follows [dimProgress] both ways, so a wake
 * brings it back up as smoothly as the black layer fades.
 */
@Composable
internal fun DimBacklightEffect(
    previewing: Boolean,
    panel: Float,
    sysBrightness: Float,
    dimProgress: Animatable<Float, AnimationVector1D>,
) {
    val context = LocalContext.current
    LaunchedEffect(previewing, panel, sysBrightness) {
        val window = context.findActivity()?.window ?: return@LaunchedEffect
        fun setBrightness(value: Float) {
            window.attributes = window.attributes.apply { screenBrightness = value }
        }
        if (previewing) {
            setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            return@LaunchedEffect
        }
        val from = sysBrightness
        val to = panel
        snapshotFlow { dimProgress.value }.collect { t ->
            setBrightness(dimBacklight(from, to, t) ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }
}

/**
 * A TIMER session that has reached its target rings or buzzes until touched.
 * "Vibrate" repeats the waveform, so it keeps buzzing rather than a single tap.
 */
@Composable
internal fun TimerAlarmEffect(timerDone: Boolean, alarmMode: String, alarmStopped: Boolean) {
    val context = LocalContext.current
    DisposableEffect(timerDone, alarmMode, alarmStopped) {
        if (!timerDone || alarmStopped || alarmMode == "off") return@DisposableEffect onDispose { }
        var tone: android.media.Ringtone? = null
        if (alarmMode == "alarm") {
            tone = runCatching {
                android.media.RingtoneManager.getRingtone(
                    context,
                    android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM),
                )
            }.getOrNull()
            // Alarm usage, so it rings even with the phone in Silent, and loops
            // until you stop it.
            runCatching {
                tone?.audioAttributes = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
            if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { tone?.isLooping = true }
            runCatching { tone?.play() }
        }
        val vibrator = runCatching {
            androidx.core.content.ContextCompat.getSystemService(context, android.os.Vibrator::class.java)
        }.getOrNull()
        runCatching {
            vibrator?.vibrate(
                android.os.VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0),
            )
        }
        onDispose {
            runCatching { tone?.stop() }
            runCatching { vibrator?.cancel() }
        }
    }
}
