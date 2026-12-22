package com.blatant.latent.feature.edit

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.NativeIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen Cover picker from the native reference: a large live preview, a
 * sliding strip of extracted video frames with a fixed butter selection frame,
 * and an "Add from camera roll" action. Confirm writes a brand-new JPEG and
 * hands its path back; cancel writes nothing and leaves the original media alone.
 */
@Composable
internal fun CoverPicker(
    sessionId: String,
    videoPath: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var durationMs by remember(videoPath) { mutableLongStateOf(0L) }
    var frames by remember(videoPath) { mutableStateOf<List<Bitmap?>>(emptyList()) }
    var loadingFrames by remember(videoPath) { mutableStateOf(videoPath != null) }
    var preview by remember(videoPath) { mutableStateOf<Bitmap?>(null) }
    var previewLoading by remember(videoPath) { mutableStateOf(videoPath != null) }
    var photo by remember(videoPath) { mutableStateOf<Bitmap?>(null) }
    var photoLoading by remember { mutableStateOf(false) }
    var photoMode by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val scroll = rememberScrollState()
    val frameWidth = 52.dp
    val frameHeight = 92.dp
    val density = LocalDensity.current
    val frameWidthPx = with(density) { frameWidth.toPx() }
    val frameCount = VideoCoverFrames.DEFAULT_FRAME_COUNT
    var centeredOnce by remember(videoPath) { mutableStateOf(false) }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            photoLoading = true
            error = null
            val decoded = withContext(Dispatchers.IO) {
                VideoCoverFrames.decodePickedImage(context, uri)
            }
            photoLoading = false
            if (decoded != null) {
                photo = decoded
                photoMode = true
            } else {
                error = "Couldn't open that photo."
            }
        }
    }

    LaunchedEffect(videoPath) {
        val path = videoPath?.takeIf { it.isNotBlank() }
        if (path == null) {
            loadingFrames = false
            previewLoading = false
            return@LaunchedEffect
        }
        loadingFrames = true
        previewLoading = true
        val dur = withContext(Dispatchers.IO) { VideoCoverFrames.durationMs(path) }.coerceAtLeast(1L)
        durationMs = dur
        val extracted = withContext(Dispatchers.IO) {
            VideoCoverFrames.framesForStrip(path, dur, frameCount)
        }
        frames = extracted
        loadingFrames = false
        if (frames.isEmpty()) previewLoading = false
    }

    // Start in the middle like the reference, so frames fill both sides of the strip.
    LaunchedEffect(scroll.maxValue, videoPath) {
        if (!centeredOnce && scroll.maxValue > 0) {
            scroll.scrollTo(scroll.maxValue / 2)
            centeredOnce = true
        }
    }

    // Scrolling the strip under the fixed selection frame updates the live preview.
    LaunchedEffect(videoPath, durationMs, frameCount, frameWidthPx) {
        val path = videoPath ?: return@LaunchedEffect
        if (durationMs <= 0L) return@LaunchedEffect
        val maxScrollPx = ((frameCount - 1) * frameWidthPx).coerceAtLeast(1f)
        snapshotFlow { scroll.value }.collectLatest { value ->
            if (photoMode) photoMode = false
            val fraction = (value / maxScrollPx).coerceIn(0f, 1f)
            val timeUs = (durationMs * 1000.0 * fraction).toLong().coerceAtLeast(0L)
            if (preview == null) previewLoading = true
            delay(55)
            val frame = withContext(Dispatchers.IO) {
                VideoCoverFrames.frameAt(path, timeUs)
            }
            if (!photoMode) {
                if (frame != null) preview = frame
                previewLoading = false
            }
        }
    }

    fun selectedFraction(): Float {
        val maxScrollPx = ((frameCount - 1) * frameWidthPx).coerceAtLeast(1f)
        return (scroll.value / maxScrollPx).coerceIn(0f, 1f)
    }

    fun confirm() {
        if (saving || photoLoading) return
        error = null
        val chosenPhoto = if (photoMode) photo else null
        if (photoMode) {
            if (chosenPhoto == null) {
                error = "Choose a photo first."
                return
            }
            saving = true
            scope.launch {
                val savedPath = withContext(Dispatchers.IO) {
                    VideoCoverFrames.saveJpeg(context, sessionId, chosenPhoto, "cover")
                }
                saving = false
                if (savedPath != null) onConfirm(savedPath)
                else error = "Couldn't save that cover."
            }
            return
        }
        val path = videoPath
        if (path == null) {
            error = "Add a photo from your camera roll."
            return
        }
        // Always sample the frame nearest the timeline's current position: the
        // live preview is debounced, so it can lag behind a fast final drag.
        val fraction = selectedFraction()
        val fallback = preview
        saving = true
        scope.launch {
            val timeUs = (durationMs * 1000.0 * fraction).toLong().coerceAtLeast(0L)
            val frame = withContext(Dispatchers.IO) {
                VideoCoverFrames.frameAt(path, timeUs)
            } ?: fallback
            val savedPath = frame?.let {
                withContext(Dispatchers.IO) {
                    VideoCoverFrames.saveJpeg(context, sessionId, it, "cover")
                }
            }
            saving = false
            if (savedPath != null) onConfirm(savedPath)
            else error = "Couldn't save that cover."
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(LatentColors.Ink)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .height(48.dp),
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Control)
                            .border(1.dp, LatentColors.Border, CircleShape)
                            .clickable(enabled = !saving, role = Role.Button, onClick = onDismiss)
                            .alpha(if (saving) 0.5f else 1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            NativeIcons.Close,
                            contentDescription = "Cancel cover",
                            tint = LatentColors.Paper,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        "Cover",
                        style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                        color = LatentColors.Paper,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    Box(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Paper)
                            .clickable(enabled = !saving && !photoLoading, role = Role.Button, onClick = { confirm() })
                            .alpha(if (saving || photoLoading) 0.7f else 1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (saving) {
                            CircularProgressIndicator(
                                Modifier.size(18.dp),
                                color = LatentColors.Ink,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                NativeIcons.Check,
                                contentDescription = "Use cover",
                                tint = LatentColors.Ink,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(9f / 16f)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        val shown = if (photoMode) photo else preview
                        when {
                            shown != null -> Image(
                                bitmap = shown.asImageBitmap(),
                                contentDescription = if (photoMode) "Chosen cover photo" else "Cover preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            previewLoading || loadingFrames || photoLoading -> CircularProgressIndicator(
                                Modifier.size(28.dp),
                                color = LatentColors.Paper,
                                strokeWidth = 2.dp,
                            )
                            else -> Icon(
                                Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                tint = LatentColors.Text3,
                                modifier = Modifier.size(42.dp),
                            )
                        }
                    }
                }

                if (videoPath != null) {
                    Spacer(Modifier.height(8.dp))
                    BoxWithConstraints(
                        Modifier
                            .fillMaxWidth()
                            .height(frameHeight + 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val sidePad = ((maxWidth - frameWidth) / 2).coerceAtLeast(0.dp)
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clipToBounds(),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxHeight()
                                    .horizontalScroll(scroll),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Spacer(Modifier.width(sidePad))
                                repeat(frameCount) { index ->
                                    Box(
                                        Modifier
                                            .width(frameWidth)
                                            .fillMaxHeight()
                                            .padding(horizontal = 1.5.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xFF2A2622)),
                                    ) {
                                        val frame = frames.getOrNull(index)
                                        if (frame != null) {
                                            Image(
                                                bitmap = frame.asImageBitmap(),
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        if (loadingFrames) Color(0xFF332E29)
                                                        else Color(0xFF221F1C)
                                                    )
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.width(sidePad))
                            }
                            Box(
                                Modifier
                                    .align(Alignment.Center)
                                    .width(frameWidth + 4.dp)
                                    .height(frameHeight + 4.dp)
                                    .border(2.dp, LatentColors.Accent, RoundedCornerShape(8.dp)),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(16.dp))
                        .clickable(enabled = !saving, role = Role.Button) {
                            error = null
                            val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            if (runCatching { pickPhoto.launch(request) }.isFailure) {
                                error = "Couldn't open your photos."
                            }
                        }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (photoLoading) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            color = LatentColors.Paper,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            tint = LatentColors.Paper,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Add from camera roll",
                        style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                        color = LatentColors.Paper,
                    )
                }

                if (error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        error!!,
                        Modifier.fillMaxWidth(),
                        style = LatentTypography.sans.copy(fontSize = 12.sp),
                        color = LatentColors.Recording,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
