package com.blatant.latent.feature.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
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
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.Session
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** One slice of a weekday bar: how long was spent on [tag] that day. */
internal data class WeekSegment(val tag: String?, val seconds: Long)

/** Everything the "This Week" card draws, computed once per session list. */
internal data class WeekChartData(
    val segmentsByDay: List<List<WeekSegment>>,
    val tagTotals: List<WeekSegment>,
    val totalSec: Long,
    val avgSec: Long,
    val deltaPct: Int?,
    val maxDaySec: Long,
)

/**
 * Current week (Sunday-first, matching the heatmap) grouped into per-day, per-tag stacks.
 * Returns null when nothing was recorded this week, so the card stays hidden.
 */
internal fun buildWeekChart(
    sessions: List<Session>,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): WeekChartData? {
    val weekStart = today.minusDays((today.dayOfWeek.value % 7).toLong())
    val prevStart = weekStart.minusWeeks(1)
    val weekEnd = weekStart.plusDays(6)

    val dated = sessions.mapNotNull { s ->
        val d = Instant.ofEpochSecond(s.startedAtSec).atZone(zone).toLocalDate()
        if (d.isBefore(prevStart) || d.isAfter(weekEnd) || s.durationSec <= 0) null
        else Triple(d, s.tag?.takeIf { it.isNotBlank() }, s.durationSec)
    }
    val thisWeek = dated.filter { !it.first.isBefore(weekStart) }
    val total = thisWeek.sumOf { it.third }
    if (thisWeek.isEmpty() || total <= 0L) return null

    val previousTotal = dated.filter { it.first.isBefore(weekStart) }.sumOf { it.third }
    val delta = if (previousTotal > 0L) {
        (((total - previousTotal) * 100.0) / previousTotal).roundToInt()
    } else null

    val tagTotals = thisWeek.groupBy { it.second }
        .map { (tag, list) -> WeekSegment(tag, list.sumOf { it.third }) }
        .sortedByDescending { it.seconds }
    val order = tagTotals.withIndex().associate { (i, t) -> t.tag to i }

    val byDay = (0..6).map { offset ->
        val day = weekStart.plusDays(offset.toLong())
        thisWeek.filter { it.first == day }
            .groupBy { it.second }
            .map { (tag, list) -> WeekSegment(tag, list.sumOf { it.third }) }
            .sortedBy { order[it.tag] ?: Int.MAX_VALUE }
    }
    val activeDays = byDay.count { it.isNotEmpty() }
    val maxDay = byDay.maxOf { day -> day.sumOf { it.seconds } }
    return WeekChartData(
        segmentsByDay = byDay,
        tagTotals = tagTotals,
        totalSec = total,
        avgSec = if (activeDays > 0) total / activeDays else 0L,
        deltaPct = delta,
        maxDaySec = maxDay,
    )
}

private val WeekLetters = listOf("S", "M", "T", "W", "T", "F", "S")
private val ChartHeight = 150.dp
private val AxisLabelWidth = 38.dp

/**
 * The period card that sits above the month heatmap: "This Week" with stacked
 * per-day tag bars, a dashed daily-average line, the week-over-week delta and
 * a per-tag legend with totals.
 */
@Composable
internal fun ThisWeekCard(data: WeekChartData, modifier: Modifier = Modifier) {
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

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(24.dp))
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        // Title row: "This Week" pill with the same switch glyph as the month pill.
        Box(Modifier.fillMaxWidth()) {
            Icon(
                Icons.Rounded.ChevronLeft, null,
                Modifier.align(Alignment.CenterStart).size(18.dp),
                tint = LatentColors.Text3.copy(alpha = 0.35f),
            )
            Row(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("This Week", style = LatentTypography.sansSemibold.copy(fontSize = 14.sp), color = LatentColors.Paper)
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.Sync, null, Modifier.size(13.dp), tint = LatentColors.Text2)
            }
            Icon(
                Icons.Rounded.ChevronRight, null,
                Modifier.align(Alignment.CenterEnd).size(18.dp),
                tint = LatentColors.Text3.copy(alpha = 0.35f),
            )
        }

        data.deltaPct?.let { delta ->
            Spacer(Modifier.height(10.dp))
            val arrow = when {
                delta > 0 -> "↗"
                delta < 0 -> "↘"
                else -> "→"
            }
            val deltaText = "$arrow ${abs(delta)}% from previous week"
            Text(
                deltaText,
                Modifier.fillMaxWidth().semantics { contentDescription = deltaText },
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = if (delta >= 0) LatentTagPalette.Sage else LatentColors.Text2,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f).height(ChartHeight)) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val slotW = w / 7f
                    val barW = slotW * 0.56f
                    val corner = 3.dp.toPx()
                    val gridColor = LatentColors.Border

                    ticks.forEach { hours ->
                        val y = h * (1f - (hours * 3600f / axisTopSec).coerceIn(0f, 1f))
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
                    }

                    data.segmentsByDay.forEachIndexed { dayIndex, segments ->
                        val x = dayIndex * slotW + (slotW - barW) / 2f
                        var bottom = h
                        segments.forEachIndexed { segIndex, seg ->
                            val segH = (seg.seconds.toFloat() / axisTopSec) * h
                            if (segH > 0f) {
                                val top = (bottom - segH).coerceAtLeast(0f)
                                val color = seg.tag?.let(LatentTagPalette::forTag) ?: LatentColors.Text3
                                if (segIndex == segments.lastIndex) {
                                    val path = Path().apply {
                                        addRoundRect(
                                            RoundRect(
                                                left = x, top = top, right = x + barW, bottom = bottom,
                                                topLeftCornerRadius = CornerRadius(corner),
                                                topRightCornerRadius = CornerRadius(corner),
                                            )
                                        )
                                    }
                                    drawPath(path, color)
                                } else {
                                    drawRect(color, Offset(x, top), Size(barW, bottom - top))
                                }
                                bottom = top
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

        if (data.tagTotals.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                data.tagTotals.forEach { total ->
                    val label = total.tag ?: "Untagged"
                    val color = total.tag?.let(LatentTagPalette::forTag) ?: LatentColors.Text3
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                label,
                                style = LatentTypography.sans.copy(fontSize = 13.sp),
                                color = LatentColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            formatDuration(total.seconds),
                            Modifier.padding(start = 13.dp, top = 2.dp),
                            style = LatentTypography.mono.copy(fontSize = 11.sp),
                            color = LatentColors.Text2,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
