package com.blatant.latent.feature.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The "Search people" entry point on Home: a dark rounded bar that opens the
 * search overlay. Kept as a composable so Home can drop it under Friends/Groups
 * without owning any search state.
 */
@Composable
fun PeopleSearchBar(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(role = Role.Button, onClickLabel = "Search people", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), tint = LatentColors.Text3)
        Spacer(Modifier.width(10.dp))
        Text(
            "Search people",
            style = LatentTypography.sans.copy(fontSize = 15.sp),
            color = LatentColors.Text2,
        )
    }
}

/**
 * Search people on Latent: live, debounced `search_people` (name or @handle),
 * with the graph already on the phone folded in so friends you type by name
 * still show up. Rows open that person's profile; the trailing action is the
 * real friend request / accept / cancel call. Nothing is invented when the
 * backend can't answer — the failure state says so and offers a retry.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SearchPeopleScreen(nav: NavHostController) {
    val snap by FriendsRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Person>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    // A failed search is not "nobody matched": keep them apart so a 429 or a
    // dead connection doesn't get dressed up as an empty result.
    var searchFailed by remember { mutableStateOf(false) }
    // Backend unreachable, but friends already cached matched the query.
    var searchIncomplete by remember { mutableStateOf(false) }
    var searchAttempt by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    val busy: SnapshotStateList<String> = remember { mutableStateListOf() }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        // Seed the known-friends fold and the standing tags on each row.
        FriendsRepository.refresh()
    }
    LaunchedEffect(signedIn) {
        if (signedIn == true) {
            delay(160)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }

    LaunchedEffect(query, searchAttempt, signedIn) {
        val q = query.trim().removePrefix("@")
        if (signedIn != true || q.length < 2) {
            results = emptyList()
            searching = false
            searchFailed = false
            searchIncomplete = false
            return@LaunchedEffect
        }
        searching = true
        searchFailed = false
        searchIncomplete = false
        // Wait out typing so a fast typist doesn't fire a request per letter;
        // keying the effect on `query` cancels this delay when they keep going.
        delay(320)
        val outcome = FriendsRepository.search(query)
        // search_people only answers with people you've never added, so a friend
        // you type by name comes back empty. Fold the graph we already hold in.
        val needle = q.lowercase()
        val known = FriendsRepository.state.value.let { it.friends + it.incoming + it.sent }
            .filter { p ->
                p.handle.lowercase().contains(needle) || p.displayName.lowercase().contains(needle)
            }
        results = (outcome.getOrDefault(emptyList()) + known).distinctBy { it.id }
        searchFailed = outcome.isFailure && results.isEmpty()
        searchIncomplete = outcome.isFailure && results.isNotEmpty()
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

    fun close() {
        keyboard?.hide()
        if (nav.previousBackStackEntry != null) nav.popBackStack()
        else nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    Box(Modifier.fillMaxSize().background(LatentColors.Ink).imePadding()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Back") { close() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        "Back",
                        Modifier.size(20.dp),
                        tint = LatentColors.Paper,
                    )
                }
                Spacer(Modifier.width(16.dp))
                Text(
                    "Search people",
                    Modifier.weight(1f),
                    style = LatentTypography.serif.copy(fontSize = 28.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
                Text(
                    "Cancel",
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(role = Role.Button) { close() }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    style = LatentTypography.sans.copy(fontSize = 15.sp),
                    color = LatentColors.Text2,
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    note = null
                },
                enabled = Supabase.enabled && signedIn == true,
                placeholder = { Text("Search people", color = LatentColors.Text2) },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = LatentColors.Text3)
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, "Clear search", Modifier.size(20.dp), tint = LatentColors.Text3)
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                shape = RoundedCornerShape(50),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LatentColors.Accent,
                    unfocusedBorderColor = LatentColors.Border,
                    disabledBorderColor = LatentColors.Border,
                    focusedContainerColor = LatentColors.Control,
                    unfocusedContainerColor = LatentColors.Control,
                    disabledContainerColor = LatentColors.Control,
                    cursorColor = LatentColors.Accent,
                    focusedTextColor = LatentColors.Paper,
                    unfocusedTextColor = LatentColors.Paper,
                    disabledTextColor = LatentColors.Text3,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .focusRequester(focusRequester),
            )
            Spacer(Modifier.height(8.dp))

            val q = query.trim().removePrefix("@")
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(top = 6.dp, bottom = 96.dp),
            ) {
                if (!Supabase.enabled) {
                    item(key = "no-backend") {
                        Quiet("This build has no backend key, so people search is unavailable.")
                    }
                    return@LazyColumn
                }
                if (signedIn == false) {
                    item(key = "signed-out") {
                        Quiet("Sign in to find people by name or @handle.", action = "Sign in") {
                            AuthPrompt.show()
                        }
                    }
                    return@LazyColumn
                }
                if (signedIn == null) {
                    item(key = "checking") {
                        Text(
                            "Checking sign-in…",
                            Modifier.padding(24.dp),
                            style = LatentTypography.mono,
                            color = LatentColors.Text3,
                        )
                    }
                    return@LazyColumn
                }

                if (q.length < 2) {
                    if (q.isNotEmpty()) {
                        item(key = "short") {
                            Quiet("Type one more character to search.")
                        }
                    } else {
                        // Nothing typed yet: show the friends we already know as
                        // honest starting points instead of a blank page.
                        if (snap.friends.isNotEmpty()) {
                            item(key = "h-friends") { Caption("YOUR FRIENDS") }
                            items(snap.friends, key = { "known-${it.id}" }) { p ->
                                PersonRow(p, onOpen = { nav.navigate(Routes.friend(p.handle)) }) {}
                            }
                        } else {
                            item(key = "hint") {
                                Quiet("Search for people by name or @handle.")
                            }
                        }
                    }
                    return@LazyColumn
                }

                when {
                    searchFailed -> item(key = "search-failed") {
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            Text(
                                "Couldn't search right now.",
                                style = LatentTypography.sans,
                                color = LatentColors.Text2,
                            )
                            Spacer(Modifier.height(10.dp))
                            Pill("Retry", primary = false, enabled = !searching) {
                                note = null
                                searchAttempt++
                            }
                            Spacer(Modifier.height(10.dp))
                            // A failed search tells us nothing about whether the
                            // handle exists, and the server can still take it.
                            Pill(
                                "Send a request to @$q",
                                primary = true,
                                enabled = "send:$q" !in busy,
                            ) {
                                act("send:$q", "Request sent to @$q.") { FriendsRepository.send(q) }
                            }
                        }
                    }
                    results.isEmpty() && searching -> item(key = "searching") {
                        Text(
                            "Searching…",
                            Modifier.padding(24.dp),
                            style = LatentTypography.mono,
                            color = LatentColors.Text3,
                        )
                    }
                    results.isEmpty() -> item(key = "no-results") {
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            Text(
                                "No one found for \"$q\".",
                                style = LatentTypography.sans,
                                color = LatentColors.Text2,
                            )
                            Spacer(Modifier.height(12.dp))
                            // The server can still know a handle the search hides.
                            Pill(
                                "Send a request to @$q",
                                primary = true,
                                enabled = "send:$q" !in busy,
                            ) {
                                act("send:$q", "Request sent to @$q.") { FriendsRepository.send(q) }
                            }
                        }
                    }
                    else -> {
                        if (searchIncomplete) {
                            item(key = "partial") {
                                Text(
                                    "Couldn't reach Latent. Showing people you already know.",
                                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                                    color = LatentColors.Text2,
                                )
                            }
                        }
                        items(results, key = { "r-${it.id}" }) { p ->
                            SearchResultRow(
                                p = p,
                                snap = snap,
                                busy = busy,
                                onOpen = { nav.navigate(Routes.friend(p.handle)) },
                                onAct = { key, okNote, block -> act(key, okNote, block) },
                            )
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

/** One result: face, name, @handle and where you stand, plus the real action. */
@Composable
private fun SearchResultRow(
    p: Person,
    snap: FriendsSnapshot,
    busy: List<String>,
    onOpen: () -> Unit,
    onAct: (String, String, suspend () -> String?) -> Unit,
) {
    when (snap.standing(p.handle)) {
        Standing.Friends -> PersonRow(
            p,
            onOpen = onOpen,
            extra = { StateLine("FRIENDS") },
        ) {}
        Standing.Requested -> {
            val fid = snap.sent.firstOrNull { it.handle == p.handle }?.friendshipId
            PersonRow(
                p,
                onOpen = onOpen,
                extra = { StateLine("REQUEST SENT") },
            ) {
                if (fid != null) {
                    Pill("Cancel", primary = false, enabled = "cancel:$fid" !in busy) {
                        onAct("cancel:$fid", "Request to @${p.handle} cancelled.") {
                            FriendsRepository.cancel(fid)
                        }
                    }
                }
            }
        }
        Standing.WantsYou -> {
            val fid = snap.incoming.firstOrNull { it.handle == p.handle }?.friendshipId
            PersonRow(
                p,
                onOpen = onOpen,
                extra = { StateLine("WANTS TO CONNECT") },
            ) {
                if (fid != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Pill("Decline", primary = false, enabled = "respond:$fid" !in busy, compact = true) {
                            onAct("respond:$fid", "Declined @${p.handle}.") {
                                FriendsRepository.respond(fid, false)
                            }
                        }
                        Pill("Accept", primary = true, enabled = "respond:$fid" !in busy, compact = true) {
                            onAct("respond:$fid", "You and @${p.handle} are friends.") {
                                FriendsRepository.respond(fid, true)
                            }
                        }
                    }
                }
            }
        }
        Standing.None -> PersonRow(
            p,
            onOpen = onOpen,
        ) {
            Pill("Add friend", primary = true, enabled = "send:${p.handle}" !in busy) {
                onAct("send:${p.handle}", "Request sent to @${p.handle}.") {
                    FriendsRepository.send(p.handle)
                }
            }
        }
    }
}

@Composable
private fun StateLine(label: String) {
    Text(
        label,
        Modifier.padding(top = 2.dp),
        style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.1.sp),
        color = LatentColors.Text3,
        maxLines = 1,
    )
}

@Composable
private fun Pill(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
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
            .padding(
                horizontal = if (compact) 11.dp else 14.dp,
                vertical = if (compact) 8.dp else 9.dp,
            ),
        style = LatentTypography.sansSemibold.copy(fontSize = if (compact) 12.sp else 13.sp),
        color = if (primary) LatentColors.OnAccent else LatentColors.Paper,
        maxLines = 1,
    )
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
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
