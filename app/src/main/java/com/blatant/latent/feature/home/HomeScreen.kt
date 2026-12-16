package com.blatant.latent.feature.home

import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.draw.rotate
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.formatClock
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.FeedState
import com.blatant.latent.data.LiveNowState
import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.data.NudgePrompt
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.choosePrompt
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.activity.ActivityItem
import com.blatant.latent.feature.activity.ActivityKind
import com.blatant.latent.feature.activity.ActivityRepository
import com.blatant.latent.feature.nudge.NudgeSheetPrompt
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

/**
 * Home: search people, grouped story rings (live / nudged / done), then your
 * friends' finished sessions.
 */
@Composable
fun HomeScreen(nav: NavHostController) {
    val repo = SocialRepository.shared
    // The repo reports loading / failed / empty separately, so a slow or refused
    // answer can never masquerade as "Loading your friends…" forever.
    val feed by remember { repo.feed() }.collectAsStateWithLifecycle(initialValue = FeedState())
    val liveNow by remember { repo.liveNow() }.collectAsStateWithLifecycle(initialValue = LiveNowState())
    val friends by FriendsRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    // The paper-plane wears an unread dot when a message is waiting.
    val messagesState by MessagesRepository.state.collectAsStateWithLifecycle()
    // The bell wears an unread dot when Activity has something new to read.
    val activity by ActivityRepository.state.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Person>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    // "The server couldn't answer" is not "nobody matched": keep them apart.
    var searchFailed by remember { mutableStateOf(false) }
    var searchAttempt by remember { mutableIntStateOf(0) }
    var expandedGroup by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(signedIn) {
        while (signedIn == true) {
            FriendsRepository.refresh()
            ActivityRepository.refresh()
            MessagesRepository.refresh()
            delay(30_000)
        }
    }

    LaunchedEffect(query, searchAttempt, signedIn) {
        val raw = query.trim().removePrefix("@")
        if (signedIn != true || !Supabase.enabled || raw.length < 2) {
            results = emptyList()
            searching = false
            searchFailed = false
            return@LaunchedEffect
        }
        searching = true
        searchFailed = false
        delay(300)
        val outcome = FriendsRepository.search(query)
        // search_people only answers with people you've never added, so a friend
        // you type by name would come back as "No one found". Fold in the graph
        // we already hold, the same way the Friends page does.
        val q = raw.lowercase()
        val known = FriendsRepository.state.value.let { it.friends + it.incoming + it.sent }
            .filter { p ->
                p.handle.lowercase().contains(q) || p.displayName.lowercase().contains(q)
            }
        results = (outcome.getOrDefault(emptyList()) + known).distinctBy { it.id }
        searchFailed = outcome.isFailure && results.isEmpty()
        searching = false
    }

    val groups = remember(liveNow.users, friends.friends, activity.items) {
        storyGroups(liveNow.users, friends.friends, activity.items)
    }
    val typed = query.trim().removePrefix("@")
    // Friends | Groups is a tab on Home, switched in place: the wordmark,
    // bell/messages pill and bottom bar stay put, exactly like iOS.
    var groupsTab by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(groupsTab) { listState.scrollToItem(0) }

    // Feed autoplay: one clip at a time, the one with the most pixels on screen,
    // and only while Home is actually resumed. Audio starts muted.
    val lifecycleOwner = LocalLifecycleOwner.current
    var feedResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            feedResumed = event == Lifecycle.Event.ON_RESUME
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    var feedMuted by rememberSaveable { mutableStateOf(true) }
    val playableIds = remember(feed.items) {
        feed.items.filter { it.session.videoLocalPath != null || it.session.videoRemoteUrl != null }
            .map { it.session.id }
            .toSet()
    }
    val autoPlayId by remember(listState, playableIds) {
        derivedStateOf {
            val info = listState.layoutInfo
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            var bestId: String? = null
            var bestVisible = 0
            info.visibleItemsInfo.forEach { vi ->
                val key = vi.key as? String ?: return@forEach
                if (key !in playableIds) return@forEach
                val top = maxOf(vi.offset, info.viewportStartOffset)
                val bottom = minOf(vi.offset + vi.size, info.viewportEndOffset)
                val visible = (bottom - top).coerceAtLeast(0)
                if (visible > bestVisible) {
                    bestVisible = visible
                    bestId = key
                }
            }
            // "Mostly visible" means at least half the card, so a sliver never plays.
            if (bestId != null && bestVisible * 2 >= viewport) bestId else null
        }
    }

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
                query = query,
                onQueryChange = { query = it },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
            )
        }
        if (groupsTab) {
            item(key = "groups") { GroupsTab() }
        } else if (typed.isNotEmpty()) {
            when {
                signedIn != true || !Supabase.enabled -> item(key = "search-auth") {
                    SearchHint(
                        body = if (Supabase.enabled) "Sign in to search people."
                        else "This build has no backend key, so search can't find anyone.",
                        action = if (Supabase.enabled) "Sign in" else null,
                        onAction = { AuthPrompt.show() },
                    )
                }
                typed.length < 2 -> item(key = "search-short") {
                    SearchHint("Type at least 2 characters to search people.")
                }
                searchFailed -> item(key = "search-failed") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                        Text("Couldn't search right now.", style = LatentTypography.sans, color = LatentColors.Text2)
                        Spacer(Modifier.height(10.dp))
                        SmallPill("Retry", enabled = !searching) { searchAttempt++ }
                    }
                }
                results.isEmpty() && searching -> item(key = "search-busy") {
                    Text(
                        "Searching…",
                        Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        style = LatentTypography.mono,
                        color = LatentColors.Text3,
                    )
                }
                results.isEmpty() -> item(key = "search-empty") {
                    SearchHint("No one found for \"$typed\".")
                }
                else -> {
                    item(key = "search-caption") {
                        Text(
                            "PEOPLE · ${results.size}",
                            Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
                            style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                            color = LatentColors.Text3,
                        )
                    }
                    items(results, key = { "search-${it.id}" }) { p ->
                        SearchResultRow(p, onOpen = { nav.navigate(Routes.friend(p.handle)) })
                    }
                }
            }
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
                    val isMinePlaying = feedResumed && autoPlayId == item.session.id
                    SessionCard(
                        item = item,
                        onOpen = { nav.navigate(Routes.session(item.session.id)) },
                        onComments = {
                            val name = item.author.displayName.substringBefore(' ').ifBlank { item.author.handle }
                            commentsFor = item.session.id to name
                        },
                        onProfile = { h -> nav.navigate(Routes.friend(h)) },
                        modifier = Modifier.padding(bottom = 18.dp),
                        autoPlay = isMinePlaying,
                        mutedState = feedMuted,
                        onToggleMute = { feedMuted = !feedMuted },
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
    }
}

