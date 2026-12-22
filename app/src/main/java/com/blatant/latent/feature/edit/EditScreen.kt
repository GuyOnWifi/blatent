package com.blatant.latent.feature.edit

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SaveSessionScreen(nav: NavHostController, sessionId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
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
    var showAudience by remember(sessionId) { mutableStateOf(false) }
    var pickingCover by remember(sessionId) { mutableStateOf(false) }
    var coverLocalPath by remember(sessionId) { mutableStateOf<String?>(null) }
    var coverRemoteUrl by remember(sessionId) { mutableStateOf<String?>(null) }
    var pendingRemoveVideo by remember(sessionId) { mutableStateOf(false) }
    var removingVideo by remember(sessionId) { mutableStateOf(false) }
    var leaving by remember(sessionId) { mutableStateOf(false) }
    var submitting by remember(sessionId) { mutableStateOf(false) }
    var noteEditing by remember(sessionId) { mutableStateOf(false) }
    var noteHadFocus by remember(sessionId) { mutableStateOf(false) }
    val noteFocusRequester = remember(sessionId) { FocusRequester() }
    var pendingDelete by remember(sessionId) { mutableStateOf<Session?>(null) }
    var deleting by remember(sessionId) { mutableStateOf(false) }

    // The flat "Add a note" row becomes the real caption field once tapped;
    // focus is requested after the field enters the tree.
    LaunchedEffect(noteEditing) {
        if (noteEditing) {
            withFrameNanos { }
            runCatching { noteFocusRequester.requestFocus() }
            keyboard?.show()
        }
    }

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
        val tagged = if (chosenTag != s.tag) s.copy(tag = chosenTag) else s
        // A rotation committed in review/edit is remuxed to its own path and
        // recorded in a sidecar; apply it to the row before the editor shows.
        val rotated = runCatching {
            withContext(Dispatchers.IO) { VideoEdits.applyPendingToSession(context, tagged) }
        }.getOrNull()
        val base = rotated ?: tagged
        val savedOk = if (base != s) runCatching { repo.save(base) }.isSuccess else true
        if (rotated != null && savedOk) VideoEdits.clearPendingRotation(context, sessionId)
        session = base
        note = base.note.orEmpty()
        tag = base.tag
        song = base.song
        privacy = base.privacy
        coverLocalPath = base.thumbnailLocalPath
        coverRemoteUrl = base.thumbnailRemoteUrl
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

    suspend fun persistDetails(allowWhileLeaving: Boolean = false): Session? = PostingManager.writeMutex.withLock {
        if (leaving && !allowWhileLeaving) return@withLock null
        val base = repo.get(sessionId) ?: return@withLock null
        val updated = base.copy(
            note = note.trim().ifBlank { null },
            tag = tag?.takeIf { it.isNotBlank() },
            song = song,
            privacy = privacy,
            thumbnailLocalPath = coverLocalPath,
            thumbnailRemoteUrl = coverRemoteUrl,
        )
        if (updated != base) {
            repo.save(updated)
            if (!updated.isDraft) runCatching { repo.pushDirty() }
            // Re-read so a concurrent add/removePhoto is reflected in the UI's
            // media list instead of being overwritten by this stale snapshot.
            repo.get(sessionId) ?: updated
        } else {
            base
        }
    }

    // Debounced writes: typing never writes per keystroke, and caption/tag/song
    // survive backing out. Leaving (save, post-completion or delete) cancels any
    // pending write so it can't land after the explicit action.
    LaunchedEffect(loaded, note, tag, song, privacy, coverLocalPath, coverRemoteUrl, leaving) {
        if (!loaded || session == null || leaving) return@LaunchedEffect
        delay(400)
        val updated = runCatching { persistDetails() }.getOrNull() ?: return@LaunchedEffect
        if (updated != session) session = updated
        if (!updated.isDraft) SocialRepository.shared.poke()
    }

    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            runCatching { persistDetails(allowWhileLeaving = true) }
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
            val updated = runCatching { persistDetails(allowWhileLeaving = true) }.getOrNull()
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

    // Top-right trash: a draft is removed from this phone for good; a posted
    // session moves to Recently deleted and off the shared feed, matching the
    // History and session-detail delete paths. `leaving` cancels the pending
    // debounce before the delete runs.
    fun deleteSession(target: Session) {
        if (deleting || leaving) return
        pendingDelete = null
        deleting = true
        leaving = true
        scope.launch {
            val deleted = runCatching {
                PostingManager.writeMutex.withLock {
                    if (target.isDraft) {
                        repo.delete(sessionId)
                    } else {
                        repo.moveToRecentlyDeleted(listOf(sessionId))
                    }
                }
                if (!target.isDraft) {
                    SocialRepository.shared.hideRemote(sessionId)
                    SocialRepository.shared.poke()
                }
            }.isSuccess
            deleting = false
            if (!deleted) {
                leaving = false
                Toast.makeText(context, "Couldn't delete this session.", Toast.LENGTH_SHORT).show()
            } else if (!nav.popBackStack()) {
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
            thumbnailLocalPath = coverLocalPath,
            thumbnailRemoteUrl = coverRemoteUrl,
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
                val updated = current.copy(
                    videoLocalPath = null,
                    videoRemoteUrl = null,
                    thumbnailLocalPath = null,
                    thumbnailRemoteUrl = null,
                    media = current.media.filter { !it.isVideo },
                )
                runCatching { repo.save(updated) }
                if (!updated.isDraft) runCatching { repo.pushDirty() }
                coverLocalPath = null
                coverRemoteUrl = null
                session = runCatching { repo.get(sessionId) }.getOrNull() ?: updated
                if (!updated.isDraft) SocialRepository.shared.poke()
            }
            removingVideo = false
        }
    }

    fun applyCover(path: String) {
        coverLocalPath = path
        coverRemoteUrl = null
        val current = session
        if (current != null) {
            session = current.copy(thumbnailLocalPath = path, thumbnailRemoteUrl = null)
        }
        scope.launch {
            val saved = runCatching {
                PostingManager.writeMutex.withLock {
                    val base = repo.get(sessionId) ?: return@withLock null
                    val updated = base.copy(
                        note = note.trim().ifBlank { null },
                        tag = tag?.takeIf { it.isNotBlank() },
                        song = song,
                        privacy = privacy,
                        thumbnailLocalPath = path,
                        thumbnailRemoteUrl = null,
                    )
                    if (updated != base) {
                        repo.save(updated)
                        if (!updated.isDraft) runCatching { repo.pushDirty() }
                        repo.get(sessionId) ?: updated
                    } else {
                        base
                    }
                }
            }.getOrNull()
            if (saved != null) {
                if (saved != session) session = saved
                if (!saved.isDraft) SocialRepository.shared.poke()
            } else {
                Toast.makeText(context, "Couldn't save cover.", Toast.LENGTH_SHORT).show()
            }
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
        // Header: bare back chevron, serif "Save session." with gold period, and
        // the red bare trash that deletes this session (after confirming).
        val canDelete = loaded && current != null && !busy && !leaving && !deleting
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = BackChevronEdgeInset, end = 8.dp, top = 8.dp, bottom = 8.dp)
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
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canDelete, role = Role.Button) {
                        pendingDelete = current
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    NativeIcons.Trash,
                    contentDescription = "Delete session",
                    tint = if (canDelete) LatentColors.Recording else LatentColors.Recording.copy(alpha = 0.4f),
                    modifier = Modifier.size(21.dp),
                )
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
                SaveMediaCarousel(
                    session = current.copy(
                        thumbnailLocalPath = coverLocalPath,
                        thumbnailRemoteUrl = coverRemoteUrl,
                    ),
                    enabled = !busy && !leaving,
                    onSessionChanged = { updated ->
                        val previous = session
                        session = if (previous != null) previous.copy(media = updated.media) else updated
                        if (!updated.isDraft) SocialRepository.shared.poke()
                    },
                    onEditVideo = { Toast.makeText(context, "Video editing isn't available yet.", Toast.LENGTH_SHORT).show() },
                    onRemoveVideo = { pendingRemoveVideo = true },
                    onCover = { pickingCover = true },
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

            // One rounded panel of four simple rows with thin dividers: tag, note,
            // song and tag people. Every row leads with the same small unboxed
            // line icon so the panel scans as one list.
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
                        .heightIn(min = 52.dp)
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SaveDetailIcon(NativeIcons.Tag)
                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (chipTags.isEmpty()) {
                            Text(
                                "Add a tag",
                                style = LatentTypography.sans.copy(fontSize = 14.sp),
                                color = LatentColors.Text2,
                                maxLines = 1,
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
                            .size(40.dp)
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

                // Note row: flat placeholder until tapped; then the real caption
                // field takes focus and the keyboard opens. A saved note shows its
                // text here and reopens the same field.
                if (!noteEditing) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable(role = Role.Button) {
                                noteHadFocus = false
                                noteEditing = true
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SaveDetailIcon(NativeIcons.PencilLine)
                        Text(
                            note.ifBlank { "Add a note" },
                            modifier = Modifier.weight(1f),
                            style = LatentTypography.sans.copy(fontSize = 14.sp),
                            color = if (note.isBlank()) LatentColors.Text2 else LatentColors.Paper,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SaveDetailIcon(NativeIcons.PencilLine)
                        OutlinedTextField(
                            value = note,
                            onValueChange = { if (it.length <= 120) note = it },
                            placeholder = {
                                Text(
                                    "Add a note",
                                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                                    color = LatentColors.Text2,
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(noteFocusRequester)
                                .onFocusChanged { state ->
                                    if (state.isFocused) {
                                        noteHadFocus = true
                                    } else if (noteHadFocus) {
                                        noteHadFocus = false
                                        noteEditing = false
                                    }
                                },
                            shape = RoundedCornerShape(12.dp),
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
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                noteEditing = false
                                keyboard?.hide()
                            }),
                        )
                    }
                }
                Hairline()

                // Song row: small music-note line icon, title/artist, X remove;
                // opens SongPickerSheet. No artwork square.
                val currentSong = song
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Button, onClick = { pickingSong = true })
                        .padding(start = 16.dp, end = if (currentSong != null) 4.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SaveDetailIcon(NativeIcons.MusicNote)
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        if (currentSong != null) {
                            Text(
                                currentSong.title,
                                style = LatentTypography.sansSemibold.copy(fontSize = 14.sp, lineHeight = 18.sp),
                                color = LatentColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                currentSong.artist,
                                style = LatentTypography.sans.copy(fontSize = 12.sp, lineHeight = 16.sp),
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
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClickLabel = "Remove song") { song = null },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                NativeIcons.Close,
                                contentDescription = "Remove song",
                                tint = LatentColors.Text3,
                                modifier = Modifier.size(16.dp),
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

                // Tag people: outlined person glyph; no write path on this build
                // yet, so tapping keeps explaining that instead of faking a picker.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Button) {
                            Toast.makeText(context, "Tagging people isn't available yet.", Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SaveDetailIcon(NativeIcons.Person)
                    Text(
                        "Tag people",
                        Modifier.weight(1f),
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = LatentColors.Text2,
                        maxLines = 1,
                    )
                    Icon(
                        NativeIcons.ChevronRight,
                        contentDescription = null,
                        tint = LatentColors.Text3,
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
                onClick = { showAudience = true },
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
                        NativeIcons.Document,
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
                        .clickable(
                            enabled = !busy && !leaving && !deleting && current != null,
                            role = Role.Button,
                        ) { post() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp),
                            color = LatentColors.Ink,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                NativeIcons.Check,
                                contentDescription = null,
                                tint = LatentColors.Ink,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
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
    if (showAudience) {
        AudienceSheet(
            current = privacy,
            onSelect = { picked ->
                privacy = picked
                audienceTouched = true
                showAudience = false
                scope.launch {
                    val updated = runCatching { persistDetails() }.getOrNull()
                    if (updated != null) {
                        if (updated != session) session = updated
                        if (!updated.isDraft) SocialRepository.shared.poke()
                    }
                }
            },
            onDismiss = { showAudience = false },
        )
    }
    if (pickingCover && current != null) {
        CoverPicker(
            sessionId = sessionId,
            videoPath = localVideoPath,
            onDismiss = { pickingCover = false },
            onConfirm = { path ->
                pickingCover = false
                applyCover(path)
            },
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
    pendingDelete?.let { target ->
        val draft = target.isDraft
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = LatentColors.Surface,
            title = {
                Text(
                    if (draft) "Delete draft?" else "Delete post?",
                    style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = LatentColors.Paper,
                )
            },
            text = {
                Text(
                    if (draft) "This draft and its video will be deleted from your phone."
                    else "This post will be moved to Recently deleted for 30 days and removed from friends' feeds.",
                    style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = { deleteSession(target) }) {
                    Text("Delete", style = LatentTypography.sansSemibold, color = LatentColors.Recording)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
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

/** Leading glyph shared by the Save session detail rows: 18dp, bare stroke. */
@Composable
private fun SaveDetailIcon(icon: ImageVector) {
    Icon(
        icon,
        contentDescription = null,
        tint = LatentColors.Text3,
        modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(12.dp))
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
private fun AudiencePill(
    privacy: Privacy,
    friendCount: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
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
}

private fun privacyIcon(p: Privacy) = when (p) {
    Privacy.Private -> NativeIcons.Lock
    Privacy.Friends -> NativeIcons.Group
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

private fun postButtonLabel(p: Privacy): String = when (p) {
    Privacy.Private -> "Post to only me"
    Privacy.Friends -> "Post to friends"
    Privacy.Group -> "Post to group"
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
