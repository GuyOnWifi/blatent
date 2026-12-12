package com.blatant.latent.feature.settings

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.Prefs
import com.blatant.latent.core.EmojiPickerDialog
import androidx.compose.material.icons.rounded.AddReaction
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.ui.Routes
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings has two drill-ins; they live here as panes rather than routes. */
private enum class Pane { Main, BlockedApps, Tags }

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
            },
            onBack = { if (pane == Pane.Main) nav.popBackStack() else pane = Pane.Main },
        )
        when (pane) {
            Pane.Main -> MainPane(nav, onOpen = { pane = it })
            Pane.BlockedApps -> BlockedAppsPane()
            Pane.Tags -> TagsPane()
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
    val notifications by Prefs.notificationsOn.collectAsState(initial = true)
    val privacy by Prefs.defaultPrivacy.collectAsState(initial = Privacy.Private)
    val blocked by Prefs.blockedApps.collectAsState(initial = emptySet())
    val tags by Prefs.tags.collectAsState(initial = emptyList())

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
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { scope.launch { Prefs.setDefaultPrivacy(p) } }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = privacy == p,
                        onClick = { scope.launch { Prefs.setDefaultPrivacy(p) } },
                        colors = RadioButtonDefaults.colors(
                            selectedColor = LatentColors.Accent,
                            unselectedColor = LatentColors.Text3,
                        ),
                    )
                    Text(p.name, style = LatentTypography.sans, color = LatentColors.Paper)
                }
            }
        }
        SwitchCard(
            "Notifications",
            "Kudos, comments, and friends locking in.",
            notifications,
        ) { scope.launch { Prefs.setNotificationsOn(it) } }

        SectionLabel("ACCOUNT")
        AccountCard(nav)

        Spacer(Modifier.height(12.dp))
        Text(
            "Latent 1.0.0 · an Android port of trylatent.co",
            style = LatentTypography.mono,
            color = LatentColors.Text3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
    }
}

/** Shows who you are to the shared backend, and lets you leave. */
@Composable
private fun AccountCard(nav: NavHostController) {
    val scope = rememberCoroutineScope()
    if (!Supabase.enabled) {
        Card {
            Text("On-device only", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(
                "This build has no backend key. Sessions are saved here and nowhere else.",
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
                        runCatching { Supabase.client.auth.signOut() }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsPane() {
    val scope = rememberCoroutineScope()
    val tags by Prefs.tags.collectAsState(initial = emptyList())
    val emoji by Prefs.tagEmoji.collectAsState(initial = emptyMap())
    var editing by remember { mutableStateOf<String?>(null) } // null = closed, "" = new tag
    var draft by remember { mutableStateOf("") }
    var draftEmoji by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }

    fun save(list: List<String>) = scope.launch { Prefs.setTags(list) }
    fun remove(tag: String) = scope.launch {
        Prefs.setTags(tags - tag)
        Prefs.setTagEmoji(emoji - tag)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Text(
            "Every session carries a tag. Tap one to rename it.",
            style = SubtitleStyle,
            color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 14.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tags.forEach { tag ->
                Row(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(LatentColors.Control)
                        .clickable { editing = tag; draft = tag; draftEmoji = emoji[tag] }
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val e = emoji[tag]
                    if (e != null) {
                        Text(e, fontSize = 15.sp)
                    } else {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(com.blatant.latent.core.LatentTagPalette.forTag(tag)))
                    }
                    Spacer(Modifier.width(if (e != null) 6.dp else 8.dp))
                    Text(tag, style = LatentTypography.sans, color = LatentColors.Paper)
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable { remove(tag) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, "Remove $tag", tint = LatentColors.Text3, modifier = Modifier.size(14.dp))
                    }
                }
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(LatentColors.Accent)
                    .clickable { editing = ""; draft = ""; draftEmoji = null }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Add, null, tint = LatentColors.OnAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add tag", style = LatentTypography.sansSemibold, color = LatentColors.OnAccent)
            }
        }
    }

    val original = editing
    if (original != null) {
        // Commas are the storage delimiter in Prefs, so they can't live inside a tag.
        val clean = draft.replace(",", " ").trim()
        val clash = clean.isNotEmpty() && clean != original && tags.any { it.equals(clean, ignoreCase = true) }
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
                            Prefs.setTags(if (original.isEmpty()) tags + clean else tags.map { if (it == original) clean else it })
                            val next = (emoji - original).toMutableMap()
                            if (chosen != null) next[clean] = chosen else next.remove(clean)
                            Prefs.setTagEmoji(next)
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
            .clickable { onChange(!checked) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(caption, style = SubtitleStyle, color = LatentColors.Text3)
        }
        Spacer(Modifier.width(12.dp))
        LatentSwitch(checked, onChange)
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
private fun LatentSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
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
