package com.blatant.latent.feature.home

import androidx.compose.ui.unit.IntOffset
import com.blatant.latent.feature.session.playablePreview
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.formatClock
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.FeedState
import com.blatant.latent.data.LiveNowState
import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.activity.ActivityItem
import com.blatant.latent.feature.activity.ActivityKind
import com.blatant.latent.feature.activity.ActivityRepository
import com.blatant.latent.feature.nudge.NudgeSheetPrompt
import com.blatant.latent.feature.nudge.NudgeGate
import com.blatant.latent.feature.nudge.NudgeTarget
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.friends.Person
import com.blatant.latent.feature.messages.MessagesRepository
import com.blatant.latent.feature.group.GroupsTab
import com.blatant.latent.feature.session.CommentsSheet
import com.blatant.latent.ui.Copy
import com.blatant.latent.ui.Routes
import com.blatant.latent.ui.tabBarClearance
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Home: search people, grouped story rings (live / nudged / done), then your
 * friends' finished sessions.
 */
@Composable
fun HomeScreen(nav: NavHostController) {
    val repo = SocialRepository.shared
    // The repo reports loading / failed / empty separately, so a slow or refused
    // answer can never masquerade as "Loading your friends…" forever.
    // Launch prewarm fills these caches while Record is up, so the first frame of
    // Home already has cards and rings instead of a loading pass.
    val feed by remember { repo.feed() }
        .collectAsStateWithLifecycle(initialValue = remember { repo.peekFeed() ?: FeedState() })
    val liveNow by remember { repo.liveNow() }
        .collectAsStateWithLifecycle(initialValue = remember { repo.peekLive() ?: LiveNowState() })
    val friends by FriendsRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    // The paper-plane wears an unread dot when a message is waiting.
    val messagesState by MessagesRepository.state.collectAsStateWithLifecycle()
    // The bell wears an unread dot when Activity has something new to read.
    val activity by ActivityRepository.state.collectAsStateWithLifecycle()

    var expandedGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var nudgeStatuses by remember { mutableStateOf<Map<String, String>?>(null) }

    LaunchedEffect(signedIn) {
        if (signedIn != true) nudgeStatuses = null
        while (signedIn == true) {
            FriendsRepository.refresh()
            ActivityRepository.refresh()
            MessagesRepository.refresh()
            SocialRepository.shared.nudgeStatuses()?.let { nudgeStatuses = it }
            delay(30_000)
        }
    }

    val groups = remember(liveNow.users, friends.friends, nudgeStatuses) {
        storyGroups(liveNow.users, friends.friends, nudgeStatuses)
    }
    LaunchedEffect(groups) {
        val key = expandedGroup ?: return@LaunchedEffect
        // Only judge nudge/done once statuses have loaded, so a restored "done"
        // isn't dropped during the first fetch.
        val known = key == RingStatus.Live.key || nudgeStatuses != null
        if (known && groups.none { it.status.key == key }) expandedGroup = null
    }
    // Friends | Groups is a tab on Home, switched in place: the wordmark,
    // bell/messages pill and bottom bar stay put, exactly like iOS.
    var groupsTab by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(groupsTab) { listState.scrollToItem(0) }

    // Feed autoplay: one post at a time, the one with the most pixels on screen,
    // and only while Home is actually resumed. A card is eligible once ~10% of it
    // (capped at 64dp) is visible, and the current pick has hysteresis so a
    // marginal challenger does not swap it back and forth. That post's clip plays
    // on its card and its song (if any) plays from a single feed-level player
    // below, so posts without a clip still get their song. Scrolling it off,
    // leaving Home or backgrounding the app stops both.
    val feedResumed = com.blatant.latent.feature.session.rememberResumed()
    val feedMuted = com.blatant.latent.feature.session.SongMute.muted
    var fullscreenFor by remember { mutableStateOf<FeedItem?>(null) }
    val fullscreenOpen = fullscreenFor != null
    val playableIds = remember(feed.items) {
        feed.items.filter {
            it.session.videoLocalPath != null || it.session.videoRemoteUrl != null ||
                (it.song ?: it.session.song).playablePreview() != null
        }
            .map { it.session.id }
            .toSet()
    }
    val minVisiblePx = with(LocalDensity.current) { 64.dp.roundToPx() }
    var autoPlayId by remember(listState) { mutableStateOf<String?>(null) }
    LaunchedEffect(listState, playableIds, minVisiblePx) {
        snapshotFlow {
            val info = listState.layoutInfo
            Triple(
                info.visibleItemsInfo.map { Triple(it.key, it.offset, it.size) },
                info.viewportStartOffset,
                info.viewportEndOffset,
            )
        }.collect { (visible, viewportStart, viewportEnd) ->
            autoPlayId = mostVisibleKey(
                visible,
                viewportStart,
                viewportEnd,
                playableIds,
                currentKey = autoPlayId,
                minVisiblePx = minVisiblePx,
            )
        }
    }
    val showingFeed = !groupsTab && signedIn == true

    // Keep the current card's clip plus the next card below it warm (at most two
    // ExoPlayers total), but never prewarm off Home. One neighbour avoids extra
    // decoders and network competition with the playing clip.
    val context = LocalContext.current
    val videoPool = remember { FeedVideoPool(context) }
    DisposableEffect(videoPool) { onDispose { videoPool.releaseAll() } }
    val feedVideoUris = remember(feed.items) {
        feed.items.associate { item ->
            val thumb = item.session.thumbnailLocalPath?.let { java.io.File(it) }
            item.session.id to cardSlides(item.session, thumb).firstNotNullOfOrNull { it.video }
        }
    }
    val activeFeedIndex = remember(autoPlayId, feed.items) {
        if (autoPlayId == null) -1 else feed.items.indexOfFirst { it.session.id == autoPlayId }
    }
    val activeFeedId = remember(activeFeedIndex, feed.items) {
        feed.items.getOrNull(activeFeedIndex)?.session?.id
    }
    val activeVideo = remember(activeFeedId, feedVideoUris) {
        activeFeedId?.let { id -> feedVideoUris[id]?.let { id to it } }
    }
    val neighborVideos = remember(activeFeedIndex, activeFeedId, feed.items, feedVideoUris) {
        if (activeFeedIndex < 0) {
            emptyList()
        } else {
            buildList {
                // Only the next card below: one warm neighbour is enough, and a
                // second prewarmed player steals decoders/network from playback.
                val item = feed.items.getOrNull(activeFeedIndex + 1) ?: return@buildList
                val id = item.session.id
                if (id == activeFeedId) return@buildList
                val uri = feedVideoUris[id] ?: return@buildList
                add(id to uri)
            }
        }
    }
    val feedActive = showingFeed && feedResumed && !fullscreenOpen
    LaunchedEffect(videoPool, showingFeed, feedActive, activeVideo, neighborVideos) {
        videoPool.sync(
            active = if (showingFeed) activeVideo else null,
            neighbors = if (feedActive) neighborVideos else emptyList(),
            activePlaying = feedActive && activeVideo != null,
        )
    }

    val activeItem = remember(autoPlayId, feed.items) {
        autoPlayId?.let { id -> feed.items.firstOrNull { it.session.id == id } }
    }
    com.blatant.latent.feature.session.SongAudio(
        song = activeItem?.let { it.song ?: it.session.song },
        muted = feedMuted,
        active = feedResumed && showingFeed && !fullscreenOpen,
        key = activeItem?.session?.id,
    )

    // Tapping the comment icon opens the Comments sheet over the feed, the way
    // iOS does, instead of jumping to the full History page.
    var commentsFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    Box(Modifier.fillMaxSize().background(LatentColors.Ink)) {
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        state = listState,
        contentPadding = PaddingValues(bottom = tabBarClearance()),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "header") {
            HomeHeader(
                groupsSelected = groupsTab,
                onSelectTab = { groupsTab = it },
                messagesUnread = if (signedIn == true) messagesState.totalUnread else 0,
                showMessages = signedIn == true,
                onMessages = { nav.navigate(Routes.MESSAGES) },
                activityUnread = if (signedIn == true) activity.unread else 0,
                onActivity = { nav.navigate(Routes.ACTIVITY) },
            )
        }
        if (!groupsTab) item(key = "search") {
            SearchPeopleBar(
                onOpen = { nav.navigate(Routes.FRIENDS) },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
            )
        }
        if (groupsTab) {
            item(key = "groups") { GroupsTab() }
        } else {
            if (groups.isNotEmpty()) {
                item(key = "stories") {
                    StoryRings(
                        groups = groups,
                        expanded = expandedGroup,
                        onToggle = { key ->
                            expandedGroup = if (expandedGroup == key) null else key
                        },
                        onOpenFriend = { handle -> nav.navigate(Routes.friend(handle)) },
                        // Native: tapping someone in the waving-hand row needs your
                        // own 25 minutes today; past that, it opens them as before.
                        onOpenNudgeable = { handle ->
                            NudgeGate.guard { nav.navigate(Routes.friend(handle)) }
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
            when {
                signedIn == false -> item(key = "signed-out") {
                    EmptyFeedCard(
                        body = if (Supabase.enabled) "Friends' work appears here once you sign in."
                        else "This build has no backend key, so there's no friends feed.",
                        action = if (Supabase.enabled) "Sign in" else null,
                        onAction = { AuthPrompt.show() },
                    )
                }
                signedIn == null || !feed.loaded -> item(key = "loading") {
                    Text(
                        Copy.LOADING,
                        style = LatentTypography.mono,
                        color = LatentColors.Text3,
                        modifier = Modifier.padding(24.dp),
                    )
                }
                feed.failed && feed.items.isEmpty() -> item(key = "failed") {
                    EmptyFeedCard(
                        body = Copy.COULDNT_REACH,
                        action = Copy.TRY_AGAIN,
                        onAction = { nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = true } } },
                    )
                }
                feed.items.isEmpty() -> item(key = "empty") {
                    EmptyFeedCard(
                        body = "No shared sessions yet. When a friend finishes one, it lands here.",
                        action = null,
                        onAction = {},
                    )
                }
                else -> items(feed.items, key = { it.session.id.ifBlank { it.session.id.hashCode().toString() + it.session.startedAtSec } }) { item: FeedItem ->
                    val isMinePlaying = feedResumed && autoPlayId == item.session.id && !fullscreenOpen
                    SessionCard(
                        item = item,
                        onOpen = { fullscreenFor = item },
                        onComments = {
                            val name = item.author.displayName.substringBefore(' ').ifBlank { item.author.handle }
                            commentsFor = item.session.id to name
                        },
                        onProfile = { h -> nav.navigate(Routes.friend(h)) },
                        modifier = Modifier.padding(bottom = 18.dp),
                        autoPlay = isMinePlaying,
                        feedPool = videoPool,
                        mutedState = feedMuted,
                        onToggleMute = { com.blatant.latent.feature.session.SongMute.toggle() },
                    )
                }
            }
        }
    }
    commentsFor?.let { (sessionId, name) ->
        CommentsSheet(
            sessionId = sessionId,
            recipientName = name,
            onDismiss = { commentsFor = null },
            onProfile = { h ->
                commentsFor = null
                nav.navigate(Routes.friend(h))
            },
        )
    }
    fullscreenFor?.let { fullscreenItem ->
        FullscreenMediaOverlay(
            item = fullscreenItem,
            resumed = feedResumed,
            onDismiss = { fullscreenFor = null },
        )
    }
    }
}

