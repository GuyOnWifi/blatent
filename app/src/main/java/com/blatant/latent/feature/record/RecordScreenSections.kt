package com.blatant.latent.feature.record

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import com.blatant.latent.R
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.record.CameraRecorder
import com.blatant.latent.record.SessionMode
import kotlin.math.roundToInt

/*
 * Layers of the Record screen, moved out of RecordScreen as-is. Each is drawn
 * inside RecordScreen's root Box, so they are BoxScope extensions and keep their
 * original alignment and z order.
 */

/** A whisper of shade at top and bottom so the clock and controls read on bright scenes. */
@Composable
internal fun BoxScope.RecordEdgeShade() {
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

/**
 * Dimming is per pixel. This full-screen black layer sits above ALL non-clock
 * UI (icons, pill, ring, controls, popout, preview) and below the clock group
 * (lifted to z 10 while dim shows), with alpha 1 - video/max. The panel runs at
 * max(video, clock), so non-clock pixels come out at Video Brightness (pure #000
 * when 0) and the clock alone is scaled by clock/max to land at Clock Brightness.
 */
@Composable
internal fun DimBlackLayer(progress: () -> Float, nonClockAlpha: Float) {
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(9f)
            .graphicsLayer {
                alpha = blackLayerAlpha(nonClockAlpha, progress())
            }
            .background(Color.Black)
    )
}

/**
 * Top icon group. Portrait: vertical column at top-right. Sideways: laid out as
 * a Row along the device's top edge with each glyph turned in place (no
 * rotating the container, so nothing pivots off screen). Upside down is reverse
 * portrait, so it uses the portrait layout. While the display pane is open only
 * the single highlighted sliders toggle stays (it closes the pane when tapped).
 */
@Composable
internal fun BoxScope.RecordTopIcons(
    uiOrientation: Int,
    showDisplayPane: Boolean,
    locked: Boolean,
    showLockedIn: Boolean,
    uprightRotation: State<Float>,
    onToggleDisplayPane: () -> Unit,
    onToggleLock: () -> Unit,
    onToggleLockedIn: () -> Unit,
    onDotCenter: (Offset) -> Unit,
) {
    val context = LocalContext.current
    val tuneIcon: @Composable () -> Unit = {
        OverlayIcon(
            NativeIcons.Sliders,
            contentDescription = if (showDisplayPane) "Hide display settings" else "Display settings",
            onClick = onToggleDisplayPane,
            enabled = !locked,
            size = 22,
            tint = if (showDisplayPane) LatentColors.Accent else LatentColors.Paper,
            uprightRotation = uprightRotation,
        )
    }
    val lockIcon: @Composable () -> Unit = {
        OverlayIcon(
            NativeIcons.Lock,
            contentDescription = if (locked) "Unlock controls" else "Lock controls",
            onClick = onToggleLock,
            size = 22,
            tint = if (locked) LatentColors.Accent else LatentColors.Paper,
            uprightRotation = uprightRotation,
        )
    }
    val pencilIcon: @Composable () -> Unit = {
        OverlayIcon(
            NativeIcons.PencilLine,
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
                onDotCenter(Offset(p.x + it.size.width / 2f, p.y + it.size.height / 2f))
            },
            onClick = onToggleLockedIn,
            clickLabel = if (showLockedIn) "Hide friends locked in" else "Show friends locked in",
            uprightRotation = uprightRotation,
        )
    }
    val topIconsList: List<@Composable () -> Unit> =
        if (showDisplayPane) listOf(tuneIcon)
        else listOf(tuneIcon, lockIcon, pencilIcon, dotIcon)
    // Sideways rows run along device x; see sidewaysTopIconOrder for why 270 flips.
    val sidewaysIcons = sidewaysTopIconOrder(uiOrientation, topIconsList)
    val z = if (showDisplayPane) 13f else 5f
    when (uiOrientation) {
        90 -> Row(
            Modifier
                .align(Alignment.TopStart)
                .topSafePadding()
                .padding(start = 6.dp, top = 8.dp)
                .zIndex(z),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sidewaysIcons.forEach { it() }
        }
        270 -> Row(
            // The user's visual top-left is the device's TopEnd; same corner
            // and inset as the portrait column, glyphs turned upright.
            Modifier
                .align(Alignment.TopEnd)
                .topSafePadding()
                .padding(top = 6.dp, end = 8.dp)
                .zIndex(z),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sidewaysIcons.forEach { it() }
        }
        else -> Column(
            Modifier
                .align(Alignment.TopEnd)
                .topSafePadding()
                .padding(top = 6.dp, end = 8.dp)
                .zIndex(z),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            topIconsList.forEach { it() }
        }
    }
}

/**
 * Bottom: camera-off pill, zoom stops and the control row. The row keeps its
 * device-fixed position; each glyph/label turns upright on the physical screen
 * instead of the row moving across the frame.
 */
