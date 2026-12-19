package com.blatant.latent.feature.session

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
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
import com.blatant.latent.feature.tags.TagsSheet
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

/** Whole hours stay short ("1h"), keeping the rest of the app's friendly units. */
private fun sessionDurationLabel(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return when {
        h > 0L && m == 0L && sec == 0L -> "${h}h"
        h > 0L -> "${h}h ${m}m"
        m > 0L && sec == 0L -> "${m}m"
        m > 0L -> "${m}m ${sec}s"
        else -> "${sec}s"
    }
}

/**
 * "Edit session": the post's preview and its metadata in one sheet. Nothing is
 * written until Save changes, which updates this session's existing row (same
 * id) and queues the push — it never inserts a second post.
 *
 * The video itself is never deleted or rewritten here. "Edit" hands off to the
 * existing story editor, which exports to its own file. "Cover" stays disabled:
 * the upload path is a one-shot create (existing media rows are skipped), so
 * there is no safe way to replace a posted thumbnail from this build.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditSessionSheet(
    session: Session,
    onDismiss: () -> Unit,
    onSaved: (Session) -> Unit,
    onEditVideo: (() -> Unit)? = null,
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
    val chipTags = remember(tags, tag) {
        val selected = tag
        if (selected != null && tags.none { it.equals(selected, ignoreCase = true) }) listOf(selected) + tags
        else tags
    }
    val canEditVideo = onEditVideo != null
    val availabilityNote = if (canEditVideo) {
        "Cover can't be changed for posted sessions yet."
    } else {
        "Video editing and cover changes aren't available here."
    }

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
            SessionPreviewCard(
                session = session,
                editEnabled = canEditVideo && !saving,
                closeEnabled = !saving,
                onEdit = { if (!saving) onEditVideo?.invoke() },
                onClose = { if (!saving) onDismiss() },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )

            Spacer(Modifier.height(14.dp))

            Text(
                sessionDurationLabel(session.durationSec),
                style = LatentTypography.serif.copy(fontSize = 32.sp, lineHeight = 36.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                timeRange(session.startedAtSec, session.endedAtOrFallbackSec),
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                availabilityNote,
                style = LatentTypography.sans.copy(fontSize = 12.sp),
                color = LatentColors.Text3,
            )

            Spacer(Modifier.height(14.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp)),
            ) {
                // Tag row: icon, horizontally scrolling chips, chevron to the Tags sheet.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        NativeIcons.Tag,
                        contentDescription = null,
                        tint = LatentColors.Text3,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (chipTags.isEmpty()) {
                            Text(
                                "Add a tag",
                                style = LatentTypography.sans.copy(fontSize = 14.sp),
                                color = LatentColors.Text2,
                            )
                        } else {
                            chipTags.forEach { t ->
                                val selected = tag?.equals(t, ignoreCase = true) == true
                                TagChip(
                                    label = emoji[t]?.let { "$it  $t" } ?: t,
                                    tag = t,
                                    selected = selected,
                                    onClick = { tag = if (selected) null else t },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { pickingTag = true }
                            .semantics { contentDescription = "Choose tag" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            NativeIcons.ChevronRight,
                            contentDescription = null,
                            tint = LatentColors.Text3,
                            modifier = Modifier.size(18.dp),
                        )
                    }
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

                // People row: dimmed because the shared backend exposes no tagging
                // write from this build. Existing tagged people can still be viewed.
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
                        color = LatentColors.Text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        NativeIcons.ChevronRight,
                        contentDescription = null,
                        tint = LatentColors.Text3.copy(alpha = 0.6f),
                        modifier = Modifier.size(18.dp),
                    )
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
        TagsSheet(
            selectedTag = tag,
            onSelect = { tag = it },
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

/** A tag chip with its colour dot; the selected one is outlined in its own colour. */
@Composable
private fun TagChip(
    label: String,
    tag: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tint = tagColor(tag)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) tint.copy(alpha = 0.16f) else LatentColors.Surface)
            .border(
                if (selected) 1.5.dp else 1.dp,
                if (selected) tint else LatentColors.Border,
                RoundedCornerShape(50),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = if (selected) LatentColors.Paper else LatentColors.Text2,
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
private fun SessionPreviewCard(
    session: Session,
    editEnabled: Boolean,
    closeEnabled: Boolean,
    onEdit: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
        val localClip = remember(session.videoLocalPath) {
            session.videoLocalPath?.takeIf { File(it).exists() }
        }
        val fallbackFrame = rememberLocalVideoFrame(
            source = if (thumb == null) localClip else null,
            cacheKey = "session-cover-" + session.id,
        )
        if (uri != null) {
            FitVideoSurface(
                uri,
                modifier = Modifier.fillMaxSize(),
                cover = { fit ->
                    SessionPreviewCover(thumb, fallbackFrame, session, fit, Modifier.fillMaxSize())
                },
            )
        } else {
            SessionPreviewCover(thumb, fallbackFrame, session, fit = true, modifier = Modifier.fillMaxSize())
        }

        // Soft top/bottom scrims keep the floating controls legible.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(76.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent))),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(76.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f)))),
        )

        // Pencil "Edit" pill, top-left: hands off to the existing story editor.
        Row(
            Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.52f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                .clickable(enabled = editEnabled, role = Role.Button, onClick = onEdit)
                .semantics { contentDescription = if (editEnabled) "Edit" else "Edit, unavailable" }
                .alpha(if (editEnabled) 1f else 0.5f)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(NativeIcons.PencilLine, contentDescription = null, tint = LatentColors.Paper, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                "Edit",
                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                color = LatentColors.Paper,
            )
        }

        // Round close button, top-right.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.52f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                .clickable(enabled = closeEnabled, role = Role.Button, onClick = onClose)
                .semantics { contentDescription = "Close" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(NativeIcons.Close, contentDescription = null, tint = LatentColors.Paper, modifier = Modifier.size(16.dp))
        }

        // "Cover" pill, bottom-centre. Disabled: there is no safe upload path to
        // replace a posted thumbnail (the media upload is create-only/idempotent).
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.52f))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                .semantics { contentDescription = "Cover, unavailable" }
                .padding(horizontal = 13.dp, vertical = 6.dp),
        ) {
            Text(
                "Cover",
                style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                color = LatentColors.Paper.copy(alpha = 0.5f),
            )
        }
    }
}

@Composable
private fun SessionPreviewCover(
    thumb: Any?,
    frame: ImageBitmap?,
    session: Session,
    fit: Boolean,
    modifier: Modifier,
) {
    val scale = if (fit) ContentScale.Fit else ContentScale.Crop
    when {
        thumb != null -> AsyncImage(
            model = thumb,
            contentDescription = null,
            contentScale = scale,
            modifier = modifier,
        )
        frame != null -> Image(
            bitmap = frame,
            contentDescription = null,
            contentScale = scale,
            modifier = modifier,
        )
        else -> Box(
            modifier.background(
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
}

/**
 * Muted looping preview of the whole clip, letterboxed inside the 9:16 card
 * rather than cropped, so a sideways recording is visible end to end. The
 * poster/frame [cover] sits above it until the first frame is actually rendered.
 */
@Composable
private fun FitVideoSurface(
    uri: Uri,
    modifier: Modifier = Modifier,
    cover: (@Composable (Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            repeatMode = Player.REPEAT_MODE_ALL
            volume = 0f
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    CoveredVideo(
        player = player,
        mediaKey = uri,
        modifier = modifier,
        fitHint = true,
        autoFit = false,
        prepare = true,
        cover = cover,
    )
}
