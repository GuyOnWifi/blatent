package com.blatant.latent.feature.edit

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import com.blatant.latent.R
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.InviteRepository
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.session.CoveredVideo
import com.blatant.latent.feature.session.LocalVideoFrameCover
import com.blatant.latent.feature.session.rememberLocalVideoFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class ShareWeekSummary(
    val totalSec: Long,
    /** Sunday through Saturday; true when that day has at least one logged session. */
    val activeDays: List<Boolean>,
)

/** "This week" on the Share preview card: total time and seven day boxes. */
internal fun shareWeekSummary(
    sessions: List<Session>,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): ShareWeekSummary {
    // Sunday-first, matching the streak week elsewhere in the app.
    val start = today.minusDays((today.dayOfWeek.value % 7).toLong())
    val end = start.plusDays(6)
    val sums = LongArray(7)
    for (s in sessions) {
        val day = Instant.ofEpochSecond(s.startedAtSec).atZone(zone).toLocalDate()
        if (day.isBefore(start) || day.isAfter(end)) continue
        val index = (day.toEpochDay() - start.toEpochDay()).toInt()
        if (index in 0..6) sums[index] += s.durationSec.coerceAtLeast(0)
    }
    return ShareWeekSummary(totalSec = sums.sum(), activeDays = sums.map { it > 0L })
}

/**
 * The Share screen after a session is posted: a preview card with this week's
 * summary, invite actions and (installed) share targets.
 */
