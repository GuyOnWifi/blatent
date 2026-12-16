package com.blatant.latent.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val sheetDayFormat = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

/** Which day a streak week starts on: a weekday, or the day the current streak began. */
internal fun streakStartLabel(day: DayOfWeek?): String =
    day?.let { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
        ?: "The day my streak starts"

/**
 * The shared "Streak week starts on" picker, reachable from Settings and from
 * Your streak week. One change every 30 days, like the native app; the saved
 * choice is marked Current and cannot be re-picked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StreakWeekStartSheet(
    current: DayOfWeek?,
    anchorDay: DayOfWeek?,
    lastChangedAtSec: Long?,
    onPick: (DayOfWeek?) -> Unit,
    onDismiss: () -> Unit,
) {
    val nextChange = lastChangedAtSec?.let {
        Instant.ofEpochSecond(it + STREAK_WEEK_START_COOLDOWN_DAYS * 86_400L)
            .atZone(ZoneId.systemDefault()).toLocalDate()
    }
    val locked = nextChange != null && nextChange.isAfter(LocalDate.now())
    // Sunday first, Saturday last, the way the native picker lists the week.
    val options = remember {
        listOf<DayOfWeek?>(null, DayOfWeek.SUNDAY) + DayOfWeek.entries.filter { it != DayOfWeek.SUNDAY }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
        scrimColor = com.blatant.latent.feature.profile.SheetScrim,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 10.dp, bottom = 24.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Streak week starts on",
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
                    Icon(Icons.Rounded.Close, null, Modifier.size(22.dp), tint = LatentColors.Paper)
                }
            }
            Spacer(Modifier.height(14.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(LatentColors.Control),
            ) {
                options.forEachIndexed { index, day ->
                    if (index > 0) {
                        Box(
                            Modifier
                                .padding(start = 16.dp)
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(LatentColors.Border),
                        )
                    }
                    val selected = day == current
                    val title = if (day == null) "The day my streak starts" else streakStartLabel(day)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable(
                                enabled = !locked && !selected,
                                role = Role.RadioButton,
                                onClickLabel = title,
                            ) { onPick(day) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                title,
                                style = LatentTypography.sans.copy(fontSize = 16.sp),
                                color = if (locked && !selected) LatentColors.Text2 else LatentColors.Paper,
                            )
                            if (day == null) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "Each new streak starts its own week",
                                    style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
                                    color = LatentColors.Text3,
                                )
                            }
                        }
                        if (selected) {
                            Text(
                                "Current",
                                style = LatentTypography.sans.copy(fontSize = 14.sp),
                                color = LatentColors.Text3,
                            )
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Rounded.Check, null, Modifier.size(18.dp),
                                tint = LatentColors.Accent,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                if (locked) {
                    "You can change this once every 30 days, so a week can't be moved to save a streak. " +
                        "Next change opens on " + sheetDayFormat.format(nextChange) + "."
                } else {
                    "You can change this once every 30 days, so a week can't be moved to save a streak."
                },
                style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = if (locked) LatentColors.Accent else LatentColors.Text3,
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

private const val STREAK_WEEK_START_COOLDOWN_DAYS = 30