private fun goRecord(nav: NavHostController) {
    nav.navigate(Routes.RECORD) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** The ask at the top of Home: a short question, where your week stands, and a way in. */
@Composable
private fun PromptCard(prompt: NudgePrompt, onLockIn: () -> Unit) {
    LatentCard(Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(prompt.headline), style = LatentTypography.serif.copy(fontSize = 24.sp, lineHeight = 30.sp), color = LatentColors.Paper)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(prompt.body), style = LatentTypography.sans.copy(fontSize = 14.sp), color = LatentColors.Text2)
            }
            Spacer(Modifier.width(14.dp))
            Button(
                onClick = onLockIn,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LatentColors.Accent, contentColor = LatentColors.OnAccent),
            ) { Text("Lock in", style = LatentTypography.sansSemibold) }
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
            Text(
                buildAnnotatedString {
                    append("Latent")
                    withStyle(SpanStyle(color = LatentColors.Accent)) { append(".") }
                },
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
                    Icon(Icons.Rounded.NotificationsNone, null, Modifier.size(21.dp), tint = LatentColors.Paper)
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
                        Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(19.dp), tint = LatentColors.Paper)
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
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .padding(
                start = 16.dp,
                end = if (query.isNotEmpty()) 6.dp else 16.dp,
                top = 12.dp,
                bottom = 12.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), tint = LatentColors.Text3)
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = LatentTypography.sans.copy(color = LatentColors.Paper),
            cursorBrush = SolidColor(LatentColors.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Search people", style = LatentTypography.sans, color = LatentColors.Text2)
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onQueryChange("") }
                    .semantics { contentDescription = "Clear search" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, null, Modifier.size(17.dp), tint = LatentColors.Text2)
            }
        }
    }
}

