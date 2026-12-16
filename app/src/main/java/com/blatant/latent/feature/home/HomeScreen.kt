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
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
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
    val typed = query.trim().removePrefix("@")
    // Friends | Groups is a tab on Home, switched in place: the wordmark,
    // bell/messages pill and bottom bar stay put, exactly like iOS.
    var groupsTab by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(groupsTab) { listState.scrollToItem(0) }

    // Feed autoplay: one post at a time, the one with the most pixels on screen,
    // and only while Home is actually resumed. That post's clip plays on its card
    // and its song (if any) plays from a single feed-level player below, so posts
    // without a clip still get their song. Scrolling it off, leaving Home or
    // backgrounding the app stops both.
    val feedResumed = com.blatant.latent.feature.session.rememberResumed()
    val feedMuted = com.blatant.latent.feature.session.SongMute.muted
    val playableIds = remember(feed.items) {
        feed.items.filter {
            it.session.videoLocalPath != null || it.session.videoRemoteUrl != null ||
                (it.song ?: it.session.song).playablePreview() != null
        }
            .map { it.session.id }
            .toSet()
    }
    val autoPlayId by remember(listState, playableIds) {
        derivedStateOf {
            val info = listState.layoutInfo
            mostVisibleKey(
                info.visibleItemsInfo.map { Triple(it.key, it.offset, it.size) },
                info.viewportStartOffset,
                info.viewportEndOffset,
                playableIds,
            )
        }
    }
    val showingFeed = !groupsTab && typed.isEmpty() && signedIn == true
    val activeItem = remember(autoPlayId, feed.items) {
        autoPlayId?.let { id -> feed.items.firstOrNull { it.session.id == id } }
    }
    com.blatant.latent.feature.session.SongAudio(
        song = activeItem?.let { it.song ?: it.session.song },
        muted = feedMuted,
        active = feedResumed && showingFeed,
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
    val d = screenW * 0.179f
    val stackOffset = d * 0.2f
    val third = screenW / 3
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

    fun stackLeftFor(status: RingStatus, size: Int): Dp {
        val stackW = d + stackOffset * (minOf(3, size) - 1).coerceAtLeast(0).toFloat()
        return when (status) {
            RingStatus.Live -> 16.dp
            RingStatus.Nudged -> third + (third - stackW) / 2
            RingStatus.Done -> third * 2 + third - stackW - 16.dp
        }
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
                // Non-selected stacks stay in their fixed thirds and fade out.
                groups.forEach { group ->
                    val selected = shown != null && group.status.key == shown.status.key
                    if (!selected && p < 0.999f) {
                        val left = stackLeftFor(group.status, group.people.size)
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
                // the opened row. Live expands rightwards from the left third,
                // wave spreads both ways from the middle, done expands leftwards
                // from the right third; closing retraces the same path.
                if (shown != null) {
                    val g = shown
                    val startLeft = stackLeftFor(g.status, g.people.size)
                    val endBaseSlot = openStart + backTouch + 6.dp
                    g.people.forEachIndexed { i, ring ->
                        val stackIdx = if (i < 3) i else 2
                        val startSlotLeft = startLeft + stackOffset * stackIdx.toFloat() - (slotW - d) / 2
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
                        val countW = d + stackOffset * (minOf(3, g.people.size) - 1).coerceAtLeast(0).toFloat()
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
    val stackW = diameter + stackOffset * (shown.size - 1).coerceAtLeast(0).toFloat()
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
 * [eligible], the one with the most pixels inside the viewport, provided it covers at
 * least half the viewport, so a sliver never plays. Null when nothing qualifies.
 */
internal fun mostVisibleKey(
    visible: List<Triple<Any, Int, Int>>,
    viewportStart: Int,
    viewportEnd: Int,
    eligible: Set<String>,
): String? {
    val viewport = (viewportEnd - viewportStart).coerceAtLeast(1)
    var bestId: String? = null
    var bestVisible = 0
    visible.forEach { (k, offset, size) ->
        val key = k as? String ?: return@forEach
        if (key !in eligible) return@forEach
        val top = maxOf(offset, viewportStart)
        val bottom = minOf(offset + size, viewportEnd)
        val shown = (bottom - top).coerceAtLeast(0)
        if (shown > bestVisible) {
            bestVisible = shown
            bestId = key
        }
    }
    return if (bestId != null && bestVisible * 2 >= viewport) bestId else null
}
