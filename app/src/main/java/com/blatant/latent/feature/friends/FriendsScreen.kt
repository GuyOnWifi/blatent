package com.blatant.latent.feature.friends

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.R
import com.blatant.latent.data.InviteRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.nudge.NudgeSheetPrompt
import com.blatant.latent.feature.nudge.NudgeTarget
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Friends: find someone and ask, answer the people who asked you, take back a
 * request they haven't answered, and open a friend's page. All of it is the
 * shared backend; nothing here is stored on the phone.
 */
@Composable
fun FriendsScreen(nav: NavHostController) {
    val snap by FriendsRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    val scope = rememberCoroutineScope()

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Person>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    // "The server couldn't answer" is not "nobody matched": keep them apart so
    // a 429 or a dead connection doesn't get dressed up as an empty result.
    var searchFailed by remember { mutableStateOf(false) }
    var searchAttempt by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    var sortByName by rememberSaveable { mutableStateOf(false) }
    val busy: SnapshotStateList<String> = remember { mutableStateListOf() }
    val context = LocalContext.current

    // Fresh on open, then every 20s while the page is up (a request can arrive any time).
    LaunchedEffect(signedIn) {
        while (signedIn == true) {
            FriendsRepository.refresh()
            delay(20_000)
        }
    }
    LaunchedEffect(query, searchAttempt) {
        if (query.trim().removePrefix("@").length < 2) {
            results = emptyList(); searching = false; searchFailed = false
            return@LaunchedEffect
        }
        searching = true
        searchFailed = false
        delay(300)
        val outcome = FriendsRepository.search(query)
        // search_people only answers with people you've never added, so a friend
        // you type by name came back as "No one found". Fold the graph we already
        // hold in by hand: friends, incoming and sent all match the same query.
        val q = query.trim().removePrefix("@").lowercase()
        val known = FriendsRepository.state.value.let { it.friends + it.incoming + it.sent }
            .filter { p ->
                p.handle.lowercase().contains(q) || p.displayName.lowercase().contains(q)
            }
        results = (outcome.getOrDefault(emptyList()) + known).distinctBy { it.id }
        searchFailed = outcome.isFailure && results.isEmpty()
        searching = false
    }

    fun act(key: String, okNote: String, block: suspend () -> String?) {
        if (key in busy) return
        busy += key
        scope.launch {
            val failed = block()
            note = failed ?: okNote
            busy -= key
        }
    }

    /** The real join link, or null when the code can't be loaded (never a bare homepage). */
    suspend fun inviteLink(): String? {
        val state = InviteRepository.load() ?: return null
        val code = InviteRepository.ensureCode(state)?.code ?: return null
        return InviteRepository.linkFor(code)
    }

    fun copyInvite() {
        if ("copy-link" in busy) return
        busy += "copy-link"
        scope.launch {
            val link = inviteLink()
            if (link == null) {
                note = "Couldn't load your invite code. Check your connection and try again."
                busy -= "copy-link"
                return@launch
            }
            val copied = runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Latent invite link", link))
            }.isSuccess
            note = if (copied) "Link copied." else "Couldn't copy your link. Try again."
            busy -= "copy-link"
        }
    }

    fun shareInvite() {
        if ("share-link" in busy) return
        busy += "share-link"
        scope.launch {
            val link = inviteLink()
            if (link == null) {
                note = "Couldn't load your invite code. Check your connection and try again."
                busy -= "share-link"
                return@launch
            }
            val line = "${context.getString(R.string.invite_sender)}: come lock in with me on Latent. " +
                "Prop your phone up, hit record, and watch the hours stack up. $link"
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, line)
            val shared = runCatching {
                context.startActivity(Intent.createChooser(send, null))
            }.isSuccess
            if (!shared) note = "Couldn't open the share sheet."
            busy -= "share-link"
        }
    }

    fun nudgeMany() {
        if ("nudge-many" in busy) return
        val targets = FriendsRepository.state.value.friends.filter { it.loggedToday != true }
        if (targets.isEmpty()) {
            note = "Everyone has logged today."
            return
        }
        busy += "nudge-many"
        scope.launch {
            var ok = 0
            val failures = mutableListOf<String>()
            val clip = SocialRepository.shared.latestNudgeClip()
            for (p in targets) {
                val failed = SocialRepository.shared.sendNudge(
                    p.handle,
                    SocialRepository.NUDGE_DEFAULT_MESSAGE,
                    clip?.mediaId,
                )
                if (failed == null) ok++ else failures += failed
            }
            note = when {
                failures.isEmpty() ->
                    if (ok == 1) "Nudged 1 friend." else "Nudged $ok friends."
                ok == 0 -> failures.distinct().joinToString(" ")
                else -> "Nudged $ok · ${failures.first()}"
            }
            busy -= "nudge-many"
        }
    }

    // The header (and its back button) stays pinned above the scroll, the way
    // a pushed page's nav bar does: scrolling a long list must not swallow it.
    // imePadding: the window is edge-to-edge, so without it the keyboard sits
    // over the bottom of the results (and the field on short screens).
    Box(Modifier.fillMaxSize().background(LatentColors.Ink).imePadding()) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable {
                        if (nav.previousBackStackEntry != null) nav.popBackStack()
                        else nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", Modifier.size(20.dp), tint = LatentColors.Paper)
            }
            Spacer(Modifier.width(16.dp))
            Text("Friends", style = LatentTypography.serif.copy(fontSize = 28.sp), color = LatentColors.Paper)
        }

        LazyColumn(
            Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp),
        ) {
        if (!Supabase.enabled || signedIn == false) {
            item(key = "signed-out") {
                Quiet(
                    if (Supabase.enabled) "Sign in to add friends and see who's asked to join you."
                    else "This build has no backend key, so there are no friends to show.",
                    action = if (Supabase.enabled) "Sign in" else null,
                ) { AuthPrompt.show() }
            }
            return@LazyColumn
        }

        item(key = "search") {
            Column(Modifier.padding(horizontal = 20.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; note = null },
                    placeholder = { Text("Search friends or add someone", color = LatentColors.Text2) },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = LatentColors.Text3)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    shape = RoundedCornerShape(50),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = LatentColors.Accent,
                        unfocusedBorderColor = LatentColors.Border,
                        focusedContainerColor = LatentColors.Control,
                        unfocusedContainerColor = LatentColors.Control,
                        cursorColor = LatentColors.Accent,
                        focusedTextColor = LatentColors.Paper,
                        unfocusedTextColor = LatentColors.Paper,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
            }
        }

        item(key = "tiles") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                HeaderTile(
                    label = "Messages",
                    background = LatentColors.Control,
                    content = { Icon(Icons.Rounded.ChatBubble, null, Modifier.size(26.dp), tint = LatentColors.Paper) },
                ) { nav.navigate(Routes.MESSAGES) }
                HeaderTile(
                    label = "Share",
                    background = LatentColors.Control,
                    content = { Icon(Icons.Rounded.IosShare, null, Modifier.size(24.dp), tint = LatentColors.Paper) },
                ) { shareInvite() }
                HeaderTile(
                    label = "Copy link",
                    background = LatentColors.Control,
                    content = { Icon(Icons.Rounded.Link, null, Modifier.size(24.dp), tint = LatentColors.Paper) },
                ) { copyInvite() }
            }
        }

        val searchingNow = query.trim().removePrefix("@").length >= 2
        if (searchingNow) {
            val handle = query.trim().removePrefix("@")
            if (searchFailed) {
                item(key = "search-failed") {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text("Couldn't search right now.", style = LatentTypography.sans, color = LatentColors.Text2)
                        Spacer(Modifier.height(10.dp))
                        Pill("Retry", primary = false, enabled = !searching) {
                            note = null
                            searchAttempt++
                        }
                        Spacer(Modifier.height(10.dp))
                        // A failed search tells us nothing about whether the
                        // handle exists, and the server can still take it.
                        Pill("Send a request to @$handle", primary = true, enabled = "send:$handle" !in busy) {
                            act("send:$handle", "Request sent to @$handle.") { FriendsRepository.send(handle) }
                        }
                    }
                }
            } else if (results.isEmpty() && !searching) {
                item(key = "no-results") {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text("No one found for \"$handle\".", style = LatentTypography.sans, color = LatentColors.Text2)
                        Spacer(Modifier.height(12.dp))
                        // The server can still know a handle the search hides.
                        Pill("Send a request to @$handle", primary = true, enabled = "send:$handle" !in busy) {
                            act("send:$handle", "Request sent to @$handle.") { FriendsRepository.send(handle) }
                        }
                    }
                }
            } else if (results.isEmpty() && searching) {
                item(key = "searching") {
                    Text("Searching…", Modifier.padding(24.dp), style = LatentTypography.mono, color = LatentColors.Text3)
                }
            }
            items(results, key = { "r-${it.id}" }) { p ->
                PersonRow(p, onOpen = { nav.navigate(Routes.friend(p.handle)) }) {
                    when (snap.standing(p.handle)) {
                        Standing.Friends -> Tag("Friends")
                        Standing.Requested -> Requested(snap.sent.firstOrNull { it.handle == p.handle }) { fid ->
                            act("cancel:$fid", "Request to @${p.handle} cancelled.") { FriendsRepository.cancel(fid) }
                        }
                        Standing.WantsYou -> Answer(snap.incoming.firstOrNull { it.handle == p.handle }, busy, ::act)
                        Standing.None -> Pill("Add friend", primary = true, enabled = "send:${p.handle}" !in busy) {
                            act("send:${p.handle}", "Request sent to @${p.handle}.") { FriendsRepository.send(p.handle) }
                        }
                    }
                }
            }
            return@LazyColumn
        }

        if (!snap.loaded) {
            item(key = "loading") {
                // A pull that keeps failing is not a pending one: say so instead of
                // sitting on "Loading…" forever. The 20s loop retries either way.
                if (snap.failed) {
                    Quiet("Couldn't reach Latent. Your friends show up here once the connection is back.")
                } else {
                    Text("Loading…", Modifier.padding(24.dp), style = LatentTypography.mono, color = LatentColors.Text3)
                }
            }
            return@LazyColumn
        }

        if (snap.incoming.isNotEmpty()) {
            item(key = "h-in") { Caption("REQUESTS · ${snap.incoming.size}") }
            items(snap.incoming, key = { "in-${it.id}" }) { p ->
                PersonRow(p) { Answer(p, busy, ::act) }
            }
        }
        if (snap.sent.isNotEmpty()) {
            item(key = "h-out") { Caption("SENT · ${snap.sent.size}") }
            items(snap.sent, key = { "out-${it.id}" }) { p ->
                PersonRow(p) {
                    Requested(p) { fid ->
                        act("cancel:$fid", "Request to @${p.handle} cancelled.") { FriendsRepository.cancel(fid) }
                    }
                }
            }
        }
        val shownFriends = if (sortByName) {
            snap.friends.sortedBy { it.displayName.ifBlank { it.handle }.lowercase() }
        } else snap.friends
        item(key = "h-friends") {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "YOUR FRIENDS ${snap.friends.size}",
                    Modifier.weight(1f),
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                    color = LatentColors.Text3,
                )
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                        .clickable(role = Role.Button) { sortByName = !sortByName }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.SwapVert, null, Modifier.size(13.dp), tint = LatentColors.Text2)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (sortByName) "Name" else "Default",
                        style = LatentTypography.sans.copy(fontSize = 12.sp),
                        color = LatentColors.Paper,
                    )
                }
            }
        }
        if (snap.friends.isEmpty()) {
            item(key = "no-friends") {
                Quiet("No friends yet. Search above to ask someone to lock in with you.")
            }
        } else {
            item(key = "nudge-many") {
                val anyoneLeft = snap.friends.any { it.loggedToday != true }
                Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp)) {
                    Text(
                        "👋 Nudge many",
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(LatentColors.Control)
                            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                            .clickable(
                                enabled = anyoneLeft && "nudge-many" !in busy,
                                role = Role.Button,
                                onClickLabel = "Nudge friends who haven't logged today",
                            ) { com.blatant.latent.feature.nudge.NudgeGate.guard { nudgeMany() } }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                        color = if (anyoneLeft) LatentColors.Accent else LatentColors.Text3,
                    )
                }
            }
            items(shownFriends, key = { "f-${it.id}" }) { p ->
                val weeks = p.streakWeeks
                PersonRow(
                    p,
                    onOpen = { nav.navigate(Routes.friend(p.handle)) },
                    extra = if (weeks != null && weeks > 0) {
                        { StreakLine(weeks) }
                    } else null,
                ) {
                    if (p.loggedToday == true) {
                        CheckedToday()
                    } else {
                        NudgeHand(enabled = true) {
                            com.blatant.latent.feature.nudge.NudgeGate.guard {
                                NudgeSheetPrompt.show(
                                    NudgeTarget(p.handle, p.displayName.ifBlank { p.handle }, p.avatarUrl)
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
    note?.let { message ->
        Text(
            message,
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LatentColors.Control)
                .border(1.dp, LatentColors.Border, RoundedCornerShape(14.dp))
                .clickable { note = null }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            style = LatentTypography.sans.copy(fontSize = 14.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
    }
    }
}

/** Accept / Decline for someone who asked you. */
@Composable
private fun Answer(
    p: Person?,
    busy: List<String>,
    act: (String, String, suspend () -> String?) -> Unit,
) {
    val fid = p?.friendshipId ?: return
    val key = "respond:$fid"
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill("Decline", primary = false, enabled = key !in busy) {
            act(key, "Declined @${p.handle}.") { FriendsRepository.respond(fid, false) }
        }
        Pill("Accept", primary = true, enabled = key !in busy) {
            act(key, "You and @${p.handle} are friends.") { FriendsRepository.respond(fid, true) }
        }
    }
}

/** "Requested" with the way to take it back. */
@Composable
private fun Requested(p: Person?, onCancel: (String) -> Unit) {
    val fid = p?.friendshipId
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Requested", style = LatentTypography.mono.copy(fontSize = 11.sp), color = LatentColors.Text3)
        if (fid != null) Pill("Cancel", primary = false, enabled = true) { onCancel(fid) }
    }
}

/** Warm initial-disc colors for friends without a photo (iOS uses amber/pink). */
private val AvatarWarm = listOf(
    Color(0xFFD9A45B),
    Color(0xFFC4677E),
    Color(0xFFC9704A),
    Color(0xFFB58A6A),
)

private fun avatarFallbackColor(seed: String): Color =
    AvatarWarm[((seed.hashCode() % AvatarWarm.size) + AvatarWarm.size) % AvatarWarm.size]

@Composable
internal fun PersonRow(
    p: Person,
    onOpen: (() -> Unit)? = null,
    extra: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(avatarFallbackColor(p.handle)),
            contentAlignment = Alignment.Center,
        ) {
            if (p.avatarUrl != null) {
                AsyncImage(p.avatarUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    p.displayName.ifBlank { p.handle }.trim().firstOrNull()?.uppercase() ?: "?",
                    style = LatentTypography.sansSemibold.copy(fontSize = 18.sp),
                    color = LatentColors.Paper,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                p.displayName.ifBlank { p.handle },
                style = LatentTypography.sansSemibold,
                color = LatentColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("@${p.handle}", style = LatentTypography.sans.copy(fontSize = 13.sp), color = LatentColors.Text3, maxLines = 1)
            extra?.invoke()
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
private fun HeaderTile(
    label: String,
    background: Color,
    content: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(background),
            contentAlignment = Alignment.Center,
        ) { content() }
        Spacer(Modifier.height(7.dp))
        Text(label, style = LatentTypography.sans.copy(fontSize = 12.sp), color = LatentColors.Paper, maxLines = 1)
    }
}

/** "🔥 7 week streak" under a friend's handle. */
@Composable
private fun StreakLine(weeks: Int) {
    val label = if (weeks == 1) "1 week streak" else "$weeks week streak"
    Row(
        Modifier.padding(top = 2.dp).semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🔥", fontSize = 11.sp)
        Spacer(Modifier.width(4.dp))
        Text(label, style = LatentTypography.sans.copy(fontSize = 12.sp), color = LatentColors.Text2, maxLines = 1)
    }
}

@Composable
private fun CheckedToday() {
    Box(
        Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF5ABE62)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Check, "Logged today", Modifier.size(16.dp), tint = LatentColors.Ink)
    }
}

/** Yellow waving hand; tapping nudges and makes the hand wave. */
@Composable
private fun NudgeHand(enabled: Boolean, onTap: () -> Unit) {
    val rotation = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = "Nudge",
            ) {
                onTap()
                scope.launch {
                    for (target in listOf(24f, -20f, 16f, -12f, 8f, 0f)) {
                        rotation.animateTo(target, animationSpec = tween(70))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "👋",
            style = LatentTypography.sans.copy(fontSize = 20.sp),
            modifier = Modifier.graphicsLayer { rotationZ = rotation.value },
        )
    }
}

@Composable
private fun Pill(label: String, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label,
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (primary) LatentColors.Accent else LatentColors.Control)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = if (enabled) label else null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
        color = if (primary) LatentColors.OnAccent else LatentColors.Paper,
        maxLines = 1,
    )
}