@Composable
internal fun ShareScreen(session: Session, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onClose)

    var summary by remember(session.id) { mutableStateOf(ShareWeekSummary(0L, List(7) { false })) }
    var streakWeeks by remember(session.id) { mutableStateOf(0) }
    LaunchedEffect(session.id) {
        val repo = SessionRepository(AppDatabase.instance)
        val all = runCatching { repo.sessions.first() }.getOrDefault(emptyList())
        val merged = if (all.any { it.id == session.id }) all else all + session
        summary = shareWeekSummary(merged)
        streakWeeks = runCatching { StatsRepository(AppDatabase.instance).streakWeeks(all) }.getOrDefault(0)
    }

    // Re-read installed apps on resume so installing/removing a target updates the grid.
    var availableTargets by remember { mutableStateOf(ShareTarget.available(context).toSet()) }
    var smsAvailable by remember { mutableStateOf(hasMessagingApp(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                availableTargets = ShareTarget.available(context).toSet()
                smsAvailable = hasMessagingApp(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val videoPath = remember(session.videoLocalPath) {
        session.videoLocalPath?.takeIf { File(it).exists() && File(it).length() > 0 }
    }
    val exporter = remember { VideoExporter(context) }
    var exported by remember { mutableStateOf<Pair<StorySpec, ExportResult>?>(null) }
    var exportProgress by remember { mutableStateOf<Float?>(null) }

    val spec = remember(session, streakWeeks) {
        StorySpec(
            durationSec = session.durationSec,
            startedAtSec = session.startedAtSec,
            tag = session.tag,
            streakWeeks = streakWeeks,
            endedAtSec = session.endedAtOrFallbackSec,
        )
    }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun withExport(then: suspend (File) -> Unit) {
        if (exportProgress != null) return
        scope.launch {
            val cached = exported?.takeIf { it.first == spec }?.second
            val result = cached ?: try {
                exportProgress = 0f
                exporter.export(session.id, videoPath, spec) { p -> exportProgress = p }
                    .also { exported = spec to it }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                toast("Export failed: ${t.message}")
                null
            } finally {
                exportProgress = null
            }
            if (result != null) {
                if (!result.burnedOverlays && cached == null) toast("Shared without stickers")
                then(result.file)
            }
        }
    }

    var inviteBusy by remember { mutableStateOf(false) }
    fun withInviteLink(use: (String) -> Unit) {
        if (inviteBusy) return
        inviteBusy = true
        scope.launch {
            val link = runCatching {
                val state = InviteRepository.load()
                val code = state?.let { InviteRepository.ensureCode(it)?.code ?: it.code }
                code?.let { InviteRepository.linkFor(it) }
            }.getOrNull()
            inviteBusy = false
            if (link == null) {
                toast("Couldn't load your invite code. Check your connection and try again.")
            } else {
                use(link)
            }
        }
    }

    fun inviteLine(link: String): String =
        "${context.getString(R.string.invite_sender)}: come lock in with me on Latent. " +
            "Prop your phone up, hit record, and watch the hours stack up. $link"

    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .windowInsetsPadding(com.blatant.latent.feature.record.TopSafeInsets),
    ) {
        // Header: centred serif "Share." with the gold period, close on the right.
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                .height(44.dp),
        ) {
            AccentPeriodText(
                text = "Share",
                style = LatentTypography.serif.copy(fontSize = 32.sp, lineHeight = 36.sp),
                color = LatentColors.Paper,
                modifier = Modifier.align(Alignment.Center),
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .clickable(role = Role.Button, onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(NativeIcons.Close, contentDescription = "Close", tint = LatentColors.Paper, modifier = Modifier.size(19.dp))
            }
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(4.dp))
            SharePreviewCard(
                session = session,
                summary = summary,
                exportProgress = exportProgress,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(22.dp))

            SectionTitle("Invite friends")
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top,
            ) {
                if (smsAvailable) {
                    ShareAction("Messages", onClick = {
                        withInviteLink { link ->
                            val sms = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
                                .putExtra("sms_body", inviteLine(link))
                            if (runCatching { context.startActivity(sms) }.isFailure) {
                                toast("No messaging app to send the invite with.")
                            }
                        }
                    }) {
                        GlyphTile(NativeIcons.ChatBubble)
                    }
                }
                ShareAction("Copy link", onClick = {
                    withInviteLink { link ->
                        val copied = runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Latent invite link", link))
                        }.isSuccess
                        toast(if (copied) "Link copied." else "Couldn't copy your link. Try again.")
                    }
                }) {
                    GlyphTile(NativeIcons.Link)
                }
                ShareAction("More", onClick = {
                    withInviteLink { link ->
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, inviteLine(link))
                        if (runCatching { context.startActivity(Intent.createChooser(send, null)) }.isFailure) {
                            toast("Couldn't open the share sheet.")
                        }
                    }
                }) {
                    GlyphTile(NativeIcons.MoreHoriz)
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionTitle("Share")
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top,
            ) {
                listOf(ShareTarget.Instagram, ShareTarget.Snapchat)
                    .filter { it in availableTargets }
                    .forEach { target ->
                        ShareAction(target.label, onClick = {
                            withExport { file -> Sharing.send(context, file, target) }
                        }) {
                            ShareGlyph(target, size = 54.dp)
                        }
                    }
                ShareAction("Copy video", onClick = {
                    withExport { file ->
                        val ok = Sharing.copyToClipboard(context, file)
                        toast(if (ok) "Video copied." else "Couldn't copy video.")
                    }
                }) {
                    GlyphTile(icon = null, custom = {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = LatentColors.Paper, modifier = Modifier.size(24.dp))
                    })
                }
                ShareAction("Save", onClick = {
                    withExport { file ->
                        val uri = runCatching { Sharing.saveToPhotos(context, file) }.getOrNull()
                        toast(if (uri != null) "Saved to Photos" else "Couldn't save")
                    }
                }) {
                    GlyphTile(icon = null, custom = {
                        Icon(Icons.Rounded.Download, contentDescription = null, tint = LatentColors.Paper, modifier = Modifier.size(24.dp))
                    })
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun hasMessagingApp(context: Context): Boolean {
    val default = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
    if (!default.isNullOrBlank()) return true
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
    return runCatching { context.packageManager.resolveActivity(intent, 0) != null }.getOrDefault(false)
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth(),
        style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 26.sp),
        color = LatentColors.Paper,
        textAlign = TextAlign.Start,
    )
}

@Composable
private fun ShareAction(label: String, onClick: () -> Unit, glyph: @Composable () -> Unit) {
    Column(
        Modifier
            .width(74.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) { glyph() }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = LatentTypography.sans.copy(fontSize = 12.sp),
            color = LatentColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun GlyphTile(icon: androidx.compose.ui.graphics.vector.ImageVector?, custom: (@Composable () -> Unit)? = null) {
    Box(
        Modifier
            .size(54.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(13.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (custom != null) custom()
        else if (icon != null) {
            Icon(icon, contentDescription = null, tint = LatentColors.Paper, modifier = Modifier.size(23.dp))
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun SharePreviewCard(
    session: Session,
    summary: ShareWeekSummary,
    exportProgress: Float?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val localPath = remember(session.videoLocalPath) {
        session.videoLocalPath?.takeIf { File(it).exists() && File(it).length() > 0 }
    }
    val uri = remember(localPath, session.videoRemoteUrl) {
        localPath?.let { Uri.fromFile(File(it)) }
            ?: session.videoRemoteUrl?.let { Uri.parse(it) }
    }
    val player = remember(uri) {
        uri?.let { mediaUri ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(mediaUri))
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
                playWhenReady = true
            }
        }
    }
    DisposableEffect(player) {
        onDispose { runCatching { player?.release() } }
    }
    val thumb: Any? = remember(session.thumbnailLocalPath) {
        session.thumbnailLocalPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
    } ?: session.thumbnailRemoteUrl
    val frame = rememberLocalVideoFrame(
        source = if (thumb == null) localPath else null,
        cacheKey = "share-cover-${session.id}",
    )

    Box(
        modifier
            .fillMaxWidth(0.74f)
            .aspectRatio(4f / 5f)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black),
    ) {
        val cover: @Composable (Boolean) -> Unit = { fit ->
            when {
                thumb != null -> AsyncImage(
                    model = thumb,
                    contentDescription = null,
                    contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                frame != null -> LocalVideoFrameCover(frame, fit, Modifier.fillMaxSize())
                else -> Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(listOf(Color(0xFF2A2724), LatentColors.Surface, LatentColors.Ink))
                        )
                )
            }
        }
        if (player != null) {
            CoveredVideo(
                player = player,
                mediaKey = uri,
                modifier = Modifier.fillMaxSize(),
                fitHint = false,
                autoFit = true,
                prepare = true,
                cover = cover,
            )
        } else {
            cover(false)
        }
        // Scrim so the summary and wordmark read over bright footage.
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color(0xB3000000)))),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(14.dp),
        ) {
            Text(
                "THIS WEEK",
                style = LatentTypography.mono.copy(fontSize = 9.sp, letterSpacing = 1.4.sp),
                color = LatentColors.Paper.copy(alpha = 0.7f),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                formatDuration(summary.totalSec),
                style = LatentTypography.serif.copy(fontSize = 25.sp, lineHeight = 29.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                summary.activeDays.forEach { active ->
                    Box(
                        Modifier
                            .size(16.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (active) LatentColors.Accent else Color.White.copy(alpha = 0.2f)),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            AccentPeriodText(
                text = "Latent",
                style = LatentTypography.serif.copy(fontSize = 20.sp, lineHeight = 24.sp),
                color = LatentColors.Paper,
            )
        }
        if (exportProgress != null) {
            Box(
                Modifier.fillMaxSize().background(Color(0xB30E0D0C)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Exporting", style = LatentTypography.serif.copy(fontSize = 22.sp), color = LatentColors.Paper)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${(exportProgress * 100).toInt()}%",
                        style = LatentTypography.mono,
                        color = LatentColors.Text2,
                    )
                }
            }
        }
    }
}