@Composable
private fun SearchHint(body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(body, style = LatentTypography.sans, color = LatentColors.Text2)
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LatentColors.Accent,
                    contentColor = LatentColors.OnAccent,
                ),
            ) { Text(action, style = LatentTypography.sansSemibold) }
        }
    }
}

@Composable
private fun SearchResultRow(p: Person, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(p.avatarUrl, p.displayName.ifBlank { p.handle }, 42.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                p.displayName.ifBlank { p.handle },
                style = LatentTypography.sansSemibold,
                color = LatentColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "@${p.handle}",
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            null,
            Modifier.size(18.dp),
            tint = LatentColors.Text3,
        )
    }
}

@Composable
private fun SmallPill(label: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label,
        Modifier
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
        color = if (enabled) LatentColors.Paper else LatentColors.Text3,
    )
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
    /** Live only: how long they've been running, for the red timer under the name. */
    val elapsedSec: Long? = null,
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
    activity: List<ActivityItem>,
): List<StoryGroup> {
    val seenLive = mutableSetOf<String>()
    val seenNudged = mutableSetOf<String>()
    val seenDone = mutableSetOf<String>()

    fun ring(
        handle: String,
        displayName: String,
        avatarUrl: String?,
        elapsedSec: Long? = null,
    ): StoryRing? {
        val h = handle.trim()
        if (h.isBlank()) return null
        return StoryRing(h, displayName.ifBlank { h }, avatarUrl, elapsedSec)
    }

    val liveRings = mutableListOf<StoryRing>()
    for (u in live) {
        val r = ring(u.handle, u.displayName, u.avatarUrl, u.elapsedSec) ?: continue
        if (seenLive.add(r.handle.lowercase())) liveRings += r
    }

    val nudgedRings = mutableListOf<StoryRing>()
    for (item in activity) {
        if (item.kind != ActivityKind.Nudge) continue
        val actors = item.actors.ifEmpty { listOfNotNull(item.primaryActor) }
        for (a in actors) {
            val r = ring(a.handle.orEmpty(), a.displayName.orEmpty(), a.avatarUrl) ?: continue
            val k = r.handle.lowercase()
            // Already wearing the live ring: one avatar, not two.
            if (k in seenLive) continue
            if (seenNudged.add(k)) nudgedRings += r
        }
    }

    val doneRings = mutableListOf<StoryRing>()
    for (p in friends) {
        if (p.loggedToday != true) continue
        val r = ring(p.handle, p.displayName, p.avatarUrl) ?: continue
        if (seenDone.add(r.handle.lowercase())) doneRings += r
    }

    return listOfNotNull(
        liveRings.takeIf { it.isNotEmpty() }?.let { StoryGroup(RingStatus.Live, it) },
        nudgedRings.takeIf { it.isNotEmpty() }?.let { StoryGroup(RingStatus.Nudged, it) },
        doneRings.takeIf { it.isNotEmpty() }?.let { StoryGroup(RingStatus.Done, it) },
    )
}

@Composable
private fun StoryRings(
    groups: List<StoryGroup>,
    expanded: String?,
    onToggle: (String) -> Unit,
    onOpenFriend: (String) -> Unit,
) {
    val open = groups.firstOrNull { it.status.key == expanded }
    // One row, two states: the stacks, or the opened group's people replacing
    // them in place (no second row, no heading). The row scrolls sideways in
    // both states; unfolding only adds the small name/timer line under a
    // stack, so the feed shifts by that label height alone.
    if (open == null) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.Top,
        ) {
            groups.forEach { group ->
                StoryGroupRing(
                    group = group,
                    active = false,
                    onClick = { onToggle(group.status.key) },
                )
            }
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Back chevron collapses the row to the stacks again.
            Box(
                Modifier
                    .padding(top = 13.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .clickable(role = Role.Button, onClickLabel = "Back to stacks") {
                        onToggle(open.status.key)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "Back to stacks",
                    tint = LatentColors.Text2,
                    modifier = Modifier.size(19.dp),
                )
            }
            open.people.forEach { ring ->
                ExpandedRing(open.status, ring, onOpenFriend)
            }
        }
    }
}

