package com.blatant.latent.feature.profile

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.LocalTagStyles
import com.blatant.latent.data.Session
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.TagSlice
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The three scopes the profile stats card switches between. */
internal enum class StatsPeriod { Week, Month, AllTime }

/** Header figures for the selected stats period. */
internal data class StatsTotals(
    val totalSec: Long,
    val dailyAvgSec: Long,
    val sessionAvgSec: Long,
    val deltaSec: Long? = null,
    val comparison: String? = null,
)

/** Everything the week bar chart draws, computed once per session list. */
internal data class WeekChartData(
    val segmentsByDay: List<List<TagSlice>>,
    val tagTotals: List<TagSlice>,
    val totalSec: Long,
    val avgSec: Long,
    val maxDaySec: Long,
)

/**
 * One Sunday-first week grouped into per-day, per-tag stacks. Always returns a
 * chart (empty days become dots) so stepping to an earlier quiet week still works.
 */
internal fun buildWeekChart(
    sessions: List<Session>,
    weekStart: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): WeekChartData {
    val weekEnd = weekStart.plusDays(6)
    val thisWeek = sessions.mapNotNull { s ->
        if (s.durationSec <= 0) return@mapNotNull null
        val d = Instant.ofEpochSecond(s.startedAtSec).atZone(zone).toLocalDate()
        if (d.isBefore(weekStart) || d.isAfter(weekEnd)) null
        else Triple(d, s.tag?.takeIf { it.isNotBlank() }, s.durationSec)
    }
    val total = thisWeek.sumOf { it.third }
    val tagTotals = thisWeek.groupBy { it.second }
        .map { (tag, list) -> TagSlice(tag, list.sumOf { it.third }) }
        .sortedByDescending { it.seconds }
    val order = tagTotals.withIndex().associate { (i, t) -> t.tag to i }

    val byDay = (0..6).map { offset ->
        val day = weekStart.plusDays(offset.toLong())
        thisWeek.filter { it.first == day }
            .groupBy { it.second }
            .map { (tag, list) -> TagSlice(tag, list.sumOf { it.third }) }
            .sortedBy { order[it.tag] ?: Int.MAX_VALUE }
    }
    val activeDays = byDay.count { it.isNotEmpty() }
    val maxDay = byDay.maxOfOrNull { day -> day.sumOf { it.seconds } } ?: 0L
    return WeekChartData(
        segmentsByDay = byDay,
        tagTotals = tagTotals,
        totalSec = total,
        avgSec = if (activeDays > 0) total / activeDays else 0L,
        maxDaySec = maxDay,
    )
}

private val WeekLetters = listOf("S", "M", "T", "W", "T", "F", "S")
private val ChartHeight = 150.dp
private val AxisLabelWidth = 38.dp

/** Identifies one page of the stats stepper: the scope plus the first day it covers. */
internal data class StatsPageKey(val period: StatsPeriod, val startEpochDay: Long)

/**
 * Which way the card travels from [from] to [to]: +1 newer (slides in from the
 * right), -1 older (from the left), 0 same page. Cycling the scope pill always
 * reads as moving forward.
 */
internal fun statsDirection(from: StatsPageKey, to: StatsPageKey): Int = when {
    from == to -> 0
    from.period != to.period -> 1
    to.startEpochDay > from.startEpochDay -> 1
    else -> -1
}

/**
 * The oldest day the stats stepper may reach: the account's created_at, or an
 * older session if one exists (imported/credited history), never after today.
 * With neither known it stays on today rather than letting the arrow wander.
 */
internal fun statsFloorDay(
    createdAtSec: Long?,
    oldestSessionSec: Long?,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): LocalDate {
    fun day(sec: Long) = Instant.ofEpochSecond(sec).atZone(zone).toLocalDate()
    val oldest = listOfNotNull(createdAtSec?.let(::day), oldestSessionSec?.let(::day)).minOrNull()
    return if (oldest == null || oldest.isAfter(today)) today else oldest
}

/** True while a step back stays on or after the page containing [floor]. */
internal fun canStepBack(
    period: StatsPeriod,
    selectedWeekStart: LocalDate,
    selectedMonth: YearMonth,
    floor: LocalDate,
    floorWeekStart: LocalDate,
): Boolean = when (period) {
    StatsPeriod.Week -> selectedWeekStart.isAfter(floorWeekStart)
    StatsPeriod.Month -> selectedMonth.isAfter(YearMonth.from(floor))
    StatsPeriod.AllTime -> false
}