@Composable
internal fun BoxScope.RecordBottomControls(
    recording: Boolean,
    running: Boolean,
    saving: Boolean,
    locked: Boolean,
    showCamera: Boolean,
    cameraOn: Boolean,
    clockMode: SessionMode,
    bottomInset: Dp,
    uprightRotation: State<Float>,
    onControlsTop: (Float) -> Unit,
    onLibrary: () -> Unit,
    onPause: () -> Unit,
    onClockMode: () -> Unit,
    onToggleCamera: () -> Unit,
    onRecord: () -> Unit,
    uiOrientation: Int = 0,
    onCancel: () -> Unit = {},
    priming: Boolean = false,
    ringProgress: Float = 1f,
) {
    // During resume priming the paused session is still not running: show the
    // live idle look (yellow circle, normal controls) but freeze every action
    // so a double tap cannot start a second session or cancel the countdown.
    val activeRecording = recording && !priming
    val zoom by CameraRecorder.zoom.collectAsStateWithLifecycle()
    val front by CameraRecorder.front.collectAsStateWithLifecycle()
    val lensLabel = stringResource(if (front) R.string.record_flip_front else R.string.record_flip_back)
    // Newest draft, if any: the bottom-left button shows its poster instead of
    // the plain drafts glyph. repo.drafts is already newest-first.
    val repo = remember { SessionRepository(AppDatabase.instance) }
    val drafts by remember(repo) { repo.drafts }.collectAsStateWithLifecycle(initialValue = emptyList())
    val newestDraft = drafts.firstOrNull()

    // Locking in fades the drafts (library) and camera on/off buttons out;
    // they fade back when the session ends. They keep their slots, so the
    // record button and its neighbours never shift.
    val idleAlpha by animateFloatAsState(
        targetValue = if (activeRecording) 0f else 1f,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "idleControlsAlpha",
    )
    // Sideways while recording, the X (cancel) takes the faded slot that sits in
    // the user's top corner by the record controls: the library slot at 90, the
    // camera slot at 270 (the top icons hold the opposite top corner).
    val cancelSlot = if (activeRecording) sidewaysCancelSlot(uiOrientation) else CancelSlot.None
    val cancelControl: @Composable () -> Unit = {
        Box(Modifier.graphicsLayer { alpha = 1f - idleAlpha }) {
            OverlayIcon(
                icon = NativeIcons.Close,
                contentDescription = "Cancel recording",
                onClick = { if (!priming) onCancel() },
                enabled = !locked,
                uprightRotation = uprightRotation,
            )
        }
    }
    val libraryControl: @Composable () -> Unit = {
        if (cancelSlot == CancelSlot.Library) cancelControl()
        else Box(Modifier.graphicsLayer { alpha = idleAlpha }) {
            val draft = newestDraft
            if (draft != null) {
                DraftsThumbnailButton(
                    session = draft,
                    // Guarded instead of disabled so the button fades, not greys.
                    onClick = { if (!activeRecording && !priming) onLibrary() },
                    enabled = !locked,
                    uprightRotation = uprightRotation,
                )
            } else {
                OverlayIcon(
                    icon = NativeIcons.Drafts,
                    contentDescription = "Session library",
                    // Guarded instead of disabled so the glyph fades, not greys.
                    onClick = { if (!activeRecording && !priming) onLibrary() },
                    enabled = !locked,
                    uprightRotation = uprightRotation,
                )
            }
        }
    }
    val clockControl: @Composable () -> Unit = {
        // While a session runs, the timer control is Pause.
        if (activeRecording) {
            OverlayIcon(
                icon = NativeIcons.Pause,
                contentDescription = "Pause the clock",
                // Pause opens the same 15-minute paused/resume screen as stop.
                onClick = { if (!priming) onPause() },
                enabled = running && !locked,
                uprightRotation = uprightRotation,
            )
        } else {
            OverlayIcon(
                icon = modeIcon(clockMode),
                contentDescription = "Clock mode",
                onClick = { if (!priming) onClockMode() },
                enabled = !locked,
                uprightRotation = uprightRotation,
            )
        }
    }
    val flipControl: @Composable () -> Unit = {
        OverlayIcon(
            icon = NativeIcons.FlipCamera,
            contentDescription = "Switch camera, ${lensLabel.lowercase()} camera",
            onClick = { if (!priming) CameraRecorder.flipLens() },
            enabled = showCamera && !locked,
            uprightRotation = uprightRotation,
        )
    }
    val cameraControl: @Composable () -> Unit = {
        // Fades out once a session is recording, like native.
        if (cancelSlot == CancelSlot.Camera) cancelControl()
        else Box(Modifier.graphicsLayer { alpha = idleAlpha }) {
            OverlayIcon(
                icon = if (cameraOn) NativeIcons.Videocam else NativeIcons.VideocamOff,
                contentDescription = if (cameraOn) "Turn camera off" else "Turn camera on",
                onClick = { if (!activeRecording && !priming) onToggleCamera() },
                enabled = !locked,
                tint = if (cameraOn) LatentColors.Accent else LatentColors.Paper,
                uprightRotation = uprightRotation,
            )
        }
    }

    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .onGloballyPositioned { onControlsTop(it.positionInRoot().y) }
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
            // Keep the selector in the same spot in every orientation; only its
            // labels counter-rotate in place inside the capsule.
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
                recording = activeRecording,
                enabled = !saving && !locked && !priming,
                onClick = { if (!priming) onRecord() },
                modifier = Modifier.uprightCounterRotation(uprightRotation),
                ringProgress = if (priming) ringProgress else 1f,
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
}

