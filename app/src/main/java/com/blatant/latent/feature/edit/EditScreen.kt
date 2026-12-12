package com.blatant.latent.feature.edit

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.Supabase
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * Edit & Share: the story-shaped editor. A 9:16 preview up top, the share row
 * under it, and a sheet of Stickers / Timers / Trim / Speed below. The check
 * button burns everything into an mp4 and opens the share sheet.
 */
@Composable
fun EditScreen(nav: NavHostController, sessionId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf<Session?>(null) }
    var spec by remember { mutableStateOf<StorySpec?>(null) }
    var handle by remember { mutableStateOf("you") }
    var playhead by remember { mutableFloatStateOf(0f) }
    var tab by remember { mutableStateOf(EditTabKey.Timers) }

    // The export is cached against the spec that produced it; any edit invalidates it.
    var exported by remember { mutableStateOf<Pair<StorySpec, ExportResult>?>(null) }
    var exportProgress by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(sessionId) {
        val db = AppDatabase.instance
        val s = SessionRepository(db).get(sessionId)
        session = s
        val all = runCatching { SessionRepository(db).sessions.first() }.getOrDefault(emptyList())
        spec = StorySpec(
            durationSec = s?.durationSec ?: 0,
            startedAtSec = s?.startedAtSec ?: (System.currentTimeMillis() / 1000),
            tag = s?.tag,
            streakWeeks = runCatching { StatsRepository(db).streakWeeks(all) }.getOrDefault(0),
        )
        if (Supabase.enabled) {
            runCatching {
                val u = Supabase.client.auth.currentUserOrNull()
                val meta = u?.userMetadata?.get("handle")?.toString()?.trim('"')
                handle = meta ?: u?.email?.substringBefore('@') ?: handle
            }
        }
    }

    val painter = remember { StoryOverlayPainter(context) }
    val exporter = remember { VideoExporter(context) }
    val videoPath = session?.videoLocalPath?.takeIf { File(it).exists() }

    /** Export (or reuse the cached export), then hand the file to [then]. */
    fun withExport(then: suspend (File) -> Unit) {
        val s = spec ?: return
        if (exportProgress != null) return
        scope.launch {
            val cached = exported?.takeIf { it.first == s }?.second
            val result = cached ?: try {
                exportProgress = 0f
                exporter.export(sessionId, videoPath, s) { p -> exportProgress = p }
                    .also { exported = s to it }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Toast.makeText(context, "Export failed: ${t.message}", Toast.LENGTH_LONG).show()
                null
            } finally {
                exportProgress = null
            }
            if (result != null) {
                if (!result.burnedOverlays && cached == null) {
                    Toast.makeText(context, "Shared without stickers", Toast.LENGTH_SHORT).show()
                }
                then(result.file)
            }
        }
    }

    fun share(target: ShareTarget) = withExport { file ->
        if (target == ShareTarget.Photos) {
            val uri = runCatching { Sharing.saveToPhotos(context, file) }.getOrNull()
            Toast.makeText(context, if (uri != null) "Saved to Photos" else "Couldn't save", Toast.LENGTH_SHORT).show()
        } else {
            Sharing.send(context, file, target)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding(),
    ) {
        TopBar(
            onClose = { nav.popBackStack() },
            onDone = { withExport { Sharing.chooser(context, it) } },
            busy = exportProgress != null,
        )

        val current = spec
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (current != null) {
                StoryPreview(
                    spec = current,
                    videoPath = videoPath,
                    handle = handle,
                    endedAtSec = (session?.startedAtSec ?: 0) + (session?.durationSec ?: 0),
                    painter = painter,
                    exportProgress = exportProgress,
                    onProgress = { playhead = it },
                )
            }
        }

        ShareRow(onShare = ::share)

        EditorSheet(
            tab = tab,
            onTab = { tab = it },
            spec = current,
            onSpec = { spec = it },
            videoPath = videoPath,
            playhead = playhead,
        )
    }
}

@Composable
private fun TopBar(onClose: () -> Unit, onDone: () -> Unit, busy: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(LatentColors.Control)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, "Close", tint = LatentColors.Paper, modifier = Modifier.size(20.dp)) }
        Text(
            "Edit",
            Modifier.weight(1f),
            style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(LatentColors.Paper)
                .clickable(enabled = !busy, onClick = onDone),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), color = LatentColors.Ink, strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.Check, "Export and share", tint = LatentColors.Ink, modifier = Modifier.size(20.dp))
            }
        }
    }
}