/** Everything one page of the stats card draws, so an outgoing page keeps its own data while it slides away. */
internal data class StatsPage(
    val key: StatsPageKey,
    val pillLabel: String,
    val totals: StatsTotals,
    val weekChart: WeekChartData?,
    val month: YearMonth?,
    val heatByDay: Map<Int, Long>,
    val dayDetails: Map<Int, CalendarDayDetail>?,
    val tagSplitsByDay: Map<Int, List<Pair<String, Long>>>,
)

private const val PageSlideMs = 300
private val PageEasing = FastOutSlowInEasing

/** The card's height follows the incoming page instead of snapping. */
private fun pageSize(clip: Boolean) =
    SizeTransform(clip = clip) { _, _ -> tween<androidx.compose.ui.unit.IntSize>(PageSlideMs, easing = PageEasing) }

/** Horizontal slide in the direction of travel with a short crossfade. */
private fun pageTransform(dir: Int, clip: Boolean = true): ContentTransform {
    if (dir == 0) {
        return ContentTransform(fadeIn(tween(180)), fadeOut(tween(120)), sizeTransform = pageSize(clip))
    }
    val enter = slideInHorizontally(tween(PageSlideMs, easing = PageEasing)) { w -> dir * w / 3 } +
        fadeIn(tween(200, delayMillis = 60))
    val exit = slideOutHorizontally(tween(PageSlideMs, easing = PageEasing)) { w -> -dir * w / 3 } +
        fadeOut(tween(140))
    return ContentTransform(enter, exit, sizeTransform = pageSize(clip))
}

/** Vertical roll for numbers: newer rolls up from below, older drops in from above. */
private fun rollTransform(dir: Int): ContentTransform {
    if (dir == 0) {
        return ContentTransform(fadeIn(tween(180)), fadeOut(tween(120)), sizeTransform = pageSize(false))
    }
    val enter = slideInVertically(tween(260, easing = PageEasing)) { h -> dir * h / 2 } +
        fadeIn(tween(200, delayMillis = 40))
    val exit = slideOutVertically(tween(260, easing = PageEasing)) { h -> -dir * h / 2 } +
        fadeOut(tween(140))
    return ContentTransform(enter, exit, sizeTransform = pageSize(false))
}

private const val BlurSwapMs = 150

/**
 * Blur swap for the date pill: the old label shrinks slightly while blurring and
 * fading out, then the new one grows back to size while it sharpens. No slide.
 * The blur itself is applied per child in [PagedContent] (Modifier.blur, API 31+).
 */
private fun blurTransform(): ContentTransform {
    val enter = fadeIn(tween(BlurSwapMs, delayMillis = BlurSwapMs, easing = PageEasing)) +
        scaleIn(tween(BlurSwapMs, delayMillis = BlurSwapMs, easing = PageEasing), initialScale = 0.9f)
    val exit = fadeOut(tween(BlurSwapMs, easing = PageEasing)) +
        scaleOut(tween(BlurSwapMs, easing = PageEasing), targetScale = 0.9f)
    return ContentTransform(
        enter, exit,
        sizeTransform = SizeTransform(clip = false) { _, _ ->
            tween<androidx.compose.ui.unit.IntSize>(BlurSwapMs * 2, easing = PageEasing)
        },
    )
}

private data class Paged<T>(val key: StatsPageKey, val value: T)

/**
 * Content that changes with the stats page. A new target mid-flight retargets
 * the running transition instead of queueing behind it. [contentKey] decides
 * when something visibly changed (by default, the page itself).
 */
