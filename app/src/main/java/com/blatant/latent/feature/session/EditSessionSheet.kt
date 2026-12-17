package com.blatant.latent.feature.session

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.readableOn
import com.blatant.latent.core.tagColor
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.edit.SongPickerSheet
import com.blatant.latent.feature.home.timeRange
import kotlinx.coroutines.launch
import java.io.File

internal fun visibilityLabel(p: Privacy): String = when (p) {
    Privacy.Private -> "Only you"
    Privacy.Friends -> "Friends"
    Privacy.Group -> "Group"
}

private fun visibilityCaption(p: Privacy): String = when (p) {
    Privacy.Private -> "No one else can see this post."
    Privacy.Friends -> "People you've added as friends can see this."
    Privacy.Group -> "Your study groups can see this."
}

/**
 * "Edit session": the post's preview and its metadata in one sheet. Nothing is
 * written until Save changes, which updates this session's existing row (same
 * id) and queues the push — it never inserts a second post.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditSessionSheet(
    session: Session,
    onDismiss: () -> Unit,
    onSaved: (Session) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember(session.id) { mutableStateOf(session.note.orEmpty()) }
    var tag by remember(session.id) { mutableStateOf(session.tag) }
    var privacy by remember(session.id) { mutableStateOf(session.privacy) }
    var song by remember(session.id) { mutableStateOf(session.song) }
    var noteOpen by remember(session.id) { mutableStateOf(false) }
    var pickingTag by remember(session.id) { mutableStateOf(false) }
    var pickingSong by remember(session.id) { mutableStateOf(false) }
    var pickingVisibility by remember(session.id) { mutableStateOf(false) }
    var viewingPeople by remember(session.id) { mutableStateOf(false) }
    var saving by remember(session.id) { mutableStateOf(false) }

    val tags by Prefs.tags.collectAsStateWithLifecycle(initialValue = emptyList())
    val emoji by Prefs.tagEmoji.collectAsStateWithLifecycle(initialValue = emptyMap())

    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = 20.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(44.dp)) {
                Text(
                    "Edit session",
                    style = LatentTypography.serif.copy(fontSize = 26.sp, lineHeight = 32.sp),
                    color = LatentColors.Paper,
                    modifier = Modifier.align(Alignment.Center),
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, CircleShape)
                        .clickable(enabled = !saving, onClick = onDismiss)
                        .semantics { contentDescription = "Close" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NativeIcons.Close, contentDescription = null, tint = LatentColors.Paper, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(12.dp))

            SessionPreviewCard(
                session = session,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )

            Spacer(Modifier.height(16.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp)),
            ) {
                // Tag chips row: current tag (or prompt) with chevron through to the picker.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { pickingTag = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        val selected = tag
                        if (selected != null) {
                            TagChip(
                                label = emoji[selected]?.let { "$it  $selected" } ?: selected,
                                tag = selected,
                                selected = true,
                            )
                        } else {
                            Text(
                                "Add a tag",
                                style = LatentTypography.sans.copy(fontSize = 14.sp),
                                color = LatentColors.Text2,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(NativeIcons.ChevronRight, contentDescription = null, tint = LatentColors.Text3, modifier = Modifier.size(18.dp))
                }
                Hairline()

                // Note row: reveals the same caption field the editor uses.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { noteOpen = !noteOpen }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        note.trim().ifBlank { "Add a note" },
                        Modifier.weight(1f),
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = if (note.isBlank()) LatentColors.Text2 else LatentColors.Paper,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        NativeIcons.ChevronDown,
                        contentDescription = null,
                        tint = LatentColors.Text3,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (noteOpen) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { if (it.length <= 120) note = it },
                        placeholder = {
                            Text(
                                "What were you working on?",
                                style = LatentTypography.sans.copy(fontSize = 14.sp),
                                color = LatentColors.Text3,
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LatentColors.Accent,
                            unfocusedBorderColor = LatentColors.Border,
                            focusedContainerColor = LatentColors.Surface,
                            unfocusedContainerColor = LatentColors.Surface,
                            cursorColor = LatentColors.Accent,
                            focusedTextColor = LatentColors.Paper,
                            unfocusedTextColor = LatentColors.Paper,
                        ),
                        textStyle = LatentTypography.sans.copy(fontSize = 14.sp),
                    )
                }
                Hairline()

                // Song row: the existing catalog picker sheet does the choosing.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { pickingSong = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        song?.let { "${it.artist} · ${it.title}" } ?: "Add a song",
                        Modifier.weight(1f),
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = if (song == null) LatentColors.Text2 else LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(NativeIcons.ChevronRight, contentDescription = null, tint = LatentColors.Text3, modifier = Modifier.size(18.dp))
                }
                Hairline()

                // People row: shows the people already tagged (read-only: the shared
                // backend exposes no tagging write from this build).
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            if (session.taggedPeople.isNotEmpty()) viewingPeople = true
                            else Toast.makeText(context, "Tagging people isn't available yet.", Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Tag people",
                        Modifier.weight(1f),
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = if (session.taggedPeople.isEmpty()) LatentColors.Text2 else LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(NativeIcons.ChevronRight, contentDescription = null, tint = LatentColors.Text3, modifier = Modifier.size(18.dp))
                }
            }

            Spacer(Modifier.height(12.dp))

            // Visibility pill.
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                    .clickable(role = Role.Button) { pickingVisibility = true }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (privacy == Privacy.Private) NativeIcons.Lock else NativeIcons.Globe,
                    contentDescription = null,
                    tint = LatentColors.Text2,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    visibilityLabel(privacy),
                    style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                    color = LatentColors.Paper,
                )
                Spacer(Modifier.width(4.dp))
                Icon(NativeIcons.ChevronDown, contentDescription = null, tint = LatentColors.Text3, modifier = Modifier.size(15.dp))
            }

            Spacer(Modifier.height(18.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (saving) LatentColors.Text3 else LatentColors.Accent)
                    .clickable(enabled = !saving) {
                        saving = true
                        scope.launch {
                            val repo = SessionRepository(AppDatabase.instance)
                            val fresh = runCatching { repo.get(session.id) }.getOrNull() ?: session
                            val updated = fresh.copy(
                                note = note.trim().ifBlank { null },
                                tag = tag?.takeIf { it.isNotBlank() },
                                privacy = privacy,
                                song = song,
                            )
                            runCatching {
                                repo.save(updated)
                                repo.pushDirty()
                            }.onFailure {
                                Toast.makeText(context, "Couldn't save changes.", Toast.LENGTH_SHORT).show()
                            }
                            SocialRepository.shared.poke()
                            onSaved(updated)
                            onDismiss()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (saving) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = LatentColors.OnAccent, strokeWidth = 2.dp)
                } else {
                    Text(
                        "Save changes",
                        style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                        color = LatentColors.OnAccent,
                    )
                }
            }
        }
    }

    if (pickingTag) {
        TagPickerSheet(
            current = tag,
            tags = tags,
            emoji = emoji,
            onPick = {
                tag = it
                pickingTag = false
            },
            onDismiss = { pickingTag = false },
        )
    }
    if (pickingSong) {
        SongPickerSheet(
            current = song,
            onPick = {
                song = it
                pickingSong = false
            },
            onDismiss = { pickingSong = false },
        )
    }
    if (pickingVisibility) {
        VisibilityPickerSheet(
            current = privacy,
            onPick = {
                privacy = it
                pickingVisibility = false
            },
            onDismiss = { pickingVisibility = false },
        )
    }
    if (viewingPeople) {
        InThisPostSheet(
            people = session.taggedPeople,
            onDismiss = { viewingPeople = false },
        )
    }
}

@Composable
private fun Hairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(LatentColors.Border))
}

/** A tag chip in the editor's visual language: the subject's colour, readable text. */
@Composable
private fun TagChip(label: String, tag: String, selected: Boolean) {
    val tint = tagColor(tag)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) tint else LatentColors.Surface)
            .border(1.dp, if (selected) Color.Transparent else LatentColors.Border, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!selected) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = if (selected) readableOn(tint) else LatentColors.Paper,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TagPickerSheet(
    current: String?,
    tags: List<String>,
    emoji: Map<String, String>,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text("Tag", style = LatentTypography.serif.copy(fontSize = 26.sp), color = LatentColors.Paper)
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TagChoiceChip("No tag", current == null, onClick = { onPick(null) })
                tags.forEach { t ->
                    val label = emoji[t]?.let { "$it  $t" } ?: t
                    TagChoiceChip(label, current == t, tint = tagColor(t), onClick = { onPick(t) })
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TagChoiceChip(
    label: String,
    selected: Boolean,
    tint: Color = LatentColors.Accent,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) tint else LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label != "No tag") {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (selected) readableOn(tint) else tint))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = if (selected) readableOn(tint) else LatentColors.Paper,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VisibilityPickerSheet(
    current: Privacy,
    onPick: (Privacy) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text("Who can see this?", style = LatentTypography.serif.copy(fontSize = 26.sp), color = LatentColors.Paper)
            Spacer(Modifier.height(10.dp))
            Privacy.entries.forEach { p ->
                val selected = p == current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.RadioButton) { onPick(p) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (selected) LatentColors.Accent else LatentColors.Control),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (p == Privacy.Private) NativeIcons.Lock else NativeIcons.Globe,
                            contentDescription = null,
                            tint = if (selected) LatentColors.OnAccent else LatentColors.Paper,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            visibilityLabel(p),
                            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                            color = LatentColors.Paper,
                        )
                        Text(
                            visibilityCaption(p),
                            style = LatentTypography.sans.copy(fontSize = 13.sp),
                            color = LatentColors.Text2,
                        )
                    }
                    if (selected) {
                        Icon(NativeIcons.Check, contentDescription = "Selected", tint = LatentColors.Accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun SessionPreviewCard(session: Session, modifier: Modifier = Modifier) {
    val uri = remember(session.videoLocalPath, session.videoRemoteUrl) {
        session.videoLocalPath?.let(::File)?.takeIf { it.exists() }?.let(Uri::fromFile)
            ?: session.videoRemoteUrl?.let(Uri::parse)
    }
    Box(
        modifier
            .fillMaxWidth(0.56f)
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black),
    ) {
        val thumb: Any? = remember(session.thumbnailLocalPath) {
            session.thumbnailLocalPath?.let(::File)?.takeIf { it.exists() }
        } ?: session.thumbnailRemoteUrl
        if (thumb != null) {
            AsyncImage(
                model = thumb,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            tagColor(session.tag, session.tagColor).copy(alpha = 0.3f),
                            Color(0xFF2A2320),
                            LatentColors.Ink,
                        )
                    )
                )
            )
        }
        if (uri != null) {
            FitVideoSurface(uri, Modifier.fillMaxSize())
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(110.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)))),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Text(
                formatDuration(session.durationSec),
                style = LatentTypography.serif.copy(fontSize = 28.sp, lineHeight = 32.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                timeRange(session.startedAtSec, session.durationSec),
                style = LatentTypography.sans.copy(fontSize = 12.sp),
                color = LatentColors.Paper.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Muted looping preview of the whole clip, letterboxed inside the 9:16 card
 * rather than cropped, so a sideways recording is visible end to end.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun FitVideoSurface(uri: Uri, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            repeatMode = Player.REPEAT_MODE_ALL
            volume = 0f
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                this.player = player
            }
        },
        update = { view ->
            view.player = player
            view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            view.setBackgroundColor(android.graphics.Color.BLACK)
        },
        modifier = modifier,
    )
}
