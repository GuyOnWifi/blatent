package com.blatant.latent.feature.group

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.PublicGroup
import com.blatant.latent.data.PublicGroups
import com.blatant.latent.feature.home.Avatar
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.lerp
import java.time.LocalDate
import kotlin.math.floor

/** Which of the three group actions the tile opened. */
private enum class GroupAction { Create, Join, Find }

/**
 * The Groups tab, shown in place on Home. Until group membership is wired to
 * the shared backend, this is the native empty state: an animated sample
 * group card ("The Larpers") that previews what a group looks like, plus the
 * two ways in — start one with friends, or find a public one by subject.
 */
@Composable
fun GroupsTab() {
    var sheet by remember { mutableStateOf<GroupAction?>(null) }
    // public_groups_v2: real groups by subject, each wearing its banner_colors.
    val publicGroups by androidx.compose.runtime.produceState<List<PublicGroup>?>(null) {
        value = PublicGroups.fetch()
    }
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 14.dp, bottom = 24.dp),
        ) {
            SampleGroupCard()
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                WithFriendsTile(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onCreate = { sheet = GroupAction.Create },
                    onJoin = { sheet = GroupAction.Join },
                )
                MeetPeopleTile(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onFind = { sheet = GroupAction.Find },
                )
            }
            publicGroups?.takeIf { it.isNotEmpty() }?.let { groups ->
                Spacer(Modifier.height(20.dp))
                Text(
                    "PUBLIC GROUPS",
                    style = LatentTypography.mono.copy(fontSize = 11.sp),
                    color = LatentColors.Text3,
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    groups.take(6).forEach { PublicGroupCard(it) }
                }
            }
        }
        sheet?.let { action ->
            GroupAvailabilitySheet(action, publicGroups.orEmpty(), onDismiss = { sheet = null })
        }
    }
}

// ------------------------------------------------------------ sample group

private data class SampleRunner(val name: String, val hours: FloatArray)

/**
 * The preview group's week, in cumulative hours per day from Sunday to
 * Saturday. The totals add up to 16h 30m together, with Chloe 1h 45m ahead of
 * Eddie, so the card, status line and leaderboard all tell the same story.
 */
private val sampleRunners = listOf(
    SampleRunner("Chloe", floatArrayOf(1.0f, 2.0f, 3.2f, 4.3f, 5.1f, 5.8f, 6.333f)),
    SampleRunner("Eddie", floatArrayOf(0.6f, 1.4f, 2.3f, 3.2f, 3.9f, 4.4f, 4.583f)),
    SampleRunner("Sam", floatArrayOf(0.4f, 1.0f, 1.7f, 2.3f, 2.7f, 3.0f, 3.167f)),
    SampleRunner("Maya", floatArrayOf(0.3f, 0.7f, 1.2f, 1.6f, 1.9f, 2.2f, 2.417f)),
)

private val groupBorderBrush = Brush.linearGradient(
    listOf(
        Color(0xFF7B8CFF),
        Color(0xFFA07ADD),
        Color(0xFFE0A47C),
        Color(0xFF5B79F0),
    ),
)

private val groupCardBackground = Brush.linearGradient(
    listOf(
        Color(0xFF13161E),
        Color(0xFF1B1520),
        Color(0xFF141210),
    ),
)

@Composable
private fun SampleGroupCard(modifier: Modifier = Modifier) {
    var replay by remember { mutableIntStateOf(0) }
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(groupBorderBrush)
            .padding(1.5.dp)
            .clip(RoundedCornerShape(20.5.dp))
            .background(groupCardBackground)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = "Replay the week",
                role = Role.Button,
            ) { replay++ },
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OverlappingAvatars(
                    names = listOf("Chloe", "Eddie", "Sam"),
                    size = 32.dp,
                    overlap = 11.dp,
                    borderColor = Color(0xFF13161E),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "The Larpers",
                        style = LatentTypography.serif.copy(fontSize = 26.sp, lineHeight = 30.sp),
                        color = LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Eddie's #2 · 1h 45m behind Chloe",
                        style = LatentTypography.sans.copy(fontSize = 13.sp),
                        color = LatentColors.Text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                "16h 30m together",
                style = LatentTypography.serif.copy(fontSize = 24.sp, lineHeight = 28.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(6.dp))
            SampleRaceChart(
                replay = replay,
                modifier = Modifier.fillMaxWidth().height(146.dp),
            )
            Spacer(Modifier.height(10.dp))
            SampleLeaderPreview()
        }
    }
}

@Composable
private fun OverlappingAvatars(
    names: List<String>,
    size: Dp,
    overlap: Dp,
    borderColor: Color,
    modifier: Modifier = Modifier,
) {
    val count = names.size.coerceAtLeast(1)
    val step = size - overlap
    Box(
        modifier
            .width(size + step * (count - 1).toFloat())
            .height(size),
    ) {
        names.forEachIndexed { i, name ->
            Avatar(
                url = null,
                name = name,
                size = size,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = step * i.toFloat())
                    .border(1.5.dp, borderColor, CircleShape),
            )
        }
    }
}

