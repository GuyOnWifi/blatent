@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.blatant.latent.feature.record

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import kotlin.math.roundToInt

/**
 * The panel behind the sliders button on Record. Video and clock dimming are
 * separate levels, the dim delay is a choice, and the timer alarm has three
 * modes. Only the on-screen preview dims: camera exposure and the recorded clip
 * keep their normal brightness.
 *
 * It is a compact right-aligned card hung under the sliders icon in the upper
 * part of the screen, not a sheet: the clock stays where it is in the middle
 * (below the card) and previews the dim levels live while you drag
 * ([onLiveVideo] / [onLiveClock] report every move). The card keeps its own
 * dark background so it stays readable at any level. [clockTopInRoot] is the
 * top of the clock in root pixels; the card never grows past it (it scrolls
 * instead on short screens).
 */
@Composable
internal fun RecordDisplayPane(
    dimVideo: Float,
    dimClock: Float,
    dimDelaySec: Int,
    alarmMode: String,
    onDimVideo: (Float) -> Unit,
    onDimClock: (Float) -> Unit,
    onDimDelay: (Int) -> Unit,
    onAlarmMode: (String) -> Unit,
    onClose: () -> Unit,
    onLiveVideo: (Float) -> Unit = {},
    onLiveClock: (Float) -> Unit = {},
    clockTopInRoot: Float? = null,
) {
    var liveVideo by remember { mutableFloatStateOf(dimVideo) }
    LaunchedEffect(dimVideo) { liveVideo = dimVideo }
    var paneTopInRoot by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    // Room between the card's top and the clock, less a small gap.
    val maxHeight: Dp = clockTopInRoot
        ?.let { with(density) { (it - paneTopInRoot).toDp() } - 14.dp }
        ?.coerceAtLeast(160.dp)
        ?: Dp.Unspecified
    Box(
        Modifier
            .fillMaxSize()
            // The panel owns the screen's taps: they must not reach the record
            // button under it. A tap anywhere outside the card closes it.
            .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) },
    ) {
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .topSafePadding()
                // Under the sliders icon (6dp inset + its touch target).
                .padding(top = 54.dp, end = 10.dp)
                .fillMaxWidth(0.7f)
                .widthIn(min = 270.dp)
                .onGloballyPositioned { paneTopInRoot = it.positionInRoot().y }
                .heightIn(max = maxHeight)
                .clip(RoundedCornerShape(22.dp))
                .background(LatentColors.Ink.copy(alpha = 0.86f))
                // Taps on the card must not close it.
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.End,
        ) {
            BrightnessBlock(
                label = "Video Brightness",
                value = dimVideo,
                icon = Icons.Rounded.Videocam,
                caption = DimCopy::video,
                onChange = onDimVideo,
                onLive = {
                    liveVideo = it
                    onLiveVideo(it)
                },
            )
            Spacer(Modifier.height(8.dp))
            BrightnessBlock(
                label = "Clock Brightness",
                value = dimClock,
                icon = Icons.Rounded.Schedule,
                caption = DimCopy::clock,
                onChange = onDimClock,
                onLive = onLiveClock,
            )

            Spacer(Modifier.height(12.dp))
            SegmentHeader("Automatic Dimming", Icons.Rounded.Bedtime)
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                listOf(3, 5, 10).forEach { sec ->
                    Segment(
                        label = "${sec}s",
                        selected = dimDelaySec == sec,
                        onClick = { onDimDelay(sec) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            PaneHelp(DimCopy.automatic(dimDelaySec, liveVideo))

            Spacer(Modifier.height(12.dp))
            SegmentHeader("Alarm", Icons.Rounded.Alarm)
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                listOf("alarm" to "Alarm", "vibrate" to "Vibrate", "off" to "Off").forEach { (mode, label) ->
                    Segment(
                        label = label,
                        selected = alarmMode == mode,
                        onClick = { onAlarmMode(mode) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            PaneHelp(DimCopy.alarm(alarmMode))
        }
    }
}

/** One line of right-aligned help under a row. */
@Composable
private fun PaneHelp(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth(),
        style = PaneCaption,
        color = LatentColors.Text3,
        textAlign = TextAlign.End,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private val PaneCaption = LatentTypography.sans.copy(fontSize = 12.sp, lineHeight = 16.sp)

@Composable
private fun BrightnessBlock(
    label: String,
    value: Float,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    caption: (Float) -> String,
    onChange: (Float) -> Unit,
    onLive: (Float) -> Unit = {},
) {
    // Dragged locally and saved on release: writing DataStore on every move and
    // reading it back async made the thumb lag and jump back mid-drag.
    var local by remember { mutableFloatStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (!dragging) {
            local = value
            onLive(value)
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "${DimLevels.percent(local)}",
            // Fixed width: 0 vs 100 must not shift the title left and right.
            Modifier.width(32.dp),
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = LatentColors.Accent,
            textAlign = TextAlign.End,
        )
        Spacer(Modifier.width(8.dp))
        Icon(icon, null, Modifier.size(18.dp), tint = LatentColors.Paper)
    }
    Slider(
        value = local,
        onValueChange = {
            dragging = true
            local = it
            onLive(it)
        },
        onValueChangeFinished = {
            dragging = false
            onChange(local)
        },
        valueRange = 0f..1f,
        modifier = Modifier.fillMaxWidth().height(36.dp),
        colors = SliderDefaults.colors(
            activeTickColor = Color.Transparent,
            inactiveTickColor = Color.Transparent,
        ),
        // The native slider has a fat cream pill, not a thin handle.
        thumb = {
            Box(
                Modifier
                    .size(width = 24.dp, height = 28.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Paper)
            )
        },
        track = { state ->
            val range = state.valueRange.endInclusive - state.valueRange.start
            val fraction = if (range <= 0f) 0f else {
                ((state.value - state.valueRange.start) / range).coerceIn(0f, 1f)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Control)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(LatentColors.Text3)
                )
            }
        },
    )
    PaneHelp(caption(local))
}

@Composable
private fun SegmentHeader(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.width(8.dp))
        Icon(icon, null, Modifier.size(18.dp), tint = LatentColors.Paper)
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(start = 4.dp)
            .height(34.dp)
            .width(76.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) LatentColors.Accent else Color.Transparent)
            .clickable(role = Role.RadioButton, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
            color = if (selected) LatentColors.OnAccent else LatentColors.Paper,
        )
    }
}
