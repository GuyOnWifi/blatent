package com.blatant.latent.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.blatant.latent.feature.friends.FriendsRepository
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.stringResource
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
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.ui.Copy
import com.blatant.latent.ui.Routes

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
    // Read the local session history once for the whole screen. Hoisting it out of
    // the LazyColumn item means scrolling the prompt card off-screen no longer
    // disposes the collector and cancels the query, only to re-run it (and
    // re-pick the prompt) when it scrolls back.
    val mySessions by remember { SessionRepository(AppDatabase.instance).sessions }
        .collectAsStateWithLifecycle(initialValue = null)
    // The Friends button wears a count when someone has asked to be your friend.
    val friends by FriendsRepository.state.collectAsStateWithLifecycle()
    LaunchedEffect(signedIn) {
        while (signedIn == true) {
            FriendsRepository.refresh()
            delay(30_000)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(LatentColors.Ink).statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "header") {
            StudyGroupLink(
                onClick = { nav.navigate(Routes.GROUP) },
                requests = if (signedIn == true) friends.incoming.size else 0,
                showFriends = signedIn == true,
                onFriends = { nav.navigate(Routes.FRIENDS) },
            )
        }
        item(key = "prompt") {
            mySessions?.let { PromptCard(choosePrompt(it)) { goRecord(nav) } }
        }
        item(key = "live") {
            LiveNowCard(
                users = liveNow.users,
                emptyText = if (signedIn == true) Copy.NOBODY_RECORDING else Copy.SIGN_IN_FOR_LIVE,
                loaded = liveNow.loaded,
                failed = liveNow.failed,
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
            else -> items(feed.items, key = { it.session.id }) { item: FeedItem ->
                SessionCard(
                    item = item,
                    onOpen = { nav.navigate(Routes.session(item.session.id)) },
                    onComments = { nav.navigate(Routes.session(item.session.id)) },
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

/** "Study Group ›" in serif — the way into this week's race — and the way into Friends. */
@Composable
private fun StudyGroupLink(onClick: () -> Unit, requests: Int, showFriends: Boolean, onFriends: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            // The whole row is one target; label the action here rather than on the
            // chevron, so TalkBack reads it once instead of twice.
            .clickable(onClickLabel = "Open study group", onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Study Group", style = LatentTypography.serif.copy(fontSize = 28.sp), color = LatentColors.Paper)
            Text("THIS WEEK", style = LatentTypography.mono.copy(fontSize = 10.sp), color = LatentColors.Text3)
        }
        if (showFriends) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .clickable(onClick = onFriends)
                    .semantics { contentDescription = if (requests > 0) "Friends, $requests requests" else "Friends" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PersonAdd, null, Modifier.size(20.dp), tint = LatentColors.Paper)
                if (requests > 0) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (requests > 9) "9+" else requests.toString(),
                            style = LatentTypography.sansSemibold.copy(fontSize = 10.sp, lineHeight = 12.sp),
                            color = LatentColors.OnAccent,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = LatentColors.Text2,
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