@Composable
private fun Tag(label: String) {
    Text(label, style = LatentTypography.mono.copy(fontSize = 11.sp), color = LatentColors.Text3)
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
        style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
        color = LatentColors.Text3,
    )
}

@Composable
private fun Quiet(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Text(text, style = LatentTypography.sans, color = LatentColors.Text2)
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            Pill(action, primary = true, enabled = true, onClick = onAction)
        }
    }
}

/**
 * The friends of someone who isn't you, opened by tapping the Friends stat on
 * their profile. Their graph, not yours: `list_friends_of` on the backend.
 * Rows open that person's page, the same as anywhere else.
 */
@Composable
fun FriendsOfScreen(handle: String, nav: NavHostController) {
    // Seed from the last visit so returning from a profile doesn't collapse the
    // list to one "Loading…" row (which would clamp the restored scroll to the top).
    var people by remember(handle) { mutableStateOf(FriendsRepository.cachedFriendsOf(handle)) }
    var failed by remember(handle) { mutableStateOf(false) }
    var attempt by remember(handle) { mutableIntStateOf(0) }
    // Keyed on the handle and saved with the nav entry, so coming back restores
    // the place in a long list instead of starting over at the first row.
    val listState = rememberSaveable(handle, saver = LazyListState.Saver) { LazyListState() }

    LaunchedEffect(handle, attempt) {
        FriendsRepository.friendsOf(handle)
            .onSuccess { people = it; failed = false }
            .onFailure { if (people == null) failed = true }
    }

    Column(Modifier.fillMaxSize().background(LatentColors.Ink).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable { nav.popBackStack() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", Modifier.size(20.dp), tint = LatentColors.Paper)
            }
            Spacer(Modifier.width(16.dp))
            Text(
                "@$handle's friends",
                style = LatentTypography.serif.copy(fontSize = 24.sp),
                color = LatentColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LazyColumn(
            Modifier.weight(1f),
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp),
        ) {
        val list = people
        if (list == null) {
            if (failed) {
                item(key = "failed") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text("Couldn't load @$handle's friends.", style = LatentTypography.sans, color = LatentColors.Text2)
                        Spacer(Modifier.height(12.dp))
                        Pill("Retry", primary = false, enabled = true) {
                            failed = false
                            attempt++
                        }
                    }
                }
            } else {
                item(key = "loading") { Quiet("Loading…") }
            }
        } else {
            // The backend returns leftover rows for accounts that no longer
            // exist (a handle with no name and no picture). Opening one led to a
            // blank profile, so don't offer them as people.
            val shown = list.filterNot { it.displayName == it.handle && it.avatarUrl == null }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Quiet(if (list.isEmpty()) "No friends yet." else "No one to show.")
                }
            } else {
                items(shown, key = { "f-${it.id}" }) { p ->
                    PersonRow(p, onOpen = { nav.navigate(Routes.friend(p.handle)) }) {}
                }
            }
            if (list.size >= 500) {
                item(key = "cap") {
                    Caption("Showing the first 500.")
                }
            }
        }
        }
    }
}

