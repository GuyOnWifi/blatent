package com.blatant.latent.feature.edit

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.tagColor
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.BackChevron
import com.blatant.latent.core.ui.BackChevronEdgeInset
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.PostingSettingsRepository
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionDefaults
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.Song
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.home.timeRange
import com.blatant.latent.feature.session.CoveredVideo
import com.blatant.latent.feature.session.LocalVideoFrameCover
import com.blatant.latent.feature.session.rememberLocalVideoFrame
import com.blatant.latent.feature.tags.TagsSheet
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

/**
 * Host for the post-recording Save session screen and, once posting completes,
 * the Share screen. Posting runs in [PostingManager], outside this composition,
 * so leaving the screen never cancels it.
 */
@Composable
fun EditScreen(nav: NavHostController, sessionId: String) {
    val postStates by PostingManager.states.collectAsStateWithLifecycle()
    var shareSession by remember(sessionId) { mutableStateOf<Session?>(null) }
    val postState = postStates[sessionId]
    LaunchedEffect(postState, sessionId) {
        if (postState is PostingManager.State.Posted && shareSession == null) {
            shareSession = postState.session
            PostingManager.consume(sessionId)
        }
    }
    val sharing = shareSession
    if (sharing != null) {
        ShareScreen(session = sharing, onClose = { returnHome(nav) })
    } else {
        SaveSessionScreen(nav = nav, sessionId = sessionId)
    }
}