/**
 * The sample week's race: one cumulative line per runner, drawn from Sunday up
 * to today, with each runner's avatar riding the head of their line. Appearing
 * on screen and every tap on the card replay the week from Sunday.
 */
@Composable
private fun SampleRaceChart(replay: Int, modifier: Modifier = Modifier) {
    val todayIndex = remember {
        (LocalDate.now().dayOfWeek.value % 7).coerceIn(0, 6)
    }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(replay, todayIndex) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = todayIndex.toFloat(),
            animationSpec = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
        )
    }
    val measurer = rememberTextMeasurer()
    val labelStyle = remember {
        LatentTypography.mono.copy(fontSize = 9.sp, color = LatentColors.Text3)
    }
    val weekdayLabels = remember { listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat") }
    val measuredLabels = remember(measurer, labelStyle) {
        weekdayLabels.map { measurer.measure(it, labelStyle) }
    }
    val maxHours = remember {
        sampleRunners.maxOf { it.hours.last() }.coerceAtLeast(1f)
    }
    val visibleDay = progress.value.coerceIn(0f, todayIndex.toFloat())
    val wholeDay = floor(visibleDay).toInt().coerceIn(0, 6)
    val dayFraction = (visibleDay - floor(visibleDay)).coerceIn(0f, 1f)

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val labelH = 16.dp
        val topInset = 10.dp
        val chartH = (maxHeight - labelH).coerceAtLeast(0.dp)
        val chartHpx = with(density) { chartH.toPx() }
        val topInsetPx = with(density) { topInset.toPx() }
        val stepX = maxWidth / 6f

        Canvas(Modifier.fillMaxSize()) {
            for (i in 1..3) {
                val y = chartHpx * i / 4f
                drawLine(
                    LatentColors.Border,
                    Offset(0f, y),
                    Offset(widthPx, y),
                    strokeWidth = 1f,
                )
            }
            val stepXpx = widthPx / 6f
            val lineWidth = 1.6.dp.toPx()
            sampleRunners.forEachIndexed { idx, runner ->
                val path = Path()
                val firstY = chartHpx - (runner.hours[0] / maxHours) * (chartHpx - topInsetPx)
                path.moveTo(0f, chartHpx)
                path.lineTo(0f, firstY)
                var prevX = 0f
                var prevY = firstY
                for (d in 1..wholeDay) {
                    val x = d * stepXpx
                    val y = chartHpx - (runner.hours[d] / maxHours) * (chartHpx - topInsetPx)
                    val mid = (prevX + x) / 2f
                    path.cubicTo(mid, prevY, mid, y, x, y)
                    prevX = x
                    prevY = y
                }
                if (dayFraction > 0.001f && wholeDay < 6) {
                    val startVal = runner.hours[wholeDay]
                    val endVal = runner.hours[wholeDay + 1]
                    val value = startVal + (endVal - startVal) * dayFraction
                    val x = (wholeDay + dayFraction) * stepXpx
                    val y = chartHpx - (value / maxHours) * (chartHpx - topInsetPx)
                    val mid = (prevX + x) / 2f
                    path.cubicTo(mid, prevY, mid, y, x, y)
                }
                drawPath(
                    path,
                    color = LatentColors.Paper.copy(alpha = (0.88f - idx * 0.15f).coerceAtLeast(0.38f)),
                    style = Stroke(
                        width = lineWidth,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            measuredLabels.forEachIndexed { i, layout ->
                val x = (i * stepXpx - layout.size.width / 2f)
                    .coerceIn(0f, (widthPx - layout.size.width).coerceAtLeast(0f))
                drawText(layout, topLeft = Offset(x, heightPx - layout.size.height))
            }
        }

        // A face at the head of each line, sitting exactly on the animated point.
        val marker = 21.dp
        val maxLeft = (maxWidth - marker).coerceAtLeast(0.dp)
        val maxTop = (maxHeight - labelH - marker).coerceAtLeast(0.dp)
        sampleRunners.forEach { runner ->
            val hours = if (dayFraction > 0.001f && wholeDay < 6) {
                val startVal = runner.hours[wholeDay]
                val endVal = runner.hours[wholeDay + 1]
                startVal + (endVal - startVal) * dayFraction
            } else {
                runner.hours[wholeDay]
            }
            val x = stepX * visibleDay - marker / 2
            val y = chartH - (chartH - topInset) * (hours / maxHours) - marker / 2
            Box(
                Modifier
                    .offset(
                        x = x.coerceIn(0.dp, maxLeft),
                        y = y.coerceIn(0.dp, maxTop),
                    )
                    .size(marker)
                    .border(1.dp, LatentColors.Ink, CircleShape),
            ) {
                Avatar(
                    url = null,
                    name = runner.name,
                    size = marker,
                )
            }
        }
    }
}

@Composable
private fun SampleLeaderPreview() {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "1",
            style = LatentTypography.mono,
            color = LatentColors.Text3,
            modifier = Modifier.width(18.dp),
        )
        Avatar(url = null, name = "Chloe", size = 26.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Chloe",
                style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                color = LatentColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            SampleTagBar(Modifier.fillMaxWidth(0.68f).height(4.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(
            "6h 20m",
            style = LatentTypography.serif.copy(fontSize = 17.sp, lineHeight = 20.sp),
            color = LatentColors.Paper,
        )
    }
}

@Composable
private fun SampleTagBar(modifier: Modifier = Modifier) {
    val splits = listOf("Study" to 2.8f, "Reading" to 2.0f, "Notes" to 1.53f)
    val total = splits.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1f)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        splits.forEach { (tag, share) ->
            Box(
                Modifier
                    .weight(share / total)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(com.blatant.latent.core.tagColor(tag)),
            )
        }
    }
}

// --------------------------------------------------------------- the tiles

@Composable
private fun WithFriendsTile(
    modifier: Modifier = Modifier,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp))
            .padding(14.dp),
    ) {
        OverlappingAvatars(
            names = listOf("jan", "Jenna", "Eddie"),
            size = 30.dp,
            overlap = 10.dp,
            borderColor = LatentColors.Surface,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "With your friends",
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp, lineHeight = 20.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "jan, Jenna and 21 others are on Latent.",
            style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = LatentColors.Text2,
        )
        Spacer(Modifier.height(14.dp))
        PillButton("Create a group", onClick = onCreate)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(10.dp))
        Text(
            "Join with a code",
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onJoin)
                .padding(vertical = 4.dp),
        )
    }
}

