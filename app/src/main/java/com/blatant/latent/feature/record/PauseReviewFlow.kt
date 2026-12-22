@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.blatant.latent.feature.record

import com.blatant.latent.core.ui.NativeIcons
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CropRotate
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatClock
import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.feature.edit.VideoEdits
import com.blatant.latent.feature.session.CoveredVideo
import com.blatant.latent.feature.session.LocalVideoFrameCover
import com.blatant.latent.feature.session.rememberLocalVideoFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A small video surface backed by ExoPlayer. With [replayButton] the clip
 * plays once, stops on its last frame and shows a centered play button that
 * starts it again from the top (pause and review never loop).
 *
 * [version] reloads the same [path] when the file was rewritten in place
 * (each pause stitches the new footage into the session's one clip file).
 */
@Composable
internal fun ClipPlayer(
    path: String?,
    modifier: Modifier = Modifier,
    looping: Boolean = true,
    playing: Boolean = true,
    speed: Float = 1f,
    version: Any? = null,
    replayButton: Boolean = false,
    onProgress: ((Long, Long) -> Unit)? = null,
    onPlayer: ((ExoPlayer) -> Unit)? = null,
) {
    val context = LocalContext.current
    var ended by remember(path, version) { mutableStateOf(false) }
    // A new player per clip/version: the surface re-arms its cover until this
    // player reports its own rendered first frame, and the old one is released
    // only after the shared listener detaches.
    val player = remember(path, version) {
        path?.let { filePath ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(java.io.File(filePath))))
                repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                playWhenReady = playing
            }
        }
    }
    DisposableEffect(player) {
        val p = player
        if (p == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                ended = playbackState == Player.STATE_ENDED
            }
        }
        p.addListener(listener)
        onDispose {
            p.removeListener(listener)
            runCatching { p.release() }
        }
    }
    LaunchedEffect(player) { if (player != null) onPlayer?.invoke(player) }
    LaunchedEffect(player, looping) {
        player?.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }
    LaunchedEffect(player, playing) { player?.playWhenReady = playing }
    LaunchedEffect(player, speed) { player?.let { runCatching { it.setPlaybackSpeed(speed) } } }
    if (onProgress != null) {
        LaunchedEffect(player) {
            val p = player ?: return@LaunchedEffect
            while (true) {
                onProgress(p.currentPosition.coerceAtLeast(0L), p.duration.coerceAtLeast(0L))
                delay(100)
            }
        }
    }
    val coverFrame = rememberLocalVideoFrame(
        source = path,
        version = version,
        cacheKey = "clip-cover-" + path.orEmpty(),
    )
    Box(modifier) {
        CoveredVideo(
            player = player,
            mediaKey = path to version,
            modifier = Modifier.fillMaxSize(),
            fitHint = false,
            autoFit = true,
            prepare = player != null,
            cover = { fit ->
                val frame = coverFrame
                if (frame != null) {
                    LocalVideoFrameCover(frame, fit, Modifier.fillMaxSize())
                } else if (path != null) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF2A2724)))
                }
            },
        )
        if (replayButton) {
            AnimatedVisibility(
                visible = ended,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(role = Role.Button, onClickLabel = "Play again") {
                            ended = false
                            player?.let { p ->
                                p.seekTo(0L)
                                p.playWhenReady = true
                                p.play()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NativeIcons.Play, "Play again", Modifier.size(40.dp), tint = LatentColors.Paper)
                }
            }
        }
    }
}

