package com.blatant.latent.feature.edit

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.tagColor
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.PostMedia
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionPhotos
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.localPhotoFile
import com.blatant.latent.feature.session.CoveredVideo
import com.blatant.latent.feature.session.LocalVideoFrameCover
import com.blatant.latent.feature.session.rememberLocalVideoFrame
import kotlinx.coroutines.launch
import java.io.File

/** One existing media slide in the Save session carousel. */
internal sealed interface SaveCarouselSlide {
    val key: String

    data class Video(
        val id: String,
        val localPath: String?,
        val remoteUrl: String?,
    ) : SaveCarouselSlide {
        override val key: String = "video-$id"
    }

    data class Photo(val media: PostMedia) : SaveCarouselSlide {
        override val key: String = "photo-${media.id}"
    }
}

/**
 * Existing video (kept first), then added photos in position order. A session
 * whose last clip was removed still lists its remaining photos. Callers append
 * the Add media page after this list.
 */
internal fun saveCarouselSlides(session: Session): List<SaveCarouselSlide> {
    val hasVideo = !session.videoLocalPath.isNullOrBlank() || !session.videoRemoteUrl.isNullOrBlank()
    val media = session.media
    val out = ArrayList<SaveCarouselSlide>(media.size + 1)
    if (hasVideo) {
        val video = media.firstOrNull { it.isVideo }
        out += SaveCarouselSlide.Video(
            id = video?.id?.takeIf { it.isNotBlank() } ?: "local-video-${session.id}",
            localPath = session.videoLocalPath,
            remoteUrl = session.videoRemoteUrl?.takeIf { it.isNotBlank() } ?: video?.url,
        )
    }
    PostMedia.ordered(media.filter { !it.isVideo }).forEach { photo ->
        if (!photo.url.isNullOrBlank() || !photo.thumbnailUrl.isNullOrBlank()) {
            out += SaveCarouselSlide.Photo(photo)
        }
    }
    return out
}

/**
 * Swipeable Save session media carousel: every existing video/photo slide plus
 * a trailing Add media card. Photo mutations go through SessionRepository so the
 * row's photosJson is updated immediately (and drafts survive leaving/reopening).
 */
