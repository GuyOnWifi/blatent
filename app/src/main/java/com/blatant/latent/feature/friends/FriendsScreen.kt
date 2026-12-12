package com.blatant.latent.feature.friends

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
import androidx.compose.material.icons.rounded.Person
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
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
    val busy: SnapshotStateList<String> = remember { mutableStateListOf() }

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

    // The header (and its back button) stays pinned above the scroll, the way
    // a pushed page's nav bar does: scrolling a long list must not swallow it.
    // imePadding: the window is edge-to-edge, so without it the keyboard sits
    // over the bottom of the results (and the field on short screens).
    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding()
            .imePadding(),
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
                    placeholder = { Text("Find people by name or @handle", color = LatentColors.Text2) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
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
                    modifier = Modifier.fillMaxWidth(),
                )
                note?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = LatentTypography.sans.copy(fontSize = 13.sp), color = LatentColors.Text2)
                }
                Spacer(Modifier.height(12.dp))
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
        item(key = "h-friends") { Caption("FRIENDS · ${snap.friends.size}") }
        if (snap.friends.isEmpty()) {
            item(key = "no-friends") {
                Quiet("No friends yet. Search above to ask someone to lock in with you.")
            }
        } else {
            items(snap.friends, key = { "f-${it.id}" }) { p ->
                PersonRow(p, onOpen = { nav.navigate(Routes.friend(p.handle)) }) {
                    Text(
                        "›",
                        style = LatentTypography.sans.copy(fontSize = 22.sp),
                        color = LatentColors.Text3,
                        // decorative: the row itself is the target
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
        }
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

@Composable
internal fun PersonRow(p: Person, onOpen: (() -> Unit)? = null, trailing: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(LatentColors.Control),
            contentAlignment = Alignment.Center,
        ) {
            if (p.avatarUrl != null) AsyncImage(p.avatarUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Rounded.Person, null, Modifier.size(22.dp), tint = LatentColors.Text3)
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
        }
        Spacer(Modifier.width(8.dp))
        trailing()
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
