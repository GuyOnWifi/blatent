package com.blatant.latent.feature.record

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.tagColor
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.profile.PosterFrames
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DraftDateFormat = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())

/**
 * The Drafts sheet over Record: every unposted session kept on this phone,
 * newest first. Tapping one opens the editor to post it; deleting asks first.
 * Drafts never leave the phone until posted (see DraftRules).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DraftsSheet(
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val repo = remember { SessionRepository(AppDatabase.instance) }
    val drafts by remember { repo.drafts }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<Session?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Box(Modifier.fillMaxWidth()) {
                AccentPeriodText(
                    text = "Drafts",
                    style = LatentTypography.serif.copy(fontSize = 26.sp, lineHeight = 32.sp),
                    color = LatentColors.Paper,
                    modifier = Modifier.align(Alignment.Center),
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(LatentColors.Paper.copy(alpha = 0.10f))
                        .clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NativeIcons.Close,
                        contentDescription = "Close",
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Drafts are stored locally on your phone. If you delete the app, your drafts will be deleted.",
                style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = LatentColors.Text2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
            Spacer(Modifier.height(18.dp))

            if (drafts.isEmpty()) {
                DraftsEmptyState()
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    drafts.forEach { session ->
                        DraftRow(
                            session = session,
                            onOpen = { onOpen(session.id) },
                            onDelete = { pendingDelete = session },
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { session ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = LatentColors.Surface,
            title = {
                Text(
                    "Delete draft?",
                    style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = LatentColors.Paper,
                )
            },
            text = {
                Text(
                    "This draft and its video will be deleted from your phone.",
                    style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch { repo.delete(session.id) }
                }) {
                    Text("Delete", style = LatentTypography.sansSemibold, color = LatentColors.Recording)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", style = LatentTypography.sansSemibold, color = LatentColors.Text2)
                }
            },
        )
    }
}

@Composable
private fun DraftsEmptyState() {
    Column(
        Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            NativeIcons.Drafts,
            contentDescription = null,
            tint = LatentColors.Text3,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "No drafts",
            style = LatentTypography.sansSemibold.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Recordings you keep without posting show up here.",
            style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
            color = LatentColors.Text2,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DraftRow(
    session: Session,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(LatentColors.Control.copy(alpha = 0.65f))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DraftThumbnail(session)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val tag = session.tag?.takeIf { it.isNotBlank() }
            if (tag != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(tagColor(tag, session.tagColor)),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        tag,
                        style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                        color = LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    "Untagged",
                    style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                    color = LatentColors.Text2,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                remember(session.startedAtSec) { draftDate(session.startedAtSec) },
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
            )
        }
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                NativeIcons.Trash,
                contentDescription = "Delete draft",
                tint = LatentColors.Text2,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun draftDate(epochSec: Long): String =
    Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault()).toLocalDate()
        .format(DraftDateFormat)

/**
 * A draft's poster: its local thumbnail file when there is one, otherwise a
 * frame pulled from the local clip (cached by PosterFrames). Shared by the
 * Drafts sheet rows and the Record screen's drafts button.
 */
@Composable
internal fun DraftPoster(session: Session, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val thumbFile = remember(session.thumbnailLocalPath) {
        session.thumbnailLocalPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
    }
    val frame by produceState<ImageBitmap?>(
        initialValue = PosterFrames.cached(session.id),
        key1 = session.id,
        key2 = thumbFile?.path,
    ) {
        if (thumbFile == null && value == null) {
            value = PosterFrames.load(context, session)
        }
    }
    Box(modifier) {
        when {
            thumbFile != null -> AsyncImage(
                model = thumbFile,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            frame != null -> Image(
                bitmap = frame!!,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun DraftThumbnail(session: Session) {
    Box(
        Modifier
            .size(72.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(LatentColors.Surface),
    ) {
        DraftPoster(session, Modifier.fillMaxSize())
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.62f))
                .padding(horizontal = 5.dp, vertical = 2.dp),
        ) {
            Text(
                formatDuration(session.durationSec),
                style = LatentTypography.mono.copy(fontSize = 10.sp),
                color = LatentColors.Paper,
            )
        }
    }
}

/**
 * Record's bottom-left drafts button when at least one draft exists: a small
 * rounded-square preview of the newest draft in place of the plain drafts icon.
 * Keeps the same 48dp circular touch target and turns upright sideways.
 */
@Composable
internal fun DraftsThumbnailButton(
    session: Session,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    uprightRotation: State<Float>? = null,
) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Session library" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .then(
                    if (uprightRotation != null) {
                        Modifier.uprightCounterRotation(uprightRotation)
                    } else Modifier
                )
                .clip(RoundedCornerShape(9.dp))
                .background(LatentColors.Control)
                .border(
                    1.dp,
                    LatentColors.Paper.copy(alpha = if (enabled) 0.24f else 0.12f),
                    RoundedCornerShape(9.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                NativeIcons.Drafts,
                contentDescription = null,
                tint = LatentColors.Paper.copy(alpha = 0.55f),
                modifier = Modifier.size(16.dp),
            )
            DraftPoster(session, Modifier.fillMaxSize())
        }
    }
}