@Composable
internal fun <T> PagedContent(
    key: StatsPageKey,
    value: T,
    modifier: Modifier = Modifier,
    roll: Boolean = false,
    blur: Boolean = false,
    clip: Boolean = true,
    contentAlignment: Alignment = Alignment.TopStart,
    label: String = "paged",
    contentKey: (StatsPageKey, T) -> Any? = { k, _ -> k },
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = Paged(key, value),
        modifier = modifier,
        contentAlignment = contentAlignment,
        label = label,
        contentKey = { contentKey(it.key, it.value) },
        transitionSpec = {
            val dir = statsDirection(initialState.key, targetState.key)
            when {
                blur -> blurTransform()
                roll -> rollTransform(dir)
                else -> pageTransform(dir, clip)
            }
        },
    ) { paged ->
        if (blur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Outgoing: sharp -> blurred over the first half. Incoming: blurred ->
            // sharp over the second half, so the two never overlap.
            val radius by transition.animateDp(
                transitionSpec = {
                    if (targetState == EnterExitState.Visible) {
                        tween(BlurSwapMs, delayMillis = BlurSwapMs, easing = PageEasing)
                    } else {
                        tween(BlurSwapMs, easing = PageEasing)
                    }
                },
                label = "blurSwap",
            ) { state -> if (state == EnterExitState.Visible) 0.dp else 6.dp }
            Box(Modifier.blur(radius, BlurredEdgeTreatment.Unbounded)) { content(paged.value) }
        } else {
            content(paged.value)
        }
    }
}

/**
 * The single profile stats card: period pill + arrows, TOTAL TIME / DAILY AVERAGE
 * / SESSION AVERAGE with the inline duration delta, then the selected period's
 * chart (stacked tag bars, month heatmap, or all-time contribution grid).
 * The arrows and card frame stay put; the page inside slides in the direction
 * of travel and the card's height follows.
 */
@Composable
internal fun ProfileStatsCard(
    page: StatsPage,
    firstLogDay: LocalDate?,
    allSessions: List<Session>,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    onCyclePeriod: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    tagStyles: com.blatant.latent.data.TagStyles = com.blatant.latent.data.TagStyles.Empty,
) {
    val period = page.key.period
    val prevLabel = when (period) {
        StatsPeriod.Week -> "Previous week"
        StatsPeriod.Month -> "Previous month"
        StatsPeriod.AllTime -> "Previous period"
    }
    val nextLabel = when (period) {
        StatsPeriod.Week -> "Next week"
        StatsPeriod.Month -> "Next month"
        StatsPeriod.AllTime -> "Next period"
    }
    val previousEnabled = period != StatsPeriod.AllTime && canGoPrevious
    val nextEnabled = period != StatsPeriod.AllTime && canGoNext
    val prevTint by animateColorAsState(
        if (previousEnabled) LatentColors.Text3 else LatentColors.Text3.copy(alpha = 0.25f),
        tween(180), label = "prevTint",
    )
    val nextTint by animateColorAsState(
        if (nextEnabled) LatentColors.Text3 else LatentColors.Text3.copy(alpha = 0.25f),
        tween(180), label = "nextTint",
    )
    val key = page.key

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(24.dp))
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrevious, enabled = previousEnabled) {
                Icon(Icons.Rounded.ChevronLeft, prevLabel, tint = prevTint)
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                        .clickable(role = Role.Button, onClick = onCyclePeriod)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PagedContent(
                        key, page.pillLabel,
                        blur = true,
                        contentAlignment = Alignment.Center,
                        label = "pill",
                        contentKey = { _, text -> text },
                    ) { text ->
                        Text(
                            text,
                            style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                            color = LatentColors.Paper,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Rounded.Sync, null, Modifier.size(13.dp), tint = LatentColors.Text2)
                }
            }
            IconButton(onClick = onNext, enabled = nextEnabled) {
                Icon(Icons.Rounded.ChevronRight, nextLabel, tint = nextTint)
            }
        }

        Spacer(Modifier.height(4.dp))

        val totals = page.totals
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    "TOTAL TIME",
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                RollingSpan(key, totals.totalSec, 36.sp, 40.sp, "total")
                val delta = totals.deltaSec
                val comparison = totals.comparison
                PagedContent(
                    key, if (delta != null && comparison != null) delta to comparison else null,
                    roll = true,
                    label = "delta",
                    contentKey = { _, v -> v },
                ) { v ->
                    if (v != null) {
                        Column {
                            Spacer(Modifier.height(6.dp))
                            DeltaLine(v.first, v.second)
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    "DAILY AVERAGE",
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                RollingSpan(key, totals.dailyAvgSec, 25.sp, 29.sp, "daily")
                Spacer(Modifier.height(10.dp))
                Text(
                    "SESSION AVERAGE",
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                RollingSpan(key, totals.sessionAvgSec, 25.sp, 29.sp, "session")
            }
        }

        PagedContent(key, page, Modifier.fillMaxWidth(), label = "chart") { p ->
            Column(Modifier.fillMaxWidth()) {
                when (p.key.period) {
                    StatsPeriod.Week -> {
                        Spacer(Modifier.height(18.dp))
                        p.weekChart?.let { WeekBarChart(it) }
                    }
                    StatsPeriod.Month -> {
                        Spacer(Modifier.height(10.dp))
                        p.month?.let { m ->
                            MonthCalendarBody(
                                month = m,
                                secondsByDay = p.heatByDay,
                                levelOf = StatsRepository::heatLevel,
                                legend = PersonalHeat,
                                firstLogDay = firstLogDay,
                                dayDetails = p.dayDetails,
                                modifier = Modifier.fillMaxWidth(),
                                tagStyles = tagStyles,
                                tagSplitsByDay = p.tagSplitsByDay,
                            )
                        }
                    }
                    StatsPeriod.AllTime -> {
                        Spacer(Modifier.height(14.dp))
                        AllTimeContributionGrid(allSessions, Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        HeatLegend(PersonalHeat, 4, Modifier.align(Alignment.End))
                    }
                }
            }
        }
    }
}

/** A duration figure that rolls to its new value in the direction of travel. */
@Composable
private fun RollingSpan(
    key: StatsPageKey,
    seconds: Long,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    label: String,
) {
    PagedContent(
        key, formatSpan(seconds),
        roll = true,
        clip = false,
        label = label,
        contentKey = { _, text -> text },
    ) { text ->
        Text(
            text,
            style = LatentTypography.serif.copy(fontSize = fontSize, lineHeight = lineHeight),
            color = LatentColors.Paper,
            maxLines = 1,
        )
    }
}

@Composable
private fun DeltaLine(deltaSec: Long, comparison: String) {
    val arrow = when {
        deltaSec > 0 -> "▲"
        deltaSec < 0 -> "▼"
        else -> "→"
    }
    val color = when {
        deltaSec > 0 -> LatentTagPalette.Sage
        deltaSec < 0 -> LatentColors.Recording
        else -> LatentColors.Text2
    }
    val spoken = "$arrow ${formatSpan(abs(deltaSec))} $comparison"
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }) {
        Text(
            "$arrow ${formatSpan(abs(deltaSec))}",
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = color,
            maxLines = 1,
        )
        Text(
            comparison,
            style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = LatentColors.Paper,
        )
    }
}