/**
 * The iPhone home header: serif "Latent." wordmark with the butter period,
 * the bell + paper-plane pill with unread dots, and Friends | Groups tabs with
 * a hairline underline under the selected tab.
 */
@Composable
private fun HomeHeader(
    groupsSelected: Boolean,
    onSelectTab: (Boolean) -> Unit,
    messagesUnread: Int,
    showMessages: Boolean,
    onMessages: () -> Unit,
    activityUnread: Int,
    onActivity: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccentPeriodText(
                "Latent",
                style = LatentTypography.serif.copy(fontSize = 38.sp, lineHeight = 42.sp),
                color = LatentColors.Paper,
                modifier = Modifier.weight(1f),
            )
            Row(
                Modifier
                    .height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .background(LatentColors.Surface)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(21.dp))
                    .padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onActivity)
                        .semantics {
                            contentDescription = if (activityUnread > 0) "Activity, $activityUnread unread" else "Activity"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NativeIcons.Bell, null, Modifier.size(24.dp), tint = LatentColors.Paper)
                    if (activityUnread > 0) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 7.dp, end = 7.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(LatentColors.Recording),
                        )
                    }
                }
                if (showMessages) {
                    Box(Modifier.width(1.dp).height(22.dp).background(LatentColors.Border))
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onMessages)
                            .semantics {
                                contentDescription = if (messagesUnread > 0) "Messages, $messagesUnread unread" else "Messages"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(NativeIcons.SendFill, null, Modifier.size(24.dp), tint = LatentColors.Paper)
                        if (messagesUnread > 0) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 7.dp, end = 6.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(LatentColors.Recording),
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            HomeTab("Friends", selected = !groupsSelected, onClick = { onSelectTab(false) })
            HomeTab("Groups", selected = groupsSelected, onClick = { onSelectTab(true) })
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.HomeTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .weight(1f)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = if (selected) LatentColors.Paper else LatentColors.Text2,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
        )
        Box(
            Modifier
                .fillMaxWidth(0.8f)
                .height(if (selected) 1.5.dp else 0.dp)
                .background(if (selected) LatentColors.Paper else Color.Transparent),
        )
    }
}

