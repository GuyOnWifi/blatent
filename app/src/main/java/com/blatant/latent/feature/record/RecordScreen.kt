package com.blatant.latent.feature.record

import com.blatant.latent.core.ui.NativeIcons
import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.concurrent.atomic.AtomicLong
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.data.LiveNowState
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.record.CameraRecorder
import com.blatant.latent.record.RecordController
import com.blatant.latent.record.SessionManager
import com.blatant.latent.record.SessionMode
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Dimming fades in over this long instead of switching at once. */
private const val DIM_FADE_MS = 1_800
/** A wake fades the dim (and the clock group's move) back out over this long. */
private const val WAKE_FADE_MS = 450
// Dim brightness is computed from the two sliders: the panel runs at the
// brighter of them and the other group's pixels are scaled down to match.
// Pure rules (orientation, dimming, clock, resume window) live in
// RecordScreenLogic.kt; window/sensor effects in RecordScreenEffects.kt; the
// screen's layers in RecordScreenSections.kt; the preview in RecordCameraPreview.kt.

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
    val liveNow by remember { SocialRepository.shared.liveNow() }.collectAsStateWithLifecycle(initialValue = LiveNowState())

    var mode by rememberSaveable { mutableStateOf(SessionMode.STOPWATCH) }
    var timerSec by rememberSaveable { mutableLongStateOf(25L * 60) }
    var showModeSheet by rememberSaveable { mutableStateOf(false) }
    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    // The sliders button opens the display pane, not the focus sheet.
    var showDisplayPane by rememberSaveable { mutableStateOf(false) }
    var showCancelSheet by rememberSaveable { mutableStateOf(false) }
    var showDraftsSheet by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showDisplayPane) { showDisplayPane = false }
    var reviewOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = reviewOpen) { reviewOpen = false }
    var locked by rememberSaveable { mutableStateOf(false) }

    // Resume priming: 3-2-1 runs on the live Record page before a paused
    // session actually continues. Not saveable, so a recreated/left screen
    // never resumes on its own; resumePriming drives the live-page handoff and
    // the active job is the single-flight guard against duplicate Resume taps.
    var resumeCountdown by remember { mutableStateOf<Int?>(null) }
    var resumeCountdownJob by remember { mutableStateOf<Job?>(null) }
    var resumePriming by remember { mutableStateOf(false) }
    // Bumped on every start/cancel so a cancelled coroutine's cleanup callback
    // can never clear a newer countdown or confirm a stale replay.
    val resumeGeneration = remember { longArrayOf(0L) }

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
    val hostActivity = context.findActivity()
    RestoreOrientationOnExitEffect(hostActivity)
    ImmersiveSystemBarsEffect(hostActivity)

    // Physical orientation from the sensors (works with system auto-rotate off):
    // 0/90/180/270 clockwise from natural. Drives the in-place glyph rotation and
    // the camera's target rotation without touching the running session.
    val deviceOrientationState = remember { mutableIntStateOf(0) }
    val deviceOrientation by deviceOrientationState
    // Record (idle or recording) follows the sensor even with auto-rotate off;
    // paused, review and edit stay portrait-locked. The raw sensor pose still
    // feeds the clip's start orientation.
    val followsSensor = recordFollowsSensor(
        sessionActive = session != null,
        running = session?.running == true,
        resumeWindowActive = resumeWin.active,
        reviewOpen = reviewOpen,
        resumePriming = resumePriming,
    )
    val uiOrientation = uiOrientationFor(followsSensor, deviceOrientation)
    val glyphOrientation = glyphOrientationFor(uiOrientation)
    val uprightRotation = rememberUprightRotation(glyphOrientation)
    LockActivityOrientationEffect(hostActivity, uiOrientation)
    DeviceOrientationListenerEffect(deviceOrientationState)
    // The fine idle tick ring drains smoothly from full to empty across the
    // 3-2-1 priming countdown, then snaps back for normal idle/recording use.
    val resumeRing = remember { Animatable(1f) }
    LaunchedEffect(resumePriming) {
        if (resumePriming) {
            resumeRing.snapTo(1f)
            resumeRing.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = RECORD_COUNTDOWN_SEC * 1_000,
                    easing = LinearEasing,
                ),
            )
        } else {
            resumeRing.snapTo(1f)
        }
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

    // ---- resume countdown (3-2-1) -------------------------------------------
    // Purely a UI gate over the existing resume path: the session stays paused
    // (no time, no capture) and the window stays open while the live Record
    // page shows the countdown. Only a still-current, unblocked completion may
    // call resumeStoppedSession.
    fun cancelResumeCountdown() {
        resumeGeneration[0]++
        resumeCountdownJob?.cancel()
        resumeCountdownJob = null
        resumePriming = false
        resumeCountdown = null
    }

    fun resumeStillValid(targetId: String): Boolean {
        val live = SessionManager.state.value
        val window = RecordController.resumeWindow.value
        return live?.id == targetId && canConfirmResume(
            sessionId = live?.id,
            windowActive = window.active,
            windowSessionId = window.sessionId,
            sessionRunning = live?.running == true,
            sessionDone = live?.done == true,
            saving = RecordController.saving.value,
            remainingMs = window.remainingMs(),
        ) && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    }

    fun startResumeCountdown() {
        if (!canStartResumeCountdown(resumePriming, resumeCountdownJob?.isActive == true)) return
        val targetId = session?.id ?: return
        if (!resumeStillValid(targetId)) return
        val generation = resumeGeneration[0] + 1
        resumeGeneration[0] = generation
        // Hand off to the live Record page immediately; the clock and encoder
        // stay paused until the countdown actually completes.
        resumePriming = true
        resumeCountdown = RECORD_COUNTDOWN_SEC
        var job: Job? = null
        job = scope.launch {
            try {
                runRecordCountdown(
                    sleep = { delay(it) },
                    onCountdown = {
                        if (resumeGeneration[0] == generation) resumeCountdown = it
                    },
                    onFinished = {
                        val current = resumeGeneration[0] == generation && resumePriming
                        val blocked = reviewOpen || showCancelSheet || showDisplayPane
                        if (shouldConfirmResumeOnCountdownEnd(
                                countdownActive = current,
                                blocked = blocked,
                                canConfirm = resumeStillValid(targetId),
                            )
                        ) {
                            // Consume this run before resuming so the finally
                            // block and any stale callback cannot touch it.
                            resumeGeneration[0]++
                            if (resumeCountdownJob === job) resumeCountdownJob = null
                            resumePriming = false
                            resumeCountdown = null
                            RecordController.resumeStoppedSession(context)
                        } else if (current) {
                            cancelResumeCountdown()
                        }
                    },
                )
            } finally {
                if (resumeGeneration[0] == generation) {
                    resumePriming = false
                    resumeCountdown = null
                }
                if (resumeCountdownJob === job) resumeCountdownJob = null
            }
        }
        resumeCountdownJob = job
    }

    // Leaving the screen or backgrounding the app cancels the countdown so a
    // paused recording can never start itself while the user is elsewhere.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                cancelResumeCountdown()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            cancelResumeCountdown()
        }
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

    // If the resume window closes/expires, starts saving, or the same session
    // starts running by another path, drop any pending resume countdown.
    val resumableNow = session != null && canConfirmResume(
        sessionId = session?.id,
        windowActive = resumeWin.active,
        windowSessionId = resumeWin.sessionId,
        sessionRunning = session?.running == true,
        sessionDone = session?.done == true,
        saving = saving,
        remainingMs = resumeWin.remainingMs(),
    )
    LaunchedEffect(resumableNow) {
        if (!resumableNow) cancelResumeCountdown()
    }
    LaunchedEffect(showCancelSheet, reviewOpen, showDisplayPane) {
        if (showCancelSheet || reviewOpen || showDisplayPane) cancelResumeCountdown()
    }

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
            cancelResumeCountdown()
            // The pane owns the screen; the friends list must not float over it.
            showLiveList = false
        }
    }

    // Video Brightness 100 means the screen never dims.
    val neverDims = DimLevels.neverDims(dimVideoBrightness)
    LaunchedEffect(running, autoDim, wakeTick, dimDelaySec, showDisplayPane, neverDims) {
        dimCountdown = null
        dimmed = false
        if (!autoDimAllowed(running, autoDim, showDisplayPane, neverDims)) return@LaunchedEffect
        val dim = runDimCycle(
            idleMs = dimDelaySec * 1_000L,
            lastTouchMs = { lastTouch.get() },
            nowMs = { System.currentTimeMillis() },
            sleep = { delay(it) },
            // The "Dimming in N seconds" notice shows once per recording session.
            claimNotice = {
                val noticeSession = session?.id
                noticeSession != null && Prefs.claimDimNotice(noticeSession)
            },
            onCountdown = { dimCountdown = it },
        )
        if (dim) dimmed = true
    }

    KeepScreenOnEffect(recording)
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
    // The viewfinder is hidden under opaque black only once the dim fade has
    // finished and Video Brightness is 0; stop it streaming then so it saves power.
    val previewSuspended by remember(dimmed, previewing, dimVideoBrightness) {
        derivedStateOf {
            shouldSuspendPreview(
                dimmed = dimmed,
                dimProgress = dimProgress.value,
                previewing = previewing,
                videoBrightness = dimVideoBrightness,
            )
        }
    }

    ResetBrightnessOnExitEffect()
    DimBacklightEffect(previewing, dimLevels.panel, sysBrightness, dimProgress)

    // ---- timer alarm -------------------------------------------------------
    TimerAlarmEffect(timerDone(session), alarmMode, alarmStopped)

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
        // Native shows the camera in a rounded viewer, never under the status
        // bar/cutout and never under the bottom nav pill; the controls may sit
        // over its lower edge. Clipped so it never spills into a neighbouring
        // pager page while swiping.
        if (showCamera) {
            // Native viewer: exact 9:16 at full screen width (no side margins),
            // rounded, starting just below the status bar/cutout, running under
            // the record controls but stopping above the nav pill. Clipped so it
            // never spills into a neighbouring pager page while swiping.
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(TopSafeInsets)
                    .padding(bottom = bottomInset)
            ) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(24.dp))
                ) {
                    CameraPreview(
                        Modifier.fillMaxSize(),
                        previewSuspended = previewSuspended,
                    )
                }
            }
        }

        // a whisper of shade at top and bottom so the clock and controls read on bright scenes
        if (showCamera) RecordEdgeShade()

        // Per-pixel dim: black layer above all non-clock UI, below the clock group.
        if (dimShown) DimBlackLayer(progress = { dimProgress.value }, nonClockAlpha = dimNonClockAlpha)

        // The paused screen is laid out in device portrait (its X, countdown and
        // buttons do not move), so the icons keep the portrait column there too;
        // the sideways rows would land on its X (90) or its buttons (270).
        RecordTopIcons(
            uiOrientation = uiOrientation,
            showDisplayPane = showDisplayPane,
            locked = locked,
            showLockedIn = showLockedIn,
            uprightRotation = uprightRotation,
            onToggleDisplayPane = { showDisplayPane = !showDisplayPane },
            onToggleLock = { locked = !locked },
            onToggleLockedIn = { showLockedIn = !showLockedIn },
            onDotCenter = { dotCenter = it },
        )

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
        // scale does not wobble as digits tick. A new length (59:59 -> 1:00:00,
        // 9:59 -> 10:00) has no width yet: hold the previous scale targets
        // until onSizeChanged measures this text instead of using the old text's
        // width (which overshot and then animated back).
        val clockRefWidths = remember { mutableStateMapOf<String, Int>() }
        val clockKey = "${clockStyle.id}:${clockText.length}"
        val shortSidePx = minOf(rootWidthPx, rootHeightPx).toFloat()
        var heldClockTargets by remember { mutableStateOf(ClockScaleTargets()) }
        val clockTargets = clockScaleTargets(
            measuredForKey = clockRefWidths[clockKey],
            running = running,
            shortSidePx = shortSidePx,
            previous = heldClockTargets,
        )
        SideEffect {
            if (heldClockTargets != clockTargets) heldClockTargets = clockTargets
        }
        val activeScaleTarget = clockTargets.active
        val dimScaleTarget = clockTargets.dim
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
        fun clockLayerAlpha(): Float = dimLayerAlpha(dimClockAlpha, dimProgress.value)
        fun otherLayerAlpha(): Float = dimLayerAlpha(dimNonClockAlpha, dimProgress.value)
        val groupLiftPx = with(LocalDensity.current) { 64.dp.toPx() }
        // Sideways the group hangs from the user's top edge (the device's left
        // edge at 90, its right edge at 270) instead of the screen's middle.
        val sidewaysTopPx = with(LocalDensity.current) { SIDEWAYS_CLOCK_TOP.toPx() }
        val sideSign by animateFloatAsState(
            targetValue = sidewaysShiftSign(glyphOrientation),
            animationSpec = tween(250, easing = FastOutSlowInEasing),
            label = "clockSideways",
        )
        // The resume countdown replaces the clock on the live page so the two
        // never stack; everything underneath stays the live preview/controls.
        if (!resumePriming) Column(
            Modifier
                .align(Alignment.Center)
                .zIndex(if (dimShown) 10f else 0f)
                .onSizeChanged { groupHeightPx = it.height }
                .graphicsLayer {
                    // Resting spot: portrait sits 64dp above centre; sideways
                    // the group's top (clock grown to its scale) sits
                    // SIDEWAYS_CLOCK_TOP below the user's top edge.
                    val side = kotlin.math.abs(sideSign)
                    val restX = sideSign * sidewaysRestOffsetPx(
                        rootWidthPx.toFloat(), groupHeightPx.toFloat(), belowClockShift(), sidewaysTopPx,
                    )
                    val restY = -groupLiftPx * (1f - side)
                    // Dimmed: slide (in screen space) so the clock's centre
                    // lands on the screen's centre. The clock's centre relative
                    // to the group centre is turned with the group.
                    val t = dimLayout.value
                    val local = clockSize.height / 2f - groupHeightPx / 2f
                    val rad = Math.toRadians(uprightRotation.value.toDouble())
                    val dimX = local * kotlin.math.sin(rad).toFloat()
                    val dimY = -local * kotlin.math.cos(rad).toFloat()
                    translationX = restX + (dimX - restX) * t
                    translationY = restY + (dimY - restY) * t
                }
                .graphicsLayer { rotationZ = uprightRotation.value }
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SessionClock(
                text = clockText,
                caption = clockCaption(session, mode),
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
                        icon = NativeIcons.Moon,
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
                    expanded = showLiveList,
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
                    icon = NativeIcons.VideocamOff,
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
                icon = NativeIcons.Phone,
                title = "Apps blocked",
                subtitle = if (silenced) "notifications off" else "leaving pauses the clock",
                modifier = Modifier.uprightCounterRotation(uprightRotation),
            )
        }

        val finishOrStart: () -> Unit = {
            if (!resumePriming) {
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
        }

        // bottom: zoom stops and controls
        RecordBottomControls(
            recording = recording,
            running = running,
            saving = saving,
            locked = locked,
            showCamera = showCamera,
            cameraOn = cameraOn,
            clockMode = session?.mode ?: mode,
            bottomInset = bottomInset,
            uprightRotation = uprightRotation,
            onControlsTop = { controlsTopPx = it },
            onLibrary = { showDraftsSheet = true },
            onPause = { RecordController.finish(context) },
            onClockMode = { showModeSheet = true },
            onToggleCamera = { toggleCamera() },
            onRecord = finishOrStart,
            uiOrientation = uiOrientation,
            onCancel = { showCancelSheet = true },
            priming = resumePriming,
            ringProgress = resumeRing.value,
        )

        if (resumePriming && resumeCountdown != null) {
            RecordCountdownOverlay(
                secondsLeft = resumeCountdown ?: RECORD_COUNTDOWN_SEC,
                modifier = Modifier.zIndex(4f),
                uprightRotation = uprightRotation,
            )
        }

        // While the Locked In list is open the rest of the screen dims a little;
        // the pill keeps its spot and its light through a cutout.
        val listOpen = showLiveList && liveNow.users.isNotEmpty()
        LiveListScrim(
            listOpen = listOpen,
            hole = if (resumeWin.active) null else pillBounds,
            onDismiss = { showLiveList = false },
        )

        // The Locked In list, dropped from its pill and over the preview.
        if (listOpen) {
            LiveListPopout(
                users = liveNow.users,
                anchorPx = liveListAnchorPx(resumeWin.active, pausedPillBottomPx, pillBottomPx),
                rootHeightPx = rootHeightPx,
                bottomInset = bottomInset,
                uiOrientation = uiOrientation,
                uprightRotation = uprightRotation,
                pillBounds = if (resumeWin.active) null else pillBounds,
                rootWidthPx = rootWidthPx,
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
                onProfile = { handle ->
                    showLiveList = false
                    nav.navigate(Routes.friend(handle))
                },
            )
        }

        // dimmed: one tap anywhere wakes the screen (and does nothing else)
        if (dimmed) DimWakeCatcher(onWake = { wake() })

        // Paused / stopped session (15-minute window): the recorded timelapse
        // plays full screen with the countdown, top icons, resume record button,
        // check-to-review and cancel sheet. Replaces the old resume card.
        // Not composed under the review screen: two video SurfaceViews stacked
        // behind the window have no reliable order, so review could show the
        // paused clip instead of its own.
        if (showPausedScreen(resumeWin.active, reviewOpen, resumePriming)) {
            PausedRecordingScreen(
                clipPath = resumeWin.clipPath,
                clipVersion = resumeWin.clipVersion,
                remainingSec = resumeWin.remainingSec,
                liveUsers = liveNow.users,
                showLockedIn = showLockedIn,
                onLockedInClick = { showLiveList = !showLiveList },
                onLockedInBottom = { bottom -> pausedPillBottomPx = bottom - rootTopPx },
                onClose = {
                    cancelResumeCountdown()
                    showCancelSheet = true
                },
                onResume = { startResumeCountdown() },
                onCheck = {
                    cancelResumeCountdown()
                    reviewOpen = true
                },
                modifier = Modifier.zIndex(3f),
            )
        }
        if (showReviewScreen(resumeWin.active, reviewOpen)) {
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
                    cancelResumeCountdown()
                    showCancelSheet = false
                    reviewOpen = false
                    RecordController.discard(context)
                },
            )
        }

        // A paused session always lives in the resume window, so leaving the app
        // or a restored-after-kill session lands on PausedRecordingScreen.
        val s = session
        val needsWindow = needsResumeWindow(s, saving, resumeWin.active)
        LaunchedEffect(needsWindow, s?.id) {
            if (needsWindow) RecordController.ensureResumeWindow(context)
        }

        if (saving) SavingOverlay(uprightRotation)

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
    if (showDraftsSheet) {
        DraftsSheet(
            onDismiss = { showDraftsSheet = false },
            onOpen = { id ->
                showDraftsSheet = false
                nav.navigate(Routes.edit(id))
            },
        )
    }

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
