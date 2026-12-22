package com.blatant.latent.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.home.SessionCard
import com.blatant.latent.feature.session.CommentsSheet
import com.blatant.latent.feature.session.EditSessionSheet
import com.blatant.latent.feature.session.SongAudio
import com.blatant.latent.feature.session.SongMute
import com.blatant.latent.feature.session.rememberResumed
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.launch

/**
 * History: your own posts as a scrollable stack of the same post cards the feed
 * uses, opened at the one you tapped on your profile. Each card carries its real
 * author, song, fitted media, stamp, kudos/comments/share row, kudos line and
 * caption, with edit and delete still on the card's overflow menu.
 */
@Composable
fun HistoryScreen(nav: NavHostController, sessionId: String) {
    val db = remember { AppDatabase.instance }
    val repo = remember(db) { SessionRepository(db) }
    val sessions by produceState<List<Session>?>(initialValue = null, repo) {
        repo.sessions.collect { value = it }
    }
    // Your own cached profile, so the card header and caption lead with your
    // real name and face instead of "You" whenever we have them.
    val me by produceState<FriendProfile?>(initialValue = null, db) {
        db.profileDao().observeAll().collect { rows ->
            value = rows.firstOrNull { it.id == "me" }?.let { row ->
                FriendProfile(
                    id = row.id,
                    handle = row.handle.ifBlank { "you" },
                    displayName = row.displayName.ifBlank { "You" },
                    avatarUrl = row.avatarUrl,
                )
            }
        }
    }
    val list = sessions
    var editingId by remember(sessionId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun close() {
        if (!nav.popBackStack()) nav.navigate(Routes.PROFILE) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    fun openProfile(handle: String) {
        val own = me?.handle?.takeIf(String::isNotBlank)
        if (own != null && handle.equals(own, ignoreCase = true)) {
            nav.navigate(Routes.PROFILE) { launchSingleTop = true }
        } else {
            nav.navigate(Routes.friend(handle))
        }
    }

    Box(Modifier.fillMaxSize().background(LatentColors.Ink)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            HistoryTopBar(onBack = ::close)
            when {
                list == null -> HistoryMessage(
                    text = "Reading your history…",
                    mono = true,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                list.isEmpty() -> HistoryMessage(
                    text = "This post isn't available. It may have been deleted.",
                    mono = false,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                else -> Box(Modifier.weight(1f).fillMaxWidth()) {
                    key(sessionId) {
                        HistoryFeed(
                            sessions = list,
                            startId = sessionId,
                            me = me,
                            paused = editingId != null,
                            onEdit = { editingId = it.id },
                            onDelete = { s ->
                                scope.launch {
                                    repo.moveToRecentlyDeleted(listOf(s.id))
                                    SocialRepository.shared.hideRemote(s.id)
                                    SocialRepository.shared.poke()
                                    close()
                                }
                            },
                            onProfile = ::openProfile,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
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
private fun HistoryTopBar(onBack: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(56.dp),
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

@Composable
private fun HistoryMessage(text: String, mono: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = if (mono) LatentTypography.mono else LatentTypography.sans,
            color = if (mono) LatentColors.Text3 else LatentColors.Text2,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun HistoryFeed(
    sessions: List<Session>,
    startId: String,
    me: FriendProfile?,
    paused: Boolean,
    onEdit: (Session) -> Unit,
    onDelete: (Session) -> Unit,
    onProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val start = remember(sessions, startId) {
        sessions.indexOfFirst { it.id == startId }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val resumed = rememberResumed()
    val muted = SongMute.muted
    val ids = remember(sessions) { sessions.map { it.id }.toSet() }
    val minVisiblePx = with(LocalDensity.current) { 64.dp.roundToPx() }
    // The card with the most pixels on screen owns playback, exactly like Home's
    // feed: scrolling pauses the old clip and song and starts the new one.
    var activeId by remember(listState) { mutableStateOf<String?>(null) }
    var pausedId by remember(listState) { mutableStateOf<String?>(null) }

    LaunchedEffect(listState, ids, minVisiblePx) {
        snapshotFlow {
            val info = listState.layoutInfo
            Triple(
                info.visibleItemsInfo.map { Triple(it.key, it.offset, it.size) },
                info.viewportStartOffset,
                info.viewportEndOffset,
            )
        }.collect { (visible, viewportStart, viewportEnd) ->
            activeId = mostVisibleHistoryKey(
                visible = visible,
                viewportStart = viewportStart,
                viewportEnd = viewportEnd,
                eligible = ids,
                currentKey = activeId,
                minVisiblePx = minVisiblePx,
            )
        }
    }

    LazyColumn(
        modifier = modifier.navigationBarsPadding(),
        state = listState,
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        itemsIndexed(sessions, key = { _, session -> session.id }) { _, session ->
            val playing = resumed && !paused && activeId == session.id && pausedId != session.id
            HistoryPost(
                session = session,
                me = me,
                playing = playing,
                muted = muted,
                onTogglePlay = {
                    if (activeId == session.id) {
                        pausedId = if (pausedId == session.id) null else session.id
                    } else {
                        activeId = session.id
                        pausedId = null
                    }
                },
                onEdit = { onEdit(session) },
                onDelete = { onDelete(session) },
                onProfile = onProfile,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun HistoryPost(
    session: Session,
    me: FriendProfile?,
    playing: Boolean,
    muted: Boolean,
    onTogglePlay: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val social = remember { SocialRepository.shared }
    // Hydrate this row with the same real data the feed gets: signed media rows,
    // kudos count/names, comment count, tag colours, stamp layout and song. The
    // local Room row stays the authority for your latest edits.
    val live by remember(session.id) { social.feedItem(session.id) }
        .collectAsStateWithLifecycle(initialValue = null)
    val item = remember(session, me, live?.item) { historyPostItem(session, me, live?.item) }
    val author = item.author
    val authorName = author.displayName.substringBefore(' ').ifBlank { author.handle }
    var comments by remember(session.id) { mutableStateOf(false) }
    var menu by remember(session.id) { mutableStateOf(false) }
    var confirmDelete by remember(session.id) { mutableStateOf(false) }

    Box(modifier) {
        SessionCard(
            item = item,
            onOpen = onTogglePlay,
            onComments = { comments = true },
            onProfile = onProfile,
            mutedState = muted,
            onToggleMute = { SongMute.toggle() },
            autoPlay = playing,
            // The header menu belongs to History so Edit and Delete stay together.
            showMenu = false,
        )
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VisibilityGlyph(session.privacy)
            Box {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { menu = true }
                        .semantics { contentDescription = "More" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NativeIcons.MoreHoriz,
                        contentDescription = null,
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

    SongAudio(
        song = item.song ?: item.session.song,
        muted = muted,
        active = playing,
        key = session.id,
    )

    if (comments) {
        CommentsSheet(
            sessionId = session.id,
            recipientName = authorName,
            onDismiss = { comments = false },
            onProfile = { handle ->
                comments = false
                onProfile(handle)
            },
            ownerId = author.id.takeIf { it.isNotBlank() && it != "me" },
            ownerHandle = author.handle.takeIf(String::isNotBlank),
        )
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

/**
 * Merges the Room snapshot of one of your posts with the hydrated social item
 * when it arrives. Editable fields (caption, tag, privacy, song, local media)
 * come from the phone row so a just-saved edit never flickers back to the
 * server's older copy; engagement, stamp layout, tag colours, tagged people
 * and remote media come from the server item.
 */
internal fun historyPostItem(session: Session, me: FriendProfile?, live: FeedItem?): FeedItem {
    val liveAuthor = live?.author?.takeIf { it.displayName.isNotBlank() || it.handle.isNotBlank() }
    val author = me ?: liveAuthor ?: FriendProfile(id = "me", handle = "you", displayName = "You")
    if (live == null) {
        return FeedItem(
            session = session,
            author = author,
            kudosUsers = emptyList(),
            song = session.song,
        )
    }
    val remote = live.session
    val merged = remote.copy(
        startedAtSec = session.startedAtSec,
        durationSec = session.durationSec,
        endedAtSec = session.endedAtSec,
        tag = session.tag,
        tagColor = remote.tagColor ?: session.tagColor,
        note = session.note,
        privacy = session.privacy,
        videoLocalPath = session.videoLocalPath,
        videoRemoteUrl = session.videoRemoteUrl ?: remote.videoRemoteUrl,
        thumbnailLocalPath = session.thumbnailLocalPath,
        thumbnailRemoteUrl = session.thumbnailRemoteUrl ?: remote.thumbnailRemoteUrl,
        sharedAtSec = session.sharedAtSec ?: remote.sharedAtSec,
        isDraft = false,
        song = session.song ?: remote.song,
        focuses = remote.focuses.ifEmpty { session.focuses },
        postCard = remote.postCard ?: session.postCard,
        taggedPeople = remote.taggedPeople.ifEmpty { session.taggedPeople },
        media = remote.media.ifEmpty { session.media },
    )
    return live.copy(
        session = merged,
        author = author,
        song = session.song ?: live.song ?: remote.song,
    )
}

/**
 * Same "most visible card owns playback" rule as the Home feed: a card becomes
 * eligible once ~10% of it is on screen (capped at [minVisiblePx]), and a
 * current pick with hysteresis is kept unless the challenger shows 1.25x more.
 */
internal fun mostVisibleHistoryKey(
    visible: List<Triple<Any, Int, Int>>,
    viewportStart: Int,
    viewportEnd: Int,
    eligible: Set<String>,
    currentKey: String? = null,
    minVisiblePx: Int = 64,
): String? {
    val minPx = minVisiblePx.coerceAtLeast(1)
    var bestId: String? = null
    var bestVisible = 0
    var currentVisible = 0
    visible.forEach { (k, offset, size) ->
        val key = k as? String ?: return@forEach
        if (key !in eligible || size <= 0) return@forEach
        val top = maxOf(offset, viewportStart)
        val bottom = minOf(offset + size, viewportEnd)
        val shown = (bottom - top).coerceAtLeast(0)
        val threshold = minOf((size + 9) / 10, minPx)
        if (shown < threshold) return@forEach
        if (shown > bestVisible) {
            bestVisible = shown
            bestId = key
        }
        if (key == currentKey) currentVisible = shown
    }
    if (bestId == null) return null
    if (currentKey != null && currentVisible > 0 && bestId != currentKey &&
        bestVisible.toLong() * 4L < currentVisible.toLong() * 5L
    ) {
        return currentKey
    }
    return bestId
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
