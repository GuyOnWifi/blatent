package com.blatant.latent.feature.record

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import com.blatant.latent.record.PauseReason
import com.blatant.latent.record.RecordController
import com.blatant.latent.record.SessionManager
import com.blatant.latent.record.SessionMode
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long you can leave the screen untouched before the dim countdown starts. */
private const val DIM_IDLE_MS = 4_000L
private const val DIM_COUNTDOWN_SEC = 5
private const val DIM_BRIGHTNESS = 0.0f   // "Screen off" must go dark, not glow at 15%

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
    val finishedId by RecordController.finishedId.collectAsStateWithLifecycle()
    val silenced by RecordController.notificationsSilenced.collectAsStateWithLifecycle()
    val cameraOnPref by Prefs.cameraOn.collectAsStateWithLifecycle(initialValue = true)
    val autoDim by Prefs.autoDim.collectAsStateWithLifecycle(initialValue = true)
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
    var locked by rememberSaveable { mutableStateOf(false) }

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

    fun wake() {
        lastTouch.set(System.currentTimeMillis())
        dimmed = false
        dimCountdown = null
        wakeTick++
    }

    LaunchedEffect(running, autoDim, wakeTick) {
        dimCountdown = null
        dimmed = false
        if (!running || !autoDim) return@LaunchedEffect
        // wait until you stop touching it
        while (System.currentTimeMillis() - lastTouch.get() < DIM_IDLE_MS) {
            delay(200)
        }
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
        dimmed = true
    }

    val view = LocalView.current
    DisposableEffect(recording) {
        view.keepScreenOn = recording
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(dimmed) {
        val window = context.findActivity()?.window
        fun setBrightness(value: Float) {
            window ?: return
            window.attributes = window.attributes.apply { screenBrightness = value }
        }
        setBrightness(if (dimmed) DIM_BRIGHTNESS else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        onDispose { setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }

    // ---- the screen --------------------------------------------------------
    Box(
        Modifier
            .fillMaxSize()
            .background(if (showCamera) LatentColors.Ink else Color.Black)
            .pointerInput(Unit) {
                // watch every touch without stealing it, to reset the dim timer
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            lastTouch.set(System.currentTimeMillis())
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

        // top right column: adjust, lock, edit, record dot
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 6.dp, end = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            OverlayIcon(
                Icons.Rounded.Tune,
                contentDescription = "Focus settings",
                onClick = { showSettingsSheet = true },
                enabled = !locked,
                size = 22,
            )
            OverlayIcon(
                Icons.Rounded.Lock,
                contentDescription = if (locked) "Unlock controls" else "Lock controls",
                onClick = { locked = !locked },
                size = 22,
                tint = if (locked) LatentColors.Accent else LatentColors.Paper,
            )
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
            )
            RecordStatusDot(recording)
        }

        // Clock in the middle of the screen, with the live friends pill under it.
        Column(
            Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SessionClock(
                text = formatRecordClock(clockSeconds(session, mode, timerSec)),
                caption = session?.phaseLabel
                    ?: if (session == null && mode == SessionMode.POMODORO) "ROUND 1 · FOCUS" else null,
                style = clockStyle,
            )
            if (liveNow.users.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                LockedInPill(
                    users = liveNow.users,
                    onClick = { nav.navigate(Routes.FRIENDS) },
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
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button, onClick = ::requestCamera),
                )
            }
        }

        // floating status cards, staggered like the iPhone
        AnimatedVisibility(
            visible = running && (silenced || blockedApps.isNotEmpty()),
            enter = fadeIn() + slideInHorizontally { -it / 3 },
            exit = fadeOut() + slideOutHorizontally { -it / 3 },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = 10.dp),
        ) {
            StatusChip(
                icon = Icons.Rounded.AppBlocking,
                title = "Apps blocked",
                subtitle = if (silenced) "notifications off" else "leaving pauses the clock",
            )
        }

        // bottom: dim toast, zoom stops, controls
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = bottomInset + 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(visible = dimCountdown != null, enter = fadeIn(), exit = fadeOut()) {
                DimToast(
                    secondsLeft = dimCountdown ?: 1,
                    icon = Icons.Rounded.Bedtime,
                    modifier = Modifier.padding(bottom = 14.dp),
                )
            }
            AnimatedVisibility(
                visible = running && !showCamera,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                CameraOffPill(modifier = Modifier.padding(bottom = 14.dp))
            }
            if (showCamera) {
                ZoomPill(
                    ratio = zoom.ratio,
                    minRatio = zoom.minRatio,
                    maxRatio = zoom.maxRatio,
                    onPick = { CameraRecorder.setZoom(it) },
                    modifier = Modifier.padding(bottom = 12.dp),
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
                    OverlayIcon(
                        icon = Icons.Rounded.Collections,
                        contentDescription = "Session library",
                        onClick = { nav.navigate(Routes.PROFILE) { launchSingleTop = true } },
                        enabled = !locked,
                    )
                    // While a session runs, the timer control is Pause: the clock model
                    // has always supported it, but nothing in the UI ever called it, so
                    // "pause" simply did not exist for the user.
                    if (recording) {
                        OverlayIcon(
                            icon = Icons.Rounded.Pause,
                            contentDescription = "Pause the clock",
                            onClick = { SessionManager.pause() },
                            enabled = running && !locked,
                        )
                    } else {
                        OverlayIcon(
                            icon = modeIcon(session?.mode ?: mode),
                            contentDescription = "Clock mode",
                            onClick = { showModeSheet = true },
                            enabled = !locked,
                        )
                    }
                }
                RecordButton(
                    recording = recording,
                    enabled = !saving && !locked,
                    onClick = {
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
                    },
                )
                // Right pair: lens flip first, then the camera toggle (hidden once a
                // session is recording, like native).
                val front by CameraRecorder.front.collectAsStateWithLifecycle()
                val lensLabel = stringResource(if (front) R.string.record_flip_front else R.string.record_flip_back)
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OverlayIcon(
                        icon = Icons.Rounded.Cameraswitch,
                        contentDescription = "Switch camera, ${lensLabel.lowercase()} camera",
                        onClick = { CameraRecorder.flipLens() },
                        enabled = showCamera && !locked,
                    )
                    if (!recording) {
                        OverlayIcon(
                            icon = if (cameraOn) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                            contentDescription = if (cameraOn) "Turn camera off" else "Turn camera on",
                            onClick = { toggleCamera() },
                            enabled = !locked,
                            tint = if (cameraOn) LatentColors.Accent else LatentColors.Paper,
                        )
                    }
                }
            }
        }

        // dimmed: one tap anywhere wakes the screen (and does nothing else)
        if (dimmed) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.985f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { wake() },
            )
        }

        AnimatedVisibility(
            visible = dimmed && running,
            enter = fadeIn() + slideInHorizontally { it / 3 },
            exit = fadeOut() + slideOutHorizontally { it / 3 },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 16.dp),
        ) {
            StatusChip(icon = Icons.Rounded.Bedtime, title = "Screen off", subtitle = "battery saved")
        }

        // paused: the clock stopped because you left, or you paused it
        val s = session
        if (s != null && !s.running && s.pauseReason != null && !s.done && !saving) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(LatentColors.Ink.copy(alpha = 0.72f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
                contentAlignment = Alignment.Center,
            ) {
                PausedCard(
                    title = if (s.pauseReason == PauseReason.LEFT_APP) "You left Latent" else "Paused",
                    clock = formatRecordClock(s.displaySec),
                    footnote = null,
                    leftAtSec = if (s.pauseReason == PauseReason.LEFT_APP) s.pausedAtSec else null,
                    onResume = { RecordController.resume(context) },
                    onFinish = { RecordController.finish(context) },
                    modifier = Modifier.padding(24.dp),
                )
            }
        }

        if (saving) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(LatentColors.Ink.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = LatentColors.Accent, strokeWidth = 2.dp)
                    Spacer(Modifier.height(14.dp))
                    Text("Saving your session", style = LatentTypography.serif.copy(fontSize = 22.sp))
                }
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
            speed = speed,
            blockedApps = blockedApps.size,
            dndGranted = nm?.isNotificationPolicyAccessGranted == true,
            recording = recording,
            onCameraOn = { on ->
                scope.launch { Prefs.setCameraOn(on) }
                if (on && !camGranted) permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
            },
            onAutoDim = { on -> scope.launch { Prefs.setAutoDim(on) } },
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
            // Show the whole 16:9 camera frame instead of FILL_CENTER's side
            // crop: 1.0× matches the wide native view and the preview framing
            // is exactly what ImageAnalysis records into the 720×1280 clip.
            scaleType = PreviewView.ScaleType.FIT_CENTER
            // SurfaceView, not TextureView: the camera's buffers go straight to
            // the compositor instead of through HWUI every frame. On the entry
            // transition the TextureView path was the one stalling RenderThread
            // on SyncStart/SwapBuffers for 20-70ms per frame.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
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