// ------------------------------------------------------------ search people

/** Rounded "Search people" field under the Friends / Groups tabs. */
@Composable
private fun SearchPeopleBar(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Not a field any more: like iOS, tapping it pushes the Friends page, which
    // owns search, invites, suggestions, requests and the friend list.
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(role = Role.Button, onClickLabel = "Open Friends", onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), tint = LatentColors.Text3)
        Spacer(Modifier.width(10.dp))
        Text("Search people", style = LatentTypography.sans, color = LatentColors.Text2)
    }
}

// ------------------------------------------------------------- story rings

private enum class RingStatus(val key: String, val ring: Color) {
    Live("live", LatentColors.Recording),
    Nudged("nudged", LatentColors.Paper),
    Done("done", LatentColors.Paper),
}

private data class StoryRing(
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
    /** Live only: presence.started_at, for the red timer under the name. */
    val startedAtSec: Long? = null,
)

private data class StoryGroup(val status: RingStatus, val people: List<StoryRing>)

/**
 * Groups friends into the three native ring buckets from data the app actually
 * has: presence for live, nudges received (Activity) for nudged, and friends
 * who logged today for done.
 *
 * Live wins over Nudged (a live friend is announced by the red ring, not by an
 * old nudge), but Done is its own bucket: someone who is live right now has also
 * logged today, and iOS lists them in both. Sharing one seen-set across all three
 * was what made Done undercount. Done eligibility itself is per-friend local time
 * (see FriendsRepository.fetchLoggedToday), and the count is just this list's size,
 * so the badge and the expanded rows can never disagree.
 */
