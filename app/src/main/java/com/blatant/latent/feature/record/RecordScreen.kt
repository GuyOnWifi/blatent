package com.blatant.latent.feature.record

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.res.stringResource
import com.blatant.latent.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AppBlocking
import androidx.compose.material.icons.rounded.AvTimer
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.drawBehind
import java.util.concurrent.atomic.AtomicLong
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.LiveNowState
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.record.ActiveSession
import com.blatant.latent.record.CameraRecorder
import com.blatant.latent.record.POMODORO_FOCUS_SEC
import com.blatant.latent.record.RecordController
import com.blatant.latent.record.SessionManager
import com.blatant.latent.record.SessionMode
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** How long you can leave the screen untouched before the dim countdown starts. */
private const val DIM_IDLE_MS = 4_000L
private const val DIM_COUNTDOWN_SEC = 5
/** Dimming fades in over this long instead of switching at once. */
private const val DIM_FADE_MS = 1_800
/** A wake fades the dim (and the clock group's move) back out over this long. */
private const val WAKE_FADE_MS = 450
/** Clock width as a share of the screen's short side: recording, and dimmed. */
private const val CLOCK_ACTIVE_WIDTH = 0.27f
private const val CLOCK_DIMMED_WIDTH = 0.50f
// Dim brightness is computed from the two sliders: the panel runs at the
// brighter of them and the other group's pixels are scaled down to match.

/** How long the screen settles before CameraX is allowed to bind its buffers. */
private const val PREVIEW_WARMUP_MS = 220L

/**
 * The focus camera. A full-bleed selfie preview with the honest clock on top;
 * press the butter square to start, press it again to finish. Leave the app
 * and the clock stops until you come back.
 */
