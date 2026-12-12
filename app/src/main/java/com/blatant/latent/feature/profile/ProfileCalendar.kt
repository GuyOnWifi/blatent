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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

/** Butter at four strengths. Index = [StatsRepository.heatLevel]; 0 is drawn as an outline. */
private val heatAlpha = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

private fun heatColor(level: Int): Color =
    if (level == 0) Color.Transparent else LatentColors.Accent.copy(alpha = heatAlpha[level])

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
) {
    val current = YearMonth.now()
    val today = LocalDate.now()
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

        val gap = 8.dp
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

        val lead = month.atDay(1).dayOfWeek.value % 7
        val cells = List(lead) { null } + (1..month.lengthOfMonth()).toList()
        cells.chunked(7).forEach { week ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = gap),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                for (i in 0 until 7) {
                    val day = week.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(1f)) {
                        if (day != null) {
                            DayCell(
                                day = day,
                                level = StatsRepository.heatLevel(secondsByDay[day] ?: 0L),
                                isToday = month.atDay(day) == today,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        HeatLegend(Modifier.align(Alignment.End))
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
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$name ${month.year}", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
        Spacer(Modifier.width(6.dp))
        // the month-switch glyph: back to this month from wherever you wandered
        Icon(Icons.Rounded.Sync, "Jump to this month", Modifier.size(14.dp), tint = LatentColors.Text2)
    }
}

@Composable
private fun DayCell(day: Int, level: Int, isToday: Boolean) {
    val shape = RoundedCornerShape(8.dp)
    val border = when {
        isToday -> LatentColors.Paper.copy(alpha = 0.6f)
        else -> Color.Transparent
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            // empty days are filled ink tiles, not outlines, like the iPhone
            .background(if (level == 0) LatentColors.Control else heatColor(level))
            .border(1.dp, border, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            day.toString(),
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = when (level) {
                0 -> LatentColors.Text2
                1 -> LatentColors.Paper
                else -> LatentColors.OnAccent
            },
        )
    }
}

@Composable
private fun HeatLegend(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("0", "<25m", "<1h30", "<3h", "3h+").forEachIndexed { level, label ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(width = 30.dp, height = 10.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (level == 0) LatentColors.Control else heatColor(level))
                )
                Spacer(Modifier.height(3.dp))
                Text(label, style = LatentTypography.mono.copy(fontSize = 9.sp), color = LatentColors.Text3)
            }
        }
    }
}
