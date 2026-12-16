package com.blatant.latent.feature.record

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AppBlocking
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import kotlin.math.roundToInt
import androidx.compose.material3.Slider
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.record.SessionMode

/** Timer goals offered as chips; anything else goes in Custom. */
internal val TimerPresets = listOf(25L * 60, 45L * 60, 60L * 60, 90L * 60)

internal fun presetLabel(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return when {
        h > 0 && m > 0 -> "${h}h${m}"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

private fun modeDescription(mode: SessionMode): String = when (mode) {
    SessionMode.STOPWATCH -> "Counts up from 0:00. Stop whenever you're done."
    SessionMode.TIMER -> "Counts down from your goal. Ends when you reach it."
    SessionMode.POMODORO -> "Focus 25 minutes, break 5, round after round. Breaks don't count as work."
}

/**
 * The Session clock sheet: pick one of four clock faces, then choose how the
 * clock behaves — a free-running stopwatch, a timer with a goal, or pomodoro
 * rounds with the breaks built in. Picks apply immediately; swipe down to close.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModeSheet(
    mode: SessionMode,
    timerSec: Long,
    clockStyle: String,
    onPick: (SessionMode, Long) -> Unit,
    onClockStyle: (String) -> Unit,
    onOpenFocusSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember { mutableStateOf(mode) }
    var target by remember { mutableStateOf(timerSec) }
    var pickedStyle by remember { mutableStateOf(ClockStyle.fromId(clockStyle)) }
    var custom by remember { mutableStateOf(if (timerSec in TimerPresets) "" else (timerSec / 60).toString()) }
    var customOpen by remember { mutableStateOf(timerSec !in TimerPresets) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                "Session clock",
                style = LatentTypography.serif.copy(fontSize = 26.sp),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))

            // Four clock faces, previewed with a fixed 0:00 like the native tiles.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ClockStyle.entries.forEach { style ->
                    val isSelected = style == pickedStyle
                    Box(
                        Modifier
                            .weight(1f)
                            .height(88.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(LatentColors.Control)
                            .border(
                                1.5.dp,
                                if (isSelected) LatentColors.Paper else Color.Transparent,
                                RoundedCornerShape(16.dp),
                            )
                            .semantics {
                                contentDescription = style.label
                                selected = isSelected
                            }
                            .clickable(role = Role.RadioButton) {
                                pickedStyle = style
                                onClockStyle(style.id)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ClockStylePreview(style)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpenFocusSettings)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    "Set Video Brightness to 0 to show it in the middle while dimmed",
                    style = SheetCaption,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = LatentColors.Text3,
                    modifier = Modifier.size(18.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            // Stopwatch / Timer / Pomodoro segmented switch.
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ModeSegment(
                    label = "Stopwatch",
                    selected = picked == SessionMode.STOPWATCH,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        picked = SessionMode.STOPWATCH
                        onPick(SessionMode.STOPWATCH, target)
                    },
                )
                ModeSegment(
                    label = "Timer",
                    selected = picked == SessionMode.TIMER,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        picked = SessionMode.TIMER
                        onPick(SessionMode.TIMER, target)
                    },
                )
                ModeSegment(
                    label = "Pomodoro",
                    selected = picked == SessionMode.POMODORO,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        picked = SessionMode.POMODORO
                        onPick(SessionMode.POMODORO, target)
                    },
                )
            }

            if (picked == SessionMode.TIMER) {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TimerPresets.forEach { sec ->
                        Chip(
                            label = presetLabel(sec),
                            selected = !customOpen && target == sec,
                            onClick = {
                                picked = SessionMode.TIMER
                                customOpen = false
                                target = sec
                                onPick(SessionMode.TIMER, sec)
                            },
                        )
                    }
                    Chip(label = "Custom", selected = customOpen, onClick = {
                        picked = SessionMode.TIMER
                        customOpen = true
                    })
                }
                if (customOpen) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { v ->
                            custom = v.filter(Char::isDigit).take(3)
                            custom.toLongOrNull()?.takeIf { it > 0 }?.let {
                                target = it * 60
                                onPick(SessionMode.TIMER, target)
                            }
                        },
                        singleLine = true,
                        label = { Text("Minutes") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = LatentTypography.monoBig.copy(color = LatentColors.Paper),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LatentColors.Accent,
                            unfocusedBorderColor = LatentColors.Border,
                            focusedLabelColor = LatentColors.Accent,
                            unfocusedLabelColor = LatentColors.Text3,
                            cursorColor = LatentColors.Accent,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Text(
                modeDescription(picked),
                style = SheetCaption.copy(fontSize = 14.sp, lineHeight = 20.sp),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun ClockStylePreview(style: ClockStyle) {
    when (style) {
        ClockStyle.Classic -> Text(
            "0:00",
            color = LatentColors.Paper,
            style = LatentTypography.serif.copy(fontSize = 24.sp, lineHeight = 28.sp),
        )
        ClockStyle.Digital -> Text(
            "00:00",
            color = LatentColors.Paper,
            style = LatentTypography.mono.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 3.sp,
            ),
        )
        ClockStyle.Ring -> Box(
            Modifier
                .size(42.dp)
                .border(1.5.dp, LatentColors.Paper.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "0:00",
                color = LatentColors.Paper,
                style = LatentTypography.serif.copy(fontSize = 12.sp, lineHeight = 14.sp),
            )
        }
        ClockStyle.Date -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "Tuesday, December 15",
                color = LatentColors.Text2,
                style = LatentTypography.sans.copy(fontSize = 5.sp, lineHeight = 7.sp),
                maxLines = 1,
            )
            Text(
                "0:00",
                color = LatentColors.Paper,
                style = LatentTypography.sansSemibold.copy(
                    fontSize = 21.sp,
                    lineHeight = 24.sp,
                    letterSpacing = (-0.5).sp,
                ),
            )
        }
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(if (selected) LatentColors.Paper.copy(alpha = 0.18f) else Color.Transparent)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) LatentColors.Paper else LatentColors.Text2,
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
        )
    }
}

@Composable
private fun BrightnessSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = LatentTypography.sans,
            color = LatentColors.Paper,
            modifier = Modifier.width(140.dp),
        )
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = 0f..1f,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${(value * 100).roundToInt()}%",
            style = LatentTypography.mono.copy(fontSize = 12.sp),
            color = LatentColors.Text3,
            modifier = Modifier.width(44.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) LatentColors.Accent else LatentColors.Surface)
            .border(1.dp, if (selected) Color.Transparent else LatentColors.Border, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        Text(
            label,
            color = if (selected) LatentColors.OnAccent else LatentColors.Paper,
            style = LatentTypography.mono.copy(fontSize = 13.sp),
        )
    }
}

/**
 * The moon menu: the handful of focus settings you might want mid-flow,
 * plus a way through to the full Settings screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FocusSettingsSheet(
    cameraOn: Boolean,
    autoDim: Boolean,
    dimVideo: Float,
    dimClock: Float,
    dimDelaySec: Int,
    alarmMode: String,
    speed: Float,
    blockedApps: Int,
    dndGranted: Boolean,
    recording: Boolean,
    onCameraOn: (Boolean) -> Unit,
    onAutoDim: (Boolean) -> Unit,
    onDimVideo: (Float) -> Unit,
    onDimClock: (Float) -> Unit,
    onDimDelay: (Int) -> Unit,
    onAlarmMode: (String) -> Unit,
    onSpeed: (Float) -> Unit,
    onOpenDndAccess: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text("Focus settings", style = LatentTypography.serif.copy(fontSize = 26.sp))
            Spacer(Modifier.height(16.dp))

            ToggleRow(
                icon = Icons.Rounded.Videocam,
                title = "Camera",
                caption = when {
                    recording -> "Applies to your next session."
                    cameraOn -> "Films a timelapse of you working."
                    else -> "Camera-off mode turns Latent into a pure focus timer."
                },
                checked = cameraOn,
                onChecked = onCameraOn,
            )
            ToggleRow(
                icon = Icons.Rounded.Bedtime,
                title = "Auto-dim",
                caption = "Dims the screen a few seconds after you stop touching it. Saves battery, keeps recording.",
                checked = autoDim,
                onChecked = onAutoDim,
            )
            Spacer(Modifier.height(10.dp))
            Text("WHEN DIMMED", style = LatentTypography.mono, color = LatentColors.Text3)
            Spacer(Modifier.height(6.dp))
            BrightnessSlider(
                label = "Video brightness",
                value = dimVideo,
                onChange = onDimVideo,
            )
            BrightnessSlider(
                label = "Clock brightness",
                value = dimClock,
                onChange = onDimClock,
            )
            Text(
                "Dimming the preview never changes the recorded clip's exposure.",
                style = SheetCaption,
            )

            Spacer(Modifier.height(16.dp))
            Text("AUTOMATIC DIMMING", style = LatentTypography.mono, color = LatentColors.Text3)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 10).forEach { sec ->
                    Chip(
                        label = "${sec}s",
                        selected = dimDelaySec == sec,
                        onClick = { onDimDelay(sec) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Dims ${dimDelaySec}s after you stop touching the screen.",
                style = SheetCaption,
            )

            Spacer(Modifier.height(16.dp))
            Text("ALARM", style = LatentTypography.mono, color = LatentColors.Text3)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "alarm" to "Alarm",
                    "vibrate" to "Vibrate",
                    "off" to "Off",
                ).forEach { (mode, label) ->
                    Chip(
                        label = label,
                        selected = alarmMode == mode,
                        onClick = { onAlarmMode(mode) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                when (alarmMode) {
                    "vibrate" -> "Buzzing until stopped, when a timer ends."
                    "off" -> "No sound or buzz when a timer ends."
                    else -> "Plays the alarm when a timer ends."
                },
                style = SheetCaption,
            )

            Spacer(Modifier.height(18.dp))
            LinkRow(
                icon = Icons.Rounded.DoNotDisturbOn,
                title = "Silence notifications",
                caption = if (dndGranted) "Do Not Disturb turns on while you record."
                else "Allow Do Not Disturb access so Latent can quiet your phone.",
                onClick = onOpenDndAccess,
            )
            LinkRow(
                icon = Icons.Rounded.AppBlocking,
                title = "Blocked apps",
                caption = when (blockedApps) {
                    0 -> "None yet. Leaving Latent always pauses the clock."
                    1 -> "1 app"
                    else -> "$blockedApps apps"
                },
                onClick = onOpenSettings,
            )

            Spacer(Modifier.height(18.dp))
            Text("CAPTURE SPEED", style = LatentTypography.mono, color = LatentColors.Text3)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SpeedChoices.forEach { s ->
                    Chip(label = speedLabel(s), selected = s == speed, onClick = { onSpeed(s) })
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("Faster means a shorter timelapse.", style = SheetCaption)

            Spacer(Modifier.height(22.dp))
            PillButton(
                label = "All settings",
                primary = false,
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ToggleRow(
    icon: ImageVector,
    title: String,
    caption: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    SettingRow(icon, title, caption, onClick = { onChecked(!checked) }, role = Role.Switch) {
        Switch(
            checked = checked,
            onCheckedChange = onChecked,
            colors = SwitchDefaults.colors(
                checkedThumbColor = LatentColors.OnAccent,
                checkedTrackColor = LatentColors.Accent,
                uncheckedThumbColor = LatentColors.Text2,
                uncheckedTrackColor = LatentColors.Control,
                uncheckedBorderColor = LatentColors.Border,
            ),
        )
    }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, caption: String, onClick: () -> Unit) {
    SettingRow(icon, title, caption, onClick = onClick, role = Role.Button) {
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = LatentColors.Text3,
        )
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    caption: String,
    onClick: () -> Unit,
    role: Role,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = role, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(LatentColors.Control, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = LatentColors.Accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(caption, style = SheetCaption)
        }
        Spacer(Modifier.width(10.dp))
        trailing()
    }
}
