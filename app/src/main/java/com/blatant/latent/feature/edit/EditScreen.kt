package com.blatant.latent.feature.edit

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blatant.latent.data.Privacy
import kotlinx.coroutines.delay
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.MediaUploads
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.ui.Routes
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
    // Held as a state object, never read in this composable's body: the preview
    // writes it ~30fps and the trim strip reads it in layout/draw only.
    val playhead = remember { mutableFloatStateOf(0f) }
    var tab by remember { mutableStateOf(EditTabKey.Timers) }

    // The export is cached against the spec that produced it; any edit invalidates it.
    var exported by remember { mutableStateOf<Pair<StorySpec, ExportResult>?>(null) }
    var exportProgress by remember { mutableStateOf<Float?>(null) }
    var loaded by remember { mutableStateOf(false) }
    // Latest caption/tag/privacy as typed in SessionDetails, so ✓ can flush them
    // immediately instead of trusting the 400 ms debounce (whose save may not have
    // landed when the user taps Done right after changing privacy).
    var draftReady by remember { mutableStateOf(false) }
    var draftNote by remember { mutableStateOf("") }
    var draftTag by remember { mutableStateOf<String?>(null) }
    var draftPrivacy by remember { mutableStateOf(Privacy.Private) }

    LaunchedEffect(sessionId) {
        val db = AppDatabase.instance
        val s = SessionRepository(db).get(sessionId)
        session = s
        loaded = true
        val all = runCatching { SessionRepository(db).sessions.first() }.getOrDefault(emptyList())
        val startedAt = s?.startedAtSec ?: (System.currentTimeMillis() / 1000)
        spec = StorySpec(
            durationSec = s?.durationSec ?: 0,
            startedAtSec = startedAt,
            tag = s?.tag,
            streakWeeks = runCatching { StatsRepository(db).streakWeeks(all) }.getOrDefault(0),
            endedAtSec = s?.endedAtOrFallbackSec ?: startedAt,
        )
        // The handle burned into the story comes from the profile row you edit in
        // Settings — auth metadata still holds the old one (and the email prefix is
        // not a username at all), which is why a renamed account kept showing the
        // stale handle here.
        runCatching {
            val me = AppDatabase.instance.profileDao().observeAll().first()
                .firstOrNull { it.id == "me" }
            me?.handle?.takeIf { it.isNotBlank() }?.let { handle = it }
        }
        if (Supabase.enabled && handle.isBlank()) {
            runCatching {
                val u = Supabase.client.auth.currentUserOrNull()
                val meta = u?.userMetadata?.get("handle")?.toString()?.trim('"')
                handle = meta ?: u?.email?.substringBefore('@') ?: "you"
            }
        }
    }

    val painter = remember { StoryOverlayPainter(context) }
    val exporter = remember { VideoExporter(context) }
    val videoPath = session?.videoLocalPath?.takeIf { File(it).exists() }

    // A session that isn't on this phone has nothing to edit and nothing to
    // export. Terminal state, no composer, no share row: the share sheet must
    // never open over five seconds of ink.
    if (loaded && session == null) {
        MissingSession(onClose = { if (!nav.popBackStack()) nav.navigate(Routes.HOME) })
        return
    }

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
            .windowInsetsPadding(com.blatant.latent.feature.record.TopSafeInsets),
    ) {
        TopBar(
            onClose = { nav.popBackStack() },
            onDone = {
                // ✓ is the "post it" action. A recording saved as a local draft
                // only becomes a posted session here: mark it posted, flush any
                // pending caption/tag/privacy, push the row and upload its media.
                scope.launch {
                    val repo = SessionRepository(AppDatabase.instance)
                    val fresh = repo.get(sessionId)
                    // Flush any pending edits now so the toast and the upload reflect
                    // what is on screen, not what the debounce last wrote.
                    val edited = if (fresh != null && draftReady) {
                        fresh.copy(
                            note = draftNote.trim().ifBlank { null },
                            tag = draftTag,
                            privacy = draftPrivacy,
                        )
                    } else fresh
                    val saved = edited?.copy(isDraft = false)
                    if (saved != null) {
                        if (saved != fresh) repo.save(saved)
                        runCatching { repo.pushDirty() }
                        runCatching {
                            MediaUploads.upload(
                                sessionId = saved.id,
                                videoPath = saved.videoLocalPath,
                                thumbPath = saved.thumbnailLocalPath,
                                durationSec = saved.durationSec,
                            )
                        }
                        android.widget.Toast.makeText(
                            context,
                            when (saved.privacy) {
                                Privacy.Private -> "Saved. Only you can see it."
                                Privacy.Friends -> "Posted to your friends."
                                Privacy.Group -> "Posted to your group."
                            },
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    SocialRepository.shared.poke()
                    nav.popBackStack()
                }
            },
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
                    endedAtSec = session?.endedAtOrFallbackSec ?: 0L,
                    painter = painter,
                    exportProgress = exportProgress,
                    playhead = playhead,
                )
            }
        }

        ShareRow(onShare = ::share)

        // Caption, tag and who can see it: the three things iOS asks for before you
        // share. Saved the moment they change, so backing out never loses words.
        SessionDetails(
            sessionId = sessionId,
            initial = session,
            onSaved = { updated -> session = updated },
            onDraft = { n, t, p -> draftNote = n; draftTag = t; draftPrivacy = p; draftReady = true },
        )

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

/** Opened for a session this phone doesn't have: nothing to edit, nothing to share. */
@Composable
private fun MissingSession(onClose: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            "This session isn't on this phone.",
            style = LatentTypography.serif.copy(fontSize = 28.sp, lineHeight = 34.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "It may have been recorded on another device, or deleted.",
            style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
            color = LatentColors.Text2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier
                .height(50.dp)
                .widthIn(max = 280.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(LatentColors.Control)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Text("Back", color = LatentColors.Paper, style = LatentTypography.sansSemibold)
        }
    }
}

/**
 * Caption, tag and privacy — saved as they change rather than on Done, so a
 * half-written caption survives backing out. Writes go through SessionRepository,
 * which marks the row dirty so the next push carries `note`, the tag row and the
 * new visibility to the backend.
 */
@Composable
private fun SessionDetails(
    sessionId: String,
    initial: Session?,
    onSaved: (Session) -> Unit,
    onDraft: (String, String?, Privacy) -> Unit = { _, _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val repo = remember { SessionRepository(AppDatabase.instance) }
    val tags by com.blatant.latent.data.Prefs.tags.collectAsStateWithLifecycle(initialValue = emptyList())
    val emoji by com.blatant.latent.data.Prefs.tagEmoji.collectAsStateWithLifecycle(initialValue = emptyMap())

    var note by remember(sessionId) { mutableStateOf("") }
    var tag by remember(sessionId) { mutableStateOf<String?>(null) }
    var privacy by remember(sessionId) { mutableStateOf(Privacy.Private) }
    var song by remember(sessionId) { mutableStateOf<com.blatant.latent.data.Song?>(null) }
    var pickingSong by remember(sessionId) { mutableStateOf(false) }
    var showTags by remember(sessionId) { mutableStateOf(false) }
    var ready by remember(sessionId) { mutableStateOf(false) }

    LaunchedEffect(initial) {
        val s = initial ?: return@LaunchedEffect
        if (!ready) {
            note = s.note.orEmpty()
            tag = s.tag
            privacy = s.privacy
            song = s.song
            ready = true
        }
    }

    // Debounced write: typing must not enqueue a database write per keystroke.
    LaunchedEffect(note, tag, privacy, song, ready) {
        if (!ready) return@LaunchedEffect
        onDraft(note, tag, privacy)
        delay(400)
        val current = repo.get(sessionId) ?: return@LaunchedEffect
        repo.save(
            current.copy(
                note = note.trim().ifBlank { null },
                tag = tag,
                privacy = privacy,
                song = song,
            ),
        )
        // Changing privacy or a caption marks the row dirty; nothing else would
        // ever push it (the only other push happens when a recording finishes),
        // so a later switch to Friends never reached the server. Push here.
        runCatching { repo.pushDirty() }
        onSaved(current.copy(note = note.trim().ifBlank { null }, tag = tag, privacy = privacy))
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        OutlinedTextField(
            value = note,
            onValueChange = { if (it.length <= 120) note = it },
            placeholder = { Text("What were you working on?", style = LatentTypography.sans.copy(fontSize = 14.sp), color = LatentColors.Text3) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LatentColors.Accent,
                unfocusedBorderColor = LatentColors.Border,
                focusedContainerColor = LatentColors.Control,
                unfocusedContainerColor = LatentColors.Control,
                cursorColor = LatentColors.Accent,
                focusedTextColor = LatentColors.Paper,
                unfocusedTextColor = LatentColors.Paper,
            ),
            textStyle = LatentTypography.sans.copy(fontSize = 14.sp),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tags.forEach { t ->
                val label = emoji[t]?.let { "$it  $t" } ?: t
                val selected = tag == t
                val tint = com.blatant.latent.core.tagColor(t)
                androidx.compose.foundation.layout.Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        // The subject's server colour, as the iPhone's chips wear it.
                        .background(if (selected) tint else LatentColors.Control)
                        .clickable { tag = if (selected) null else t }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    if (!selected && emoji[t] == null) {
                        Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tint))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        label,
                        style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                        color = if (selected) com.blatant.latent.core.readableOn(tint) else LatentColors.Text2,
                        maxLines = 1,
                    )
                }
            }
            Text(
                "＋",
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Control)
                    .clickable { showTags = true }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            song?.let { "♪ ${it.artist} · ${it.title}" } ?: "♪ Add a song",
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (song != null) LatentColors.Accent else LatentColors.Control)
                .clickable { pickingSong = true }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = if (song != null) LatentColors.OnAccent else LatentColors.Text2,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Privacy.entries.forEach { p ->
                val label = when (p) {
                    Privacy.Private -> "Private"
                    Privacy.Friends -> "Friends"
                    Privacy.Group -> "Group"
                }
                Text(
                    label,
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (privacy == p) LatentColors.Accent else LatentColors.Control)
                        .clickable { privacy = p }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                    color = if (privacy == p) LatentColors.OnAccent else LatentColors.Text2,
                )
            }
        }
    }
    if (pickingSong) {
        SongPickerSheet(
            current = song,
            onPick = { song = it; pickingSong = false },
            onDismiss = { pickingSong = false },
        )
    }
    if (showTags) {
        com.blatant.latent.feature.tags.TagsSheet(
            selectedTag = tag,
            onSelect = { tag = it },
            onDismiss = { showTags = false },
        )
    }
}
