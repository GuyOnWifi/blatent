package com.blatant.latent.feature.record

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Soft drop shadow so warm-white type stays legible over any camera scene. */
internal val ScrimShadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f), blurRadius = 14f)

/** The big session clock: Gambarino, warm white, H:MM:SS. */
@Composable
internal fun SessionClock(text: String, caption: String?, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = text,
            color = LatentColors.Paper,
            style = LatentTypography.serif.copy(
                fontSize = 68.sp,
                lineHeight = 74.sp,
                letterSpacing = (-1).sp,
                shadow = ScrimShadow,
                textAlign = TextAlign.Center,
            ),
        )
        if (caption != null) {
            Text(
                text = caption.uppercase(),
                color = LatentColors.Paper.copy(alpha = 0.8f),
                style = LatentTypography.mono.copy(shadow = ScrimShadow),
            )
        }
    }
}

/** A bare Paper icon over the preview, with a generous touch target. */
@Composable
internal fun OverlayIcon(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Int = 24,
    sparkle: Boolean = false,
) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val tint = LatentColors.Paper.copy(alpha = if (enabled) 1f else 0.35f)
        Box(Modifier.size(size.dp)) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.fillMaxSize(),
            )
            if (sparkle) {
                // iOS pairs the crescent moon with a small four-point star.
                Canvas(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-3).dp)
                        .size(8.dp),
                ) {
                    val w = this.size.width
                    val h = this.size.height
                    val cx = w / 2f
                    val cy = h / 2f
                    val star = Path().apply {
                        moveTo(cx, 0f)
                        quadraticTo(cx, cy, w, cy)
                        quadraticTo(cx, cy, cx, h)
                        quadraticTo(cx, cy, 0f, cy)
                        quadraticTo(cx, cy, cx, 0f)
                        close()
                    }
                    drawPath(star, tint)
                }
            }
        }
    }
}

/**
 * The floating status card: a butter icon tile, a thin divider, then a bold
 * line and a quiet line. "Apps blocked / notifications off".
 */
@Composable
internal fun StatusChip(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .shadow(18.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .background(LatentColors.Surface.copy(alpha = 0.94f), RoundedCornerShape(18.dp))
            .border(1.dp, LatentColors.Border, RoundedCornerShape(18.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .background(LatentColors.Accent, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = LatentColors.OnAccent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier
                .width(1.dp)
                .height(34.dp)
                .background(LatentColors.Border)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.padding(end = 10.dp)) {
            Text(title, color = LatentColors.Paper, style = LatentTypography.sansSemibold.copy(fontSize = 17.sp))
            Text(subtitle, color = LatentColors.Text2, style = LatentTypography.sans.copy(fontSize = 14.sp))
        }
    }
}

/** "Dimming in 5 seconds / Adjust the settings in the top right". */
@Composable
internal fun DimToast(secondsLeft: Int, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(LatentColors.Control.copy(alpha = 0.88f), RoundedCornerShape(16.dp))
            .border(1.dp, LatentColors.Border, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = LatentColors.Accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                "Dimming in $secondsLeft second${if (secondsLeft == 1) "" else "s"}",
                color = LatentColors.Paper,
                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp, lineHeight = 17.sp),
            )
            Text(
                "Adjust the settings in the top right",
                color = LatentColors.Text2,
                style = LatentTypography.sans.copy(fontSize = 12.sp, lineHeight = 16.sp),
            )
        }
    }
}

internal val SpeedChoices = listOf(1f, 2f, 4f)

internal fun speedLabel(speed: Float): String = "%.1f×".format(speed)

/**
 * The little "1.0×" capture-speed pill. Tap it and it opens into the three
 * choices right where it sits; pick one and it folds back.
 */
