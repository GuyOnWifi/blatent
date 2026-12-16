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
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import kotlin.math.roundToInt

/**
 * The pane behind the sliders button on Record. Video and clock dimming are
 * separate levels, the dim delay is a choice, and the timer alarm has three
 * modes. Only the on-screen preview dims: camera exposure and the recorded clip
 * keep their normal brightness.
 *
 * The pane is a live preview: it sits low on a see-through background, so the
 * screen above (clock and preview) shows the dim levels while you drag
 * ([onLiveVideo] / [onLiveClock] report every move), and the controls keep a
 * dark scrim of their own so they stay readable at any level.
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
) {
    var liveVideo by remember { mutableFloatStateOf(dimVideo) }
    LaunchedEffect(dimVideo) { liveVideo = dimVideo }
    Box(
        Modifier
            .fillMaxSize()
            // The pane owns the screen: taps must not reach the record button under it.
            // A tap on the see-through part above the controls closes it.
            .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            LatentColors.Ink.copy(alpha = 0.78f),
                            LatentColors.Ink.copy(alpha = 0.9f),
                        )
                    )
                )
                // Taps on the controls area must not close the pane.
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                .padding(horizontal = 22.dp)
                .padding(top = 40.dp, bottom = 28.dp),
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
            Spacer(Modifier.height(18.dp))
            BrightnessBlock(
                label = "Clock Brightness",
                value = dimClock,
                icon = Icons.Rounded.Schedule,
                caption = DimCopy::clock,
                onChange = onDimClock,
                onLive = onLiveClock,
            )

            Spacer(Modifier.height(22.dp))
            SegmentHeader("Automatic Dimming", Icons.Rounded.Bedtime)
            Spacer(Modifier.height(10.dp))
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
            Spacer(Modifier.height(8.dp))
            Text(
                DimCopy.automatic(dimDelaySec, liveVideo),
                Modifier.fillMaxWidth(),
                style = PaneCaption,
                color = LatentColors.Text3,
                textAlign = TextAlign.End,
            )

            Spacer(Modifier.height(20.dp))
            SegmentHeader("Alarm", Icons.Rounded.Schedule)
            Spacer(Modifier.height(10.dp))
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
            Spacer(Modifier.height(8.dp))
            Text(
                DimCopy.alarm(alarmMode),
                Modifier.fillMaxWidth(),
                style = PaneCaption,
                color = LatentColors.Text3,
                textAlign = TextAlign.End,
            )
        }
    }
}

private val PaneCaption = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 18.sp)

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
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "${DimLevels.percent(local)}",
            // Fixed width: 0 vs 100 must not shift the title left and right.
            Modifier.width(34.dp),
            style = LatentTypography.sans.copy(fontSize = 16.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.End,
        )
        Spacer(Modifier.width(10.dp))
        Icon(icon, null, Modifier.size(20.dp), tint = LatentColors.Paper)
    }
    Spacer(Modifier.height(4.dp))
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        colors = SliderDefaults.colors(
            activeTickColor = Color.Transparent,
            inactiveTickColor = Color.Transparent,
        ),
        // The native slider has a fat cream pill, not a thin handle.
        thumb = {
            Box(
                Modifier
                    .size(width = 28.dp, height = 34.dp)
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
    Text(
        caption(local),
        Modifier.fillMaxWidth(),
        style = PaneCaption,
        color = LatentColors.Text3,
        textAlign = TextAlign.End,
    )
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
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.width(10.dp))
        Icon(icon, null, Modifier.size(20.dp), tint = LatentColors.Paper)
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(horizontal = 4.dp)
            .height(40.dp)
            .width(88.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) LatentColors.Accent else Color.Transparent)
            .clickable(role = Role.RadioButton, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
            color = if (selected) LatentColors.OnAccent else LatentColors.Paper,
        )
    }
}