private fun storyGroups(
    live: List<LiveNowUser>,
    friends: List<Person>,
    statuses: Map<String, String>?,
): List<StoryGroup> {
    val liveRings = mutableListOf<StoryRing>()
    val seenLive = mutableSetOf<String>()
    for (u in live) {
        val h = u.handle.trim()
        if (h.isBlank()) continue
        if (seenLive.add(h.lowercase())) {
            liveRings += StoryRing(h, u.displayName.ifBlank { h }, u.avatarUrl, u.startedAtSec)
        }
    }
    // Done and nudged come from native list_nudge_statuses only; live people
    // appear only in the live stack, so the three stacks do not overlap and
    // together add up to your friends.
    val doneRings = mutableListOf<StoryRing>()
    val nudgedRings = mutableListOf<StoryRing>()
    val map = statuses ?: emptyMap()
    val seenFriend = mutableSetOf<String>()
    for (p in friends) {
        val id = p.id.trim().lowercase()
        if (id.isEmpty() || !seenFriend.add(id)) continue
        if (p.handle.isBlank() || p.handle.lowercase() in seenLive) continue
        val ring = StoryRing(p.handle, p.displayName.ifBlank { p.handle }, p.avatarUrl)
        when (map[id]) {
            "logged_today" -> doneRings += ring
            "available" -> nudgedRings += ring
            else -> Unit // unknown/absent status handled gracefully
        }
    }
    return listOfNotNull(
        liveRings.takeIf { it.isNotEmpty() }?.let { StoryGroup(RingStatus.Live, it) },
        nudgedRings.takeIf { it.isNotEmpty() }?.let { StoryGroup(RingStatus.Nudged, it) },
        doneRings.takeIf { it.isNotEmpty() }?.let { StoryGroup(RingStatus.Done, it) },
    )
}

