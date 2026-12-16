package com.blatant.latent.feature.profile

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

/**
 * The single profile stats card: period pill + arrows, TOTAL TIME / DAILY AVERAGE
 * / SESSION AVERAGE with the inline duration delta, then the selected period's
 * chart (stacked tag bars, month heatmap, or all-time contribution grid).
 */
@Composable
internal fun ProfileStatsCard(
    period: StatsPeriod,
    pillLabel: String,
    totals: StatsTotals,
    weekChart: WeekChartData?,
    month: YearMonth?,
    heatByDay: Map<Int, Long>,
    dayDetails: Map<Int, CalendarDayDetail>?,
    firstLogDay: LocalDate?,
    allSessions: List<Session>,
    canGoNext: Boolean,
    onCyclePeriod: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    tagStyles: com.blatant.latent.data.TagStyles = com.blatant.latent.data.TagStyles.Empty,
    tagSplitsByDay: Map<Int, List<Pair<String, Long>>> = emptyMap(),
) {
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
    val previousEnabled = period != StatsPeriod.AllTime
    val nextEnabled = period != StatsPeriod.AllTime && canGoNext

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
                Icon(
                    Icons.Rounded.ChevronLeft,
                    prevLabel,
                    tint = if (previousEnabled) LatentColors.Text3 else LatentColors.Text3.copy(alpha = 0.25f),
                )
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
                    Text(
                        pillLabel,
                        style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                        color = LatentColors.Paper,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Rounded.Sync, null, Modifier.size(13.dp), tint = LatentColors.Text2)
                }
            }
            IconButton(onClick = onNext, enabled = nextEnabled) {
                Icon(
                    Icons.Rounded.ChevronRight,
                    nextLabel,
                    tint = if (nextEnabled) LatentColors.Text3 else LatentColors.Text3.copy(alpha = 0.25f),
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    "TOTAL TIME",
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    formatSpan(totals.totalSec),
                    style = LatentTypography.serif.copy(fontSize = 36.sp, lineHeight = 40.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
                val delta = totals.deltaSec
                val comparison = totals.comparison
                if (delta != null && comparison != null) {
                    Spacer(Modifier.height(6.dp))
                    DeltaLine(delta, comparison)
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
                Text(
                    formatSpan(totals.dailyAvgSec),
                    style = LatentTypography.serif.copy(fontSize = 25.sp, lineHeight = 29.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "SESSION AVERAGE",
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    formatSpan(totals.sessionAvgSec),
                    style = LatentTypography.serif.copy(fontSize = 25.sp, lineHeight = 29.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
            }
        }

        when (period) {
            StatsPeriod.Week -> {
                Spacer(Modifier.height(18.dp))
                weekChart?.let { WeekBarChart(it) }
            }
            StatsPeriod.Month -> {
                Spacer(Modifier.height(10.dp))
                month?.let { m ->
                    MonthCalendarBody(
                        month = m,
                        secondsByDay = heatByDay,
                        levelOf = StatsRepository::heatLevel,
                        legend = PersonalHeat,
                        firstLogDay = firstLogDay,
                        dayDetails = dayDetails,
                        modifier = Modifier.fillMaxWidth(),
                        tagStyles = tagStyles,
                        tagSplitsByDay = tagSplitsByDay,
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
                                if (segIndex > 0) cursor -= gapPx
                                val rawH = (seg.seconds.toFloat() / axisTopSec) * h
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
                        val y = h * (1f - (data.avgSec.toFloat() / axisTopSec).coerceIn(0f, 1f))
                        drawLine(
                            color = LatentColors.Text2,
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
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text(
            "TIME BY TAG · ${periodLabel.uppercase(Locale.getDefault())}",
            style = LatentTypography.mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
            color = LatentColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(184.dp), contentAlignment = Alignment.Center) {
                val tagStyles = LocalTagStyles.current
                Canvas(Modifier.fillMaxSize()) {
                    val strokePx = 26.dp.toPx()
                    val side = minOf(size.width, size.height) - strokePx
                    val topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f)
                    val arcSize = Size(side, side)
                    val gapDeg = if (slices.size > 1) 2.5f else 0f
                    var start = -90f
                    slices.forEach { slice ->
                        val fraction = slice.seconds.toFloat() / totalSec.toFloat()
                        val sweep = fraction * 360f
                        val color = LatentTagPalette.colorFor(slice.tag, tagStyles)
                        drawArc(
                            color = color,
                            startAngle = start + gapDeg / 2f,
                            sweepAngle = (sweep - gapDeg).coerceAtLeast(0.5f),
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