@Composable
private fun MeetPeopleTile(
    modifier: Modifier = Modifier,
    onFind: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp))
            .padding(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SubjectChip("Math")
            SubjectChip("+5")
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Meet new people",
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp, lineHeight = 20.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Public groups by subject, with strangers.",
            style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = LatentColors.Text2,
        )
        Spacer(Modifier.height(14.dp))
        PillButton("Find a group", onClick = onFind)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Recording),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "40.8K studying now",
                style = LatentTypography.mono.copy(fontSize = 10.sp),
                color = LatentColors.Text3,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SubjectChip(label: String) {
    Text(
        label,
        style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
        color = LatentColors.Paper,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun PillButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(44.dp),
        shape = RoundedCornerShape(50),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = LatentColors.Paper,
            contentColor = LatentColors.Ink,
        ),
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
            maxLines = 1,
        )
    }
}

// --------------------------------------------------------- group actions

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupAvailabilitySheet(action: GroupAction, groups: List<PublicGroup>, onDismiss: () -> Unit) {
    val title: String
    val body: String
    when (action) {
        GroupAction.Create -> {
            title = "Create a group"
            body = "Creating groups isn't available on Android yet. Once groups are " +
                "connected to Latent, you'll be able to start one with your friends here."
        }
        GroupAction.Join -> {
            title = "Join with a code"
            body = "Joining a group with a code isn't available on Android yet. Ask your " +
                "friend for an invite once group codes work here."
        }
        GroupAction.Find -> {
            title = "Find a group"
            body = "Public groups by subject aren't available on Android yet. You'll be " +
                "able to browse subjects and meet new people here once groups launch on Android."
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 28.dp),
        ) {
            Text(
                title,
                style = LatentTypography.serif.copy(fontSize = 26.sp, lineHeight = 30.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(10.dp))
            if (action == GroupAction.Find && groups.isNotEmpty()) {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    groups.forEach { PublicGroupCard(it) }
                }
            } else {
                Text(
                    body,
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Text2,
                )
            }
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Control)
                    .clickable(role = Role.Button, onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Got it",
                    style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                    color = LatentColors.Paper,
                )
            }
        }
    }
}

// ----------------------------------------------------------- public groups

/**
 * The banner a group card wears: its server `banner_colors` gradient, a
 * single server colour washed toward ink, or (none sent) its subject's colour.
 */
internal fun groupBannerColors(bannerArgb: List<Int>, subjectTint: Color): List<Color> = when {
    bannerArgb.size >= 2 -> bannerArgb.map { Color(it) }
    bannerArgb.size == 1 -> listOf(Color(bannerArgb[0]), lerp(Color(bannerArgb[0]), LatentColors.Ink, 0.55f))
    else -> listOf(lerp(LatentColors.Control, subjectTint, 0.45f), LatentColors.Surface)
}

@Composable
private fun PublicGroupCard(group: PublicGroup) {
    val subjectTint = com.blatant.latent.core.tagColor(group.subject ?: group.name)
    val colors = remember(group.bannerColors, subjectTint) { groupBannerColors(group.bannerColors, subjectTint) }
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, shape),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(Brush.linearGradient(colors)),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    group.name,
                    style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                group.memberCount?.let { n ->
                    Text(
                        if (n == 1) "1 member" else "$n members",
                        style = LatentTypography.mono.copy(fontSize = 10.sp),
                        color = LatentColors.Text3,
                    )
                }
            }
            group.subject?.let { subject ->
                Spacer(Modifier.width(10.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(LatentColors.Control)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(colors.first()))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        subject,
                        style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                        color = LatentColors.Paper,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
