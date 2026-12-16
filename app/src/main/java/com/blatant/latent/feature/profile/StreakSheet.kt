package com.blatant.latent.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.Session
import com.blatant.latent.data.StatsRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One calendar day in your current streak week. */
data class StreakDay(
    val date: LocalDate,
    /** The weekday's initial (S M T W T F S), whatever day the week starts on. */
    val letter: String,
    /** True once that day has 25 minutes of sessions behind it. */
    val earned: Boolean,
    /** The local date the app calls today, whatever the week start is. */
    val isToday: Boolean = false,
    /** After today: not yet playable, drawn dim. */
    val isFuture: Boolean = false,
)

/**
 * Your current streak week, Sunday through Saturday, built from the same
 * 25-minutes-a-day / 3-days-a-week rule as [StatsRepository.streakWeeks].
 */
data class StreakWeek(
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    val today: LocalDate,
    val days: List<StreakDay>,
) {
    /** Distinct qualifying days so far this week (may exceed 3). */
    val earnedDays: Int get() = days.count { it.earned }

    /** What the pill and the big counter show: progress toward the 3-day week. */
    val shownEarned: Int get() = earnedDays.coerceAtMost(StatsRepository.STREAK_DAYS_PER_WEEK)

    val isEarned: Boolean get() = earnedDays >= StatsRepository.STREAK_DAYS_PER_WEEK

    companion object {
        private fun letterFor(day: java.time.DayOfWeek): String = when (day) {
            java.time.DayOfWeek.MONDAY -> "M"
            java.time.DayOfWeek.TUESDAY, java.time.DayOfWeek.THURSDAY -> "T"
            java.time.DayOfWeek.WEDNESDAY -> "W"
            java.time.DayOfWeek.FRIDAY -> "F"
            java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY -> "S"
        }

        fun of(
            sessions: List<Session>,
            today: LocalDate = LocalDate.now(),
            weekStartDay: java.time.DayOfWeek = java.time.DayOfWeek.SUNDAY,
        ): StreakWeek {
            val zone = ZoneId.systemDefault()
            val byDay = sessions.groupBy {
                Instant.ofEpochSecond(it.startedAtSec).atZone(zone).toLocalDate()
            }.mapValues { (_, list) -> list.sumOf { it.durationSec } }
            // Same week start as the streak calculation in StatsRepository.
            val start = today.minusDays(
                ((today.dayOfWeek.value - weekStartDay.value + 7) % 7).toLong()
            )
            val days = (0..6).map { offset ->
                val d = start.plusDays(offset.toLong())
                StreakDay(
                    date = d,
                    letter = letterFor(d.dayOfWeek),
                    earned = !d.isAfter(today) &&
                        (byDay[d] ?: 0L) >= StatsRepository.STREAK_DAY_SEC,
                    isToday = d == today,
                    isFuture = d.isAfter(today),
                )
            }
            return StreakWeek(
                weekStart = start,
                weekEnd = start.plusDays(6),
                today = today,
                days = days,
            )
        }
    }
}

/** The tappable pill next to your own name: 🔥 1 | 3/3 › */
@Composable
internal fun StreakPill(streakWeeks: Int, week: StreakWeek, onClick: () -> Unit) {
    val label = buildString {
        append(if (streakWeeks == 1) "1-week streak" else "$streakWeeks-week streak")
        append(", ${week.shownEarned} of ${StatsRepository.STREAK_DAYS_PER_WEEK} days this week")
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
            .clickable(role = Role.Button, onClickLabel = "Your streak week", onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.LocalFireDepartment, null, Modifier.size(12.dp),
            tint = if (streakWeeks > 0) LatentColors.Accent else LatentColors.Text3,
        )
        Spacer(Modifier.width(3.dp))
        Text(
            streakWeeks.toString(),
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = if (streakWeeks > 0) LatentColors.Accent else LatentColors.Text3,
        )
        Spacer(Modifier.width(6.dp))
        Box(Modifier.width(1.dp).height(11.dp).background(LatentColors.Text3.copy(alpha = 0.5f)))
        Spacer(Modifier.width(6.dp))
        Text(
            "${week.shownEarned}/${StatsRepository.STREAK_DAYS_PER_WEEK}",
            style = LatentTypography.sans.copy(fontSize = 12.sp, lineHeight = 17.sp),
            color = LatentColors.Paper,
        )
        Icon(
            Icons.Rounded.KeyboardArrowRight, null, Modifier.size(15.dp),
            tint = LatentColors.Text3,
        )
    }
}