/**
 * While the Locked In list is open the rest of the screen (preview, clock,
 * controls, icons) dims a little; the pill keeps its spot and its light through
 * a cutout ([hole]). A tap on the shade closes the list.
 */
@Composable
internal fun LiveListScrim(listOpen: Boolean, hole: Rect?, onDismiss: () -> Unit) {
    val listScrim by animateFloatAsState(
        targetValue = if (listOpen) 1f else 0f,
        animationSpec = tween(200),
        label = "lockedListScrim",
    )
    if (listScrim > 0f) {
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
                    ) { onDismiss() } else Modifier
                ),
        )
    }
}

/**
 * The Locked In list, dropped from its pill ([anchorPx], root-relative) and over
 * the preview. It grows with its rows, may cover the record controls, and stops
 * above the nav pill; past that only the rows scroll.
 *
 * Sideways the card is counter-rotated, so "below the pill" as the user sees it
 * runs along device x: the card hangs off the pill's [pillBounds] edge on the
 * user's bottom side, centred on the pill, and its height is capped to the room
 * between the pill and the user's bottom edge, so it never covers the pill or
 * the clock above it.
 */
@Composable
internal fun LiveListPopout(
    users: List<LiveNowUser>,
    anchorPx: Float,
    rootHeightPx: Int,
    bottomInset: Dp,
    uiOrientation: Int,
    uprightRotation: State<Float>,
    onSettings: () -> Unit,
    onHide: () -> Unit,
    onProfile: ((String) -> Unit)? = null,
    pillBounds: Rect? = null,
    rootWidthPx: Int = 0,
) {
    val density = LocalDensity.current
    val gap = with(density) { 4.dp.roundToPx() }
    if (isSideways(uiOrientation) && pillBounds != null && rootWidthPx > 0) {
        val marginPx = with(density) { 12.dp.toPx() }
        val room = sidewaysListPlacement(
            uiOrientation = uiOrientation,
            pillLeft = pillBounds.left,
            pillRight = pillBounds.right,
            pillCenterY = pillBounds.center.y,
            rootWidthPx = rootWidthPx.toFloat(),
            gapPx = gap.toFloat(),
            marginPx = marginPx,
            cardHeightPx = 0f,
        ).roomPx
        val maxListHeight = with(density) { room.toDp() }.coerceAtLeast(96.dp)
        Box(Modifier.fillMaxSize().zIndex(6f)) {
            LockedInPopout(
                users = users,
                maxHeight = maxListHeight,
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val card = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        val at = sidewaysListPlacement(
                            uiOrientation = uiOrientation,
                            pillLeft = pillBounds.left,
                            pillRight = pillBounds.right,
                            pillCenterY = pillBounds.center.y,
                            rootWidthPx = rootWidthPx.toFloat(),
                            gapPx = gap.toFloat(),
                            marginPx = marginPx,
                            cardHeightPx = card.height.toFloat(),
                        )
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            card.place(
                                (at.centerX - card.width / 2f).roundToInt(),
                                (at.centerY - card.height / 2f).roundToInt(),
                            )
                        }
                    }
                    .uprightCounterRotation(uprightRotation),
                onSettings = onSettings,
                onHide = onHide,
                onProfile = onProfile,
            )
        }
        return
    }
    val maxListHeight = with(density) {
        val room = (rootHeightPx - anchorPx - gap).toDp() - bottomInset - 12.dp
        room.coerceAtLeast(120.dp)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .zIndex(6f)
            .offset { IntOffset(0, anchorPx.roundToInt() + gap) },
        contentAlignment = Alignment.TopCenter,
    ) {
        LockedInPopout(
            users = users,
            maxHeight = maxListHeight,
            modifier = Modifier.uprightCounterRotation(uprightRotation),
            onSettings = onSettings,
            onHide = onHide,
            onProfile = onProfile,
        )
    }
}

/** Dimmed: one tap anywhere wakes the screen (and does nothing else). */
@Composable
internal fun DimWakeCatcher(onWake: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            // Above everything (icons 5, popout 6, black layer 9, clock group 10):
            // a tap in the dark must only wake, never hit an unseen control.
            .zIndex(11f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onWake() },
    )
}

/** Nothing to tap while the session is being written. */
@Composable
internal fun SavingOverlay(uprightRotation: State<Float>) {
    Box(
        Modifier
            .fillMaxSize()
            // Over the top icons (5) and the popout (6).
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

internal fun modeIcon(mode: SessionMode) = when (mode) {
    SessionMode.STOPWATCH -> NativeIcons.Stopwatch
    SessionMode.TIMER -> NativeIcons.Hourglass
    SessionMode.POMODORO -> NativeIcons.Clock
}