@Composable
internal fun SpeedPill(
    speed: Float,
    expanded: Boolean,
    onToggle: () -> Unit,
    onPick: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = expanded,
        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
        modifier = modifier,
        label = "speed",
    ) { open ->
        if (!open) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(LatentColors.Ink.copy(alpha = 0.72f))
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(speedLabel(speed), color = LatentColors.Accent, style = LatentTypography.mono.copy(fontSize = 13.sp))
            }
        } else {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(LatentColors.Ink.copy(alpha = 0.82f))
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SpeedChoices.forEach { choice ->
                    val selected = choice == speed
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (selected) LatentColors.Accent else Color.Transparent)
                            .clickable(role = Role.Button) { onPick(choice) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            speedLabel(choice),
                            color = if (selected) LatentColors.OnAccent else LatentColors.Paper,
                            style = LatentTypography.mono.copy(fontSize = 13.sp),
                        )
                    }
                }
            }
        }
    }
}

internal val ZoomChoices = listOf(0.5f, 1f, 2f, 5f)

internal fun zoomLabel(ratio: Float): String = when (ratio) {
    0.5f -> "0.5"
    1f -> "1.0×"
    2f -> "2"
    5f -> "5"
    else -> if (ratio == ratio.toInt().toFloat()) ratio.toInt().toString() else "%.1f×".format(ratio)
}

/**
 * The floating zoom pill: 0.5 1.0× 2 5, with the current rung highlighted.
 * Choices the lens cannot reach snap to the nearest ratio it supports.
 */
@Composable
internal fun ZoomPill(
    ratio: Float,
    minRatio: Float,
    maxRatio: Float,
    onPick: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected = when {
        ZoomChoices.any { kotlin.math.abs(it - ratio) < 0.01f } ->
            ZoomChoices.first { kotlin.math.abs(it - ratio) < 0.01f }
        else -> ZoomChoices.minByOrNull { choice ->
            kotlin.math.abs(choice.coerceIn(minRatio, maxRatio) - ratio)
        } ?: 1f
    }
    Row(
        modifier
            .clip(CircleShape)
            .background(LatentColors.Ink.copy(alpha = 0.72f))
            .border(1.dp, LatentColors.Border, CircleShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZoomChoices.forEach { choice ->
            val isSelected = choice == selected
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (isSelected) LatentColors.Paper.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable(role = Role.Button) { onPick(choice) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    zoomLabel(choice),
                    color = if (isSelected) LatentColors.Accent else LatentColors.Paper,
                    style = LatentTypography.mono.copy(fontSize = 12.sp),
                )
            }
        }
    }
}

/** Camera-off mode: "You can turn off your phone during the session". */
@Composable
internal fun CameraOffPill(modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(LatentColors.Control.copy(alpha = 0.88f))
            .border(1.dp, LatentColors.Border, CircleShape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Lock,
            contentDescription = null,
            tint = LatentColors.Paper.copy(alpha = 0.9f),
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "You can turn off your phone during the session",
            color = LatentColors.Paper,
            style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
        )
    }
}

/**
 * The record button: a butter rounded square inside a ring of short radial
 * dashes. Idle it waits; recording, the square tightens and the ring turns
 * slowly, like a second hand.
 */
@Composable
internal fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val square by animateDpAsState(if (recording) 44.dp else 56.dp, label = "square")
    val corner by animateDpAsState(if (recording) 13.dp else 18.dp, label = "corner")
    Box(
        modifier
            .size(96.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (recording) {
            // The second hand only ticks while a session runs. Reading `angle` in
            // this branch — not in RecordButton — keeps the per-frame
            // recomposition inside the ring child, and the idle button pays no
            // animation at all.
            val spin = rememberInfiniteTransition(label = "spin")
            val angle by spin.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(60_000, easing = LinearEasing), RepeatMode.Restart),
                label = "angle",
            )
            TickRing(angle, recording)
        } else {
            TickRing(0f, recording)
        }
        Box(
            Modifier
                .size(square)
                .shadow(10.dp, RoundedCornerShape(corner), spotColor = LatentColors.Accent)
                .background(LatentColors.Accent, RoundedCornerShape(corner))
        )
    }
}