/** "Your streak week" — the sheet behind the profile streak pill. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StreakSheet(
    streakWeeks: Int,
    week: StreakWeek,
    weekStartDay: java.time.DayOfWeek,
    startLabel: String,
    onOpenStartPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dayFormat = remember {
        DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
    }
    val range = remember(week.weekStart) {
        "${dayFormat.format(week.weekStart)} – ${dayFormat.format(week.weekEnd)}"
            .uppercase(Locale.US)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Ink,
        contentColor = LatentColors.Paper,
        scrimColor = SheetScrim,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 10.dp, bottom = 28.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Your streak week",
                    Modifier.weight(1f),
                    style = LatentTypography.sansSemibold.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = LatentColors.Paper,
                )
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Close", onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Close, null, Modifier.size(22.dp),
                        tint = LatentColors.Paper,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            // The week card: streak count, seven day chips, counter, stamp and range.
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(LatentColors.Surface)
                    .padding(horizontal = 14.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Flame, the big week count, then the spaced mono caption under it.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.LocalFireDepartment, null, Modifier.size(34.dp),
                        tint = if (streakWeeks > 0) LatentColors.Accent else LatentColors.Text3,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        streakWeeks.toString(),
                        style = LatentTypography.serif.copy(fontSize = 52.sp, lineHeight = 56.sp),
                        color = LatentColors.Paper,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "WEEK STREAK",
                    style = LatentTypography.mono.copy(fontSize = 12.sp, letterSpacing = 3.sp),
                    color = LatentColors.Text2,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    week.days.forEach { day ->
                        StreakDayChip(day, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(24.dp))
                Row {
                    Text(
                        week.shownEarned.toString(),
                        Modifier.alignByBaseline(),
                        style = LatentTypography.serif.copy(fontSize = 38.sp, lineHeight = 42.sp),
                        color = LatentColors.Paper,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "/${StatsRepository.STREAK_DAYS_PER_WEEK} days",
                        Modifier.alignByBaseline(),
                        style = LatentTypography.mono.copy(fontSize = 13.sp, letterSpacing = 0.8.sp),
                        color = LatentColors.Text2,
                    )
                }
                Spacer(Modifier.height(18.dp))
                Box(
                    Modifier
                        .rotate(-2f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(LatentColors.Accent)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    Text(
                        if (week.isEarned) "WEEK EARNED"
                        else "${week.shownEarned} / ${StatsRepository.STREAK_DAYS_PER_WEEK} DAYS",
                        style = LatentTypography.monoBig.copy(fontSize = 13.sp, letterSpacing = 2.sp),
                        color = LatentColors.OnAccent,
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    if (week.isEarned) {
                        "Your next streak week starts " +
                            week.weekEnd.plusDays(1).dayOfWeek
                                .getDisplayName(java.time.format.TextStyle.FULL, Locale.US) + "."
                    }
                    else "Hit 25 minutes on 3 days this week to earn it.",
                    style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                    color = LatentColors.Paper,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(9.dp))
                Text(
                    range,
                    style = LatentTypography.mono.copy(fontSize = 11.sp, letterSpacing = 1.3.sp),
                    color = LatentColors.Text3,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(20.dp))
            StreakRule(
                icon = { Icon(Icons.Rounded.Schedule, null, Modifier.size(19.dp), tint = LatentColors.Text2) },
                text = "A day counts once it has 25 minutes.",
            )
            Spacer(Modifier.height(14.dp))
            StreakRule(
                icon = { Icon(Icons.Rounded.CheckCircle, null, Modifier.size(19.dp), tint = LatentColors.Text2) },
                text = "3 different days earn the week.",
            )

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(LatentColors.Surface)
                    .clickable(role = Role.Button, onClickLabel = "Streak week starts on", onClick = onOpenStartPicker)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LatentColors.Control),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.CalendarMonth, null, Modifier.size(20.dp),
                        tint = LatentColors.Paper,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Streak week starts on",
                        style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                        maxLines = 1,
                        color = LatentColors.Paper,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "The day your streak began",
                        style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
                        color = LatentColors.Text2,
                    )
                }
                Spacer(Modifier.width(8.dp))
                // Always a weekday ("Sunday"), never the long anchor phrase, so the title holds one line.
                Text(
                    startLabel,
                    style = LatentTypography.sans.copy(fontSize = 15.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp),
                    tint = LatentColors.Text3,
                )
            }
        }
    }
}

@Composable
private fun StreakDayChip(day: StreakDay, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    // Today stays a dim tile whose only gold is its date, even after the day (or the
    // week) is earned, so the current day is never just one more checkmark.
    val today = day.isToday
    val accent = !today && day.earned
    Column(
        modifier
            .height(58.dp)
            .graphicsLayer { alpha = if (day.isFuture) 0.5f else 1f }
            .clip(shape)
            .background(
                when {
                    today -> LatentColors.Control
                    day.earned -> LatentColors.Accent.copy(alpha = 0.14f)
                    else -> LatentColors.Control
                }
            )
            .border(
                1.dp,
                if (accent) LatentColors.Accent.copy(alpha = 0.8f)
                else LatentColors.Border,
                shape,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            day.letter,
            style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 0.8.sp),
            color = if (accent) LatentColors.Accent else LatentColors.Text3,
        )
        Spacer(Modifier.height(4.dp))
        if (day.earned && !today) {
            Icon(
                Icons.Rounded.Check, null, Modifier.size(21.dp),
                tint = LatentColors.Accent,
            )
        } else {
            Text(
                day.date.dayOfMonth.toString(),
                style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 17.sp),
                color = when {
                    today -> LatentColors.Accent
                    day.earned -> LatentColors.Accent
                    day.isFuture -> LatentColors.Text3.copy(alpha = 0.55f)
                    else -> LatentColors.Text3
                },
            )
        }
    }
}

@Composable
private fun StreakRule(icon: @Composable () -> Unit, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        icon()
        Spacer(Modifier.width(12.dp))
        Text(text, style = LatentTypography.sans.copy(fontSize = 15.sp), color = LatentColors.Paper)
    }
}

/** The page behind the streak sheets dims well down, like the native sheet. */
internal val SheetScrim = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f)
