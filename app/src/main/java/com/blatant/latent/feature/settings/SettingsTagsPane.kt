package com.blatant.latent.feature.settings

import com.blatant.latent.core.ui.NativeIcons
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import kotlin.coroutines.cancellation.CancellationException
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
import androidx.compose.material.icons.outlined.WavingHand
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material.icons.rounded.WavingHand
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import com.blatant.latent.BuildConfig
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.BackChevron
import com.blatant.latent.core.ui.BackChevronEdgeInset
import com.blatant.latent.feature.profile.saveMyProfile
import com.blatant.latent.R
import com.blatant.latent.analytics.Analytics
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.InviteRepository
import com.blatant.latent.data.Prefs
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.record.findActivity
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.TagRules
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.notify.Reminders
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.blatant.latent.core.EmojiPickerDialog
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.SignOutPrompt
import com.blatant.latent.feature.profile.ProfileRemote
import com.blatant.latent.ui.Routes
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** posts + time for one tag, counting posts in its subtags too ("count in the tag you pick too"). */
private data class TagTotals(val posts: Int, val seconds: Long)

private fun totalsFor(tag: String, sessions: List<Session>, rules: TagRules): TagTotals {
    val mine = sessions.filter { rules.isIn(it.tag, tag) }
    return TagTotals(mine.size, mine.sumOf { it.durationSec })
}

private fun postsLabel(n: Int) = if (n == 1) "1 post" else "$n posts"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagsPane() {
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
            Icon(NativeIcons.Plus, null, tint = LatentColors.OnAccent, modifier = Modifier.size(16.dp))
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
                        Icon(NativeIcons.Smile, "Add emoji", tint = LatentColors.Text2, modifier = Modifier.size(22.dp))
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
            Box(Modifier.size(10.dp).clip(CircleShape).background(com.blatant.latent.core.tagColor(tag)))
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
                Icon(NativeIcons.MoreHoriz, "More for $tag", tint = LatentColors.Text2, modifier = Modifier.size(20.dp))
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