private fun returnHome(nav: NavHostController) {
    if (!nav.popBackStack(Routes.HOME, inclusive = false)) {
        nav.navigate(Routes.HOME) {
            popUpTo(nav.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
}

@Composable
private fun SaveSessionScreen(nav: NavHostController, sessionId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { SessionRepository(AppDatabase.instance) }
    val tags by Prefs.tags.collectAsStateWithLifecycle(initialValue = emptyList())
    val emoji by Prefs.tagEmoji.collectAsStateWithLifecycle(initialValue = emptyMap())
    val friendsState by FriendsRepository.state.collectAsStateWithLifecycle()
    val postStates by PostingManager.states.collectAsStateWithLifecycle()
    val postState = postStates[sessionId]

    var session by remember(sessionId) { mutableStateOf<Session?>(null) }
    var loaded by remember(sessionId) { mutableStateOf(false) }
    var note by remember(sessionId) { mutableStateOf("") }
    var tag by remember(sessionId) { mutableStateOf<String?>(null) }
    var song by remember(sessionId) { mutableStateOf<Song?>(null) }
    var privacy by remember(sessionId) { mutableStateOf(Privacy.Private) }
    var localDefaultPrivacy by remember(sessionId) { mutableStateOf(Privacy.Private) }
    var audienceTouched by remember(sessionId) { mutableStateOf(false) }
    var profileFriendsCount by remember(sessionId) { mutableStateOf<Int?>(null) }
    var pickingSong by remember(sessionId) { mutableStateOf(false) }
    var showTags by remember(sessionId) { mutableStateOf(false) }
    var pendingRemoveVideo by remember(sessionId) { mutableStateOf(false) }
    var removingVideo by remember(sessionId) { mutableStateOf(false) }
    var leaving by remember(sessionId) { mutableStateOf(false) }
    var submitting by remember(sessionId) { mutableStateOf(false) }

    // Load the row once, resolve the default tag (most recent other session's
    // tag, else the first tag; never over a tag already on this session).
    LaunchedEffect(sessionId) {
        val s = runCatching { repo.get(sessionId) }.getOrNull()
        if (s == null) {
            loaded = true
            return@LaunchedEffect
        }
        val allTags = runCatching { Prefs.tags.first() }.getOrDefault(emptyList())
        val allSessions = runCatching {
            withTimeoutOrNull(2_500L) {
                combine(repo.sessions, repo.drafts) { posted, drafts -> posted + drafts }.first()
            }
        }.getOrNull().orEmpty()
        val chosenTag = s.tag?.takeIf { it.isNotBlank() }
            ?: if (s.isDraft) SessionDefaults.defaultTag(s, allSessions, allTags) else null
        val localDefault = runCatching { Prefs.defaultPrivacy.first() }.getOrDefault(Privacy.Private)
        val base = if (chosenTag != s.tag) s.copy(tag = chosenTag) else s
        if (base != s) runCatching { repo.save(base) }
        session = base
        note = base.note.orEmpty()
        tag = base.tag
        song = base.song
        privacy = base.privacy
        localDefaultPrivacy = localDefault
        loaded = true
    }

    // Default audience: server posting_settings row, falling back to the local
    // default. Never overrides a choice the user has already made on this screen.
    LaunchedEffect(loaded, sessionId) {
        if (!loaded) return@LaunchedEffect
        val s = session ?: return@LaunchedEffect
        if (!s.isDraft) return@LaunchedEffect
        val fallback = localDefaultPrivacy
        val resolved = withContext(Dispatchers.IO) {
            runCatching { PostingSettingsRepository.defaultAudience(fallback) }.getOrDefault(fallback)
        }
        if (!audienceTouched && s.privacy == fallback && resolved != privacy) {
            privacy = resolved
        }
    }

    LaunchedEffect(loaded) {
        if (!loaded) return@LaunchedEffect
        runCatching { FriendsRepository.refresh() }
        profileFriendsCount = runCatching {
            AppDatabase.instance.profileDao().observeAll().first()
                .firstOrNull { it.id == "me" }?.friendsCount
        }.getOrNull()
    }

    LaunchedEffect(postState) {
        when (postState) {
            is PostingManager.State.Failed -> {
                submitting = false
                PostingManager.clearFailed(sessionId)
            }
            is PostingManager.State.Posted -> submitting = false
            else -> Unit
        }
    }

    suspend fun persistDetails(): Session? = PostingManager.writeMutex.withLock {
        val base = repo.get(sessionId) ?: return@withLock null
        val updated = base.copy(
            note = note.trim().ifBlank { null },
            tag = tag?.takeIf { it.isNotBlank() },
            song = song,
            privacy = privacy,
        )
        if (updated != base) {
            repo.save(updated)
            if (!updated.isDraft) runCatching { repo.pushDirty() }
        }
        updated
    }

    // Debounced writes: typing never writes per keystroke, and caption/tag/song
    // survive backing out.
    LaunchedEffect(loaded, note, tag, song, privacy) {
        if (!loaded || session == null) return@LaunchedEffect
        delay(400)
        val updated = runCatching { persistDetails() }.getOrNull() ?: return@LaunchedEffect
        if (updated != session) session = updated
        if (!updated.isDraft) SocialRepository.shared.poke()
    }

    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            runCatching { persistDetails() }
            if (!nav.popBackStack()) {
                nav.navigate(Routes.HOME) {
                    popUpTo(nav.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    fun saveDraftAndLeave() {
        if (leaving || submitting || postState is PostingManager.State.Posting) return
        leaving = true
        scope.launch {
            val updated = runCatching { persistDetails() }.getOrNull()
            if (updated != null) session = updated
            val wasDraft = updated?.isDraft != false
            Toast.makeText(
                context,
                if (wasDraft) "Saved as draft" else "Saved",
                Toast.LENGTH_SHORT,
            ).show()
            if (!nav.popBackStack()) {
                nav.navigate(Routes.HOME) {
                    popUpTo(nav.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    val busy = submitting || postState is PostingManager.State.Posting

    fun post() {
        if (busy || leaving) return
        val current = session ?: return
        submitting = true
        val toPost = current.copy(
            note = note.trim().ifBlank { null },
            tag = tag?.takeIf { it.isNotBlank() },
            song = song,
            privacy = privacy,
            isDraft = false,
        )
        session = toPost
        // Started synchronously in PostingManager's own scope, so it survives
        // leaving this screen immediately after tapping Post.
        PostingManager.post(context, toPost)
    }

    fun removeVideo() {
        if (removingVideo) return
        removingVideo = true
        scope.launch {
            val current = runCatching { repo.get(sessionId) }.getOrNull()
            if (current != null) {
                val updated = current.copy(videoLocalPath = null, thumbnailLocalPath = null)
                runCatching { repo.save(updated) }
                if (!updated.isDraft) runCatching { repo.pushDirty() }
                session = updated
            }
            removingVideo = false
        }
    }

    BackHandler(enabled = true) {
        if (session != null) leave() else if (!nav.popBackStack()) nav.navigate(Routes.HOME)
    }

    if (loaded && session == null) {
        MissingSession(onClose = { if (!nav.popBackStack()) nav.navigate(Routes.HOME) })
        return
    }

    val current = session
    val localVideoPath = remember(current?.videoLocalPath) {
        current?.videoLocalPath?.takeIf { File(it).exists() }
    }
    val friendCount = if (friendsState.loaded) friendsState.friends.size
    else (profileFriendsCount ?: friendsState.friends.size)

    val chipTags = remember(tags, tag) {
        val selected = tag
        if (selected != null && tags.none { it.equals(selected, ignoreCase = true) }) {
            listOf(selected) + tags
        } else tags
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .windowInsetsPadding(com.blatant.latent.feature.record.TopSafeInsets)
            .imePadding(),
    ) {
        // Header: back chevron, serif "Save session." with gold period, X right.
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = BackChevronEdgeInset, end = 16.dp, top = 8.dp, bottom = 8.dp)
                .height(44.dp),
        ) {
            BackChevron(onClick = { leave() }, modifier = Modifier.align(Alignment.CenterStart))
            AccentPeriodText(
                text = "Save session",
                style = LatentTypography.serif.copy(fontSize = 28.sp, lineHeight = 34.sp),
                color = LatentColors.Paper,
                modifier = Modifier.align(Alignment.Center),
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .clickable(role = Role.Button, onClick = { leave() }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(NativeIcons.Close, contentDescription = "Close", tint = LatentColors.Paper, modifier = Modifier.size(19.dp))
            }
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (current != null) {
                SaveVideoCard(
                    session = current,
                    tag = tag,
                    videoLocalPath = localVideoPath,
                    videoRemoteUrl = current.videoRemoteUrl,
                    thumbnailLocalPath = current.thumbnailLocalPath,
                    thumbnailRemoteUrl = current.thumbnailRemoteUrl,
                    durationLabel = formatDuration(current.durationSec),
                    timeRangeLabel = timeRange(current.startedAtSec, current.endedAtOrFallbackSec),
                    onEdit = { Toast.makeText(context, "Video editing isn't available yet.", Toast.LENGTH_SHORT).show() },
                    onRemove = { pendingRemoveVideo = true },
                    onCover = { Toast.makeText(context, "Choosing a cover isn't available yet.", Toast.LENGTH_SHORT).show() },
                )

                Spacer(Modifier.height(12.dp))
                Text(
                    formatDuration(current.durationSec),
                    style = LatentTypography.serifBig.copy(fontSize = 34.sp, lineHeight = 40.sp),
                    color = LatentColors.Paper,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    timeRange(current.startedAtSec, current.endedAtOrFallbackSec),
                    style = LatentTypography.mono.copy(fontSize = 12.sp),
                    color = LatentColors.Text2,
                    textAlign = TextAlign.Center,
                )
            } else {
                // Loading placeholder while the row is read.
                Spacer(Modifier.height(120.dp))
            }

            Spacer(Modifier.height(16.dp))

            // One rounded card of divided detail rows.
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(LatentColors.Surface)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp)),
            ) {
                // Tag chips: horizontally scrolling, coloured dot, selected outlined;
                // chevron opens the full tag sheet.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        NativeIcons.Tag,
                        contentDescription = null,
                        tint = LatentColors.Text3,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (chipTags.isEmpty()) {
                            Text(
                                "Add a tag",
                                style = LatentTypography.sans.copy(fontSize = 14.sp),
                                color = LatentColors.Text2,
                            )
                        } else {
                            chipTags.forEach { t ->
                                val selected = tag?.equals(t, ignoreCase = true) == true
                                SaveTagChip(
                                    label = emoji[t]?.let { "$it  $t" } ?: t,
                                    tag = t,
                                    selected = selected,
                                    colorSeed = if (t.equals(current?.tag, ignoreCase = true)) current?.tagColor else null,
                                    onClick = { tag = if (selected) null else t },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = { showTags = true }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            NativeIcons.ChevronRight,
                            contentDescription = "Choose tag",
                            tint = LatentColors.Text3,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Hairline()

                // Caption.
                OutlinedTextField(
                    value = note,
                    onValueChange = { if (it.length <= 120) note = it },
                    placeholder = {
                        Text(
                            "What were you working on?",
                            style = LatentTypography.sans.copy(fontSize = 14.sp),
                            color = LatentColors.Text3,
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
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
                Hairline()

                // Song row: artwork, title, artist, X remove; opens SongPickerSheet.
                val currentSong = song
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = { pickingSong = true })
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SongArtwork(song = currentSong)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        if (currentSong != null) {
                            Text(
                                currentSong.title,
                                style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                                color = LatentColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                currentSong.artist,
                                style = LatentTypography.sans.copy(fontSize = 12.sp),
                                color = LatentColors.Text2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                "Add a song",
                                style = LatentTypography.sans.copy(fontSize = 14.sp),
                                color = LatentColors.Text2,
                                maxLines = 1,
                            )
                        }
                    }
                    if (currentSong != null) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClickLabel = "Remove song") { song = null },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                NativeIcons.Close,
                                contentDescription = "Remove song",
                                tint = LatentColors.Text2,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    } else {
                        Icon(
                            NativeIcons.ChevronRight,
                            contentDescription = null,
                            tint = LatentColors.Text3,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Hairline()

                // Tag people: no write path on this build yet. Tapping explains.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            Toast.makeText(context, "Tagging people isn't available yet.", Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Tag people",
                        Modifier.weight(1f),
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = LatentColors.Text3,
                        maxLines = 1,
                    )
                    Icon(
                        NativeIcons.ChevronRight,
                        contentDescription = null,
                        tint = LatentColors.Text3.copy(alpha = 0.6f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Pinned bottom: audience pill, round drafts button, wide cream post button.
        Column(
            Modifier
                .fillMaxWidth()
                .background(LatentColors.Ink)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AudiencePill(
                privacy = privacy,
                friendCount = friendCount,
                enabled = !busy && !leaving,
                onPick = {
                    privacy = it
                    audienceTouched = true
                },
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, CircleShape)
                        .clickable(
                            enabled = !busy && !leaving && current != null,
                            role = Role.Button,
                            onClickLabel = "Save as draft and leave",
                        ) { saveDraftAndLeave() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NativeIcons.Drafts,
                        contentDescription = "Save as draft",
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (busy) LatentColors.Text3 else LatentColors.Paper)
                        .clickable(enabled = !busy && !leaving && current != null) { post() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp),
                            color = LatentColors.Ink,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(
                            postButtonLabel(privacy),
                            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                            color = LatentColors.Ink,
                        )
                    }
                }
            }
        }
    }

    if (pickingSong) {
        SongPickerSheet(
            current = song,
            onPick = {
                song = it
                pickingSong = false
            },
            onDismiss = { pickingSong = false },
        )
    }
    if (showTags) {
        TagsSheet(
            selectedTag = tag,
            onSelect = { tag = it },
            onDismiss = { showTags = false },
        )
    }
    if (pendingRemoveVideo) {
        AlertDialog(
            onDismissRequest = { if (!removingVideo) pendingRemoveVideo = false },
            containerColor = LatentColors.Surface,
            title = {
                Text(
                    "Remove video?",
                    style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = LatentColors.Paper,
                )
            },
            text = {
                Text(
                    "The video will be removed from this session. This can't be undone.",
                    style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoveVideo = false
                    removeVideo()
                }) {
                    Text("Remove", style = LatentTypography.sansSemibold, color = LatentColors.Recording)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveVideo = false }) {
                    Text("Cancel", style = LatentTypography.sansSemibold, color = LatentColors.Text2)
                }
            },
        )
    }
}

@Composable
private fun Hairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(LatentColors.Border))
}

@Composable
private fun SaveTagChip(
    label: String,
    tag: String,
    selected: Boolean,
    colorSeed: Int?,
    onClick: () -> Unit,
) {
    val tint = tagColor(tag, colorSeed)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) tint.copy(alpha = 0.16f) else LatentColors.Control)
            .border(
                if (selected) 1.5.dp else 1.dp,
                if (selected) tint else LatentColors.Border,
                RoundedCornerShape(50),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = if (selected) LatentColors.Paper else LatentColors.Text2,
            maxLines = 1,
        )
    }
}

@Composable
private fun SongArtwork(song: Song?) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(LatentColors.Control),
        contentAlignment = Alignment.Center,
    ) {
        val artwork = song?.artwork
        if (artwork != null) {
            AsyncImage(
                model = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = LatentColors.Text3,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

@Composable
private fun AudiencePill(
    privacy: Privacy,
    friendCount: Int,
    enabled: Boolean,
    onPick: (Privacy) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(LatentColors.Control)
                .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                .clickable(enabled = enabled, role = Role.Button) { open = true }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                privacyIcon(privacy),
                contentDescription = null,
                tint = LatentColors.Text2,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                audiencePillLabel(privacy, friendCount),
                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                NativeIcons.ChevronDown,
                contentDescription = null,
                tint = LatentColors.Text3,
                modifier = Modifier.size(15.dp),
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = LatentColors.Control,
        ) {
            Privacy.entries.forEach { p ->
                val selected = p == privacy
                DropdownMenuItem(
                    text = {
                        Text(
                            audienceMenuLabel(p),
                            style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                            color = LatentColors.Paper,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            privacyIcon(p),
                            contentDescription = null,
                            tint = if (selected) LatentColors.Accent else LatentColors.Text2,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                NativeIcons.Check,
                                contentDescription = "Selected",
                                tint = LatentColors.Accent,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    } else null,
                    onClick = {
                        open = false
                        onPick(p)
                    },
                )
            }
        }
    }
}

private fun privacyIcon(p: Privacy) = when (p) {
    Privacy.Private -> NativeIcons.Lock
    Privacy.Friends -> NativeIcons.Globe
    Privacy.Group -> NativeIcons.Group
}

private fun audiencePillLabel(p: Privacy, friendsCount: Int): String = when (p) {
    Privacy.Private -> "Only me"
    Privacy.Friends -> {
        val unit = if (friendsCount == 1) "person" else "people"
        "Friends · $friendsCount $unit"
    }
    Privacy.Group -> "Group"
}

private fun audienceMenuLabel(p: Privacy): String = when (p) {
    Privacy.Private -> "Only me"
    Privacy.Friends -> "Friends"
    Privacy.Group -> "Group"
}

private fun postButtonLabel(p: Privacy): String = when (p) {
    Privacy.Private -> "Post to only me"
    Privacy.Friends -> "Post to friends"
    Privacy.Group -> "Post to group"
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun SaveVideoCard(
    session: Session,
    tag: String?,
    videoLocalPath: String?,
    videoRemoteUrl: String?,
    thumbnailLocalPath: String?,
    thumbnailRemoteUrl: String?,
    durationLabel: String,
    timeRangeLabel: String,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onCover: () -> Unit,
) {
    val context = LocalContext.current
    val uri = remember(videoLocalPath, videoRemoteUrl) {
        videoLocalPath?.let { Uri.fromFile(File(it)) }
            ?: videoRemoteUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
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

    val thumb: Any? = remember(thumbnailLocalPath) {
        thumbnailLocalPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
    } ?: thumbnailRemoteUrl
    val frame = rememberLocalVideoFrame(
        source = if (thumb == null) videoLocalPath else null,
        cacheKey = "save-cover-${session.id}",
    )

    Box(
        Modifier
            .fillMaxWidth(0.58f)
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black)
            .clickable(
                enabled = uri != null,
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
                cover = cover,
            )
        } else {
            cover(true)
        }

        // Scrims keep the controls and stamp legible over any footage.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(72.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent))),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(118.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)))),
        )

        if (uri != null) {
            // "Edit" pill top-left (editor tools aren't built here).
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                    .clickable(role = Role.Button, onClick = onEdit)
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

            // Round X top-right: remove video, confirm first.
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(role = Role.Button, onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    NativeIcons.Close,
                    contentDescription = "Remove video",
                    tint = LatentColors.Paper,
                    modifier = Modifier.size(15.dp),
                )
            }

            // Centered play affordance when paused.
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

            // "Cover" pill bottom-right (cover choice isn't available yet).
            Text(
                "Cover",
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                    .clickable(role = Role.Button, onClick = onCover)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                color = LatentColors.Paper.copy(alpha = 0.78f),
            )
        }

        // Bottom-left: small-caps tag, big serif duration, mono time range.
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, end = 66.dp, bottom = 12.dp),
        ) {
            Text(
                (tag?.takeIf { it.isNotBlank() } ?: "No tag").uppercase(Locale.US),
                style = LatentTypography.mono.copy(fontSize = 9.sp, letterSpacing = 1.4.sp),
                color = LatentColors.Paper.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                durationLabel,
                style = LatentTypography.serif.copy(fontSize = 28.sp, lineHeight = 30.sp),
                color = LatentColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                timeRangeLabel,
                style = LatentTypography.mono.copy(fontSize = 10.sp),
                color = LatentColors.Paper.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Opened for a session this phone doesn't have: nothing to save, nothing to post. */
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
