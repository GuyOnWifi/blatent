package com.blatant.latent.feature.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.R
import com.blatant.latent.analytics.Analytics
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.TagRules
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.notify.Reminders
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.blatant.latent.core.EmojiPickerDialog
import androidx.compose.material.icons.rounded.AddReaction
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.profile.ProfileRemote
import com.blatant.latent.ui.Routes
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings has two drill-ins; they live here as panes rather than routes. */
private enum class Pane { Main, BlockedApps, Tags, Deleted }

@Composable
fun SettingsScreen(nav: NavHostController) {
    var pane by remember { mutableStateOf(Pane.Main) }
    BackHandler(enabled = pane != Pane.Main) { pane = Pane.Main }

    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding(),
    ) {
        Header(
            title = when (pane) {
                Pane.Main -> "Settings"
                Pane.BlockedApps -> "Blocked apps"
                Pane.Tags -> "Tags"
                Pane.Deleted -> "Recently deleted"
            },
            onBack = { if (pane == Pane.Main) nav.popBackStack() else pane = Pane.Main },
        )
        when (pane) {
            Pane.Main -> MainPane(nav, onOpen = { pane = it })
            Pane.BlockedApps -> BlockedAppsPane()
            Pane.Tags -> TagsPane()
            Pane.Deleted -> DeletedPane()
        }
    }
}

@Composable
private fun Header(title: String, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(LatentColors.Control)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = LatentColors.Paper, modifier = Modifier.size(20.dp))
        }
        Text(
            title,
            Modifier.weight(1f),
            style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.width(44.dp))
    }
}

// ─────────────────────────────── main ───────────────────────────────

@Composable
private fun MainPane(nav: NavHostController, onOpen: (Pane) -> Unit) {
    val scope = rememberCoroutineScope()
    val cameraOn by Prefs.cameraOn.collectAsState(initial = true)
    val autoDim by Prefs.autoDim.collectAsState(initial = true)
    val privacy by Prefs.defaultPrivacy.collectAsState(initial = Privacy.Private)
    val blocked by Prefs.blockedApps.collectAsState(initial = emptySet())
    val tags by Prefs.tags.collectAsState(initial = emptyList())
    val usageSharing by Prefs.usageSharing.collectAsState(initial = true)
    val findable by Prefs.contactsDiscoverable.collectAsState(initial = true)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel("RECORDING")
        SwitchCard(
            "Camera",
            "Off = a pure focus timer. No camera, just the clock.",
            cameraOn,
        ) { scope.launch { Prefs.setCameraOn(it) } }
        SwitchCard(
            "Auto-dim while recording",
            "Drops the screen to black after a few seconds. Saves about half the battery.",
            autoDim,
        ) { scope.launch { Prefs.setAutoDim(it) } }
        NavCard(
            "Blocked apps",
            if (blocked.isEmpty()) "None. Their notifications stay off while recording." else
                "${blocked.size} blocked · notifications off while recording",
        ) { onOpen(Pane.BlockedApps) }
        NavCard("Tags", tags.joinToString(" · ").ifEmpty { "No tags yet" }) { onOpen(Pane.Tags) }
        NavCard("Recently deleted", "Posts from a deleted tag stay here for 30 days.") { onOpen(Pane.Deleted) }

        SectionLabel("SHARING")
        Card {
            Text("Default privacy", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(
                "Who sees a new session. You can still change it per session.",
                style = SubtitleStyle,
                color = LatentColors.Text3,
            )
            Spacer(Modifier.height(6.dp))
            Privacy.entries.forEach { p ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        // A 48dp minimum: at 2dp padding these rows measured ~26dp
                        // and adjacent options were easy to mis-tap.
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .selectable(
                            selected = privacy == p,
                            role = Role.RadioButton,
                            onClick = { scope.launch { Prefs.setDefaultPrivacy(p) } },
                        )
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = privacy == p,
                        // the row owns the action; a second live target would make
                        // TalkBack read this option twice
                        onClick = null,
                        colors = RadioButtonDefaults.colors(
                            selectedColor = LatentColors.Accent,
                            unselectedColor = LatentColors.Text3,
                        ),
                    )
                    Text(p.name, style = LatentTypography.sans, color = LatentColors.Paper)
                }
            }
        }
        NotificationsCard()

        SectionLabel("PRIVACY")
        SwitchCard(
            "Share usage data",
            "Anonymous product events. Crash reports stay on.",
            usageSharing,
        ) { on ->
            // Gate immediately, then persist; Analytics.init follows the Prefs flow.
            Analytics.setUsageSharingEnabled(on)
            scope.launch { Prefs.setUsageSharing(on) }
        }
        SwitchCard(
            "Let people find you",
            "Friends can discover your profile from their contacts.",
            findable,
        ) { on ->
            scope.launch {
                Prefs.setContactsDiscoverable(on)
                // Offline fails silently; the local choice stands and the next toggle retries.
                val id = ProfileRemote.currentUserId() ?: return@launch
                runCatching { ProfileRemote.updateContactsDiscoverable(id, on) }
            }
        }

        SectionLabel("LANGUAGE")
        LanguageCard()

        SectionLabel("INVITE")
        InviteCard()

        SectionLabel("ACCOUNT")
        AccountCard(nav)

        Spacer(Modifier.height(12.dp))
        Text(
            "Latent 1.0.0 · trylatent.co",
            style = LatentTypography.mono,
            color = LatentColors.Text3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
    }
}