private val StoryRingDim = Color(0xFF4F4B40)

@Composable
private fun StoryRings(
    groups: List<StoryGroup>,
    expanded: String?,
    onToggle: (String) -> Unit,
    onOpenFriend: (String) -> Unit,
    onOpenNudgeable: (String) -> Unit = onOpenFriend,
) {
    val open = groups.firstOrNull { it.status.key == expanded }
    // The group being closed keeps its people on screen while the spring runs
    // back; it is forgotten once the row is fully folded so its stack returns.
    var lastOpen by remember { mutableStateOf<StoryGroup?>(null) }
    SideEffect { if (open != null) lastOpen = open }
    // One spring drives everything: people positions, fades, back button and the
    // row height that moves the feed below. No second clock.
    val progress = remember { Animatable(if (open != null) 1f else 0f) }
    val scroll = rememberScrollState()
    val isOpen = open != null
    LaunchedEffect(isOpen) {
        if (!isOpen && scroll.value != 0) {
            launch { scroll.animateScrollTo(0, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) }
        }
        progress.animateTo(
            targetValue = if (isOpen) 1f else 0f,
            animationSpec = spring(
                dampingRatio = 0.85f,
                stiffness = Spring.StiffnessMediumLow,
            ),
        )
        if (!isOpen) lastOpen = null
    }
    val p = progress.value.coerceIn(0f, 1f)
    // Keep the closing group while the spring is still settling (it may dip below 0).
    val shown = open ?: lastOpen?.takeIf { progress.isRunning || p > 0f }
    val density = LocalDensity.current
    val screenW = LocalConfiguration.current.screenWidthDp.dp
    // Native measurements (fraction of screen width): ring 17.9%, label up to
    // 18.5%, centre-to-centre 21.5% in the opened row.
    val d = screenW * STORY_RING_DIAMETER_FRACTION
    val stackOffset = d * STORY_STACK_OFFSET_FRACTION
    val collapsedHeight = d + 26.dp
    // Name (13 sp) under the circle; live adds the mono timer line.
    val openedHeight = if (shown?.status == RingStatus.Live) d + 46.dp else d + 28.dp
    val rowHeight = collapsedHeight + (openedHeight - collapsedHeight) * p
    val backTouch = 48.dp
    val backVisual = 44.dp
    val openStart = 12.dp
    val slotW = screenW * 0.185f
    val openGap = screenW * 0.215f - slotW
    val openedCount = (shown?.people?.size ?: 0).coerceAtLeast(1)
    val openedWidth = openStart + backTouch + 6.dp + slotW * openedCount + openGap * (openedCount - 1) + 18.dp
    val contentWidth = if (open != null || p > 0.001f) maxOf(screenW, openedWidth) else screenW

    val stackSlots = layoutStoryStacks(
        screenWidth = screenW.value,
        diameter = d.value,
        stackOffset = stackOffset.value,
        stacks = groups.map { StoryStackRequest(it.status.key, it.people.size) },
    )
    val stackLeftByKey = stackSlots.associate { it.key to it.left }
    fun stackLeftFor(key: String, size: Int): Dp {
        val left = stackLeftByKey[key] ?: layoutStoryStacks(
            screenWidth = screenW.value,
            diameter = d.value,
            stackOffset = stackOffset.value,
            stacks = listOf(StoryStackRequest(key, size)),
        ).single().left
        return left.dp
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(rowHeight),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll),
        ) {
            Box(Modifier.width(contentWidth).height(rowHeight)) {
                // Non-selected stacks stay in their responsive slots and fade out.
                groups.forEach { group ->
                    val selected = shown != null && group.status.key == shown.status.key
                    if (!selected && p < 0.999f) {
                        val left = stackLeftFor(group.status.key, group.people.size)
                        StackPreview(
                            group = group,
                            diameter = d,
                            stackOffset = stackOffset,
                            left = left,
                            alpha = 1f - p,
                            onClick = { if (p < 0.05f) onToggle(group.status.key) },
                        )
                    }
                }
                // Selected group's same circles travel from their stack slots to
                // the opened row. Live expands rightwards from the left edge,
                // wave spreads both ways from the middle, done expands leftwards
                // from the right edge (and from the quarter/centre slot when
                // siblings are absent); closing retraces the same path.
                if (shown != null) {
                    val g = shown
                    val startLeft = stackLeftFor(g.status.key, g.people.size)
                    val endBaseSlot = openStart + backTouch + 6.dp
                    g.people.forEachIndexed { i, ring ->
                        val startSlotLeft = storyStackPersonStartLeft(
                            stackLeft = startLeft.value,
                            layerIndex = i,
                            stackOffset = stackOffset.value,
                            slotWidth = slotW.value,
                            diameter = d.value,
                        ).dp
                        val endSlotLeft = endBaseSlot + (slotW + openGap) * i.toFloat()
                        val x = startSlotLeft + (endSlotLeft - startSlotLeft) * p
                        Box(
                            Modifier
                                .offset(x = x)
                                .zIndex((30 - minOf(i, 3)).toFloat()),
                        ) {
                            PersonColumn(
                                status = g.status,
                                ring = ring,
                                diameter = d,
                                slotW = slotW,
                                badgeAlpha = p,
                                labelAlpha = p,
                                onClick = {
                                    if (p > 0.9f) {
                                        if (g.status == RingStatus.Nudged) onOpenNudgeable(ring.handle)
                                        else onOpenFriend(ring.handle)
                                    }
                                    else if (p < 0.05f) onToggle(g.status.key)
                                },
                            )
                        }
                    }
                    // Count label under the stack fades as the people spread.
                    if (p < 0.999f) {
                        val countW = storyStackWidth(d.value, stackOffset.value, g.people.size).dp
                        Box(
                            Modifier
                                .offset(x = startLeft, y = d + 5.dp)
                                .width(countW)
                                .graphicsLayer { alpha = (1f - p).coerceIn(0f, 1f) },
                            contentAlignment = Alignment.Center,
                        ) {
                            StackCount(g.status, g.people.size)
                        }
                    }
                }
                // Back button: dark circle with a thin rounded chevron.left,
                // fading in over the opened row; 48 dp touch target.
                if (shown != null && p > 0.001f) {
                    Box(
                        Modifier
                            .offset(x = openStart, y = (d - backTouch) / 2)
                            .zIndex(40f)
                            .size(backTouch)
                            .graphicsLayer { alpha = p }
                            .clip(CircleShape)
                            .clickable(
                                enabled = open != null,
                                role = Role.Button,
                                onClickLabel = "Back to stacks",
                            ) { onToggle(shown.status.key) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(backVisual)
                                .clip(CircleShape)
                                .background(LatentColors.Control),
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
                                val stroke = 1.8.dp.toPx()
                                drawLine(
                                    color = LatentColors.Paper.copy(alpha = 0.9f),
                                    start = Offset(size.width * 0.72f, size.height * 0.1f),
                                    end = Offset(size.width * 0.28f, size.height * 0.5f),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                                drawLine(
                                    color = LatentColors.Paper.copy(alpha = 0.9f),
                                    start = Offset(size.width * 0.28f, size.height * 0.5f),
                                    end = Offset(size.width * 0.72f, size.height * 0.9f),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StackCount(status: RingStatus, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(13.dp), contentAlignment = Alignment.Center) {
            when (status) {
                RingStatus.Live -> Box(
                    Modifier.size(8.dp).clip(CircleShape).background(LatentColors.Recording),
                )
                RingStatus.Nudged -> Icon(
                    Icons.Rounded.WavingHand,
                    contentDescription = null,
                    tint = LatentColors.Accent,
                    modifier = Modifier.size(13.dp),
                )
                RingStatus.Done -> Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = LatentColors.Text2,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Text(
            "$count",
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = LatentColors.Text2,
        )
    }
}

@Composable
private fun StackPreview(
    group: StoryGroup,
    diameter: Dp,
    stackOffset: Dp,
    left: Dp,
    alpha: Float,
    onClick: () -> Unit,
) {
    val shown = group.people.take(3)
    val stackW = storyStackWidth(diameter.value, stackOffset.value, group.people.size).dp
    Column(
        Modifier
            .offset(x = left)
            .graphicsLayer { this.alpha = alpha.coerceIn(0f, 1f) }
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.width(stackW).height(diameter)) {
            shown.forEachIndexed { i, ring ->
                Box(
                    Modifier
                        .offset(x = stackOffset * i)
                        .zIndex((3 - i).toFloat())
                        .size(diameter)
                        .clip(CircleShape)
                        .background(LatentColors.Ink)
                        .border(2.dp, StoryRingDim, CircleShape)
                        .padding(3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Avatar(ring.avatarUrl, ring.displayName.ifBlank { ring.handle }, diameter - 8.dp)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        StackCount(group.status, group.people.size)
    }
}

@Composable
private fun PersonColumn(
    status: RingStatus,
    ring: StoryRing,
    diameter: Dp,
    slotW: Dp,
    badgeAlpha: Float,
    labelAlpha: Float,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(slotW)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = "${ring.displayName.ifBlank { ring.handle }}, @${ring.handle}"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(diameter)) {
            Box(
                Modifier
                    .size(diameter)
                    .clip(CircleShape)
                    .background(LatentColors.Ink)
                    .border(2.dp, StoryRingDim, CircleShape)
                    .padding(3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Avatar(ring.avatarUrl, ring.displayName.ifBlank { ring.handle }, diameter - 8.dp)
            }
            if (badgeAlpha > 0.001f) {
                when (status) {
                    RingStatus.Live -> Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 1.dp, y = 1.dp)
                            .graphicsLayer { this.alpha = badgeAlpha.coerceIn(0f, 1f) }
                            .size(15.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Recording)
                            .border(2.dp, LatentColors.Ink, CircleShape),
                    )
                    RingStatus.Nudged -> Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 2.dp, y = 2.dp)
                            .graphicsLayer { this.alpha = badgeAlpha.coerceIn(0f, 1f) }
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Ink),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.WavingHand,
                            contentDescription = null,
                            tint = LatentColors.Accent,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    RingStatus.Done -> Unit
                }
            }
        }
        if (labelAlpha > 0.001f) {
            Column(
                Modifier.graphicsLayer { this.alpha = labelAlpha.coerceIn(0f, 1f) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(5.dp))
                Text(
                    ring.displayName.ifBlank { ring.handle },
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(slotW),
                )
                val started = ring.startedAtSec
                if (status == RingStatus.Live && started != null) {
                    Spacer(Modifier.height(2.dp))
                    LiveTimerText(
                        started,
                        style = LatentTypography.mono.copy(fontSize = 12.sp),
                    )
                }
            }
        }
    }
}

/** An honest empty card: says what's missing and, when it can, how to fix it. */
@Composable
fun EmptyFeedCard(body: String, action: String?, onAction: () -> Unit) {
    LatentCard(Modifier.padding(horizontal = 16.dp)) {
        Column(Modifier.padding(24.dp)) {
            Text("Friends", style = LatentTypography.serif.copy(fontSize = 26.sp), color = LatentColors.Paper)
            Spacer(Modifier.height(8.dp))
            Text(body, style = LatentTypography.sans, color = LatentColors.Text2)
            if (action != null) {
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LatentColors.Accent,
                        contentColor = LatentColors.OnAccent,
                    ),
                ) {
                    Text(action, style = LatentTypography.sansSemibold)
                }
            }
        }
    }
}

/**
 * Feed autoplay pick: of the visible rows `(key, offset, size)` whose key is in
 * [eligible], the one with the most pixels inside the viewport. A row is eligible
 * as soon as it shows ~10% of its height, capped at [minVisiblePx] (64dp at the
 * call site so tiny cards still need only a small peek). When [currentKey] is
 * still eligible, it is kept unless the challenger shows at least 1.25x more
 * pixels, which gives scrolling hysteresis so two cards do not flicker back and
 * forth. Null when nothing qualifies.
 */
internal fun mostVisibleKey(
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
