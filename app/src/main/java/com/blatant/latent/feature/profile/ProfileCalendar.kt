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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.blatant.latent.R
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.TagSlice
import com.blatant.latent.data.TagStyles
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Butter in [maxLevel] even steps: level 1 is the faintest, [maxLevel] is full butter. 0 is an empty tile. */
private fun heatColor(level: Int, maxLevel: Int): Color =
    if (level == 0) Color.Transparent else LatentColors.Accent.copy(alpha = level.toFloat() / maxLevel)

// Formatters are thread-safe and allocation-free once built; building one per
// day cell (and per recomposition) was the calendar's biggest source of churn.
private val ReadoutDayFormat = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
private val SpokenDayFormat = DateTimeFormatter.ofPattern("MMMM d", Locale.getDefault())
private val PopoverDayFormat = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())

/** "17h 29m" for a stats figure; a zero period reads as "0m", not "0s". */
internal fun formatSpan(seconds: Long): String =
    if (seconds <= 0L) "0m" else formatDuration(seconds)

/** One day's painting data, built once per month's data rather than per tap. */
private data class CalendarCell(
    val day: Int,
    val level: Int,
    val isToday: Boolean,
    val isFuture: Boolean,
    val label: String,
)

/** One legend swatch: its label and the heat level it is painted at. */
data class HeatBucket(val label: String, val level: Int)

/** Everything the day-tap popover needs for one day. */
data class CalendarDayDetail(
    val sessionCount: Int,
    val totalSec: Long,
    val tags: List<TagSlice>,
)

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
    /** When non-null, a day tap opens the tag-breakdown popover instead of a single line. */
    dayDetails: Map<Int, CalendarDayDetail>? = null,
    /** Server tag colours for the selected day's per-tag rows. */
    tagStyles: TagStyles = TagStyles.Empty,
    /** Seconds per tag for each day-of-month, shown under the selected day. */
    tagSplitsByDay: Map<Int, List<Pair<String, Long>>> = emptyMap(),
) {
    // "Now" is read once per month, not on every recomposition of every cell.
    val current = remember(month) { YearMonth.now() }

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

        MonthCalendarBody(
            month = month,
            secondsByDay = secondsByDay,
            levelOf = levelOf,
            legend = legend,
            firstLogDay = firstLogDay,
            dayDetails = dayDetails,
            tagStyles = tagStyles,
            tagSplitsByDay = tagSplitsByDay,
        )
    }
}

/**
 * The month grid itself: weekday letters, day tiles, the day-tap readout/popover
 * and the heat legend. Shared by the standalone calendar and the stats card.
 */