@Composable
internal fun SaveMediaCarousel(
    session: Session,
    enabled: Boolean,
    onSessionChanged: (Session) -> Unit,
    onEditVideo: () -> Unit,
    onRemoveVideo: () -> Unit,
    onCover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { SessionRepository(AppDatabase.instance) }
    val onSessionChangedNow = rememberUpdatedState(onSessionChanged)
    val slides = remember(
        session.id,
        session.media,
        session.videoLocalPath,
        session.videoRemoteUrl,
    ) {
        saveCarouselSlides(session)
    }
    val pagerState = rememberPagerState(pageCount = { slides.size + 1 })
    var addingPhoto by remember(session.id) { mutableStateOf(false) }
    var removingPhotoId by remember(session.id) { mutableStateOf<String?>(null) }
    var mediaMenuOpen by remember(session.id) { mutableStateOf(false) }
    var pendingCapturePath by rememberSaveable(session.id) { mutableStateOf<String?>(null) }
    var scrollToPhotoId by remember(session.id) { mutableStateOf<String?>(null) }

    fun cleanupCapture(file: File?) {
        if (file != null) runCatching { file.delete() }
    }

    fun finishImport(result: Result<Session>, capture: File?) {
        cleanupCapture(capture)
        addingPhoto = false
        result.onSuccess { updated ->
            scrollToPhotoId = updated.media.lastOrNull { SessionPhotos.isLocalPhoto(it) }?.id
            onSessionChangedNow.value(updated)
        }.onFailure { error ->
            val message = error.message?.takeIf { it.isNotBlank() } ?: "Couldn't add that photo."
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun importFromUri(source: Uri, capture: File? = null) {
        scope.launch {
            val result = try {
                runCatching { repo.addPhoto(context, session.id, source) }
                    .getOrElse { Result.failure(it) }
            } catch (t: Throwable) {
                cleanupCapture(capture)
                addingPhoto = false
                throw t
            }
            finishImport(result, capture)
        }
    }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingCapturePath?.takeIf { it.isNotBlank() }?.let(::File)
        pendingCapturePath = null
        if (success && file != null && file.exists() && file.length() > 0L) {
            importFromUri(Uri.fromFile(file), file)
        } else {
            cleanupCapture(file)
            addingPhoto = false
            if (success) {
                Toast.makeText(context, "Couldn't save that photo.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            addingPhoto = false
        } else {
            importFromUri(uri)
        }
    }

    fun launchCameraNow() {
        pendingCapturePath?.takeIf { it.isNotBlank() }?.let { stale ->
            cleanupCapture(File(stale))
            pendingCapturePath = null
        }
        val file = runCatching { SessionPhotos.cameraCaptureFile(context, session.id) }.getOrNull()
        if (file == null) {
            addingPhoto = false
            Toast.makeText(context, "Couldn't open the camera.", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = runCatching { SessionPhotos.cameraCaptureUri(context, file) }.getOrNull()
        if (uri == null) {
            cleanupCapture(file)
            addingPhoto = false
            Toast.makeText(context, "Couldn't open the camera.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingCapturePath = file.absolutePath
        addingPhoto = true
        mediaMenuOpen = false
        val launched = runCatching { takePicture.launch(uri) }
        if (launched.isFailure) {
            pendingCapturePath = null
            cleanupCapture(file)
            addingPhoto = false
            Toast.makeText(context, "Couldn't open the camera.", Toast.LENGTH_SHORT).show()
        }
    }

    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            launchCameraNow()
        } else {
            addingPhoto = false
            Toast.makeText(context, "Camera access is off.", Toast.LENGTH_SHORT).show()
        }
    }

    fun takePhoto() {
        if (addingPhoto || !enabled) return
        mediaMenuOpen = false
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCameraNow()
        } else {
            addingPhoto = true
            val launched = runCatching { askCamera.launch(Manifest.permission.CAMERA) }
            if (launched.isFailure) {
                addingPhoto = false
                Toast.makeText(context, "Couldn't ask for camera access.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun chooseFromLibrary() {
        if (addingPhoto || !enabled) return
        mediaMenuOpen = false
        addingPhoto = true
        val launched = runCatching {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        if (launched.isFailure) {
            addingPhoto = false
            Toast.makeText(context, "Couldn't open your photo library.", Toast.LENGTH_SHORT).show()
        }
    }

    fun removePhoto(media: PostMedia) {
        if (addingPhoto || removingPhotoId != null || !enabled) return
        if (!SessionPhotos.isLocalPhoto(media)) return
        mediaMenuOpen = false
        removingPhotoId = media.id
        scope.launch {
            val result = runCatching { repo.removePhoto(session.id, media.id) }
                .getOrElse { Result.failure(it) }
            removingPhotoId = null
            result.onSuccess { updated ->
                onSessionChangedNow.value(updated)
            }.onFailure { error ->
                val message = error.message?.takeIf { it.isNotBlank() } ?: "Couldn't remove that photo."
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(enabled) {
        if (!enabled) mediaMenuOpen = false
    }

    LaunchedEffect(pagerState.currentPage, slides.size) {
        if (pagerState.currentPage != slides.size) mediaMenuOpen = false
    }

    LaunchedEffect(slides.map { it.key }, scrollToPhotoId) {
        val id = scrollToPhotoId ?: return@LaunchedEffect
        val index = slides.indexOfFirst { slide ->
            slide is SaveCarouselSlide.Photo && slide.media.id == id
        }
        if (index >= 0) {
            pagerState.animateScrollToPage(index)
            scrollToPhotoId = null
        }
    }

    LaunchedEffect(slides.size) {
        val lastPage = slides.size
        if (pagerState.currentPage > lastPage) pagerState.scrollToPage(lastPage)
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val cardWidth = maxWidth * 0.62f
        // 4:5 portrait, centred in the viewport with the neighbouring pages peeking.
        val cardHeight = cardWidth * 5f / 4f
        val sidePadding = ((maxWidth - cardWidth) / 2f).coerceAtLeast(0.dp)
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(cardHeight),
            pageSize = PageSize.Fixed(cardWidth),
            pageSpacing = 12.dp,
            contentPadding = PaddingValues(horizontal = sidePadding),
            key = { page -> if (page < slides.size) slides[page].key else "save-add-media" },
            userScrollEnabled = enabled && removingPhotoId == null,
        ) { page ->
            if (page >= slides.size) {
                AddMediaCard(
                    enabled = enabled && removingPhotoId == null,
                    adding = addingPhoto,
                    expanded = mediaMenuOpen,
                    onExpandedChange = { mediaMenuOpen = it },
                    onTakePhoto = { takePhoto() },
                    onChooseLibrary = { chooseFromLibrary() },
                    modifier = Modifier.width(cardWidth).height(cardHeight),
                )
            } else {
                when (val slide = slides[page]) {
                    is SaveCarouselSlide.Video -> SaveVideoSlideCard(
                        session = session,
                        slide = slide,
                        enabled = enabled && !addingPhoto && removingPhotoId == null,
                        onEdit = onEditVideo,
                        onRemove = onRemoveVideo,
                        onCover = onCover,
                        modifier = Modifier.width(cardWidth).height(cardHeight),
                    )
                    is SaveCarouselSlide.Photo -> SavePhotoSlideCard(
                        media = slide.media,
                        enabled = enabled && !addingPhoto,
                        removing = removingPhotoId == slide.media.id,
                        canRemove = SessionPhotos.isLocalPhoto(slide.media),
                        onRemove = { removePhoto(slide.media) },
                        modifier = Modifier.width(cardWidth).height(cardHeight),
                    )
                }
            }
        }
    }
}

@Composable
private fun AddMediaCard(
    enabled: Boolean,
    adding: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onTakePhoto: () -> Unit,
    onChooseLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 2.dp.roundToPx() }
    val positionProvider = remember(gapPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val margin = 8
                val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
                val x = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2)
                    .coerceIn(margin, maxX)
                val below = anchorBounds.bottom + gapPx
                val y = if (below + popupContentSize.height <= windowSize.height - margin) {
                    below
                } else {
                    (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(margin)
                }
                return IntOffset(x, y)
            }
        }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp))
            .clickable(
                enabled = enabled && !adding,
                role = Role.Button,
                onClickLabel = "Add media",
            ) { onExpandedChange(!expanded) }
            .semantics { contentDescription = if (adding) "Adding media" else "Add media" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (adding) {
                    CircularProgressIndicator(
                        Modifier.size(20.dp),
                        color = LatentColors.Paper,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        NativeIcons.Plus,
                        contentDescription = null,
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (adding) "Adding…" else "Add media",
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
            )
        }

        if (expanded && enabled && !adding) {
            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { onExpandedChange(false) },
                properties = PopupProperties(focusable = true),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Canvas(Modifier.size(width = 20.dp, height = 9.dp)) {
                        val triangle = Path().apply {
                            moveTo(0f, size.height)
                            lineTo(size.width / 2f, 0f)
                            lineTo(size.width, size.height)
                            close()
                        }
                        drawPath(triangle, LatentColors.Surface)
                    }
                    Column(
                        Modifier
                            .width(240.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(LatentColors.Surface)
                            .border(1.dp, LatentColors.Border, RoundedCornerShape(24.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PopoverAction("Take Photo", onClick = onTakePhoto)
                        PopoverAction("Choose from Library", onClick = onChooseLibrary)
                    }
                }
            }
        }
    }
}

@Composable
private fun PopoverAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = LatentColors.Paper,
        )
    }
}

@Composable
private fun SavePhotoSlideCard(
    media: PostMedia,
    enabled: Boolean,
    removing: Boolean,
    canRemove: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val localFile = remember(media.url) { media.localPhotoFile() }
    val model: Any? = if (localFile != null) {
        localFile.takeIf { it.exists() && it.length() > 0L }
    } else {
        media.url?.takeIf { it.isNotBlank() } ?: media.thumbnailUrl?.takeIf { it.isNotBlank() }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black),
    ) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = "Added photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.Image,
                    contentDescription = "Photo unavailable",
                    tint = LatentColors.Text3,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        if (canRemove) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(enabled = enabled && !removing, role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = "Remove photo" },
                contentAlignment = Alignment.Center,
            ) {
                if (removing) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp),
                        color = LatentColors.Paper,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        NativeIcons.Close,
                        contentDescription = null,
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun SaveVideoSlideCard(
    session: Session,
    slide: SaveCarouselSlide.Video,
    enabled: Boolean,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onCover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val localFile = remember(slide.localPath) {
        slide.localPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
    }
    val uri = remember(localFile, slide.remoteUrl) {
        localFile?.let { Uri.fromFile(it) }
            ?: slide.remoteUrl?.takeIf { it.isNotBlank() }?.let(Uri::parse)
    }
    var playing by remember(uri) { mutableStateOf(false) }
    val player = remember(uri) {
        uri?.let { mediaUri ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(mediaUri))
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
                playWhenReady = false
            }
        }
    }
    DisposableEffect(player) {
        onDispose { runCatching { player?.release() } }
    }
    LaunchedEffect(player, playing) {
        player?.playWhenReady = playing
    }

    val thumb: Any? = remember(session.thumbnailLocalPath, session.thumbnailRemoteUrl) {
        session.thumbnailLocalPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
            ?: session.thumbnailRemoteUrl
    }
    val frame = rememberLocalVideoFrame(
        source = if (thumb == null) localFile?.absolutePath else null,
        cacheKey = "save-cover-${session.id}",
    )

    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black)
            .clickable(
                enabled = uri != null && enabled,
                role = Role.Button,
                onClickLabel = if (playing) "Pause" else "Play",
            ) { playing = !playing },
    ) {
        val cover: @Composable (Boolean) -> Unit = { fit ->
            val scale = if (fit) ContentScale.Fit else ContentScale.Crop
            when {
                thumb != null -> AsyncImage(
                    model = thumb,
                    contentDescription = null,
                    contentScale = scale,
                    modifier = Modifier.fillMaxSize(),
                )
                frame != null -> LocalVideoFrameCover(frame, fit, Modifier.fillMaxSize())
                else -> Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    tagColor(session.tag, session.tagColor).copy(alpha = 0.32f),
                                    Color(0xFF2A2320),
                                    LatentColors.Ink,
                                )
                            )
                        )
                )
            }
        }
        if (player != null) {
            CoveredVideo(
                player = player,
                mediaKey = uri,
                modifier = Modifier.fillMaxSize(),
                fitHint = false,
                autoFit = true,
                prepare = true,
                holdCover = !playing,
                cover = cover,
            )
        } else {
            cover(true)
        }

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(72.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent))),
        )

        if (uri != null) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                    .clickable(enabled = enabled, role = Role.Button, onClick = onEdit)
                    .alpha(if (enabled) 1f else 0.5f)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    NativeIcons.PencilLine,
                    contentDescription = null,
                    tint = LatentColors.Paper,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "Edit",
                    style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                    color = LatentColors.Paper,
                )
            }

            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onRemove)
                    .alpha(if (enabled) 1f else 0.5f)
                    .semantics { contentDescription = "Remove video" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    NativeIcons.Close,
                    contentDescription = null,
                    tint = LatentColors.Paper,
                    modifier = Modifier.size(15.dp),
                )
            }

            if (!playing) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NativeIcons.Play,
                        contentDescription = "Play",
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
                    .clickable(enabled = enabled, role = Role.Button, onClick = onCover)
                    .alpha(if (enabled) 1f else 0.5f)
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Image,
                    contentDescription = null,
                    tint = LatentColors.Paper,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "Cover",
                    style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                    color = LatentColors.Paper,
                )
            }
        }
    }
}
