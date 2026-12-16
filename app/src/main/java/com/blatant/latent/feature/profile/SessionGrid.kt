package com.blatant.latent.feature.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.feature.session.InThisPostSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One square of "every session, saved": the poster frame, its duration bottom-left,
 * a globe when someone besides you can see it.
 */
@Composable
fun SessionTile(
    session: Session,
    onClick: () -> Unit,
    onPerson: ((String) -> Unit)? = null,
) {
    var showPeople by remember(session.id) { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            // Square, like the iPhone's "every session, saved" wall — the grid is
            // gapless so a month of work reads as one surface.
            .aspectRatio(1f)
            .background(warmPlaceholder(session.tag?.let { com.blatant.latent.core.tagColor(it, session.tagColor) }))
            .clickable(onClick = onClick),
    ) {
        Poster(session, Modifier.fillMaxSize())

        // scrim so the duration reads on a bright desk lamp
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(44.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))))
        )
        Text(
            formatDuration(session.durationSec),
            Modifier.align(Alignment.BottomStart).padding(6.dp),
            style = LatentTypography.mono.copy(fontSize = 11.sp),
            color = LatentColors.Paper,
        )
        if (session.taggedPeople.isNotEmpty() || session.privacy != Privacy.Private) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (session.taggedPeople.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable(role = Role.Button, onClickLabel = "In this post") {
                                showPeople = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Person, "In this post", Modifier.size(14.dp), tint = LatentColors.Paper)
                    }
                }
                if (session.privacy != Privacy.Private) {
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Public, "Shared", Modifier.size(13.dp), tint = LatentColors.Paper)
                    }
                }
            }
        }
    }
    if (showPeople) {
        InThisPostSheet(
            people = session.taggedPeople,
            onDismiss = { showPeople = false },
            onPerson = onPerson?.let { f ->
                { handle: String ->
                    showPeople = false
                    f(handle)
                }
            },
        )
    }
}

/** Saved thumbnail first, then the remote poster, then a frame pulled from the video, then nothing (the gradient shows). */
@Composable
private fun Poster(session: Session, modifier: Modifier) {
    val local: Any? = session.thumbnailLocalPath?.let(::File)?.takeIf { it.exists() }
    val remote = session.thumbnailRemoteUrl
    if (local != null) {
        AsyncImage(local, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
        return
    }
    if (remote != null) {
        // Stable cache key: signed URLs rotate every 10 minutes, so keying on
        // the URL would re-download every poster. Same clip → same key → cache hit.
        val cacheKey = "thumb-" + session.id
        val ctx = LocalPlatformContext.current
        val req = remember(remote, cacheKey) {
            ImageRequest.Builder(ctx)
                .data(remote)
                .memoryCacheKey(cacheKey)
                .diskCacheKey(cacheKey)
                .crossfade(true)
                .build()
        }
        AsyncImage(req, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
        return
    }
    val context = LocalContext.current
    val frame by produceState<ImageBitmap?>(PosterFrames.cached(session.id), session.id) {
        if (value == null) value = PosterFrames.load(context, session)
    }
    frame?.let { Image(it, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop) }
}

/** Tag-tinted warm wash for tiles with no picture yet. */
private fun warmPlaceholder(tagTint: Color?): Brush {
    val tint = tagTint ?: LatentColors.Accent
    return Brush.linearGradient(listOf(tint.copy(alpha = 0.35f), LatentColors.Surface, LatentColors.Ink))
}

/**
 * Poster frames grabbed about a second into each timelapse. A timelapse's first
 * frame is often black while the sensor wakes, so one second in is the honest
 * "what this session looked like". Kept in memory and on disk under
 * cacheDir/posters, so scrolling back up never re-decodes video.
 */
internal object PosterFrames {
    private const val FRAME_AT_US = 1_000_000L
    private const val MAX_EDGE = 360

    private val memory = object : LruCache<String, ImageBitmap>(64) {}

    /** MediaMetadataRetriever is heavy; two at once keeps a fast fling from choking IO. */
    private val gate = Semaphore(2)

    fun cached(id: String): ImageBitmap? = memory.get(id)

    suspend fun load(context: Context, session: Session): ImageBitmap? {
        memory.get(session.id)?.let { return it }
        val source = session.videoLocalPath?.takeIf { File(it).exists() } ?: session.videoRemoteUrl ?: return null
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                val file = File(File(context.cacheDir, "posters").apply { mkdirs() }, "${session.id}.jpg")
                val bitmap = (if (file.exists()) BitmapFactory.decodeFile(file.path) else null)
                    ?: grab(source)?.also { bmp ->
                        runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
                    }
                bitmap?.asImageBitmap()?.also { memory.put(session.id, it) }
            }
        }
    }

    private fun grab(source: String): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            if (source.startsWith("http")) r.setDataSource(source, emptyMap()) else r.setDataSource(source)
            val frame = r.getFrameAtTime(FRAME_AT_US, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0)
                ?: return null
            val scale = MAX_EDGE.toFloat() / maxOf(frame.width, frame.height)
            if (scale >= 1f) frame
            else Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true)
                .also { if (it !== frame) frame.recycle() }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}
