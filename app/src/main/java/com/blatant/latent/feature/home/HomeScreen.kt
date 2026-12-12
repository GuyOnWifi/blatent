package com.blatant.latent.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.ui.Routes

/**
 * Home: who's locked in right now, then your friends' finished sessions.
 * A row at the top leads to the Study Group board.
 */
@Composable
fun HomeScreen(nav: NavHostController) {
    val repo = SocialRepository.shared
    // null until the first answer arrives, so we can tell "loading" from "empty"
    val feed by remember { repo.feed() }.collectAsState(initial = null)
    val live by remember { repo.liveNow() }.collectAsState(initial = emptyList())
    val signedIn = rememberSignedIn()

    LazyColumn(
        Modifier.fillMaxSize().background(LatentColors.Ink).statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "header") {
            StudyGroupLink(onClick = { nav.navigate(Routes.GROUP) })
        }
        item(key = "live") {
            LiveNowCard(
                users = live,
                emptyText = if (signedIn == true) "Nobody's recording right now." else "Sign in to see who's locked in.",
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
            signedIn == null || feed == null -> item(key = "loading") {
                Text(
                    "Loading your friends…",
                    style = LatentTypography.mono,
                    color = LatentColors.Text3,
                    modifier = Modifier.padding(24.dp),
                )
            }
            feed!!.isEmpty() -> item(key = "empty") {
                EmptyFeedCard(
                    body = "No shared sessions yet. When a friend finishes one, it lands here.",
                    action = null,
                    onAction = {},
                )
            }
            else -> items(feed!!, key = { it.session.id }) { item: FeedItem ->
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

/** "Study Group ›" in serif — the way into this week's race. */
@Composable
private fun StudyGroupLink(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Study Group", style = LatentTypography.serif.copy(fontSize = 28.sp), color = LatentColors.Paper)
            Text("THIS WEEK", style = LatentTypography.mono.copy(fontSize = 10.sp), color = LatentColors.Text3)
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = "Open study group",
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