/** The paused screen from pause-resume.jpg, replacing the old resume card. */
@Composable
internal fun PausedRecordingScreen(
    clipPath: String?,
    clipVersion: Long = 0L,
    remainingSec: Long,
    liveUsers: List<LiveNowUser>,
    showLockedIn: Boolean,
    onLockedInClick: () -> Unit,
    onClose: () -> Unit,
    onResume: () -> Unit,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
    onLockedInBottom: (Float) -> Unit = {},
    resumeCountdown: Int? = null,
) {
    val m = remainingSec.coerceAtLeast(0) / 60
    val s = remainingSec.coerceAtLeast(0) % 60
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {}
    ) {
        // Timelapse so far plays full screen behind, once, then offers a replay.
        var progress by remember { mutableFloatStateOf(0f) }
        ClipPlayer(
            path = clipPath,
            modifier = Modifier.fillMaxSize(),
            looping = false,
            playing = true,
            version = clipVersion,
            replayButton = true,
            onProgress = { pos, dur ->
                if (dur > 0) progress = (pos.toFloat() / dur).coerceIn(0f, 1f)
            },
        )
        // 3-2-1 before actually resuming. Declared above the top pill, X and
        // bottom controls so those stay reachable to cancel, while the preview
        // and record button underneath cannot be double-tapped.
        if (resumeCountdown != null) {
            RecordCountdownOverlay(secondsLeft = resumeCountdown)
        }
        // Top countdown pill, center.
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .topSafePadding()
                .padding(top = 16.dp)
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.62f))
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = LatentColors.Accent)) {
                        append("%d:%02d".format(m, s))
                    }
                    append(" left to resume")
                },
                style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                color = LatentColors.Paper,
                textAlign = TextAlign.Center,
            )
            Text(
                "before it automatically ends as a draft",
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Paper.copy(alpha = 0.92f),
                textAlign = TextAlign.Center,
            )
        }
        // Locked In pill under the countdown, only if it was on.
        if (showLockedIn && liveUsers.isNotEmpty()) {
            LockedInPill(
                users = liveUsers,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .topSafePadding()
                    .padding(top = 86.dp)
                    .onGloballyPositioned { onLockedInBottom(it.boundsInRoot().bottom) },
                onClick = onLockedInClick,
            )
        }
        // X top left cancels.
        Box(
            Modifier
                .align(Alignment.TopStart)
                .topSafePadding()
                .padding(start = 14.dp, top = 14.dp)
                .size(40.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Cancel recording") { onClose() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(NativeIcons.Close, "Cancel recording", Modifier.size(22.dp), tint = LatentColors.Paper)
        }
        // Thin playback progress line above the bottom controls, tracking the clip.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 150.dp)
                .height(1.5.dp)
                .background(LatentColors.Paper.copy(alpha = 0.3f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(1.5.dp)
                    .background(LatentColors.Paper.copy(alpha = 0.9f))
            )
        }
        // Bottom: record button resumes, round check continues to review.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(150.dp),
        ) {
            RecordButton(
                recording = false,
                enabled = resumeCountdown == null,
                onClick = onResume,
                modifier = Modifier.align(Alignment.Center),
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 42.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "Finish and review") { onCheck() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(NativeIcons.Check, "Finish and review", Modifier.size(22.dp), tint = LatentColors.Paper)
            }
        }
    }
}

/** Cancel-this-recording sheet from pause-cancel-sheet.jpg. */
@Composable
internal fun CancelRecordingSheet(
    onDismiss: () -> Unit,
    onDiscard: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxSize(0.94f)
                .padding(horizontal = 22.dp)
                .padding(top = 12.dp, bottom = 26.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(44.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Text3.copy(alpha = 0.6f))
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "Cancel this recording?",
                style = LatentTypography.sansSemibold.copy(fontSize = 23.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "The session and its timelapse will be discarded. Nothing is saved.",
                style = LatentTypography.sans.copy(fontSize = 16.sp, lineHeight = 21.sp),
                color = LatentColors.Text2,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "Keep recording",
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Discard recording",
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onDiscard)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                color = LatentColors.Recording,
            )
        }
    }
}

