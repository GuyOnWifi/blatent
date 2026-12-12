package com.blatant.latent.feature.group

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.GroupBoard
import com.blatant.latent.data.GroupStanding
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.home.Avatar
import com.blatant.latent.feature.home.LatentCard
import com.blatant.latent.feature.home.LiveNowCard
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Midnight on the most recent Sunday, local time: where this week's race starts. */
private fun weekStartSec(): Long {
    val zone = ZoneId.systemDefault()
    return LocalDate.now(zone)
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        .atStartOfDay(zone)
        .toEpochSecond()
}

/**
 * The Study Group: who's locked in now, a race of this week's hours, and the
 * leaderboard. Friends who aren't recording get a Nudge, a gentle hand on the
 * shoulder that says "come lock in with us".
 */
@Composable
fun StudyGroupScreen(nav: NavHostController) {
    val repo = SocialRepository.shared
    val weekStart = remember { weekStartSec() }
    val board by remember { repo.groupBoard(weekStart) }
        .collectAsState(initial = GroupBoard(emptyList(), emptyMap(), null, weekStart))
    val live by remember { repo.liveNow() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val signedIn = rememberSignedIn()

    var toastHandle by remember { mutableStateOf<String?>(null) }
    // the last handle nudged, kept so the toast still reads right while it fades out
    var lastNudged by remember { mutableStateOf("") }
    LaunchedEffect(toastHandle) {
        if (toastHandle != null) {
            delay(2600)
            toastHandle = null
        }
    }

    Box(Modifier.fillMaxSize().background(LatentColors.Ink).statusBarsPadding()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "title") {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = LatentColors.Text2,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .clip(CircleShape)
                            .clickable { nav.popBackStack() }
                            .padding(8.dp),
                    )
                    Text(
                        "Study Group",
                        style = LatentTypography.serif,
                        color = LatentColors.Paper,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
            item(key = "live") {
                LiveNowCard(
                    users = live,
                    emptyText = if (signedIn == true) "Nobody's recording right now." else "Sign in to see who's locked in.",
                )
            }
            item(key = "board") {
                LatentCard {
                    Column(Modifier.padding(vertical = 18.dp)) {
                        if (signedIn == false) {
                            BoardEmpty(
                                "Your study group's week shows up here once you sign in.",
                                action = if (Supabase.enabled) "Sign in" else null,
                                onAction = { AuthPrompt.show() },
                            )
                        } else if (board.standings.isEmpty()) {
                            BoardEmpty("Nobody has logged time this week yet. Be the first line on the chart.")
                        } else {
                            RaceChart(
                                board,
                                Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 18.dp),
                            )
                            Spacer(Modifier.height(18.dp))
                            val leader = board.standings.first().totalSec.coerceAtLeast(1)
                            board.standings.forEachIndexed { i, s ->
                                LeaderRow(
                                    rank = i + 1,
                                    standing = s,
                                    shareOfLeader = s.totalSec.toFloat() / leader,
                                    isMe = s.handle == board.meHandle,
                                    onNudge = {
                                        lastNudged = s.handle
                                        toastHandle = s.handle
                                        scope.launch { repo.nudge(s.handle) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = toastHandle != null,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp),
        ) {
            NudgeToast(lastNudged)
        }
    }
}

@Composable
private fun BoardEmpty(body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(body, style = LatentTypography.sans, color = LatentColors.Text2)
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            Text(
                action,
                style = LatentTypography.sansSemibold,
                color = LatentColors.OnAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(LatentColors.Accent)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * One running-total line per person across Sunday to Saturday. You're the
 * butter line, friends are grays (lighter the higher they rank). Lines stop at
 * today, since tomorrow hasn't been earned yet. Curves are smoothed with
 * horizontal-tangent cubics so the race reads as motion, not a staircase.
 */
@Composable
private fun RaceChart(board: GroupBoard, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val labelStyle = LatentTypography.mono.copy(fontSize = 10.sp, color = LatentColors.Text3)
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val start = java.time.Instant.ofEpochSecond(board.weekStartSec).atZone(zone).toLocalDate()
    val lastDay = (today.toEpochDay() - start.toEpochDay()).toInt().coerceIn(0, 6)

    // draw friends first (dimmest at the back), you last so you're on top
    val order = board.standings.map { it.handle }
    val maxTotal = board.daily.values.maxOfOrNull { it[lastDay] }?.coerceAtLeast(3600) ?: 3600

    Canvas(modifier) {
        val labelH = 18.dp.toPx()
        val chartH = size.height - labelH
        val stepX = size.width / 6f
        val gridColor = LatentColors.Border

        // faint horizontal guides
        for (i in 1..3) {
            val y = chartH * i / 4f
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        // S M T W T F S
        "SMTWTFS".forEachIndexed { i, c ->
            val layout = measurer.measure(c.toString(), labelStyle)
            val x = (i * stepX - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
            drawText(layout, topLeft = Offset(x, size.height - layout.size.height))
        }

        fun pathFor(series: LongArray): Path {
            val p = Path()
            var prev = Offset(0f, chartH)
            p.moveTo(prev.x, prev.y)
            for (d in 0..lastDay) {
                val pt = Offset(d * stepX, chartH - (series[d].toFloat() / maxTotal) * (chartH - 6.dp.toPx()))
                if (d == 0) {
                    p.lineTo(pt.x, pt.y)
                } else {
                    val mid = (prev.x + pt.x) / 2f
                    p.cubicTo(mid, prev.y, mid, pt.y, pt.x, pt.y)
                }
                prev = pt
            }
            return p
        }

        val friends = order.filter { it != board.meHandle }
        friends.asReversed().forEachIndexed { idx, handle ->
            val series = board.daily[handle] ?: return@forEachIndexed
            // rank 1 among friends is brightest
            val rank = friends.size - 1 - idx
            val alpha = (0.75f - rank * 0.12f).coerceAtLeast(0.25f)
            drawPath(
                pathFor(series),
                color = LatentColors.Paper.copy(alpha = alpha),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        board.meHandle?.let { me ->
            board.daily[me]?.let { series ->
                drawPath(
                    pathFor(series),
                    color = LatentColors.Accent,
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

@Composable
private fun LeaderRow(
    rank: Int,
    standing: GroupStanding,
    shareOfLeader: Float,
    isMe: Boolean,
    onNudge: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$rank",
            style = LatentTypography.mono,
            color = LatentColors.Text3,
            modifier = Modifier.width(22.dp),
        )
        Avatar(standing.avatarUrl, standing.displayName.ifBlank { standing.handle }, 30.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "@${standing.handle}",
                    style = LatentTypography.sansSemibold,
                    color = if (isMe) LatentColors.Accent else LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!isMe && standing.lockedInNow != true) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Nudge",
                        style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                        color = LatentColors.Paper,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(LatentColors.Control)
                            .clickable(onClick = onNudge)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            TagBar(standing, Modifier.fillMaxWidth(0.82f * shareOfLeader.coerceIn(0.08f, 1f)).height(4.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            formatHm(standing.totalSec),
            style = LatentTypography.serif.copy(fontSize = 20.sp, lineHeight = 24.sp),
            color = LatentColors.Paper,
        )
    }
}

/**
 * The week split by tag: one rounded pill per tag, widths proportional to the
 * hours, with small gaps between them. The caller sizes the whole bar against
 * the week's leader, so a short week reads as a short bar.
 */
@Composable
private fun TagBar(standing: GroupStanding, modifier: Modifier) {
    val total = standing.totalSec.coerceAtLeast(1)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        standing.tagSplits.filter { it.second > 0 }.forEach { (tag, sec) ->
            Box(
                Modifier
                    .weight(sec.toFloat() / total)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(LatentTagPalette.forTag(tag)),
            )
        }
    }
}

/** "32h 54m" — hours and minutes, never seconds, for weekly totals. */
private fun formatHm(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

/** The floating "Nudged @rosie / to lock in" card with its butter hand tile. */
@Composable
private fun NudgeToast(handle: String) {
    Row(
        Modifier
            .padding(horizontal = 24.dp)
            .shadow(24.dp, RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(LatentColors.Accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PanTool, contentDescription = null, tint = LatentColors.OnAccent, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(14.dp))
        Box(Modifier.width(1.dp).height(40.dp).background(LatentColors.Border))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.padding(end = 8.dp)) {
            Text("Nudged @$handle", style = LatentTypography.sansSemibold.copy(fontSize = 18.sp), color = LatentColors.Paper)
            Text("to lock in", style = LatentTypography.sans, color = LatentColors.Text2)
        }
    }
}