/**
 * The radial-dash ring, isolated in its own composable so a spinning frame
 * recomposes the Canvas only — never the button's slot table, shadow or
 * morph state around it.
 */
@Composable
private fun TickRing(angle: Float, recording: Boolean) {
    Canvas(
        Modifier
            .fillMaxSize()
            .rotate(angle),
    ) {
        val ticks = 44
        val outer = size.minDimension / 2f - 2.dp.toPx()
        val inner = outer - 6.dp.toPx()
        val c = center
        for (i in 0 until ticks) {
            val a = (2 * PI * i / ticks).toFloat()
            drawLine(
                color = LatentColors.Paper.copy(alpha = if (recording) 0.9f else 0.7f),
                start = Offset(c.x + inner * cos(a), c.y + inner * sin(a)),
                end = Offset(c.x + outer * cos(a), c.y + outer * sin(a)),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * "You left Latent / session paused at 1:24:18", with Resume and Finish.
 * Sits over a dark scrim so there's no mistaking the clock has stopped.
 */
@Composable
internal fun PausedCard(
    title: String,
    clock: String,
    footnote: String?,
    onResume: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    /** When you left the app: the wall-clock second it paused, for the 15-minute countdown. */
    leftAtSec: Long? = null,
) {
    // iOS counts down the grace window live: "14:50 left to resume" over "before it
    // automatically ends as a draft". Ticks locally; nothing else recomposes.
    var left by remember(leftAtSec) { mutableStateOf(leftAtSec?.let { com.blatant.latent.record.LEFT_APP_GRACE_SEC - (System.currentTimeMillis() / 1000 - it) } ?: 0L) }
    if (leftAtSec != null) {
        LaunchedEffect(leftAtSec) {
            while (true) {
                left = (com.blatant.latent.record.LEFT_APP_GRACE_SEC - (System.currentTimeMillis() / 1000 - leftAtSec)).coerceAtLeast(0)
                delay(1_000)
            }
        }
    }
    Column(
        modifier
            .widthIn(max = 340.dp)
            .fillMaxWidth()
            .background(LatentColors.Surface, RoundedCornerShape(24.dp))
            .border(1.dp, LatentColors.Border, RoundedCornerShape(24.dp))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = LatentColors.Paper, style = LatentTypography.serif.copy(fontSize = 30.sp))
        Spacer(Modifier.height(6.dp))
        Text(
            "session paused at $clock",
            color = LatentColors.Text2,
            style = LatentTypography.sans,
            textAlign = TextAlign.Center,
        )
        if (leftAtSec != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "%d:%02d left to resume".format(left / 60, left % 60),
                color = LatentColors.Accent,
                style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "before it automatically ends as a draft",
                color = LatentColors.Text2,
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                textAlign = TextAlign.Center,
            )
        } else if (footnote != null) {
            Spacer(Modifier.height(4.dp))
            // Mono's default tracking pushes this one word past the card; tighten it, and if a
            // narrow screen still wraps, balance the lines instead of orphaning "away."
            Text(
                footnote,
                color = LatentColors.Text3,
                style = LatentTypography.mono.copy(
                    letterSpacing = 0.1.sp,
                    lineHeight = 17.sp,
                    lineBreak = LineBreak.Heading,
                ),
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Finish", primary = false, onClick = onFinish, modifier = Modifier.weight(1f))
            PillButton("Resume", primary = true, onClick = onResume, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
internal fun PillButton(label: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (primary) LatentColors.Accent else LatentColors.Control)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (primary) LatentColors.OnAccent else LatentColors.Paper,
            style = LatentTypography.sansSemibold,
        )
    }
}

/** Plain caption style for the sheets. */
internal val SheetCaption: TextStyle
    get() = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 18.sp, color = LatentColors.Text2)

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
