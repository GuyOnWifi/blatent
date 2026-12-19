package com.blatant.latent.feature.history

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.PostMedia
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.home.timeRange
import com.blatant.latent.feature.profile.PosterFrames
import com.blatant.latent.feature.session.EditSessionSheet
import com.blatant.latent.feature.session.VideoSurface
import com.blatant.latent.feature.session.isLandscapeFrame
import com.blatant.latent.feature.session.rememberResumed
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * History: a full-bleed vertical feed of your own posts, opened at the one you
 * tapped on your profile. The serif title and round back button float over the
 * video; every page carries its visibility glyph and overflow menu.
 */
@Composable
fun HistoryScreen(nav: NavHostController, sessionId: String) {
    val repo = remember { SessionRepository(AppDatabase.instance) }
    val sessions by produceState<List<Session>?>(initialValue = null, repo) {
        repo.sessions.collect { value = it }
    }
    val list = sessions
    var editingId by remember(sessionId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    fun close() {
        if (!nav.popBackStack()) nav.navigate(Routes.PROFILE) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    Box(Modifier.fillMaxSize().background(LatentColors.Ink)) {
        if (list == null) {
            HistoryChrome(onBack = ::close)
            Text(
                "Reading your history…",
                style = LatentTypography.mono,
                color = LatentColors.Text3,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (list.isEmpty()) {
            HistoryChrome(onBack = ::close)
            Text(
                "This post isn't available. It may have been deleted.",
                style = LatentTypography.sans,
                color = LatentColors.Text2,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
            )
        } else {
            key(sessionId) {
                HistoryFeed(
                    sessions = list,
                    startId = sessionId,
                    onBack = ::close,
                    onEdit = { editingId = it.id },
                    onDelete = { s ->
                        scope.launch {
                            repo.moveToRecentlyDeleted(listOf(s.id))
                            SocialRepository.shared.hideRemote(s.id)
                            SocialRepository.shared.poke()
                            close()
                        }
                    },
                )
            }
            HistoryChrome(onBack = ::close)
        }
    }

    val editing = editingId?.let { id -> list?.firstOrNull { it.id == id } }
    if (editing != null) {
        EditSessionSheet(
            session = editing,
            onDismiss = { editingId = null },
            onSaved = { editingId = null },
            onEditVideo = {
                editingId = null
                nav.navigate(Routes.edit(editing.id))
            },
        )
    }
}

@Composable
private fun HistoryFeed(
    sessions: List<Session>,
    startId: String,
    onBack: () -> Unit,
    onEdit: (Session) -> Unit,
    onDelete: (Session) -> Unit,
) {
    val start = sessions.indexOfFirst { it.id == startId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = start, pageCount = { sessions.size })
    val resumed = rememberResumed()
    VerticalPager(
        state = pager,
        modifier = Modifier.fillMaxSize(),
        key = { sessions[it].id },
    ) { page ->
        val session = sessions[page]
        HistoryPage(
            session = session,
            active = pager.currentPage == page && resumed,
            onEdit = { onEdit(session) },
            onDelete = { onDelete(session) },
        )
    }
}

@Composable
private fun HistoryChrome(onBack: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(150.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.62f), Color.Black.copy(alpha = 0.28f), Color.Transparent)
                    )
                ),
        )
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp)
                .height(48.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Surface.copy(alpha = 0.86f))
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable(onClick = onBack)
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = null,
                    tint = LatentColors.Paper,
                    modifier = Modifier.size(26.dp),
                )
            }
            AccentPeriodText(
                "History",
                style = LatentTypography.serif.copy(fontSize = 34.sp, lineHeight = 40.sp),
                color = LatentColors.Paper,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

@Composable
private fun HistoryPage(
    session: Session,
    active: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val uri = remember(session.videoLocalPath, session.videoRemoteUrl) {
        session.videoLocalPath?.let(::File)?.takeIf { it.exists() }?.let(Uri::fromFile)
            ?: session.videoRemoteUrl?.let(Uri::parse)
    }
    val sideways = rememberSideways(session)
    val hasThumb = remember(session.thumbnailLocalPath, session.thumbnailRemoteUrl) {
        (session.thumbnailLocalPath?.let(::File)?.exists() == true) ||
            !session.thumbnailRemoteUrl.isNullOrBlank()
    }
    var menu by remember(session.id) { mutableStateOf(false) }
    var confirmDelete by remember(session.id) { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxSize().background(posterBrush(session))) {
            if (uri != null && active) {
                VideoSurface(
                    uri = uri,
                    muted = false,
                    modifier = Modifier.fillMaxSize(),
                    fitHint = sideways,
                    cover = { fit ->
                        HistoryCover(session, hasThumb, fit, Modifier.fillMaxSize())
                    },
                )
            } else {
                HistoryCover(session, hasThumb, sideways, Modifier.fillMaxSize())
            }
        }

        // Soft floor so the stamp and duration stay legible.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(240.dp)
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        ) {
            Text(
                formatDuration(session.durationSec),
                style = LatentTypography.serif.copy(fontSize = 34.sp, lineHeight = 38.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                timeRange(session.startedAtSec, session.endedAtOrFallbackSec),
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                color = LatentColors.Paper.copy(alpha = 0.9f),
            )
            session.note?.takeIf { it.isNotBlank() }?.let { note ->
                Spacer(Modifier.height(6.dp))
                Text(
                    note,
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Paper.copy(alpha = 0.86f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            VisibilityGlyph(session.privacy)
            Box {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { menu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NativeIcons.MoreHoriz,
                        contentDescription = "More",
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(22.dp),
                    )
                }
                DropdownMenu(
                    expanded = menu,
                    onDismissRequest = { menu = false },
                    containerColor = LatentColors.Control,
                ) {
                    DropdownMenuItem(
                        text = { Text("Edit", style = LatentTypography.sans, color = LatentColors.Paper) },
                        onClick = {
                            menu = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", style = LatentTypography.sans, color = LatentColors.Recording) },
                        onClick = {
                            menu = false
                            confirmDelete = true
                        },
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = LatentColors.Surface,
            titleContentColor = LatentColors.Paper,
            textContentColor = LatentColors.Text2,
            title = {
                Text(
                    "Delete this post?",
                    style = LatentTypography.sansSemibold.copy(fontSize = 18.sp),
                )
            },
            text = {
                Text(
                    "It will move to Recently deleted and can be restored for 30 days.",
                    style = LatentTypography.sans,
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancel", color = LatentColors.Text2, style = LatentTypography.sansSemibold)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) {
                    Text("Delete", color = LatentColors.Recording, style = LatentTypography.sansSemibold)
                }
            },
        )
    }
}

@Composable
private fun VisibilityGlyph(privacy: Privacy) {
    val label = when (privacy) {
        Privacy.Private -> "Only you"
        Privacy.Friends -> "Friends"
        Privacy.Group -> "Group"
    }
    Box(
        Modifier
            .size(40.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            when (privacy) {
                Privacy.Private -> NativeIcons.Lock
                else -> NativeIcons.Globe
            },
            contentDescription = null,
            tint = LatentColors.Paper,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun HistoryCover(session: Session, hasThumb: Boolean, fit: Boolean, modifier: Modifier) {
    Box(modifier.background(posterBrush(session))) {
        if (hasThumb) {
            HistoryThumbnail(session, fit, Modifier.fillMaxSize())
        } else {
            HistoryPosterFrame(session, fit, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun HistoryThumbnail(session: Session, fit: Boolean, modifier: Modifier) {
    val local = remember(session.thumbnailLocalPath) {
        session.thumbnailLocalPath?.let(::File)?.takeIf { it.exists() }
    }
    val model: Any? = local ?: session.thumbnailRemoteUrl
    if (model == null) return
    val req = if (local == null) {
        val ctx = LocalPlatformContext.current
        val key = "thumb-" + session.id
        remember(model, key) {
            ImageRequest.Builder(ctx)
                .data(model)
                .memoryCacheKey(key)
                .diskCacheKey(key)
                .crossfade(true)
                .build()
        }
    } else model
    AsyncImage(
        model = req,
        contentDescription = null,
        contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
        modifier = modifier,
    )
}

@Composable
private fun HistoryPosterFrame(session: Session, fit: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val frame by produceState<ImageBitmap?>(PosterFrames.cached(session.id), session.id) {
        if (value == null) value = PosterFrames.load(context, session)
    }
    frame?.let {
        Image(
            it,
            contentDescription = null,
            contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
            modifier = modifier,
        )
    }
}

/** True when the clip's decoded frame is wider than tall (or the media row says so). */
@Composable
private fun rememberSideways(session: Session): Boolean {
    val media = session.media.firstOrNull { it.isVideo }
    val known = remember(session.id, media) {
        media?.let { PostMedia.fits(PostMedia.Kind.Video, it.width, it.height) }
    }
    var sideways by remember(session.id) { mutableStateOf(known == true) }
    LaunchedEffect(session.id, known) {
        if (known != null) {
            sideways = known
            return@LaunchedEffect
        }
        val source = session.videoLocalPath?.takeIf { File(it).exists() } ?: session.videoRemoteUrl
        if (source == null) return@LaunchedEffect
        sideways = withContext(Dispatchers.IO) {
            probeSideways(source)
        }
    }
    return sideways
}

private fun probeSideways(source: String): Boolean {
    val r = MediaMetadataRetriever()
    return try {
        if (source.startsWith("http://") || source.startsWith("https://")) {
            r.setDataSource(source, emptyMap())
        } else {
            r.setDataSource(source)
        }
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        isLandscapeFrame(w, h, rot)
    } catch (_: Throwable) {
        false
    } finally {
        runCatching { r.release() }
    }
}

@Composable
private fun posterBrush(session: Session): Brush {
    val tint = com.blatant.latent.core.tagColor(session.tag, session.tagColor, LatentTagPalette.forTag(session.tag ?: "Untagged"))
    return Brush.linearGradient(listOf(tint.copy(alpha = 0.35f), Color(0xFF2A2320), LatentColors.Ink))
}