@Composable
private fun WeekBarChart(data: WeekChartData) {
    val tagStyles = LocalTagStyles.current
    // Each page's bars rise from the baseline as it slides in.
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
    val maxValue = maxOf(data.maxDaySec, data.avgSec, 1L)
    val maxHours = maxValue / 3600.0
    val stepH = when {
        maxHours <= 3.0 -> 1
        maxHours <= 6.0 -> 2
        else -> ceil(maxHours / 4.0).toInt().coerceAtLeast(1)
    }
    // A little headroom above the tallest bar, snapped to whole tick hours.
    val topHours = ceil((maxValue * 1.08) / (3600.0 * stepH)).toInt().coerceAtLeast(1) * stepH
    val axisTopSec = topHours * 3600f
    val ticks = (stepH..topHours step stepH).toList()

    fun yOf(sec: Long): Dp =
        ChartHeight * (1f - (sec.toFloat() / axisTopSec).coerceIn(0f, 1f))

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f).height(ChartHeight)) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val g = grow.value
                    val slotW = w / 7f
                    val barW = slotW * 0.56f
                    val corner = 4.dp.toPx()
                    val gapPx = 2.dp.toPx()
                    val dotRadius = 2.3.dp.toPx()
                    val gridColor = LatentColors.Border

                    ticks.forEach { hours ->
                        val y = h * (1f - (hours * 3600f / axisTopSec).coerceIn(0f, 1f))
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
                    }

                    data.segmentsByDay.forEachIndexed { dayIndex, segments ->
                        val centerX = dayIndex * slotW + slotW / 2f
                        if (segments.isEmpty()) {
                            // A quiet day is a small dot on the baseline, not an empty bar slot.
                            drawCircle(
                                color = LatentColors.Text3.copy(alpha = 0.8f),
                                radius = dotRadius,
                                center = Offset(centerX, h - 3.dp.toPx()),
                            )
                        } else {
                            val x = dayIndex * slotW + (slotW - barW) / 2f
                            var cursor = h
                            segments.forEachIndexed { segIndex, seg ->
                                if (segIndex > 0) cursor -= gapPx * g
                                val rawH = (seg.seconds.toFloat() / axisTopSec) * h * g
                                val segH = rawH.coerceAtMost(cursor.coerceAtLeast(0f))
                                if (segH > 0f) {
                                    val top = cursor - segH
                                    val color = LatentTagPalette.colorFor(seg.tag, tagStyles)
                                    // Each tag segment is its own rounded pill with a small gap.
                                    val radius = minOf(corner, segH / 2f)
                                    drawRoundRect(
                                        color = color,
                                        topLeft = Offset(x, top),
                                        size = Size(barW, segH),
                                        cornerRadius = CornerRadius(radius, radius),
                                    )
                                    cursor = top
                                }
                            }
                        }
                    }

                    if (data.avgSec > 0L) {
                        val y = h * (1f - (data.avgSec.toFloat() / axisTopSec).coerceIn(0f, 1f) * g)
                        drawLine(
                            color = LatentColors.Text2.copy(alpha = g),
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.25.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(7.dp.toPx(), 5.dp.toPx()), 0f
                            ),
                        )
                    }
                }
            }
            Box(Modifier.width(AxisLabelWidth).height(ChartHeight)) {
                val avgY = if (data.avgSec > 0L) yOf(data.avgSec) else null
                ticks.forEach { hours ->
                    val y = yOf(hours * 3600L)
                    // Don't let an hour label sit on top of the "avg" label.
                    if (avgY == null || abs((y - avgY).value) >= 16f) {
                        Text(
                            "${hours}h",
                            Modifier
                                .fillMaxWidth()
                                .offset(y = (y - 7.dp).coerceAtLeast(0.dp)),
                            style = LatentTypography.mono.copy(fontSize = 10.sp),
                            color = LatentColors.Text3,
                            textAlign = TextAlign.End,
                        )
                    }
                }
                if (avgY != null) {
                    Text(
                        "avg",
                        Modifier
                            .fillMaxWidth()
                            .offset(y = (avgY - 7.dp).coerceAtLeast(0.dp)),
                        style = LatentTypography.mono.copy(fontSize = 10.sp),
                        color = LatentColors.Text2,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(end = AxisLabelWidth)) {
            WeekLetters.forEach { letter ->
                Text(
                    letter, Modifier.weight(1f),
                    style = LatentTypography.mono.copy(fontSize = 10.sp),
                    color = LatentColors.Text3,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** "TIME BY TAG · <period>" card: donut with total in the centre plus a tag legend. */
@Composable
internal fun TagDonutCard(
    slices: List<TagSlice>,
    totalSec: Long,
    periodLabel: String,
    modifier: Modifier = Modifier,
    pageKey: StatsPageKey? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        val key = pageKey ?: StatsPageKey(StatsPeriod.AllTime, 0L)
        PagedContent(
            key, DonutPage(slices, totalSec, periodLabel),
            Modifier.fillMaxWidth(),
            label = "donut",
        ) { page -> DonutPageBody(page) }
    }
}

private data class DonutPage(val slices: List<TagSlice>, val totalSec: Long, val periodLabel: String)

@Composable
private fun DonutPageBody(page: DonutPage) {
    val slices = page.slices
    val totalSec = page.totalSec
    val sweepIn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { sweepIn.animateTo(1f, tween(480, easing = FastOutSlowInEasing)) }
    Column(Modifier.fillMaxWidth()) {
        Text(
            "TIME BY TAG · ${page.periodLabel.uppercase(Locale.getDefault())}",
            style = LatentTypography.mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
            color = LatentColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(184.dp), contentAlignment = Alignment.Center) {
                val tagStyles = LocalTagStyles.current
                Canvas(Modifier.fillMaxSize()) {
                    if (totalSec <= 0L) return@Canvas
                    val strokePx = 26.dp.toPx()
                    val side = minOf(size.width, size.height) - strokePx
                    val topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f)
                    val arcSize = Size(side, side)
                    val gapDeg = if (slices.size > 1) 2.5f else 0f
                    val p = sweepIn.value
                    var start = -90f
                    slices.forEach { slice ->
                        val fraction = slice.seconds.toFloat() / totalSec.toFloat()
                        val sweep = fraction * 360f * p
                        val color = LatentTagPalette.colorFor(slice.tag, tagStyles)
                        drawArc(
                            color = color,
                            startAngle = start + gapDeg / 2f,
                            sweepAngle = (sweep - gapDeg).coerceAtLeast(0.5f * p),
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                        )
                        start += sweep
                    }
                }
                Text(
                    formatSpan(totalSec),
                    style = LatentTypography.serif.copy(fontSize = 30.sp, lineHeight = 34.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
            }
        }
        Column(Modifier.fillMaxWidth()) {
            slices.forEach { slice ->
                val color = LatentTagPalette.colorFor(slice.tag, LocalTagStyles.current)
                val pct = if (totalSec > 0) ((slice.seconds.toDouble() / totalSec) * 100.0).roundToInt() else 0
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        slice.tag ?: "Untagged",
                        Modifier.weight(1f),
                        style = LatentTypography.sans.copy(fontSize = 15.sp),
                        color = LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        formatSpan(slice.seconds),
                        style = LatentTypography.mono.copy(fontSize = 12.sp),
                        color = LatentColors.Text2,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "$pct%",
                        Modifier.width(40.dp),
                        style = LatentTypography.sans.copy(fontSize = 13.sp),
                        color = LatentColors.Text2,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * All-time contribution grid grouped by month: one compact Sunday-first mini
 * heatmap per month (labelled Oct / Nov / Dec), scrollable when the history
 * runs longer than a handful of months.
 */
@Composable
private fun AllTimeContributionGrid(sessions: List<Session>, modifier: Modifier = Modifier) {
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now() }
    val secondsByDay = remember(sessions) {
        sessions.filter { it.durationSec > 0 }
            .groupBy { Instant.ofEpochSecond(it.startedAtSec).atZone(zone).toLocalDate() }
            .mapValues { (_, list) -> list.sumOf { it.durationSec } }
    }
    val lastMonth = remember(today) { YearMonth.from(today) }
    val firstMonth = remember(sessions, lastMonth) {
        val oldest = sessions.mapNotNull { s ->
            if (s.durationSec <= 0) null
            else Instant.ofEpochSecond(s.startedAtSec).atZone(zone).toLocalDate()
        }.minOrNull()
        val candidate = YearMonth.from(oldest ?: today)
        if (candidate.isAfter(lastMonth)) lastMonth else candidate
    }
    val months = remember(firstMonth, lastMonth) {
        generateSequence(firstMonth) { it.plusMonths(1) }
            .takeWhile { !it.isAfter(lastMonth) }
            .toList()
    }

    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        months.forEach { month ->
            val lead = month.atDay(1).dayOfWeek.value % 7
            val days = month.lengthOfMonth()
            val weeks = (lead + days + 6) / 7
            Column {
                Text(
                    if (month.year == today.year) {
                        month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                    } else {
                        "${month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${month.year}"
                    },
                    style = LatentTypography.mono.copy(fontSize = 9.sp, letterSpacing = 0.8.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
                Spacer(Modifier.height(5.dp))
                for (row in 0 until 7) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (col in 0 until weeks) {
                            val slot = col * 7 + row
                            val day = slot - lead + 1
                            val cell = Modifier.size(9.dp).clip(RoundedCornerShape(2.dp))
                            if (day in 1..days) {
                                val date = month.atDay(day)
                                val sec = secondsByDay[date] ?: 0L
                                val level = StatsRepository.heatLevel(sec)
                                val bg = when {
                                    date.isAfter(today) -> Color.Transparent
                                    level == 0 -> LatentColors.Control
                                    else -> LatentColors.Accent.copy(alpha = level.toFloat() / 4f)
                                }
                                Box(cell.background(bg))
                            } else {
                                Spacer(cell)
                            }
                        }
                    }
                    if (row < 6) Spacer(Modifier.height(2.dp))
                }
            }
        }
    }
}
