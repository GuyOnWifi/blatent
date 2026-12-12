package com.blatant.latent.feature.profile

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.blatant.latent.R
import com.blatant.latent.core.formatDuration
import java.time.format.DateTimeFormatter
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.StatsRepository
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** Butter in [maxLevel] even steps: level 1 is the faintest, [maxLevel] is full butter. 0 is an empty tile. */
private fun heatColor(level: Int, maxLevel: Int): Color =
    if (level == 0) Color.Transparent else LatentColors.Accent.copy(alpha = level.toFloat() / maxLevel)

// Formatters are thread-safe and allocation-free once built; building one per
// day cell (and per recomposition) was the calendar's biggest source of churn.
private val ReadoutDayFormat = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
private val SpokenDayFormat = DateTimeFormatter.ofPattern("MMMM d", Locale.getDefault())

/** One day's painting data, built once per month's data rather than per tap. */
private data class CalendarCell(
    val day: Int,
    val level: Int,
    val isToday: Boolean,
    val label: String,
)

/** One legend swatch: its label and the heat level it is painted at. */
data class HeatBucket(val label: String, val level: Int)

/** The per-day buckets of a person's own profile, straight from the shot: 0, <25m, <1h30, <3h, 3h+. */
val PersonalHeat =
    listOf(HeatBucket("0", 0), HeatBucket("<25m", 1), HeatBucket("<1h30", 2), HeatBucket("<3h", 3), HeatBucket("3h+", 4))

/**
 * The month you can see at a glance: one rounded square per day, the more butter
 * the more hours. Sunday-first, like the iPhone. Can't page into the future;
 * there's nothing there yet.
 */
@Composable
fun ProfileCalendar(
    month: YearMonth,
    secondsByDay: Map<Int, Long>,
    onMonthChange: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
    /** Seconds in a day -> heat level (0 = empty). Defaults to a person's own day buckets. */
    levelOf: (Long) -> Int = StatsRepository::heatLevel,
    legend: List<HeatBucket> = PersonalHeat,
    /** The earliest day anyone logged anything, so an empty past day can say "by this date". */
    firstLogDay: LocalDate? = null,
) {
    // "Now" is read once per month, not on every recomposition of every cell.
    val current = remember(month) { YearMonth.now() }
    val today = remember(month) { LocalDate.now() }
    val maxLevel = legend.maxOf { it.level }
    var selected by remember(month) { mutableStateOf<Int?>(null) }

    // Levels and spoken labels are the expensive part (formatting, date math).
    // Build them when the data or month changes; a tap only flips [selected].
    val cells = remember(month, secondsByDay, firstLogDay, legend, levelOf) {
        val lead = month.atDay(1).dayOfWeek.value % 7
        val days = List(lead) { null } + (1..month.lengthOfMonth()).toList()
        days.chunked(7).map { week ->
            week.map { day ->
                if (day == null) null else {
                    val date = month.atDay(day)
                    val sec = secondsByDay[day] ?: 0L
                    CalendarCell(
                        day = day,
                        level = levelOf(sec),
                        isToday = date == today,
                        label = spokenDayLabel(date, sec),
                    )
                }
            }
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(24.dp))
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onMonthChange(month.minusMonths(1)) }) {
                Icon(Icons.Rounded.ChevronLeft, "Previous month", tint = LatentColors.Text3)
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                MonthPill(month) { onMonthChange(current) }
            }
            val canForward = month < current
            IconButton(onClick = { onMonthChange(month.plusMonths(1)) }, enabled = canForward) {
                Icon(
                    Icons.Rounded.ChevronRight, "Next month",
                    tint = if (canForward) LatentColors.Text3 else LatentColors.Text3.copy(alpha = 0.3f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        val gap = 3.dp
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Text(
                    it, Modifier.weight(1f),
                    style = LatentTypography.mono.copy(fontSize = 11.sp),
                    color = LatentColors.Text3, textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        cells.forEach { week ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = gap),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                for (i in 0 until 7) {
                    val cell = week.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(1f)) {
                        if (cell != null) {
                            DayCell(
                                day = cell.day,
                                level = cell.level,
                                maxLevel = maxLevel,
                                isToday = cell.isToday,
                                selected = selected == cell.day,
                                label = cell.label,
                                onClick = { selected = if (selected == cell.day) null else cell.day },
                            )
                        }
                    }
                }
            }
        }

        selected?.let { day ->
            val date = month.atDay(day)
            val sec = secondsByDay[day] ?: 0L
            Text(
                when {
                    sec > 0 -> stringResource(
                        R.string.label_colon,
                        date.format(ReadoutDayFormat),
                        formatDuration(sec),
                    )
                    firstLogDay == null || date.isBefore(firstLogDay) -> stringResource(R.string.heat_before_first)
                    else -> stringResource(R.string.heat_empty_day)
                },
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                color = LatentColors.Text2,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(4.dp))
        HeatLegend(legend, maxLevel, Modifier.align(Alignment.End))
    }
}

@Composable
private fun MonthPill(month: YearMonth, onJumpToNow: () -> Unit) {
    val name = month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(onClick = onJumpToNow)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$name ${month.year}", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
        Spacer(Modifier.width(6.dp))
        // the month-switch glyph: back to this month from wherever you wandered
        Icon(Icons.Rounded.Sync, "Jump to this month", Modifier.size(14.dp), tint = LatentColors.Text2)
    }
}

@Composable
private fun DayCell(day: Int, level: Int, maxLevel: Int, isToday: Boolean, selected: Boolean, label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val border = when {
        selected -> LatentColors.Paper
        isToday -> LatentColors.Paper.copy(alpha = 0.6f)
        else -> Color.Transparent
    }
    // The tap target is the whole grid cell (~41dp at 360dp wide); the tile is
    // inset by 2dp so the visual gaps still read.
    Box(
        Modifier
            .fillMaxSize()
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(2.dp)
                .clip(shape)
                // empty days are filled ink tiles, not outlines, like the iPhone
                .background(if (level == 0) LatentColors.Control else heatColor(level, maxLevel))
                .border(1.dp, border, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.toString(),
                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                color = when {
                    level == 0 -> LatentColors.Text2
                    level * 2 <= maxLevel -> LatentColors.Paper
                    else -> LatentColors.OnAccent
                },
            )
        }
    }
}

/** "December 12, 1h 20m" — a day cell the screen reader can actually name. */
private fun spokenDayLabel(date: LocalDate, sec: Long): String {
    val d = date.format(SpokenDayFormat)
    return if (sec > 0) "$d, ${formatDuration(sec)}" else d
}

@Composable
private fun HeatLegend(buckets: List<HeatBucket>, maxLevel: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        buckets.forEach { b ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(width = 30.dp, height = 10.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (b.level == 0) LatentColors.Control else heatColor(b.level, maxLevel))
                )
                Spacer(Modifier.height(3.dp))
                Text(b.label, style = LatentTypography.mono.copy(fontSize = 9.sp), color = LatentColors.Text3, maxLines = 1, softWrap = false)
            }
        }
    }
}