/** Review screen from review-screen.jpg (after the paused check button). */
@Composable
internal fun ReviewScreen(
    clipPath: String?,
    clipVersion: Long = 0L,
    onClose: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editOpen by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    // Rotate is persisted as a new remuxed derivative, never over the original
    // clip, and committed when Next hands the session to Save session.
    var rotation by remember(clipPath) { mutableIntStateOf(0) }
    var rotatedPath by remember(clipPath) { mutableStateOf<String?>(null) }
    var rotating by remember(clipPath) { mutableStateOf(false) }
    var committing by remember(clipPath) { mutableStateOf(false) }
    val previewPath = rotatedPath ?: clipPath
    val previewVersion = clipVersion to rotation

    val rotateVideo: () -> Unit = {
        val source = clipPath
        if (source != null && !rotating && !committing) {
            val next = VideoEdits.nextRotation(rotation)
            rotating = true
            scope.launch {
                val produced = runCatching {
                    withContext(Dispatchers.IO) {
                        VideoEdits.rotateForPreview(context, source, next)
                    }
                }.getOrNull()
                if (next == 0 || produced != null) {
                    rotation = next
                    rotatedPath = produced
                } else {
                    Toast.makeText(context, "Couldn't rotate this video.", Toast.LENGTH_SHORT).show()
                }
                rotating = false
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {}
    ) {
        ClipPlayer(
            path = previewPath,
            modifier = Modifier.fillMaxSize(),
            looping = false,
            version = previewVersion,
            replayButton = true,
            onProgress = { pos, dur ->
                if (dur > 0) progress = (pos.toFloat() / dur).coerceIn(0f, 1f)
            },
        )
        if (rotating) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    Modifier.size(24.dp),
                    color = LatentColors.Paper,
                    strokeWidth = 2.dp,
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.TopStart)
                .topSafePadding()
                .padding(start = 14.dp, top = 14.dp)
                .size(40.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Close review", onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(NativeIcons.Close, "Close review", Modifier.size(22.dp), tint = LatentColors.Paper)
        }
        // Right tool column.
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .topSafePadding()
                .padding(end = 12.dp, top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ReviewTool(NativeIcons.Scissors, "Edit video") { editOpen = true }
            ReviewTool(
                Icons.Rounded.CropRotate,
                "Rotate",
                enabled = !rotating && !committing,
                onClick = rotateVideo,
            )
            ReviewTool(NativeIcons.EyeOff, "Hide")
            ReviewTool(NativeIcons.Sparkle, "Sparkle")
            ReviewTool(Icons.Rounded.Gesture, "Draw")
            ReviewTool(NativeIcons.TextFields, "Text")
        }
        // "+" add pill near the bottom of the video.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 152.dp)
                .width(120.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(50))
                .background(LatentColors.Control.copy(alpha = 0.86f))
                .clickable(role = Role.Button, onClickLabel = "Add") {},
            contentAlignment = Alignment.Center,
        ) {
            Text("+", style = LatentTypography.sans.copy(fontSize = 26.sp), color = LatentColors.Paper)
        }
        // Progress line at the video bottom.
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 122.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Played part over the rest, following the actual playback.
            Box(
                Modifier
                    .weight(1f)
                    .height(2.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Paper.copy(alpha = 0.3f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(LatentColors.Paper.copy(alpha = 0.85f))
                )
            }
        }
        // Next button. Rotation is committed before the session is saved so the
        // Save session row and Share export both see the rotated clip.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 18.dp, vertical = 34.dp)
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(50))
                .background(LatentColors.Paper)
                .clickable(enabled = !rotating && !committing, role = Role.Button) {
                    if (rotating || committing) return@clickable
                    val source = clipPath
                    if (source == null) {
                        onNext()
                        return@clickable
                    }
                    committing = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            if (rotation == 0) {
                                VideoEdits.clearPendingRotationForClip(context, source)
                            } else {
                                VideoEdits.savePendingRotation(context, source, rotation, rotatedPath)
                            }
                        }
                        committing = false
                        onNext()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (committing) "Saving\u2026" else "Next  \u2192",
                style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                color = LatentColors.Ink,
            )
        }
    }
    if (editOpen) {
        EditVideoSheet(
            clipPath = clipPath,
            clipVersion = clipVersion,
            previewPath = previewPath,
            rotation = rotation,
            rotating = rotating,
            onRotate = rotateVideo,
            onDismiss = { editOpen = false },
            onDone = { editOpen = false },
        )
    }
}