@Composable
fun RecordScreen(nav: NavHostController, bottomInset: Dp = 0.dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { CameraRecorder.init(context) }

    val session by SessionManager.state.collectAsStateWithLifecycle()
    val saving by RecordController.saving.collectAsStateWithLifecycle()
    val stopping by RecordController.stopping.collectAsStateWithLifecycle()
    val resumeWin by RecordController.resumeWindow.collectAsStateWithLifecycle()
    val finishedId by RecordController.finishedId.collectAsStateWithLifecycle()
    val silenced by RecordController.notificationsSilenced.collectAsStateWithLifecycle()
    val cameraOnPref by Prefs.cameraOn.collectAsStateWithLifecycle(initialValue = true)
    val autoDim by Prefs.autoDim.collectAsStateWithLifecycle(initialValue = true)
    val dimDelaySec by Prefs.dimDelaySec.collectAsStateWithLifecycle(initialValue = 5)
    val dimVideoBrightness by Prefs.dimVideoBrightness.collectAsStateWithLifecycle(initialValue = 0f)
    val dimClockBrightness by Prefs.dimClockBrightness.collectAsStateWithLifecycle(initialValue = 0f)
    val alarmMode by Prefs.alarmMode.collectAsStateWithLifecycle(initialValue = "alarm")
    val speed by Prefs.speed.collectAsStateWithLifecycle(initialValue = 1f)
    val clockStyleId by Prefs.clockStyle.collectAsStateWithLifecycle(initialValue = ClockStyle.Classic.id)
    val clockStyle = ClockStyle.fromId(clockStyleId)
    val blockedApps by Prefs.blockedApps.collectAsStateWithLifecycle(initialValue = emptySet())
    val zoom by CameraRecorder.zoom.collectAsStateWithLifecycle()
    val liveNow by remember { SocialRepository.shared.liveNow() }.collectAsStateWithLifecycle(initialValue = LiveNowState())

    var mode by rememberSaveable { mutableStateOf(SessionMode.STOPWATCH) }
    var timerSec by rememberSaveable { mutableLongStateOf(25L * 60) }
    var showModeSheet by rememberSaveable { mutableStateOf(false) }
    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    // The sliders button opens the display pane, not the focus sheet.
    var showDisplayPane by rememberSaveable { mutableStateOf(false) }
    var showCancelSheet by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showDisplayPane) { showDisplayPane = false }
    var reviewOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = reviewOpen) { reviewOpen = false }
    var locked by rememberSaveable { mutableStateOf(false) }

    // The top-right red dot is a visibility switch for the "locked in" pill only:
    // it never starts, pauses or ends a session.
    var showLockedIn by rememberSaveable { mutableStateOf(true) }
    var showLiveList by rememberSaveable { mutableStateOf(false) }
    var dotCenter by remember { mutableStateOf(Offset.Zero) }
    var pillCenter by remember { mutableStateOf(Offset.Zero) }
    var pillBottomPx by remember { mutableStateOf(0f) }
    // Pill bounds (root-relative), so the scrim behind the open list can leave it lit.
    var pillBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var rootTopPx by remember { mutableStateOf(0f) }
    var rootLeftPx by remember { mutableStateOf(0f) }
    var rootHeightPx by remember { mutableStateOf(0) }
    var rootWidthPx by remember { mutableStateOf(0) }
    // Top edge of the bottom control column, so sideways top icons never land on it.
    var controlsTopPx by remember { mutableStateOf<Float?>(null) }
    // Bottom of the Locked In pill on the paused screen (its popout hangs from it).
    var pausedPillBottomPx by remember { mutableStateOf<Float?>(null) }
    // Record is locked to portrait: the layout stays fixed to the device's
    // edges while the sensor-driven counter-rotation below turns glyphs upright.
    val rootView = LocalView.current
    val hostActivity = context.findActivity()
    val windowOwner = LocalLifecycleOwner.current
    DisposableEffect(hostActivity) {
        if (hostActivity == null) return@DisposableEffect onDispose { }
        val previous = hostActivity.requestedOrientation
        onDispose {
            // Restore whatever the app used before Record (Home must be right
            // way up again even with system auto-rotate off).
            hostActivity.requestedOrientation = previous
        }
    }

    // Record is full-screen in every orientation: the status and navigation bars
    // step out of the way so the preview reaches every edge, come back on a
    // transient swipe, re-hide on resume, and restore on leaving.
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

    // Physical orientation from the sensors (works with system auto-rotate off):
    // 0/90/180/270 clockwise from natural. Drives the in-place glyph rotation and
    // the camera's target rotation without touching the running session.
    var deviceOrientation by remember { mutableIntStateOf(0) }
    // The app is portrait-locked everywhere except while a session is actively
    // recording: idle, paused, review and edit never turn anything, icons
    // included. The raw sensor pose still feeds the clip's start orientation.
    val activelyRecording = session?.running == true && !resumeWin.active && !reviewOpen
    val uiOrientation = if (activelyRecording) deviceOrientation else 0
    // Upside down (180) is handled by turning the whole activity to reverse
    // portrait, so glyphs are not counter-rotated in that pose.
    val glyphOrientation = if (uiOrientation == 180) 0 else uiOrientation
    val uprightRotation = rememberUprightRotation(glyphOrientation)
    DisposableEffect(hostActivity, uiOrientation) {
        if (hostActivity == null) return@DisposableEffect onDispose { }
        hostActivity.requestedOrientation = if (uiOrientation == 180) {
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        onDispose { }
    }
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == OrientationEventListener.ORIENTATION_UNKNOWN) return
                val snapped = when (orientation) {
                    in 45..134 -> 90
                    in 135..224 -> 180
                    in 225..314 -> 270
                    else -> 0
                }
                if (snapped != deviceOrientation) deviceOrientation = snapped
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
    // Someone new going live brings the pill back, so the switch can never hide
    // live company for good.
    LaunchedEffect(liveNow.users.isNotEmpty()) {
        if (liveNow.users.isNotEmpty()) showLockedIn = true
    }
    // The list belongs to a pill that is on screen, and to friends who are live.
    LaunchedEffect(showLockedIn, liveNow.users.isEmpty()) {
        if (!showLockedIn || liveNow.users.isEmpty()) showLiveList = false
    }

    // ---- permissions -------------------------------------------------------
    var camGranted by remember { mutableStateOf(CameraRecorder.hasPermission(context)) }
    var startAfterPermission by rememberSaveable { mutableStateOf(false) }
    var enableCameraAfterPermission by rememberSaveable { mutableStateOf(false) }
    var askedOnEntry by rememberSaveable { mutableStateOf(false) }

    // During a session this is the per-session state; before one, the pref.
    val cameraOn = session?.cameraOn ?: cameraOnPref

    fun startSession() {
        RecordController.start(
            context = context,
            mode = mode,
            targetSec = if (mode == SessionMode.TIMER) timerSec else null,
            cameraOn = cameraOn,
            // Clip orientation is locked to how the phone is held at start.
            startOrientationDegrees = deviceOrientation,
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        camGranted = CameraRecorder.hasPermission(context)
        CameraRecorder.onPermissionChanged()
        if (startAfterPermission) {
            startAfterPermission = false
            // denied the camera? you still get the honest clock, just without the film
            startSession()
        }
        if (enableCameraAfterPermission) {
            enableCameraAfterPermission = false
            if (SessionManager.state.value != null && CameraRecorder.hasPermission(context)) {
                RecordController.setCameraOn(context, true)
            }
        }
    }

    /** Ask again, or point at Settings once Android stops showing the dialog. */
    fun requestCamera() {
        val activity = context.findActivity()
        val canAsk = activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
        if (!askedOnEntry || canAsk) {
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        } else {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    // Granted in Settings and back again: pick the camera up without a restart.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = CameraRecorder.hasPermission(context)
                if (granted != camGranted) {
                    camGranted = granted
                    CameraRecorder.onPermissionChanged()
                }
                if (granted && enableCameraAfterPermission && SessionManager.state.value != null) {
                    enableCameraAfterPermission = false
                    RecordController.setCameraOn(context, true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun toggleCamera() {
        val next = !cameraOn
        if (session != null) {
            if (next && !camGranted) {
                enableCameraAfterPermission = true
                requestCamera()
            } else {
                RecordController.setCameraOn(context, next)
            }
        } else {
            scope.launch { Prefs.setCameraOn(next) }
            if (next && !camGranted) {
                enableCameraAfterPermission = true
                requestCamera()
            }
        }
    }

    fun missingPermissions(): List<String> = buildList {
        if (cameraOn && !CameraRecorder.hasPermission(context)) add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    // first visit: ask for the camera so the preview can show before you press record
    LaunchedEffect(cameraOnPref) {
        if (cameraOnPref && !camGranted && !askedOnEntry) {
            askedOnEntry = true
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        }
    }

    // ---- finished: straight to the editor ---------------------------------
    LaunchedEffect(finishedId) {
        val id = finishedId ?: return@LaunchedEffect
        RecordController.consumeFinished()
        nav.navigate(Routes.edit(id))
    }

    val recording = session != null
    val running = session?.running == true
    val showCamera = cameraOn && camGranted

    LaunchedEffect(recording) {
        if (!recording) locked = false
    }

    // ---- keep awake, and dim when idle ------------------------------------
    // The timestamp lives in a plain holder, NOT in composition state: writing it
    // from a pointer handler used to recompose this whole screen on every press,
    // which tore the gesture out from under the record button. The symptom was
    // vicious — you could start a session and then never stop it, because every
    // tap only reset the dim timer. Only the countdown/dimmed values are state.
    val lastTouch = remember { AtomicLong(System.currentTimeMillis()) }
    var dimCountdown by remember { mutableStateOf<Int?>(null) }
    var dimmed by remember { mutableStateOf(false) }
    // Bumped by a tap that wakes the screen. It is the effect's third key, so a
    // wake restarts the idle wait; without it nothing ever cleared `dimmed` and the
    // screen stayed black — a tap "didn't wake the fucking screen".
    var wakeTick by remember { mutableIntStateOf(0) }
    // A ringing timer alarm stops on the first touch, like a bedside clock.
    var alarmStopped by remember(session?.id) { mutableStateOf(false) }

    fun wake() {
        lastTouch.set(System.currentTimeMillis())
        dimmed = false
        dimCountdown = null
        wakeTick++
    }

    LaunchedEffect(showDisplayPane) {
        if (showDisplayPane) {
            dimmed = false
            dimCountdown = null
            // The pane owns the screen; the friends list must not float over it.
            showLiveList = false
        }
    }

    // Video Brightness 100 means the screen never dims.
    val neverDims = DimLevels.neverDims(dimVideoBrightness)
    LaunchedEffect(running, autoDim, wakeTick, dimDelaySec, showDisplayPane, neverDims) {
        dimCountdown = null
        dimmed = false
        if (!running || !autoDim || showDisplayPane || neverDims) return@LaunchedEffect
        // wait until you stop touching it
        while (System.currentTimeMillis() - lastTouch.get() < dimDelaySec * 1_000L) {
            delay(200)
        }
        // The "Dimming in N seconds" notice is a one-time-ever hint per install;
        // after it has been shown the dims happen silently with no countdown.
        if (Prefs.claimDimNotice()) {
            for (i in DIM_COUNTDOWN_SEC downTo 1) {
                dimCountdown = i
                delay(1_000)
                // a touch during the countdown cancels the dim entirely
                if (System.currentTimeMillis() - lastTouch.get() < 400) {
                    dimCountdown = null
                    return@LaunchedEffect
                }
            }
            dimCountdown = null
        }
        dimmed = true
    }

    val view = LocalView.current
    DisposableEffect(recording) {
        view.keepScreenOn = recording
        onDispose { view.keepScreenOn = false }
    }
    // The phone's own brightness: dimming never raises anything above it.
    fun systemBrightness(): Float = runCatching {
        android.provider.Settings.System.getInt(
            context.contentResolver,
            android.provider.Settings.System.SCREEN_BRIGHTNESS,
        ) / 255f
    }.getOrDefault(1f).coerceIn(0.01f, 1f)
    var sysBrightness by remember { mutableFloatStateOf(systemBrightness()) }
    LaunchedEffect(dimmed, showDisplayPane) {
        // Re-read when a dim starts or the preview opens (never while dimmed,
        // since our own override is what the panel shows then).
        if (dimmed || showDisplayPane) sysBrightness = systemBrightness()
    }
    // Live slider values while the display pane is open, so the screen
    // previews the dim levels as you drag.
    var liveDimVideo by remember { mutableFloatStateOf(dimVideoBrightness) }
    var liveDimClock by remember { mutableFloatStateOf(dimClockBrightness) }
    LaunchedEffect(dimVideoBrightness) { liveDimVideo = dimVideoBrightness }
    LaunchedEffect(dimClockBrightness) { liveDimClock = dimClockBrightness }
    val previewing = showDisplayPane
    val dimLevels = if (previewing) {
        DimLevels.preview(liveDimVideo, liveDimClock, sysBrightness)
    } else {
        DimLevels.of(dimVideoBrightness, dimClockBrightness, sysBrightness)
    }
    val dimNonClockAlpha = dimLevels.nonClockAlpha
    val dimClockAlpha = dimLevels.clockAlpha
    // 0 = normal, 1 = fully dimmed. Dims fade in gradually and a wake fades
    // back out quickly. The preview shows the end state at once so dragging
    // feels direct, and closing it snaps back.
    val dimProgress = remember { Animatable(0f) }
    // Whether the current dim came from idling (fade out on wake) or the preview.
    val fadeOutOnWake = remember { booleanArrayOf(false) }
    LaunchedEffect(dimmed, previewing) {
        when {
            previewing -> {
                fadeOutOnWake[0] = false
                dimProgress.snapTo(1f)
            }
            dimmed -> {
                fadeOutOnWake[0] = true
                dimProgress.animateTo(1f, tween(DIM_FADE_MS, easing = LinearEasing))
            }
            fadeOutOnWake[0] -> {
                dimProgress.animateTo(0f, tween(WAKE_FADE_MS, easing = LinearEasing))
                fadeOutOnWake[0] = false
            }
            else -> dimProgress.snapTo(0f)
        }
    }
    // 0 = clock group in its normal spot and size, 1 = big and centred. Only a
    // real dim moves it; the display pane preview keeps the clock where it is.
    val dimLayout = remember { Animatable(0f) }
    LaunchedEffect(dimmed) {
        if (dimmed) dimLayout.animateTo(1f, tween(DIM_FADE_MS, easing = FastOutSlowInEasing))
        else dimLayout.animateTo(0f, tween(WAKE_FADE_MS, easing = FastOutSlowInEasing))
    }
    val dimFading by remember { derivedStateOf { dimProgress.value > 0f } }
    val dimShown = dimmed || previewing || dimFading

    DisposableEffect(Unit) {
        onDispose {
            context.findActivity()?.window?.let { w ->
                w.attributes = w.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }
    LaunchedEffect(previewing, dimLevels.panel, sysBrightness) {
        val window = context.findActivity()?.window ?: return@LaunchedEffect
        fun setBrightness(value: Float) {
            window.attributes = window.attributes.apply { screenBrightness = value }
        }
        // True per-pixel dimming on OLED: the panel sits at max(video, clock)
        // (clock rescaled very dim, never above the phone's own brightness),
        // and the black layer + relative alphas below put every non-clock
        // pixel at Video Brightness and the clock at Clock Brightness. The
        // preview keeps the panel as it is so the pane stays readable.
        // The backlight follows dimProgress both ways, so a wake brings it back
        // up as smoothly as the black layer fades.
        if (previewing) {
            setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            return@LaunchedEffect
        }
        val from = sysBrightness
        val to = dimLevels.panel
        snapshotFlow { dimProgress.value }.collect { t ->
            if (t <= 0f) setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            else setBrightness(from + (to - from) * t)
        }
    }

    // ---- timer alarm -------------------------------------------------------
    // A TIMER session that has reached its target rings or buzzes until touched.
    // "Vibrate" repeats the waveform, so it keeps buzzing rather than a single tap.
    val timerDone = session?.let { it.done && it.mode == SessionMode.TIMER } == true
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

    // ---- the screen --------------------------------------------------------
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                val p = it.positionInRoot()
                rootTopPx = p.y
                rootLeftPx = p.x
                rootHeightPx = it.size.height
                rootWidthPx = it.size.width
            }
            .background(if (showCamera) LatentColors.Ink else Color.Black)
            .pointerInput(Unit) {
                // watch every touch without stealing it, to reset the dim timer
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            lastTouch.set(System.currentTimeMillis())
                            alarmStopped = true
                            if (dimmed || dimCountdown != null) wake()
                        }
                    }
                }
            },
    ) {
        if (showCamera) CameraPreview(Modifier.fillMaxSize())

        // a whisper of shade at top and bottom so the clock and controls read on bright scenes
        if (showCamera) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent)
                        )
                    )
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f))
                        )
                    )
            )
        }

        // Dimming is per pixel. This full-screen black layer sits above ALL
        // non-clock UI (icons, pill, ring, controls, popout, preview) and
        // below the clock group (lifted to z 10 while dim shows), with alpha 1 - video/max. The panel runs at
        // max(video, clock), so non-clock pixels come out at Video Brightness
        // (pure #000 when 0) and the clock alone is scaled by clock/max to land
        // at Clock Brightness.
        if (dimShown) {
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(9f)
                    .graphicsLayer {
                        alpha = dimProgress.value * (1f - dimNonClockAlpha).coerceIn(0f, 1f)
                    }
                    .background(Color.Black)
            )
        }

        // Top icon group. Portrait: vertical column at top-right. Sideways:
        // laid out as a Row along the device's top edge with each glyph turned
        // in place (no rotating the container, so nothing pivots off screen).
        // Upside down is reverse portrait, so it uses the portrait layout.
        val tuneIcon: @Composable () -> Unit = {
            OverlayIcon(
                Icons.Rounded.Tune,
                contentDescription = if (showDisplayPane) "Hide display settings" else "Display settings",
                onClick = { showDisplayPane = !showDisplayPane },
                enabled = !locked,
                size = 22,
                tint = if (showDisplayPane) LatentColors.Accent else LatentColors.Paper,
                uprightRotation = uprightRotation,
            )
        }
        val lockIcon: @Composable () -> Unit = {
            OverlayIcon(
                Icons.Rounded.Lock,
                contentDescription = if (locked) "Unlock controls" else "Lock controls",
                onClick = { locked = !locked },
                size = 22,
                tint = if (locked) LatentColors.Accent else LatentColors.Paper,
                uprightRotation = uprightRotation,
            )
        }
        val pencilIcon: @Composable () -> Unit = {
            OverlayIcon(
                Icons.Rounded.Edit,
                contentDescription = "Edit session",
                onClick = {
                    Toast.makeText(
                        context,
                        "You can add notes and edit the clip after you finish.",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                enabled = !locked,
                size = 22,
                uprightRotation = uprightRotation,
            )
        }
        val dotIcon: @Composable () -> Unit = {
            RecordStatusDot(
                pillVisible = showLockedIn,
                modifier = Modifier.onGloballyPositioned {
                    val p = it.positionInRoot()
                    dotCenter = Offset(p.x + it.size.width / 2f, p.y + it.size.height / 2f)
                },
                onClick = { showLockedIn = !showLockedIn },
                clickLabel = if (showLockedIn) "Hide friends locked in" else "Show friends locked in",
                uprightRotation = uprightRotation,
            )
        }
        // While the display pane is open only the single highlighted sliders
        // toggle stays in the top group (it closes the pane when tapped).
        val topIconsList: List<@Composable () -> Unit> =
            if (showDisplayPane) listOf(tuneIcon)
            else listOf(tuneIcon, lockIcon, pencilIcon, dotIcon)
        // The paused screen is laid out in device portrait (its X, countdown and
        // buttons do not move), so the icons keep the portrait column there too;
        // the sideways rows would land on its X (90) or its buttons (270).
        val iconLayout = uiOrientation
        when (iconLayout) {
            90 -> Row(
                Modifier
                    .align(Alignment.TopStart)
                    .topSafePadding()
                    .padding(start = 6.dp, top = 8.dp)
                    .zIndex(if (showDisplayPane) 13f else 5f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                topIconsList.forEach { it() }
            }
            270 -> Row(
                // The user's visual top-left is the device's TopEnd; same corner
                // and inset as the portrait column, glyphs turned upright.
                Modifier
                    .align(Alignment.TopEnd)
                    .topSafePadding()
                    .padding(top = 6.dp, end = 8.dp)
                    .zIndex(if (showDisplayPane) 13f else 5f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                topIconsList.forEach { it() }
            }
            else -> Column(
                Modifier
                    .align(Alignment.TopEnd)
                    .topSafePadding()
                    .padding(top = 6.dp, end = 8.dp)
                    .zIndex(if (showDisplayPane) 13f else 5f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                topIconsList.forEach { it() }
            }
        }

        // Clock and pill are one group: the column turns as a unit so as the
        // user sees it the pill stays directly under the timer with the portrait
        // gap, never overlapping the digits in landscape. The individual
        // children no longer rotate around their own centres.
        //
        // There is one clock, never a dimmed copy. While recording it grows to
        // about CLOCK_ACTIVE_WIDTH of the screen; while dimmed it grows to about
        // CLOCK_DIMMED_WIDTH and the whole group slides so the clock sits in the
        // middle of the screen. Everything below the clock (pill, chips) shifts
        // by the clock's growth so the gap stays the same. While dim is shown the
        // group is lifted above the black layer and the clock and pill draw at
        // the clock's own brightness; anything else in it at Video Brightness.
        // Top of the clock in root pixels: the display panel above it stops here.
        var clockTop by remember { mutableStateOf<Float?>(null) }
        val clockText = formatRecordClock(clockSeconds(session, mode, timerSec))
        var clockSize by remember { mutableStateOf(IntSize.Zero) }
        var groupHeightPx by remember { mutableStateOf(0) }
        // Width of the clock per text length and style, captured once, so the
        // scale does not wobble as proportional digits tick; a new length
        // (9:59 to 10:00) eases to its own scale.
        val clockRefWidths = remember { mutableStateMapOf<String, Int>() }
        val clockKey = "${clockStyle.id}:${clockText.length}"
        val clockRefW = (clockRefWidths[clockKey] ?: clockSize.width).toFloat()
        val shortSidePx = minOf(rootWidthPx, rootHeightPx).toFloat()
        val activeScaleTarget = if (running && clockRefW > 0f && shortSidePx > 0f) {
            (CLOCK_ACTIVE_WIDTH * shortSidePx / clockRefW).coerceAtLeast(1f)
        } else 1f
        val dimScaleTarget = if (clockRefW > 0f && shortSidePx > 0f) {
            (CLOCK_DIMMED_WIDTH * shortSidePx / clockRefW).coerceAtLeast(activeScaleTarget)
        } else activeScaleTarget
        val activeScale by animateFloatAsState(
            targetValue = activeScaleTarget,
            animationSpec = tween(500, easing = FastOutSlowInEasing),
            label = "clockActiveScale",
        )
        val dimScale by animateFloatAsState(
            targetValue = dimScaleTarget,
            animationSpec = tween(500, easing = FastOutSlowInEasing),
            label = "clockDimScale",
        )
        fun clockScale(): Float = activeScale + (dimScale - activeScale) * dimLayout.value
        // Extra room the scaled clock takes below its layout box (it scales
        // about its centre); the rest of the group moves down by this much.
        fun belowClockShift(): Float = (clockScale() - 1f) * clockSize.height / 2f
        // Brightness of the clock and pill: fully lit, fading to Clock Brightness.
        fun clockLayerAlpha(): Float = 1f + (dimClockAlpha - 1f) * dimProgress.value
        fun otherLayerAlpha(): Float = 1f + (dimNonClockAlpha - 1f) * dimProgress.value
        val groupLiftPx = with(LocalDensity.current) { 64.dp.toPx() }
        Column(
            Modifier
                .align(Alignment.Center)
                .offset(y = (-64).dp)
                .zIndex(if (dimShown) 10f else 0f)
                .onSizeChanged { groupHeightPx = it.height }
                .graphicsLayer {
                    // Slide (in screen space) so the clock's centre lands on
                    // the screen's centre. The clock's centre relative to the
                    // group centre is turned with the group.
                    val t = dimLayout.value
                    if (t > 0f) {
                        val local = clockSize.height / 2f - groupHeightPx / 2f
                        val rad = Math.toRadians(uprightRotation.value.toDouble())
                        val dx = -local * kotlin.math.sin(rad).toFloat()
                        val dy = local * kotlin.math.cos(rad).toFloat()
                        translationX = -dx * t
                        translationY = (groupLiftPx - dy) * t
                    }
                }
                .graphicsLayer { rotationZ = uprightRotation.value }
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SessionClock(
                text = clockText,
                caption = session?.phaseLabel
                    ?: if (session == null && mode == SessionMode.POMODORO) "ROUND 1 · FOCUS" else null,
                modifier = Modifier
                    .onSizeChanged {
                        clockSize = it
                        if (it.width > 0 && clockKey !in clockRefWidths) {
                            clockRefWidths[clockKey] = it.width
                        }
                    }
                    .graphicsLayer {
                        val sc = clockScale()
                        scaleX = sc
                        scaleY = sc
                        alpha = clockLayerAlpha()
                    }
                    .onGloballyPositioned { clockTop = it.boundsInRoot().top },
                style = clockStyle,
            )
            // Below the clock: shifted down by the clock's growth.
            Column(
                Modifier.graphicsLayer { translationY = belowClockShift() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
            // One-time dimming notice sits between the clock and the pill inside
            // the same rotated group; expanding pushes the pill down smoothly and
            // collapsing brings it back up.
            AnimatedVisibility(
                visible = dimCountdown != null,
                enter = fadeIn(tween(180)) + expandVertically(
                    animationSpec = tween(280, easing = FastOutSlowInEasing),
                    expandFrom = Alignment.Top,
                ),
                exit = fadeOut(tween(160)) + shrinkVertically(
                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Top,
                ),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(14.dp))
                    DimToast(
                        secondsLeft = dimCountdown ?: 1,
                        icon = Icons.Rounded.Bedtime,
                    )
                }
            }
            // The switch folds the pill away into the red dot instead of blinking
            // it out, and unfolds it back out of the dot on the way in.
            val pillScale by animateFloatAsState(
                targetValue = if (showLockedIn) 1f else 0.18f,
                animationSpec = tween(260, easing = FastOutSlowInEasing),
                label = "lockedInScale",
            )
            val pillAlpha by animateFloatAsState(
                targetValue = if (showLockedIn) 1f else 0f,
                animationSpec = tween(if (showLockedIn) 220 else 160),
                label = "lockedInAlpha",
            )
            val pillShift by animateOffsetAsState(
                targetValue = if (showLockedIn) Offset.Zero else dotCenter - pillCenter,
                animationSpec = tween(300, easing = FastOutSlowInEasing),
                label = "lockedInShift",
            )
            if (liveNow.users.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                LockedInPill(
                    users = liveNow.users,
                    // Dimmed, the pill keeps its outline but drops its fill.
                    outline = dimProgress.value,
                    modifier = Modifier
                        .onGloballyPositioned {
                            val p = it.positionInRoot()
                            pillCenter = Offset(
                                p.x + it.size.width / 2f,
                                p.y + it.size.height / 2f,
                            )
                            pillBottomPx = p.y + it.size.height - rootTopPx
                            pillBounds = it.boundsInRoot().translate(-rootLeftPx, -rootTopPx)
                        }
                        .graphicsLayer {
                            scaleX = pillScale
                            scaleY = pillScale
                            alpha = pillAlpha * clockLayerAlpha()
                            translationX = pillShift.x
                            translationY = pillShift.y
                        },
                    onClick = {
                        // A folded pill is not a shortcut: the dot unfolds it first.
                        if (showLockedIn) showLiveList = !showLiveList
                    },
                )
            }

            // Camera denied: say why the preview is missing, and make it fixable
            // right here. Without this the screen is just ink and a clock.
            if (cameraOnPref && !camGranted) {
                Spacer(Modifier.height(16.dp))
                StatusChip(
                    icon = Icons.Rounded.VideocamOff,
                    title = "Camera off",
                    subtitle = "Tap to allow filming",
                    modifier = Modifier
                        .graphicsLayer { alpha = otherLayerAlpha() }
                        .uprightCounterRotation(uprightRotation)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button, onClick = ::requestCamera),
                )
            }
            }
        }

        // floating status cards, staggered like the iPhone
        AnimatedVisibility(
            visible = running && (silenced || blockedApps.isNotEmpty()),
            enter = fadeIn() + slideInHorizontally { -it / 3 },
            exit = fadeOut() + slideOutHorizontally { -it / 3 },
            modifier = Modifier
                .align(Alignment.TopStart)
                .topSafePadding()
                .padding(start = 16.dp, top = 10.dp),
        ) {
            StatusChip(
                icon = Icons.Rounded.AppBlocking,
                title = "Apps blocked",
                subtitle = if (silenced) "notifications off" else "leaving pauses the clock",
                modifier = Modifier.uprightCounterRotation(uprightRotation),
            )
        }

        // bottom: dim toast, zoom stops, controls. The row keeps its
        // device-fixed position; each glyph/label turns upright on the physical
        // screen instead of the row moving across the frame.
        val front by CameraRecorder.front.collectAsStateWithLifecycle()
        val lensLabel = stringResource(if (front) R.string.record_flip_front else R.string.record_flip_back)

        val finishOrStart: () -> Unit = {
            if (recording) {
                RecordController.finish(context)
            } else {
                val missing = missingPermissions()
                if (missing.isEmpty()) startSession()
                else {
                    startAfterPermission = true
                    permissionLauncher.launch(missing.toTypedArray())
                }
            }
        }

        // Locking in fades the drafts (library) and camera on/off buttons out;
        // they fade back when the session ends. They keep their slots, so the
        // record button and its neighbours never shift.
        val idleAlpha by animateFloatAsState(
            targetValue = if (recording) 0f else 1f,
            animationSpec = tween(280, easing = FastOutSlowInEasing),
            label = "idleControlsAlpha",
        )
        val libraryControl: @Composable () -> Unit = {
            Box(Modifier.graphicsLayer { alpha = idleAlpha }) {
                OverlayIcon(
                    icon = Icons.Rounded.Collections,
                    contentDescription = "Session library",
                    // Guarded instead of disabled so the glyph fades, not greys.
                    onClick = { if (!recording) nav.navigate(Routes.PROFILE) { launchSingleTop = true } },
                    enabled = !locked,
                    uprightRotation = uprightRotation,
                )
            }
        }
        val clockControl: @Composable () -> Unit = {
            // While a session runs, the timer control is Pause: the clock model
            // has always supported it, but nothing in the UI ever called it, so
            // "pause" simply did not exist for the user.
            if (recording) {
                OverlayIcon(
                    icon = Icons.Rounded.Pause,
                    contentDescription = "Pause the clock",
                    // Pause opens the same 15-minute paused/resume screen as stop.
                    onClick = { RecordController.finish(context) },
                    enabled = running && !locked,
                    uprightRotation = uprightRotation,
                )
            } else {
                OverlayIcon(
                    icon = modeIcon(session?.mode ?: mode),
                    contentDescription = "Clock mode",
                    onClick = { showModeSheet = true },
                    enabled = !locked,
                    uprightRotation = uprightRotation,
                )
            }
        }
        val flipControl: @Composable () -> Unit = {
            OverlayIcon(
                icon = Icons.Rounded.Cameraswitch,
                contentDescription = "Switch camera, ${lensLabel.lowercase()} camera",
                onClick = { CameraRecorder.flipLens() },
                enabled = showCamera && !locked,
                uprightRotation = uprightRotation,
            )
        }
        val cameraControl: @Composable () -> Unit = {
            // Fades out once a session is recording, like native.
            Box(Modifier.graphicsLayer { alpha = idleAlpha }) {
                OverlayIcon(
                    icon = if (cameraOn) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                    contentDescription = if (cameraOn) "Turn camera off" else "Turn camera on",
                    onClick = { if (!recording) toggleCamera() },
                    enabled = !locked,
                    tint = if (cameraOn) LatentColors.Accent else LatentColors.Paper,
                    uprightRotation = uprightRotation,
                )
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .onGloballyPositioned { controlsTopPx = it.positionInRoot().y }
                .fillMaxWidth()
                .padding(bottom = bottomInset + 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(
                visible = running && !showCamera,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                CameraOffPill(
                    modifier = Modifier
                        .padding(bottom = 14.dp)
                        .uprightCounterRotation(uprightRotation),
                )
            }
            if (showCamera) {
                ZoomPill(
                    ratio = zoom.ratio,
                    minRatio = zoom.minRatio,
                    maxRatio = zoom.maxRatio,
                    onPick = { CameraRecorder.setZoom(it) },
                    modifier = Modifier.padding(bottom = 12.dp),
                    uprightRotation = uprightRotation,
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left pair: library, then clock mode (or Pause while recording).
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    libraryControl()
                    clockControl()
                }
                RecordButton(
                    recording = recording,
                    enabled = !saving && !locked,
                    onClick = finishOrStart,
                    modifier = Modifier.uprightCounterRotation(uprightRotation),
                )
                // Right pair: lens flip first, then the camera toggle.
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    flipControl()
                    cameraControl()
                }
            }
        }

        // While the Locked In list is open the rest of the screen (preview,
        // clock, controls, icons) dims a little; the pill keeps its spot and its
        // light through a cutout. A tap on the shade closes the list.
        val listOpen = showLiveList && liveNow.users.isNotEmpty()
        val listScrim by animateFloatAsState(
            targetValue = if (listOpen) 1f else 0f,
            animationSpec = tween(200),
            label = "lockedListScrim",
        )
        if (listScrim > 0f) {
            val hole = if (resumeWin.active) null else pillBounds
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(5.5f)
                    .drawBehind {
                        val shade = Color.Black.copy(alpha = 0.38f * listScrim)
                        if (hole == null) {
                            drawRect(shade)
                        } else {
                            val r = hole.height / 2f
                            val cut = androidx.compose.ui.graphics.Path().apply {
                                addRoundRect(
                                    androidx.compose.ui.geometry.RoundRect(
                                        hole,
                                        androidx.compose.ui.geometry.CornerRadius(r, r),
                                    )
                                )
                            }
                            clipPath(cut, clipOp = androidx.compose.ui.graphics.ClipOp.Difference) {
                                drawRect(shade)
                            }
                        }
                    }
                    .then(
                        if (listOpen) Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showLiveList = false } else Modifier
                    ),
            )
        }

        // The Locked In list, dropped from its pill and over the preview. It
        // grows with its rows, may cover the record controls, and stops above
        // the nav pill; past that only the rows scroll.
        if (listOpen) {
            val density = LocalDensity.current
            val gap = with(density) { 4.dp.roundToPx() }
            val anchorPx = if (resumeWin.active) pausedPillBottomPx ?: pillBottomPx else pillBottomPx
            val sideways = uiOrientation == 90 || uiOrientation == 270
            val maxListHeight = with(density) {
                val room = (rootHeightPx - anchorPx - gap).toDp() - bottomInset - 12.dp
                val fit = room.coerceAtLeast(120.dp)
                // Turned sideways the card is counter-rotated, so its height runs
                // along the short screen edge; keep the old compact cap there.
                if (sideways) fit.coerceAtMost(260.dp) else fit
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .zIndex(6f)
                    .offset { IntOffset(0, anchorPx.roundToInt() + gap) },
                contentAlignment = Alignment.TopCenter,
            ) {
                LockedInPopout(
                    users = liveNow.users,
                    maxHeight = maxListHeight,
                    modifier = Modifier.uprightCounterRotation(uprightRotation),
                    onSettings = {
                        showLiveList = false
                        nav.navigate(Routes.SETTINGS)
                    },
                    onHide = {
                        // Hide does both, like the iPhone: dismiss the list and
                        // fold the pill into the upper-right control.
                        showLiveList = false
                        showLockedIn = false
                    },
                )
            }
        }

        // dimmed: one tap anywhere wakes the screen (and does nothing else)
        if (dimmed) {
            Box(
                Modifier
                    .fillMaxSize()
                    // Above everything (icons 5, popout 6, black layer 9, clock group 10):
                    // a tap in the dark must only wake, never hit an unseen control.
                    .zIndex(11f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { wake() },
            )
        }

        // Paused / stopped session (15-minute window): the recorded timelapse
        // plays full screen with the countdown, top icons, resume record button,
        // check-to-review and cancel sheet. Replaces the old resume card.
        // Not composed under the review screen: two video SurfaceViews stacked
        // behind the window have no reliable order, so review could show the
        // paused clip instead of its own.
        if (resumeWin.active && !reviewOpen) {
            PausedRecordingScreen(
                clipPath = resumeWin.clipPath,
                clipVersion = resumeWin.clipVersion,
                remainingSec = resumeWin.remainingSec,
                liveUsers = liveNow.users,
                showLockedIn = showLockedIn,
                onLockedInClick = { showLiveList = !showLiveList },
                onLockedInBottom = { bottom -> pausedPillBottomPx = bottom - rootTopPx },
                onClose = { showCancelSheet = true },
                onResume = { RecordController.resumeStoppedSession(context) },
                onCheck = { reviewOpen = true },
                modifier = Modifier.zIndex(3f),
            )
        }
        if (reviewOpen && resumeWin.active) {
            ReviewScreen(
                clipPath = resumeWin.clipPath,
                clipVersion = resumeWin.clipVersion,
                onClose = { reviewOpen = false },
                onNext = {
                    reviewOpen = false
                    RecordController.saveStoppedSession(context)
                },
                modifier = Modifier.zIndex(8f),
            )
        }
        if (showCancelSheet) {
            CancelRecordingSheet(
                onDismiss = { showCancelSheet = false },
                onDiscard = {
                    showCancelSheet = false
                    reviewOpen = false
                    RecordController.discard(context)
                },
            )
        }

        // A paused session always lives in the resume window, so leaving the app
        // or a restored-after-kill session lands on PausedRecordingScreen.
        val s = session
        val needsWindow = s != null && !s.running && s.pauseReason != null && !s.done &&
            !saving && !resumeWin.active
        LaunchedEffect(needsWindow, s?.id) {
            if (needsWindow) RecordController.ensureResumeWindow(context)
        }

        if (saving) {
            Box(
                Modifier
                    .fillMaxSize()
                    // Over the top icons (5) and the popout (6): nothing to tap
                    // while the session is being written.
                    .zIndex(7f)
                    .background(LatentColors.Ink.copy(alpha = 0.8f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.uprightCounterRotation(uprightRotation),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = LatentColors.Accent, strokeWidth = 2.dp)
                    Spacer(Modifier.height(14.dp))
                    Text("Saving your session", style = LatentTypography.serif.copy(fontSize = 22.sp))
                }
            }
        }

        // The display panel is a compact card under the sliders icon, above the
        // clock; it takes the screen's taps while open (outside the card closes
        // it). The clock stays centred below it showing the live dim.
        if (showDisplayPane) {
          // Above the dim layer (9) and the clock group (10): the screen behind
          // previews the dim levels while the pane itself stays readable.
          Box(Modifier.fillMaxSize().zIndex(12f)) {
            RecordDisplayPane(
                onLiveVideo = { liveDimVideo = it },
                onLiveClock = { liveDimClock = it },
                clockTopInRoot = clockTop,
                dimVideo = dimVideoBrightness,
                dimClock = dimClockBrightness,
                dimDelaySec = dimDelaySec,
                alarmMode = alarmMode,
                onDimVideo = { v -> scope.launch { Prefs.setDimVideoBrightness(v) } },
                onDimClock = { v -> scope.launch { Prefs.setDimClockBrightness(v) } },
                onDimDelay = { sec -> scope.launch { Prefs.setDimDelay(sec) } },
                onAlarmMode = { m -> scope.launch { Prefs.setAlarmMode(m) } },
                onClose = { showDisplayPane = false },
            )
          }
        }
    }

    // ---- sheets & dialogs ---------------------------------------------------
    if (showModeSheet) {
        ModeSheet(
            mode = mode,
            timerSec = timerSec,
            clockStyle = clockStyleId,
            onPick = { m, t ->
                mode = m
                timerSec = t
            },
            onClockStyle = { id -> scope.launch { Prefs.setClockStyle(id) } },
            onOpenFocusSettings = {
                showModeSheet = false
                showSettingsSheet = true
            },
            onDismiss = { showModeSheet = false },
        )
    }

    if (showSettingsSheet) {
        val nm = remember { context.getSystemService(NotificationManager::class.java) }
        FocusSettingsSheet(
            cameraOn = cameraOnPref,
            autoDim = autoDim,
            dimVideo = dimVideoBrightness,
            dimClock = dimClockBrightness,
            dimDelaySec = dimDelaySec,
            alarmMode = alarmMode,
            speed = speed,
            blockedApps = blockedApps.size,
            dndGranted = nm?.isNotificationPolicyAccessGranted == true,
            recording = recording,
            onCameraOn = { on ->
                scope.launch { Prefs.setCameraOn(on) }
                if (on && !camGranted) permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
            },
            onAutoDim = { on -> scope.launch { Prefs.setAutoDim(on) } },
            onDimVideo = { v -> scope.launch { Prefs.setDimVideoBrightness(v) } },
            onDimClock = { v -> scope.launch { Prefs.setDimClockBrightness(v) } },
            onDimDelay = { sec -> scope.launch { Prefs.setDimDelay(sec) } },
            onAlarmMode = { m -> scope.launch { Prefs.setAlarmMode(m) } },
            onSpeed = { v -> scope.launch { Prefs.setSpeed(v) } },
            onOpenDndAccess = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            },
            onOpenSettings = {
                showSettingsSheet = false
                nav.navigate(Routes.SETTINGS)
            },
            onDismiss = { showSettingsSheet = false },
        )
    }

}

/** A mutable holder that never takes part in snapshot observation. */
private class Ref<T>(var value: T)

/** What the big clock reads, before and during a session. */
private fun clockSeconds(session: ActiveSession?, mode: SessionMode, timerSec: Long): Long =
    session?.displaySec ?: when (mode) {
        SessionMode.STOPWATCH -> 0L
        SessionMode.TIMER -> timerSec
        SessionMode.POMODORO -> POMODORO_FOCUS_SEC
    }

private fun modeIcon(mode: SessionMode) = when (mode) {
    SessionMode.STOPWATCH -> Icons.Rounded.AvTimer
    SessionMode.TIMER -> Icons.Rounded.HourglassBottom
    SessionMode.POMODORO -> Icons.Rounded.Timer
}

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
private fun CameraPreview(modifier: Modifier = Modifier) {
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