@Composable
private fun StoryGroupRing(group: StoryGroup, active: Boolean, onClick: () -> Unit) {
    val label = when (group.status) {
        RingStatus.Live -> "Live"
        RingStatus.Nudged -> "Nudged"
        RingStatus.Done -> "Done"
    }
    val a11y = if (group.people.size == 1) "$label, 1 friend" else "$label, ${group.people.size} friends"
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = a11y }
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val shown = group.people.take(3)
        val outer = 56.dp
        val ringWidth = if (active) 3.dp else 2.dp
        val gap = if (active) 4.dp else 3.dp
        val inner = outer - ringWidth * 2f - gap * 2f
        val stackWidth = outer + 12.dp * (shown.size - 1).coerceAtLeast(0).toFloat()
        Box(Modifier.width(stackWidth).height(outer)) {
            shown.forEachIndexed { i, ring ->
                Box(
                    Modifier
                        .offset(x = (12 * i).dp)
                        .zIndex((3 - i).toFloat())
                        .size(outer)
                        .clip(CircleShape)
                        .background(LatentColors.Ink)
                        .border(
                            ringWidth,
                            if (active) group.status.ring else group.status.ring.copy(alpha = 0.85f),
                            CircleShape,
                        )
                        .padding(gap),
                    contentAlignment = Alignment.Center,
                ) {
                    Avatar(ring.avatarUrl, ring.displayName.ifBlank { ring.handle }, inner)
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // One status gutter for all three: same 13 dp box, same optical centre,
            // so the counts line up whether the mark is a disc or a glyph.
            Box(Modifier.size(13.dp), contentAlignment = Alignment.Center) {
                when (group.status) {
                    RingStatus.Live -> Box(
                        Modifier.size(7.dp).clip(CircleShape).background(LatentColors.Recording),
                    )
                    RingStatus.Nudged -> Icon(
                        Icons.Rounded.WavingHand,
                        contentDescription = null,
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(13.dp),
                    )
                    RingStatus.Done -> Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "${group.people.size}",
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Paper,
            )
            // The arrow turns with the panel: same state, same 260 ms.
            val turn by animateFloatAsState(
                targetValue = if (active) 180f else 0f,
                animationSpec = tween(260, easing = FastOutSlowInEasing),
                label = "storyGroupArrow",
            )
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = LatentColors.Text3,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(turn),
            )
        }
    }
}

@Composable
private fun ExpandedRing(
    status: RingStatus,
    ring: StoryRing,
    onOpenFriend: (String) -> Unit,
) {
    // Live people get a red running timer under their name; tick it locally from
    // the presence elapsed time so it keeps counting between refreshes.
    var liveSec by remember(ring.handle, ring.elapsedSec) {
        mutableLongStateOf(ring.elapsedSec ?: 0L)
    }
    if (status == RingStatus.Live && ring.elapsedSec != null) {
        LaunchedEffect(ring.handle, ring.elapsedSec) {
            while (true) {
                delay(1_000)
                liveSec++
            }
        }
    }
    val accent = status.ring
    Column(
        Modifier
            .width(66.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onOpenFriend(ring.handle) }
            .semantics {
                contentDescription = "${ring.displayName.ifBlank { ring.handle }}, @${ring.handle}"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp)) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Ink)
                    .border(2.dp, accent, CircleShape)
                    .padding(3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Avatar(ring.avatarUrl, ring.displayName.ifBlank { ring.handle }, 46.dp)
            }
            when (status) {
                RingStatus.Live -> Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 1.dp, y = 1.dp)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(LatentColors.Recording)
                        .border(2.dp, LatentColors.Ink, CircleShape),
                )
                RingStatus.Nudged -> Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .size(19.dp)
                        .clip(CircleShape)
                        .background(LatentColors.Ink),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.WavingHand,
                        contentDescription = null,
                        tint = LatentColors.Accent,
                        modifier = Modifier.size(12.dp),
                    )
                }
                RingStatus.Done -> Unit
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            ring.displayName.ifBlank { ring.handle },
            style = LatentTypography.sans.copy(fontSize = 12.sp),
            color = LatentColors.Paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (status == RingStatus.Live && ring.elapsedSec != null) {
            Spacer(Modifier.height(1.dp))
            Text(
                formatClock(liveSec),
                style = LatentTypography.sans.copy(fontSize = 11.sp),
                color = LatentColors.Recording,
                maxLines = 1,
            )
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