@Composable
private fun ReviewTool(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit = {},
) {
    Box(
        Modifier
            .size(46.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            Modifier.size(23.dp),
            tint = if (enabled) LatentColors.Paper else LatentColors.Text3.copy(alpha = 0.5f),
        )
    }
}

private data class VideoPiece(val start: Float, val end: Float)

private data class EditSnapshot(
    val pieces: List<VideoPiece>,
    val speed: Float,
)

/**
 * "Edit video" sheet from edit-video.jpg: filmstrip with gold trim handles and
 * a fixed white playhead, Split / Delete / Speed, undo, and duration updates.
 */
@Composable
internal fun EditVideoSheet(
    clipPath: String?,
    clipVersion: Long = 0L,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
    previewPath: String? = clipPath,
    rotation: Int = 0,
    rotating: Boolean = false,
    onRotate: (() -> Unit)? = null,
) {
    val pieces = remember { mutableStateListOf(VideoPiece(0f, 1f)) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    var speedOpen by remember { mutableStateOf(false) }
    var undoStack by remember { mutableStateOf(listOf<EditSnapshot>()) }
    // Playhead as a fraction of the SOURCE clip (the player plays the unedited
    // file), kept in step with playback so Split cuts where you are.
    var playheadFrac by remember { mutableFloatStateOf(0f) }
    var speedDragging by remember { mutableStateOf(false) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var playerRef by remember { mutableStateOf<ExoPlayer?>(null) }
    var showDeleteHint by remember { mutableStateOf(false) }
    var deletedFromSec by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()

    val sourceSec = (durationMs / 1000f).takeIf { it > 0.1f } ?: 6f
    fun effectiveSec(list: List<VideoPiece>, sp: Float): Float {
        val kept = list.sumOf { (it.end - it.start).toDouble() }.toFloat()
        return kept * sourceSec / sp.coerceAtLeast(0.1f)
    }
    fun totalSourceFraction(): Float = pieces.sumOf { (it.end - it.start).toDouble() }.toFloat()
    fun pushUndo() {
        undoStack = undoStack + EditSnapshot(pieces.toList(), speed)
    }
    LaunchedEffect(previewPath) { playing = true }
    LaunchedEffect(showDeleteHint) {
        if (showDeleteHint) {
            delay(1500)
            showDeleteHint = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Ink,
        contentColor = LatentColors.Paper,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 10.dp)
                    .width(44.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Text3.copy(alpha = 0.55f))
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Close editor", onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NativeIcons.Close, "Close editor", Modifier.size(24.dp), tint = LatentColors.Paper)
                }
                Text(
                    "Edit video",
                    Modifier.weight(1f),
                    style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                    color = LatentColors.Paper,
                    textAlign = TextAlign.Center,
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(LatentColors.Paper)
                        .clickable(role = Role.Button, onClick = onDone)
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) {
                    Text("Done", style = LatentTypography.sansSemibold.copy(fontSize = 15.sp), color = LatentColors.Ink)
                }
            }
            Spacer(Modifier.height(10.dp))
            // Preview.
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                ClipPlayer(
                    path = previewPath,
                    version = clipVersion to rotation,
                    modifier = Modifier
                        .heightIn(max = 430.dp)
                        .widthIn(max = 240.dp)
                        .fillMaxWidth(0.72f)
                        .clip(RoundedCornerShape(4.dp)),
                    looping = false,
                    playing = playing,
                    speed = speed,
                    onProgress = { pos, dur ->
                        positionMs = pos
                        durationMs = dur
                        if (dur > 0) playheadFrac = (pos.toFloat() / dur).coerceIn(0f, 1f)
                    },
                    onPlayer = { playerRef = it },
                )
                if (rotating) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            Modifier.size(22.dp),
                            color = LatentColors.Paper,
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }
            // Transport row: play, time, undo.
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = if (playing) "Pause" else "Play") {
                            playing = !playing
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playing) NativeIcons.Pause else NativeIcons.Play,
                        if (playing) "Pause" else "Play",
                        Modifier.size(24.dp),
                        tint = LatentColors.Paper,
                    )
                }
                Text(
                    "%s / %s".format(
                        formatClock((positionMs / 1000L).coerceAtLeast(0)),
                        formatClock(effectiveSec(pieces, speed).roundToInt().toLong()),
                    ),
                    Modifier.weight(1f),
                    style = LatentTypography.mono.copy(fontSize = 13.sp),
                    color = LatentColors.Paper,
                    textAlign = TextAlign.Center,
                )
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(enabled = undoStack.isNotEmpty(), role = Role.Button, onClickLabel = "Undo") {
                            val prev = undoStack.lastOrNull() ?: return@clickable
                            undoStack = undoStack.dropLast(1)
                            pieces.clear(); pieces.addAll(prev.pieces)
                            speed = prev.speed
                            selected = null
                            deletedFromSec = null
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NativeIcons.Undo,
                        "Undo",
                        Modifier.size(22.dp),
                        tint = if (undoStack.isEmpty()) LatentColors.Text3.copy(alpha = 0.4f) else LatentColors.Paper,
                    )
                }
            }
            // Length change label after a delete.
            val oldSec = deletedFromSec
            if (oldSec != null) {
                val newSec = effectiveSec(pieces, speed).roundToInt()
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${oldSec}s",
                        style = LatentTypography.sansSemibold.copy(
                            fontSize = 19.sp,
                            textDecoration = TextDecoration.LineThrough,
                        ),
                        color = LatentColors.Paper.copy(alpha = 0.7f),
                    )
                    Text(
                        "  \u2192  ",
                        style = LatentTypography.sansSemibold.copy(fontSize = 19.sp),
                        color = LatentColors.Paper.copy(alpha = 0.7f),
                    )
                    Text(
                        "${newSec}s",
                        style = LatentTypography.sansSemibold.copy(fontSize = 19.sp),
                        color = LatentColors.Paper,
                    )
                }
            }
            // Timeline: second labels, filmstrip pieces, gold handles, fixed playhead.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(116.dp),
            ) {
                val totalDur = effectiveSec(pieces, speed).coerceAtLeast(0.1f)
                // Second ruler labels above the strip.
                // Follows the strip's scroll instead of sharing its ScrollState:
                // two scrollables of different widths on one state fight over
                // maxValue and clamp each other.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clipToBounds()
                        .wrapContentWidth(Alignment.Start, unbounded = true)
                        .offset { IntOffset(-scroll.value, 0) },
                ) {
                    val step = 1f
                    var t = 0f
                    while (t <= totalDur + step) {
                        Box(Modifier.width(62.dp), contentAlignment = Alignment.CenterStart) {
                            Text(
                                formatClock(t.roundToInt().toLong()),
                                style = LatentTypography.mono.copy(fontSize = 11.sp),
                                color = LatentColors.Text2,
                            )
                        }
                        t += step
                    }
                }
                // The strip itself.
                Row(
                    Modifier
                        .padding(top = 22.dp)
                        .fillMaxWidth()
                        .height(66.dp)
                        .horizontalScroll(scroll),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Leading gold trim handle.
                    GoldHandle()
                    pieces.forEachIndexed { index, piece ->
                        val isSelected = selected == index
                        val w = (62.dp * max(0.35f, (piece.end - piece.start) * sourceSec / speed)).coerceAtLeast(48.dp)
                        Box(
                            Modifier
                                .width(w)
                                .height(64.dp)
                                .clip(RoundedCornerShape(if (isSelected) 10.dp else 2.dp))
                                .background(Color(0xFF2A2622))
                                .then(
                                    if (isSelected) Modifier.border(2.dp, LatentColors.Accent, RoundedCornerShape(10.dp))
                                    else Modifier
                                )
                                .clickable(role = Role.Button, onClickLabel = "Select piece ${index + 1}") {
                                    selected = if (selected == index) null else index
                                }
                                .padding(horizontal = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            // Simple filmstrip cells.
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                repeat(3) {
                                    Box(
                                        Modifier
                                            .width(w / 4 - 2.dp)
                                            .height(46.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Color(0xFF4A4239))
                                    )
                                }
                            }
                        }
                        GoldHandle()
                    }
                }
                // Fixed white playhead.
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 20.dp)
                        .width(2.dp)
                        .height(72.dp)
                        .background(Color.White)
                )
                if (showDeleteHint) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 2.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "Tap a piece to delete it",
                            style = LatentTypography.sans.copy(fontSize = 13.sp),
                            color = LatentColors.Paper,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (speedOpen) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("T", style = LatentTypography.mono.copy(fontSize = 13.sp), color = LatentColors.Text2)
                    Slider(
                        value = speed,
                        onValueChange = {
                            // One undo step per drag, holding the speed before it.
                            if (!speedDragging) {
                                pushUndo()
                                speedDragging = true
                            }
                            speed = it
                        },
                        onValueChangeFinished = { speedDragging = false },
                        valueRange = 0.5f..4f,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = LatentColors.Paper,
                            activeTrackColor = LatentColors.Accent,
                            inactiveTrackColor = LatentColors.Control,
                        ),
                    )
                    Text("R", style = LatentTypography.mono.copy(fontSize = 13.sp), color = LatentColors.Text2)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "%.1f\u00d7".format(speed),
                        style = LatentTypography.mono.copy(fontSize = 13.sp),
                        color = LatentColors.Paper,
                    )
                }
            }
            // Bottom tool row: Split, Delete, Speed.
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onRotate != null) {
                    EditTool(Icons.Rounded.CropRotate, "Rotate", enabled = !rotating) {
                        onRotate()
                    }
                }
                EditTool(NativeIcons.Scissors, "Split", enabled = true) {
                    // Split the piece containing the playhead (source position),
                    // never within a hair of an existing edge.
                    val at = playheadFrac.coerceIn(0f, 1f)
                    val edge = 0.02f * totalSourceFraction().coerceAtLeast(0.0001f)
                    val splitIdx = pieces.indexOfFirst { at > it.start + edge && at < it.end - edge }
                    val splitAt = at
                    if (splitIdx >= 0) {
                        pushUndo()
                        val p = pieces[splitIdx]
                        pieces.removeAt(splitIdx)
                        pieces.add(splitIdx, VideoPiece(p.start, splitAt))
                        pieces.add(splitIdx + 1, VideoPiece(splitAt, p.end))
                        selected = null
                    }
                }
                EditTool(NativeIcons.Trash, "Delete", enabled = true) {
                    val sel = selected
                    if (sel == null) {
                        showDeleteHint = true
                    } else {
                        val oldTotal = effectiveSec(pieces, speed).roundToInt()
                        if (pieces.size > 1) {
                            pushUndo()
                            pieces.removeAt(sel)
                            selected = null
                            deletedFromSec = oldTotal
                        }
                    }
                }
                EditTool(NativeIcons.Clock, "Speed", enabled = true) {
                    speedOpen = !speedOpen
                }
            }
        }
    }
}

@Composable
private fun GoldHandle() {
    Box(
        Modifier
            .width(10.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(LatentColors.Accent),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(1.5.dp).height(18.dp).background(LatentColors.Ink.copy(alpha = 0.55f)))
    }
}

@Composable
private fun EditTool(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            icon,
            label,
            Modifier.size(24.dp),
            tint = if (enabled) LatentColors.Paper else LatentColors.Text3,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = if (enabled) LatentColors.Paper else LatentColors.Text3,
        )
    }
}