/** Honest placeholder: the app ships English strings only, so this is not a dead picker. */
@Composable
private fun LanguageCard() {
    Card {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Language", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                Text("More languages are coming.", style = SubtitleStyle, color = LatentColors.Text3)
            }
            Spacer(Modifier.width(12.dp))
            Text("English", style = LatentTypography.sans, color = LatentColors.Text2)
        }
    }
}

private const val INVITE_SLOTS = 5
private const val INVITE_URL = "https://trylatent.co"

/** "Invite friend 1 of 5": hands the invite line to the share sheet and counts a real share. */
@Composable
private fun InviteCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sent by Prefs.invitesSent.collectAsState(initial = 0)
    val next = (sent + 1).coerceAtMost(INVITE_SLOTS)
    // The slot is spent when the chooser comes back with a share, not when it
    // opens: backing out of the sheet must not claim an invite was sent.
    val share = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            Analytics.capture("invite_shared", mapOf("surface" to "settings", "slot" to next))
            scope.launch { Prefs.bumpInvitesSent() }
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .clickable {
                val line = "${context.getString(R.string.invite_sender)}: come lock in with me on Latent. " +
                    "Prop your phone up, hit record, and watch the hours stack up. $INVITE_URL"
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, line)
                share.launch(Intent.createChooser(send, null))
            }
            .padding(16.dp),
    ) {
        Text(
            stringResource(R.string.invite_friend_n_of, next, INVITE_SLOTS),
            style = LatentTypography.sansSemibold, color = LatentColors.Paper,
        )
        Text(
            stringResource(R.string.invite_n_of_sent, sent.coerceAtMost(INVITE_SLOTS), INVITE_SLOTS),
            style = SubtitleStyle, color = LatentColors.Text3,
        )
    }
}

/**
 * Notifications, with the Android 13 grant attached. Flipping the preference
 * alone would be a lie: without POST_NOTIFICATIONS the reminder can never post.
 * So the switch asks first (with the rationale), and a denial explains how to
 * undo it in system settings instead of silently doing nothing.
 */
