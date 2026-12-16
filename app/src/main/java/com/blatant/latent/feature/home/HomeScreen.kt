package com.blatant.latent.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.foundation.border
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.messages.MessagesRepository
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.blatant.latent.data.NudgePrompt
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.choosePrompt
import com.blatant.latent.data.local.AppDatabase
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.FeedState
import com.blatant.latent.data.LiveNowState
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.activity.ActivityRepository
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.ui.Copy
import com.blatant.latent.ui.Routes
import com.blatant.latent.ui.tabBarClearance

/**
 * Home: who's locked in right now, then your friends' finished sessions.
 * A row at the top leads to the Study Group board.
 */
@Composable
fun HomeScreen(nav: NavHostController) {
    val repo = SocialRepository.shared
    // The repo reports loading / failed / empty separately, so a slow or refused
    // answer can never masquerade as "Loading your friends…" forever.
    val feed by remember { repo.feed() }.collectAsStateWithLifecycle(initialValue = FeedState())
    val liveNow by remember { repo.liveNow() }.collectAsStateWithLifecycle(initialValue = LiveNowState())
    val signedIn = rememberSignedIn()
    // The paper-plane wears an unread dot when a message is waiting.
    val messagesState by MessagesRepository.state.collectAsStateWithLifecycle()
    // The bell wears an unread dot when Activity has something new to read.
    val activity by ActivityRepository.state.collectAsStateWithLifecycle()
    LaunchedEffect(signedIn) {
        while (signedIn == true) {
            FriendsRepository.refresh()
            ActivityRepository.refresh()
            MessagesRepository.refresh()
            delay(30_000)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(LatentColors.Ink).statusBarsPadding(),
        contentPadding = PaddingValues(bottom = tabBarClearance()),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "header") {
            HomeHeader(
                onGroups = { nav.navigate(Routes.GROUP) },
                messagesUnread = if (signedIn == true) messagesState.totalUnread else 0,
                showMessages = signedIn == true,
                onMessages = { nav.navigate(Routes.MESSAGES) },
                activityUnread = if (signedIn == true) activity.unread else 0,
                onActivity = { nav.navigate(Routes.ACTIVITY) },
            )
        }
        item(key = "live") {
            LiveNowCard(
                users = liveNow.users,
                emptyText = if (signedIn == true) Copy.NOBODY_RECORDING else Copy.SIGN_IN_FOR_LIVE,
                loaded = liveNow.loaded,
                failed = liveNow.failed,
                onProfile = { h -> nav.navigate(Routes.friend(h)) },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(20.dp))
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
                SessionCard(
                    item = item,
                    onOpen = { nav.navigate(Routes.session(item.session.id)) },
                    onComments = { nav.navigate(Routes.session(item.session.id)) },
                    onProfile = { h -> nav.navigate(Routes.friend(h)) },
                    modifier = Modifier.padding(bottom = 18.dp),
                )
            }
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
    onGroups: () -> Unit,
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
            HomeTab("Friends", selected = true, onClick = {})
            HomeTab("Groups", selected = false, onClick = onGroups)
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
                .background(if (selected) LatentColors.Paper else androidx.compose.ui.graphics.Color.Transparent),
        )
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