@Composable
internal fun MonthCalendarBody(
    month: YearMonth,
    secondsByDay: Map<Int, Long>,
    levelOf: (Long) -> Int,
    legend: List<HeatBucket>,
    firstLogDay: LocalDate?,
    dayDetails: Map<Int, CalendarDayDetail>?,
    modifier: Modifier = Modifier,
    tagStyles: TagStyles = TagStyles.Empty,
    tagSplitsByDay: Map<Int, List<Pair<String, Long>>> = emptyMap(),
) {
    val today = remember(month) { LocalDate.now() }
    val maxLevel = legend.maxOf { it.level }
    var selected by remember(month) { mutableStateOf<Int?>(null) }

    // Levels and spoken labels are the expensive part (formatting, date math).
    // Build them when the data or month changes; a tap only flips [selected].
    val cells = remember(month, secondsByDay, firstLogDay, legend, levelOf, today) {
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
                        isFuture = date.isAfter(today),
                        label = spokenDayLabel(date, sec),
                    )
                }
            }
        }
    }

    Column(modifier) {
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
                                isFuture = cell.isFuture,
                                selected = selected == cell.day,
                                label = cell.label,
                                onClick = {
                                    if (!cell.isFuture) {
                                        selected = if (selected == cell.day) null else cell.day
                                    }
                                },
                            )
                            if (selected == cell.day && dayDetails != null) {
                                DayPopover(
                                    date = month.atDay(cell.day),
                                    detail = dayDetails[cell.day],
                                    column = i,
                                    onDismiss = { selected = null },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (dayDetails == null) selected?.let { day ->
            val date = month.atDay(day)
            val sec = secondsByDay[day] ?: 0L
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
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
                    Modifier.fillMaxWidth(),
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Text2,
                    textAlign = TextAlign.Center,
                )
                val splits = tagSplitsByDay[day].orEmpty()
                if (sec > 0 && splits.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    splits.forEach { (tag, tagSec) ->
                        val color = if (tag == "Untagged") LatentColors.Text3
                        else LatentTagPalette.colorFor(tag, tagStyles)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                tag,
                                Modifier.weight(1f),
                                style = LatentTypography.sans.copy(fontSize = 13.sp),
                                color = LatentColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                formatDuration(tagSec),
                                style = LatentTypography.mono.copy(fontSize = 11.sp),
                                color = LatentColors.Text2,
                            )
                        }
                    }
                }
            }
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
private fun DayCell(
    day: Int,
    level: Int,
    maxLevel: Int,
    isToday: Boolean,
    isFuture: Boolean,
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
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
            .then(if (isFuture) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onClick))
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(2.dp)
                .clip(shape)
                // Past empty days are filled ink tiles; future days are just dim numbers.
                .background(
                    when {
                        isFuture -> Color.Transparent
                        level == 0 -> LatentColors.Control
                        else -> heatColor(level, maxLevel)
                    }
                )
                .border(1.dp, if (isFuture) Color.Transparent else border, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.toString(),
                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                color = when {
                    isFuture -> LatentColors.Text3.copy(alpha = 0.55f)
                    level == 0 -> LatentColors.Text2
                    level * 2 <= maxLevel -> LatentColors.Paper
                    else -> LatentColors.OnAccent
                },
            )
        }
    }
}

/** The floating day card: date, total, session count and one row per tag. */
@Composable
private fun DayPopover(
    date: LocalDate,
    detail: CalendarDayDetail?,
    column: Int,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val popWidth = 196.dp
    val xOffset = with(density) {
        // Keep the card on-screen for cells on the right-hand side of the week.
        if (column >= 4) -(popWidth - 40.dp).roundToPx() else 0
    }
    val yOffset = with(density) { 42.dp.roundToPx() }
    val totalSec = detail?.totalSec ?: 0L
    val count = detail?.sessionCount ?: 0
    val tags = detail?.tags.orEmpty()

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(xOffset, yOffset),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            Modifier
                .width(popWidth)
                .clip(RoundedCornerShape(14.dp))
                .background(LatentColors.Control)
                .border(1.dp, LatentColors.Border, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    date.format(PopoverDayFormat),
                    Modifier.weight(1f),
                    style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
                Text(
                    formatSpan(totalSec),
                    style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                if (count == 1) "1 session" else "$count sessions",
                style = LatentTypography.sans.copy(fontSize = 12.sp),
                color = LatentColors.Text2,
            )
            if (tags.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "No sessions",
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Text2,
                )
            } else {
                Spacer(Modifier.height(8.dp))
                tags.forEach { slice ->
                    val color = LatentTagPalette.colorFor(slice.tag, com.blatant.latent.core.LocalTagStyles.current)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            slice.tag ?: "Untagged",
                            Modifier.weight(1f),
                            style = LatentTypography.sans.copy(fontSize = 13.sp),
                            color = LatentColors.Paper,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            formatSpan(slice.seconds),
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

/** "December 12, 1h 20m" — a day cell the screen reader can actually name. */
private fun spokenDayLabel(date: LocalDate, sec: Long): String {
    val d = date.format(SpokenDayFormat)
    return if (sec > 0) "$d, ${formatDuration(sec)}" else d
}

@Composable
internal fun HeatLegend(buckets: List<HeatBucket>, maxLevel: Int, modifier: Modifier = Modifier) {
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