@Composable
private fun NotificationsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val wanted by Prefs.notificationsOn.collectAsState(initial = true)
    var granted by remember { mutableStateOf(Reminders.canPost(context)) }
    var denied by remember { mutableStateOf(false) }
    var rationale by remember { mutableStateOf(false) }

    val request = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { ok ->
        granted = ok && Reminders.canPost(context)
        denied = !granted
        if (granted) scope.launch { Prefs.setNotificationsOn(true) }
    }

    // The switch can be changed in system settings while the sheet is down.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            granted = Reminders.canPost(context)
            if (granted) denied = false
        }
    }

    // The runtime grant is missing (ask for it) versus the whole app being
    // muted in Settings (asking again would do nothing: open Settings instead).
    val runtimeMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    val mutedAtSystem = !runtimeMissing && !NotificationManagerCompat.from(context).areNotificationsEnabled()

    val on = wanted && granted
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .padding(16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = on, role = Role.Switch) { want ->
                    denied = false
                    when {
                        !want -> scope.launch { Prefs.setNotificationsOn(false) }
                        granted -> scope.launch { Prefs.setNotificationsOn(true) }
                        runtimeMissing -> rationale = true
                        else -> openNotificationSettings(context)
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Notifications", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                Text(
                    "Kudos, comments, and friends locking in.",
                    style = SubtitleStyle,
                    color = LatentColors.Text3,
                )
            }
            Spacer(Modifier.width(12.dp))
            LatentSwitch(on, null)
        }
        if (denied || mutedAtSystem) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.notif_permission_denied),
                    Modifier.weight(1f),
                    style = SubtitleStyle,
                    color = LatentColors.Text2,
                )
                TextButton(onClick = { openNotificationSettings(context) }) {
                    Text("Settings", color = LatentColors.Accent)
                }
            }
        }
    }

    if (rationale) {
        AlertDialog(
            onDismissRequest = { rationale = false },
            containerColor = LatentColors.Surface,
            title = { Text("Allow notifications?", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Text(
                    stringResource(R.string.notif_permission_rationale),
                    style = LatentTypography.sans, color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    rationale = false
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text("Continue", color = LatentColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { rationale = false }) { Text("Not now", color = LatentColors.Text2) }
            },
        )
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/** Shows who you are to the shared backend, and lets you leave. */@Composable
private fun AccountCard(nav: NavHostController) {
    val scope = rememberCoroutineScope()
    if (!Supabase.enabled) {
        Card {
            Text("On-device only", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(
                "Sessions are saved on this phone only.",
                style = SubtitleStyle,
                color = LatentColors.Text3,
            )
        }
        return
    }
    val status by remember { Supabase.client.auth.sessionStatus }.collectAsState()
    var busy by remember { mutableStateOf(false) }
    Card {
        when (val s = status) {
            is SessionStatus.Authenticated -> {
                val who = s.session.user?.email ?: "Signed in"
                Text("Signed in", style = LatentTypography.mono, color = LatentColors.Text3)
                Text(who, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                Spacer(Modifier.height(6.dp))
                PillButton("Sign out", busy) {
                    busy = true
                    scope.launch {
                        com.blatant.latent.feature.auth.signOutAndClear()
                        busy = false
                    }
                }
            }
            is SessionStatus.Initializing -> {
                Text("Checking…", style = LatentTypography.sans, color = LatentColors.Text2)
            }
            else -> {
                Text("Not signed in", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                Text(
                    "Sign in to share sessions and join a study group.",
                    style = SubtitleStyle,
                    color = LatentColors.Text3,
                )
                Spacer(Modifier.height(6.dp))
                PillButton("Sign in", false) { AuthPrompt.show() }
            }
        }
    }
}

// ─────────────────────────────── blocked apps ───────────────────────────────

private class LauncherApp(val pkg: String, val label: String, val icon: ImageBitmap?)

@Composable
private fun BlockedAppsPane() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val blocked by Prefs.blockedApps.collectAsState(initial = emptySet())
    val apps by produceState<List<LauncherApp>?>(null) { value = loadLauncherApps(context) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "Switch an app on and its notifications stay off while you record.",
            style = SubtitleStyle,
            color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = LatentColors.Accent)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.navigationBarsPadding(),
            ) {
                items(list, key = { it.pkg }) { app ->
                    val on = app.pkg in blocked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(LatentColors.Control)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app.icon != null) {
                            Image(app.icon, null, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
                        } else {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(LatentColors.Surface))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(app.label, Modifier.weight(1f), style = LatentTypography.sans, color = LatentColors.Paper)
                        LatentSwitch(on) { v ->
                            scope.launch { Prefs.setBlockedApps(if (v) blocked + app.pkg else blocked - app.pkg) }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun loadLauncherApps(context: Context): List<LauncherApp> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(intent, 0)
        .asSequence()
        .filter { it.activityInfo.packageName != context.packageName }
        .distinctBy { it.activityInfo.packageName }
        .map { ri ->
            LauncherApp(
                pkg = ri.activityInfo.packageName,
                label = ri.loadLabel(pm).toString(),
                icon = runCatching { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
            )
        }
        .sortedBy { it.label.lowercase() }
        .toList()
}

// ─────────────────────────────── tags ───────────────────────────────

/** posts + time for one tag, counting posts in its subtags too ("count in the tag you pick too"). */
private data class TagTotals(val posts: Int, val seconds: Long)

private fun totalsFor(tag: String, sessions: List<Session>, rules: TagRules): TagTotals {
    val mine = sessions.filter { rules.isIn(it.tag, tag) }
    return TagTotals(mine.size, mine.sumOf { it.durationSec })
}

private fun postsLabel(n: Int) = if (n == 1) "1 post" else "$n posts"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsPane() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tags by Prefs.tags.collectAsState(initial = emptyList())
    val emoji by Prefs.tagEmoji.collectAsState(initial = emptyMap())
    val rules by Prefs.tagRules.collectAsState(initial = TagRules())
    val archived by Prefs.tagsArchived.collectAsState(initial = emptyMap())
    val repo = remember { SessionRepository(AppDatabase.instance) }
    // null until the first Room emission: a row must not claim "0 posts · 0s"
    // before it knows (that flash reads as data loss).
    val sessions by produceState<List<Session>?>(null) {
        repo.sessions.collect { value = it }
    }
    val rows = sessions.orEmpty()

    var editing by remember { mutableStateOf<String?>(null) } // null = closed, "" = new tag
    var draft by remember { mutableStateOf("") }
    var draftEmoji by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<String?>(null) }        // tag being moved: choosing the parent
    var moveInto by remember { mutableStateOf<Pair<String, String>?>(null) } // (tag, parent): confirming
    var deleting by remember { mutableStateOf<String?>(null) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    fun archive(tag: String) {
        val t = totalsFor(tag, rows, rules)
        val family = listOf(tag) + rules.parents.filterValues { it == tag }.keys
        scope.launch {
            val now = System.currentTimeMillis() / 1000
            // one transaction: the list and the stamps can't disagree mid-tap
            Prefs.editTags { st ->
                st.copy(
                    archived = st.archived + family.associateWith { now },
                    tags = st.tags - family.toSet(),
                )
            }
        }
        toast(context.getString(R.string.tags_archived_toast, tag, postsLabel(t.posts), formatDuration(t.seconds)))
    }

    fun unarchive(tag: String) = scope.launch {
        Prefs.editTags { st ->
            val parent = st.parents[tag]
            st.copy(
                archived = st.archived - tag,
                tags = if (tag in st.tags) st.tags else st.tags + tag,
                // restored without its parent: it comes back as a top-level tag
                parents = if (parent != null && parent !in st.tags) st.parents - tag else st.parents,
            )
        }
    }

    fun delete(tag: String) = scope.launch {
        val ids = rows.filter { it.tag == tag }.map { it.id }
        if (ids.isNotEmpty()) repo.moveToRecentlyDeleted(ids)
        Prefs.editTags { st ->
            st.copy(
                tags = st.tags - tag,
                emoji = st.emoji - tag,
                // its subtags step up to the top level; the flag only matters while a tag is top-level
                parents = st.parents.filterKeys { it != tag }.filterValues { it != tag },
                outsideAllTime = st.outsideAllTime - tag,
            )
        }
    }

    fun setCounts(tag: String, counts: Boolean) = scope.launch {
        Prefs.editTags { st ->
            st.copy(outsideAllTime = if (counts) st.outsideAllTime - tag else st.outsideAllTime + tag)
        }
    }

    fun move(tag: String, parent: String) {
        val before = rules.countsTowardAllTime(tag)
        val after = (parent !in rules.outsideAllTime)
        scope.launch { Prefs.editTags { st -> st.copy(parents = st.parents + (tag to parent)) } }
        toast(
            context.getString(
                when {
                    before == after -> R.string.tags_inside_same
                    after -> R.string.tags_inside_counts
                    else -> R.string.tags_inside_not_counts
                },
                tag, parent,
            ),
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Every session carries a tag. Tap one to rename it.",
            style = SubtitleStyle,
            color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        val topLevel = tags.filter { it !in rules.parents }
        topLevel.forEach { tag ->
            TagRow(
                tag = tag, emoji = emoji[tag], totals = sessions?.let { totalsFor(tag, rows, rules) },
                subtag = false, counts = tag !in rules.outsideAllTime,
                canMove = rules.parents.none { it.value == tag } && topLevel.any { it != tag },
                onRename = { editing = tag; draft = tag; draftEmoji = emoji[tag] },
                onCounts = { setCounts(tag, it) },
                onMove = { moving = tag },
                onUnnest = null,
                onArchive = { archive(tag) },
                onDelete = {
                    // Any post this tag speaks for — its own or a subtag's —
                    // deserves the dialog; only a truly empty tag disappears at once.
                    val speaksFor = rows.any {
                        it.tag == tag || (it.tag != null && it.tag != tag && rules.isIn(it.tag, tag))
                    }
                    if (sessions != null && !speaksFor) delete(tag) else deleting = tag
                },
            )
            tags.filter { rules.parents[it] == tag }.forEach { sub ->
                TagRow(
                    tag = sub, emoji = emoji[sub], totals = sessions?.let { totalsFor(sub, rows, rules) },
                    subtag = true, counts = tag !in rules.outsideAllTime,
                    canMove = false,
                    onRename = { editing = sub; draft = sub; draftEmoji = emoji[sub] },
                    onCounts = {},
                    onMove = {},
                    onUnnest = { scope.launch { Prefs.editTags { st -> st.copy(parents = st.parents - sub) } } },
                    onArchive = { archive(sub) },
                    onDelete = {
                        val speaksFor = rows.any {
                            it.tag == sub || (it.tag != null && it.tag != sub && rules.isIn(it.tag, sub))
                        }
                        if (sessions != null && !speaksFor) delete(sub) else deleting = sub
                    },
                )
            }
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(LatentColors.Accent)
                .clickable { editing = ""; draft = ""; draftEmoji = null }
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, null, tint = LatentColors.OnAccent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Add tag", style = LatentTypography.sansSemibold, color = LatentColors.OnAccent)
        }

        if (archived.isNotEmpty()) {
            SectionLabel(stringResource(R.string.tags_archived_section))
            val fmt = remember { DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()) }
            archived.entries.sortedByDescending { it.value }.forEach { (tag, at) ->
                val t = sessions?.let { totalsFor(tag, rows, rules) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LatentColors.Control)
                        .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                R.string.tags_archived_row,
                                tag,
                                Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).format(fmt),
                            ),
                            style = LatentTypography.sansSemibold, color = LatentColors.Paper,
                        )
                        if (t == null) {
                            Text("Reading…", style = LatentTypography.mono, color = LatentColors.Text3)
                        } else {
                            Text("${postsLabel(t.posts)} · ${formatDuration(t.seconds)}", style = SubtitleStyle, color = LatentColors.Text3)
                        }
                    }
                    TextButton(onClick = { unarchive(tag) }) { Text("Restore", color = LatentColors.Accent) }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    // ---- rename / new
    val original = editing
    if (original != null) {
        // Commas are the storage delimiter in Prefs, so they can't live inside a tag.
        val clean = draft.replace(",", " ").trim()
        val clash = clean.isNotEmpty() && clean != original &&
            (tags + archived.keys).any { it.equals(clean, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = LatentColors.Surface,
            title = {
                Text(if (original.isEmpty()) "New tag" else "Rename tag", style = LatentTypography.serif.copy(fontSize = 24.sp))
            },
            text = {
              Row(verticalAlignment = Alignment.Top) {
                // Emoji well: tap to open the CLDR grid, same as the iPhone tag editor.
                Box(
                    Modifier
                        .padding(top = 4.dp)
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(LatentColors.Control)
                        .clickable { picking = true },
                    contentAlignment = Alignment.Center,
                ) {
                    val e = draftEmoji
                    if (e != null) {
                        Text(e, fontSize = 26.sp)
                    } else {
                        Icon(Icons.Rounded.AddReaction, "Add emoji", tint = LatentColors.Text2, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(32) },
                    singleLine = true,
                    isError = clash,
                    supportingText = if (clash) {{ Text("You already have that tag") }} else null,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = LatentColors.Accent,
                        unfocusedBorderColor = LatentColors.Border,
                        cursorColor = LatentColors.Accent,
                    ),
                )
              }
            },
            confirmButton = {
                TextButton(
                    enabled = clean.isNotEmpty() && !clash,
                    onClick = {
                        val chosen = draftEmoji
                        scope.launch {
                            // read the live tag state inside the transaction: a rename
                            // can't resurrect a tag another tap just deleted
                            Prefs.editTags { st ->
                                val nextEmoji = (st.emoji - original).toMutableMap()
                                if (chosen != null) nextEmoji[clean] = chosen else nextEmoji.remove(clean)
                                st.copy(
                                    tags = if (original.isEmpty()) st.tags + clean
                                        else st.tags.map { if (it == original) clean else it },
                                    emoji = nextEmoji,
                                    // keep the tag's relations and its All-time flag through a rename
                                    parents = if (original.isEmpty()) st.parents
                                        else st.parents.entries.associate { (k, v) ->
                                            (if (k == original) clean else k) to (if (v == original) clean else v)
                                        },
                                    outsideAllTime = if (original in st.outsideAllTime) {
                                        st.outsideAllTime - original + clean
                                    } else st.outsideAllTime,
                                )
                            }
                        }
                        editing = null
                    },
                ) { Text("Save", color = LatentColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text("Cancel", color = LatentColors.Text2) }
            },
        )
        if (picking) {
            EmojiPickerDialog(
                onPick = { draftEmoji = it; picking = false },
                onDismiss = { picking = false },
            )
        }
    }

    // ---- move into: pick the parent
    moving?.let { tag ->
        val candidates = tags.filter { it != tag && it !in rules.parents }
        AlertDialog(
            onDismissRequest = { moving = null },
            containerColor = LatentColors.Surface,
            title = { Text("Move", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    candidates.forEach { c ->
                        Text(
                            (emoji[c]?.let { "$it  " } ?: "") + c,
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { moveInto = tag to c; moving = null }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            style = LatentTypography.sans, color = LatentColors.Paper,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { moving = null }) { Text("Cancel", color = LatentColors.Text2) } },
        )
    }

    // ---- move into: confirm
    moveInto?.let { (tag, parent) ->
        val t = totalsFor(tag, rows, rules)
        AlertDialog(
            onDismissRequest = { moveInto = null },
            containerColor = LatentColors.Surface,
            // iOS: "Move %lld into %@" — the %lld is the posts travelling with the tag.
            title = { Text(stringResource(R.string.tags_move_title, t.posts, parent), style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Text(
                    stringResource(R.string.tags_move_body, postsLabel(t.posts), formatDuration(t.seconds)),
                    style = LatentTypography.sans, color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = { move(tag, parent); moveInto = null }) { Text("Move", color = LatentColors.Accent) }
            },
            dismissButton = { TextButton(onClick = { moveInto = null }) { Text("Cancel", color = LatentColors.Text2) } },
        )
    }

    // ---- delete
    deleting?.let { tag ->
        val own = rows.filter { it.tag == tag }
        // Posts that count in this tag through a subtag are shared with it:
        // deleting the parent hides the tag, not their time, so say so.
        val shared = rows.filter { it.tag != null && it.tag != tag && rules.isIn(it.tag, tag) }
            .groupBy { it.tag!! }
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = LatentColors.Surface,
            title = { Text("Delete $tag?", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (own.isNotEmpty()) {
                        val total = formatDuration(own.sumOf { it.durationSec })
                        Text(
                            if (own.size == 1) stringResource(R.string.tags_delete_body_one, total)
                            else stringResource(R.string.tags_delete_body, own.size, total),
                            style = LatentTypography.sans, color = LatentColors.Text2,
                        )
                    }
                    shared.forEach { (other, list) ->
                        val moved = formatDuration(list.sumOf { it.durationSec })
                        Text(
                            if (list.size == 1) stringResource(R.string.tags_delete_shared_one, moved, other)
                            else stringResource(R.string.tags_delete_shared_other, list.size, moved, other),
                            style = LatentTypography.sans, color = LatentColors.Text2,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { delete(tag); deleting = null }) { Text("Delete", color = LatentColors.Recording) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = LatentColors.Text2) } },
        )
    }
}

/** One tag: emoji or colour dot, name, how much is in it, and a menu for everything you can do to it. */
@Composable
private fun TagRow(
    tag: String,
    emoji: String?,
    totals: TagTotals?,
    subtag: Boolean,
    counts: Boolean,
    canMove: Boolean,
    onRename: () -> Unit,
    onCounts: (Boolean) -> Unit,
    onMove: () -> Unit,
    onUnnest: (() -> Unit)?,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .padding(start = if (subtag) 28.dp else 0.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .clickable(onClick = onRename)
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (emoji != null) {
            Text(emoji, fontSize = 18.sp)
        } else {
            Box(Modifier.size(10.dp).clip(CircleShape).background(com.blatant.latent.core.LatentTagPalette.forTag(tag)))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(tag, style = LatentTypography.sansSemibold, color = LatentColors.Paper, maxLines = 1)
            if (totals == null) {
                Text("Reading…", style = LatentTypography.mono, color = LatentColors.Text3, maxLines = 1)
            } else {
                Text(
                    "${postsLabel(totals.posts)} · ${formatDuration(totals.seconds)}",
                    style = SubtitleStyle, color = LatentColors.Text3, maxLines = 1,
                )
            }
        }
        Box {
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.MoreHoriz, "More for $tag", tint = LatentColors.Text2, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = LatentColors.Control) {
                DropdownMenuItem(
                    text = { Text("Counts toward All time", style = LatentTypography.sans, color = if (subtag) LatentColors.Text3 else LatentColors.Paper) },
                    trailingIcon = { LatentSwitch(counts) { if (!subtag) onCounts(it) } },
                    onClick = { if (!subtag) onCounts(!counts) },
                )
                if (canMove) MenuItem("Move into…") { menu = false; onMove() }
                onUnnest?.let { MenuItem("Make top-level") { menu = false; it() } }
                MenuItem("Archive") { menu = false; onArchive() }
                MenuItem("Delete", destructive = true) { menu = false; onDelete() }
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, destructive: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, style = LatentTypography.sans, color = if (destructive) LatentColors.Recording else LatentColors.Paper) },
        onClick = onClick,
    )
}

// ─────────────────────────── recently deleted ───────────────────────────

@Composable
private fun DeletedPane() {
    val scope = rememberCoroutineScope()
    val repo = remember { SessionRepository(AppDatabase.instance) }
    // null until the first emission: no "Nothing here." flash while it reads.
    val deleted by produceState<List<Pair<Session, Long>>?>(null) {
        repo.recentlyDeleted.collect { value = it }
    }
    val fmt = remember { DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()) }
    LaunchedEffect(Unit) { repo.purgeExpired() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Posts from a deleted tag stay here for 30 days.",
            style = SubtitleStyle, color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        val list = deleted
        if (list == null) {
            Text("Reading…", style = LatentTypography.mono, color = LatentColors.Text3)
        } else if (list.isEmpty()) {
            Text("Nothing here.", style = LatentTypography.sans, color = LatentColors.Text2)
        }
        val now = System.currentTimeMillis() / 1000
        list.orEmpty().forEach { (s, at) ->
            val daysLeft = (SessionRepository.DELETED_KEEP_DAYS - (now - at) / 86_400).coerceAtLeast(1).toInt()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(LatentColors.Control)
                    .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.tag ?: "Untagged", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                    val daysLeftLabel =
                        if (daysLeft == 1) stringResource(R.string.tags_days_one)
                        else stringResource(R.string.tags_days, daysLeft)
                    Text(
                        "${formatDuration(s.durationSec)} · ${Instant.ofEpochSecond(s.startedAtSec).atZone(ZoneId.systemDefault()).format(fmt)} · $daysLeftLabel",
                        style = SubtitleStyle, color = LatentColors.Text3,
                    )
                }
                TextButton(onClick = {
                    scope.launch {
                        repo.restore(s.id)
                        // Restoring the post used to leave its tag missing from the
                        // picker, so the profile filtered by a tag it couldn't show.
                        val t = s.tag?.takeIf { it.isNotBlank() }
                        if (t != null) {
                            val current = Prefs.tags.first()
                            if (t !in current) Prefs.setTags(current + t)
                        }
                    }
                }) { Text("Restore", color = LatentColors.Accent) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ─────────────────────────────── bits ───────────────────────────────

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = LatentTypography.mono, color = LatentColors.Text3, modifier = Modifier.padding(top = 12.dp, start = 4.dp))
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) { content() }
}

@Composable
private fun SwitchCard(title: String, caption: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            // One focus node: the row is the switch. A live Switch beside a
            // toggleable row gives TalkBack two targets for one setting.
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(caption, style = SubtitleStyle, color = LatentColors.Text3)
        }
        Spacer(Modifier.width(12.dp))
        LatentSwitch(checked, null)
    }
}

@Composable
private fun NavCard(title: String, caption: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(caption, style = SubtitleStyle, color = LatentColors.Text3, maxLines = 2)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LatentColors.Text3)
    }
}

@Composable
private fun LatentSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = LatentColors.OnAccent,
            checkedTrackColor = LatentColors.Accent,
            uncheckedThumbColor = LatentColors.Text2,
            uncheckedTrackColor = LatentColors.Surface,
            uncheckedBorderColor = LatentColors.Border,
        ),
    )
}

@Composable
private fun PillButton(label: String, busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(LatentColors.Paper)
            .clickable(enabled = !busy, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), color = LatentColors.Ink, strokeWidth = 2.dp)
        } else {
            Text(label, style = LatentTypography.sansSemibold, color = LatentColors.Ink)
        }
    }
}

/** 13sp captions under settings titles: their own tight leading, not the 21sp body line. */
private val SubtitleStyle = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp)