/**
 * Friend requests, opened from the top row of Activity: everyone who asked you,
 * with Accept / Decline. Same backend calls as the Friends page's REQUESTS block.
 */
@Composable
fun FriendRequestsScreen(nav: NavHostController) {
    val snap by FriendsRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    val scope = rememberCoroutineScope()
    val busy: SnapshotStateList<String> = remember { mutableStateListOf() }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(signedIn) {
        while (signedIn == true) {
            FriendsRepository.refresh()
            delay(20_000)
        }
    }

    fun act(key: String, okNote: String, block: suspend () -> String?) {
        if (key in busy) return
        busy += key
        scope.launch {
            val failed = block()
            note = failed ?: okNote
            busy -= key
        }
    }

    Box(Modifier.fillMaxSize().background(LatentColors.Ink)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, CircleShape)
                        .clickable {
                            if (nav.previousBackStackEntry != null) nav.popBackStack()
                            else nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", Modifier.size(20.dp), tint = LatentColors.Paper)
                }
                Spacer(Modifier.width(16.dp))
                Text("Friend requests", style = LatentTypography.serif.copy(fontSize = 28.sp), color = LatentColors.Paper)
            }
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp),
            ) {
                when {
                    !snap.loaded && snap.failed -> item(key = "failed") {
                        Quiet("Couldn't reach Latent. Requests show up here once the connection is back.")
                    }
                    !snap.loaded -> item(key = "loading") {
                        Text("Loading…", Modifier.padding(24.dp), style = LatentTypography.mono, color = LatentColors.Text3)
                    }
                    snap.incoming.isEmpty() -> item(key = "empty") { Quiet("No requests right now.") }
                    else -> items(snap.incoming, key = { "in-${it.id}" }) { p ->
                        PersonRow(p, onOpen = { nav.navigate(Routes.friend(p.handle)) }) { Answer(p, busy, ::act) }
                    }
                }
            }
        }
        note?.let { message ->
            Text(
                message,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 20.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(14.dp))
                    .clickable { note = null }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                color = LatentColors.Paper,
                textAlign = TextAlign.Center,
            )
        }
    }
}
