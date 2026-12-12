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
import androidx.compose.material.icons.rounded.AvTimer
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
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

/**
 * Pick how the clock behaves: a free-running stopwatch, a timer with a goal,
 * or pomodoro rounds with the breaks built in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModeSheet(
    mode: SessionMode,
    timerSec: Long,
    onPick: (SessionMode, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember { mutableStateOf(mode) }
    var target by remember { mutableStateOf(timerSec) }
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
            Text("How should the clock run?", style = LatentTypography.serif.copy(fontSize = 26.sp))
            Spacer(Modifier.height(16.dp))

            ModeRow(
                icon = Icons.Rounded.AvTimer,
                title = "Stopwatch",
                caption = "Counts up for as long as you work.",
                selected = picked == SessionMode.STOPWATCH,
                onClick = { picked = SessionMode.STOPWATCH },
            )
            Spacer(Modifier.height(10.dp))
            ModeRow(
                icon = Icons.Rounded.HourglassBottom,
                title = "Timer",
                caption = "Set a goal; the session ends itself when you reach it.",
                selected = picked == SessionMode.TIMER,
                onClick = { picked = SessionMode.TIMER },
            ) {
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
                            custom.toLongOrNull()?.takeIf { it > 0 }?.let { target = it * 60 }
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
            Spacer(Modifier.height(10.dp))
            ModeRow(
                icon = Icons.Rounded.Timer,
                title = "Pomodoro",
                caption = "25 minutes of focus, 5 to breathe, round after round. Breaks don't count as work.",
                selected = picked == SessionMode.POMODORO,
                onClick = { picked = SessionMode.POMODORO },
            )

            Spacer(Modifier.height(20.dp))
            PillButton(
                label = "Done",
                primary = true,
                onClick = { onPick(picked, target) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ModeRow(
    icon: ImageVector,
    title: String,
    caption: String,
    selected: Boolean,
    onClick: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LatentColors.Control)
            .border(1.dp, if (selected) LatentColors.Accent else LatentColors.Border, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(
                        if (selected) LatentColors.Accent else LatentColors.Surface,
                        RoundedCornerShape(12.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (selected) LatentColors.OnAccent else LatentColors.Paper,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                Text(caption, style = SheetCaption)
            }
        }
        if (selected && extra != null) extra()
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
    speed: Float,
    blockedApps: Int,
    dndGranted: Boolean,
    recording: Boolean,
    onCameraOn: (Boolean) -> Unit,
    onAutoDim: (Boolean) -> Unit,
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
