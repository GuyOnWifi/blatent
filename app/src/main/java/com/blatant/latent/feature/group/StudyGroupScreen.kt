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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.blatant.latent.R
import com.blatant.latent.core.LatentColors
import com.blatant.latent.feature.profile.HeatBucket
import com.blatant.latent.feature.profile.ProfileCalendar
import androidx.compose.ui.res.stringResource
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.GroupBoard
import com.blatant.latent.data.GroupMonth
import com.blatant.latent.data.GroupStanding
import com.blatant.latent.data.LiveNowState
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
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** A day of everyone's time together, in hours: Under 5h, 5–15h, 15–30h, 30–50h, 50h+. */
private fun groupHeatLevel(seconds: Long): Int = when {
    seconds <= 0 -> 0
    seconds < 5 * 3600 -> 1
    seconds < 15 * 3600 -> 2
    seconds < 30 * 3600 -> 3
    seconds < 50 * 3600 -> 4
    else -> 5
}

/** The same five buckets for every pass, so the calendar can skip recomposition. */
@Composable
private fun groupHeatLegend(): List<HeatBucket> {
    val under5 = stringResource(R.string.heat_under_5)
    val five15 = stringResource(R.string.heat_5_15)
    val fifteen30 = stringResource(R.string.heat_15_30)
    val thirty50 = stringResource(R.string.heat_30_50)
    val fiftyPlus = stringResource(R.string.heat_50_plus)
    return remember(under5, five15, fifteen30, thirty50, fiftyPlus) {
        listOf(
            HeatBucket(under5, 1),
            HeatBucket(five15, 2),
            HeatBucket(fifteen30, 3),
            HeatBucket(thirty50, 4),
            HeatBucket(fiftyPlus, 5),
        )
    }
}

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
    // null until the first answer: an empty board and a pending one must not read
    // the same, or a slow network says "nobody logged time" about a full week.
    // Retrying re-subscribes to a fresh query instead of trusting the stale one.
    var boardAttempt by remember { mutableIntStateOf(0) }
    val board by remember(boardAttempt) { repo.groupBoard(weekStart) }
        .collectAsStateWithLifecycle(initialValue = null)
    val liveNow by remember { repo.liveNow() }.collectAsStateWithLifecycle(initialValue = LiveNowState())
    val groupHeat = groupHeatLegend()
    val scope = rememberCoroutineScope()
    val signedIn = rememberSignedIn()

    val nudgeContext = androidx.compose.ui.platform.LocalContext.current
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
                Box(Modifier.fillMaxWidth().height(44.dp)) {
                    // House back button: 44dp Control circle, top-left, like the
                    // profile and history screens.
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Control)
                            .border(1.dp, LatentColors.Border, CircleShape)
                            .clickable(role = Role.Button) { nav.popBackStack() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = LatentColors.Paper,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        "Study Group",
                        style = LatentTypography.serif,
                        color = LatentColors.Paper,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
            item(key = "live") {
                // A failed or pending presence fetch must not read as "nobody is on":
                // say what we actually know. The card itself only takes copy.
                LiveNowCard(
                    users = liveNow.users,
                    emptyText = when {
                        liveNow.failed -> "Couldn't see who's live."
                        !liveNow.loaded -> "Checking who's on…"
                        signedIn == true -> "Nobody's recording right now."
                        else -> "Sign in to see who's locked in."
                    },
                )
            }
            item(key = "board") {
                LatentCard {
                    Column(Modifier.padding(vertical = 18.dp)) {
                        val week = board
                        if (signedIn == false) {
                            BoardEmpty(
                                "Your study group's week shows up here once you sign in.",
                                action = if (Supabase.enabled) "Sign in" else null,
                                onAction = { AuthPrompt.show() },
                            )
                        } else if (week == null) {
                            BoardEmpty("Reading this week's board…")
                        } else if (week.standings.isEmpty()) {
                            // A failed fetch is not an empty week: never claim nobody
                            // logged time when we simply didn't hear back.
                            if (week.failed || !week.loaded) {
                                BoardEmpty(
                                    "Couldn't read this week's board.",
                                    action = "Retry",
                                    onAction = { boardAttempt++ },
                                )
                            } else {
                                BoardEmpty("Nobody has logged time this week yet. Be the first line on the chart.")
                            }
                        } else {
                            if (week.failed) {
                                Text(
                                    "Couldn't refresh.",
                                    Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp),
                                    style = LatentTypography.mono.copy(fontSize = 11.sp),
                                    color = LatentColors.Text3,
                                )
                            }
                            val together = week.standings.sumOf { it.totalSec }
                            Column(Modifier.padding(horizontal = 18.dp)) {
                                Text(
                                    "This Week",
                                    style = LatentTypography.mono.copy(fontSize = 11.sp),
                                    color = LatentColors.Text3,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${formatHm(together)} together",
                                    style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 26.sp),
                                    color = LatentColors.Paper,
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            RaceChart(
                                week,
                                Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 18.dp),
                            )
                            Spacer(Modifier.height(18.dp))
                            Text(
                                "LEADERBOARD",
                                style = LatentTypography.mono.copy(fontSize = 11.sp),
                                color = LatentColors.Text3,
                                modifier = Modifier.padding(horizontal = 18.dp).padding(bottom = 6.dp),
                            )
                            val leader = week.standings.first().totalSec.coerceAtLeast(1)
                            week.standings.forEachIndexed { i, s ->
                                LeaderRow(
                                    rank = i + 1,
                                    standing = s,
                                    shareOfLeader = s.totalSec.toFloat() / leader,
                                    isMe = s.handle == week.meHandle,
                                    loggedToday = hasLoggedToday(week, s.handle),
                                    onNudge = {
                                        // only claim "Nudged" once the server agrees; it can refuse
                                        scope.launch {
                                            val why = repo.nudge(s.handle)
                                            if (why == null) {
                                                lastNudged = s.handle
                                                toastHandle = s.handle
                                            } else {
                                                android.widget.Toast.makeText(nudgeContext, why, android.widget.Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (signedIn == true) {
                item(key = "heatmap") {
                    var month by remember { mutableStateOf(YearMonth.now()) }
                    // Keep the month with its numbers: a late answer for November
                    // must never paint November's totals under December's heading.
                    var data by remember { mutableStateOf<Pair<YearMonth, GroupMonth?>?>(null) }
                    var monthFailed by remember { mutableStateOf(false) }
                    // Re-fetch the month's heatmap when the month changes or the week's
                    // logged time actually moves. Keyed on the board's shape rather than
                    // the board itself: every 30s poll makes a new GroupBoard (and fresh
                    // elapsedSec/live flags), so the whole 5,000-row query ran on each ping.
                    val boardShape = board?.let { it.standings.size to it.standings.sumOf { s -> s.totalSec } }
                    LaunchedEffect(month, boardShape) {
                        monthFailed = false
                        val fetched = repo.groupMonth(month)
                        data = month to fetched
                        monthFailed = fetched == null
                    }
                    val fresh = data?.takeIf { it.first == month }?.second
                    Column {
                        Text(
                            stringResource(R.string.group_time),
                            style = LatentTypography.serif.copy(fontSize = 22.sp),
                            color = LatentColors.Paper,
                            modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
                        )
                        if (monthFailed && fresh == null) {
                            Text(
                                "Couldn't read the group's month.",
                                Modifier.padding(start = 4.dp, bottom = 8.dp),
                                style = LatentTypography.mono.copy(fontSize = 11.sp),
                                color = LatentColors.Text3,
                            )
                        }
                        ProfileCalendar(
                            month = month,
                            secondsByDay = fresh?.secondsByDay ?: emptyMap(),
                            onMonthChange = { month = it },
                            levelOf = ::groupHeatLevel,
                            legend = groupHeat,
                            firstLogDay = fresh?.firstLogDay,
                        )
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

/** True when this member's cumulative line moved today, i.e. they logged time today. */
private fun hasLoggedToday(board: GroupBoard, handle: String): Boolean {
    val series = board.daily[handle] ?: return false
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val start = java.time.Instant.ofEpochSecond(board.weekStartSec).atZone(zone).toLocalDate()
    val todayIdx = (today.toEpochDay() - start.toEpochDay()).toInt().coerceIn(0, 6)
    val before = if (todayIdx == 0) 0L else series[todayIdx - 1]
    return series[todayIdx] > before
}

/** One series' cached paint: the path, its colour and stroke width in px. */
private class SeriesPaint(val path: Path, val color: Color, val width: Float)

/** Everything the race chart draws, built once per board/size rather than per frame. */
private class RaceGeometry(
    val guides: List<Offset>,
    val width: Float,
    val labels: List<Pair<androidx.compose.ui.text.TextLayoutResult, Offset>>,
    val series: List<SeriesPaint>,
)

/**
 * One running-total line per person across Sunday to Saturday. You're the
 * butter line, friends are grays (lighter the higher they rank). Lines stop at
 * today, since tomorrow hasn't been earned yet. Curves are smoothed with
 * horizontal-tangent cubics so the race reads as motion, not a staircase.
 * Each line is capped with the person's avatar, so the chart says who's who.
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

    // The tiny weekday labels never change; measure each glyph once.
    val weekLabels = remember(measurer, labelStyle) {
        "SMTWTFS".map { measurer.measure(it.toString(), labelStyle) }
    }

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val labelHpx = with(density) { 18.dp.toPx() }
        val topInset = with(density) { 6.dp.toPx() }

        // Paths, strokes and label offsets depend only on the board and the box;
        // caching them keeps the draw pass free of allocations per frame.
        val geometry = remember(board, widthPx, heightPx, lastDay, maxTotal) {
            val chartH = heightPx - labelHpx
            val stepX = widthPx / 6f
            val gridColor = LatentColors.Border

            fun pathFor(series: LongArray): Path {
                val p = Path()
                var prev = Offset(0f, chartH)
                p.moveTo(prev.x, prev.y)
                for (d in 0..lastDay) {
                    val pt = Offset(d * stepX, chartH - (series[d].toFloat() / maxTotal) * (chartH - topInset))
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
            val paints = mutableListOf<SeriesPaint>()
            friends.asReversed().forEachIndexed { idx, handle ->
                val series = board.daily[handle] ?: return@forEachIndexed
                // rank 1 among friends is brightest
                val rank = friends.size - 1 - idx
                val alpha = (0.75f - rank * 0.12f).coerceAtLeast(0.25f)
                paints += SeriesPaint(
                    path = pathFor(series),
                    color = LatentColors.Paper.copy(alpha = alpha),
                    width = with(density) { 2.dp.toPx() },
                )
            }
            board.meHandle?.let { me ->
                board.daily[me]?.let { series ->
                    paints += SeriesPaint(
                        path = pathFor(series),
                        color = LatentColors.Accent,
                        width = with(density) { 2.5.dp.toPx() },
                    )
                }
            }

            val labels = weekLabels.mapIndexed { i, layout ->
                val x = (i * stepX - layout.size.width / 2f).coerceIn(0f, (widthPx - layout.size.width).coerceAtLeast(0f))
                layout to Offset(x, heightPx - layout.size.height)
            }

            RaceGeometry(
                guides = (1..3).map { Offset(0f, chartH * it / 4f) },
                width = widthPx,
                labels = labels,
                series = paints,
            )
        }

        Canvas(Modifier.fillMaxSize()) {
            geometry.guides.forEach { drawLine(LatentColors.Border, it, Offset(geometry.width, it.y), strokeWidth = 1f) }
            geometry.labels.forEach { (layout, topLeft) -> drawText(layout, topLeft = topLeft) }
            geometry.series.forEach { paint ->
                drawPath(
                    paint.path,
                    color = paint.color,
                    style = Stroke(width = paint.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }

        // the same geometry, in dp, so the faces sit exactly on the line ends
        val marker = 28.dp
        val labelH = 18.dp
        val chartH = maxHeight - labelH
        val stepX = maxWidth / 6f
        val maxLeft = (maxWidth - marker).coerceAtLeast(0.dp)
        val maxTop = (chartH - marker).coerceAtLeast(0.dp)
        // you last, so your face is never hidden under a friend's
        board.standings.sortedBy { it.handle == board.meHandle }.forEach { standing ->
            val series = board.daily[standing.handle] ?: return@forEach
            val x = stepX * lastDay.toFloat()
            val y = chartH - (chartH - 6.dp) * (series[lastDay].toFloat() / maxTotal)
            Box(
                Modifier
                    .offset(x = (x - marker / 2).coerceIn(0.dp, maxLeft), y = (y - marker / 2).coerceIn(0.dp, maxTop))
                    .size(marker)
                    .border(1.5.dp, LatentColors.Ink, CircleShape)
                    .clearAndSetSemantics { contentDescription = "@${standing.handle}" },
            ) {
                Avatar(
                    standing.avatarUrl,
                    standing.displayName.ifBlank { standing.handle },
                    marker,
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
    loggedToday: Boolean,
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
                if (!isMe && !loggedToday) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Nudge",
                        style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                        color = LatentColors.Paper,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(LatentColors.Control)
                            .clickable(role = Role.Button, onClickLabel = "Nudge @${standing.handle}", onClick = onNudge)
                            // 31dp of text target is too small to hit in a list
                            .padding(horizontal = 14.dp, vertical = 10.dp),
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
