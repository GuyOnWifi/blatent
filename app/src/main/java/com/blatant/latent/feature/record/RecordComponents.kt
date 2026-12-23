package com.blatant.latent.feature.record

import com.blatant.latent.core.ui.NativeIcons
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.feature.home.Avatar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Soft drop shadow so warm-white type stays legible over any camera scene. */
internal val ScrimShadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f), blurRadius = 14f)

/**
 * Counter-rotation for glyphs and labels while Record stays locked to portrait:
 * the layout keeps its device-fixed position, the drawn content turns upright
 * on the physical screen. Reading the state inside graphicsLayer keeps the
 * 250 ms turn off the composition path.
 */
internal fun Modifier.uprightCounterRotation(rotation: State<Float>): Modifier =
    graphicsLayer { rotationZ = rotation.value }

private fun shortestAngleDelta(from: Float, to: Float): Float {
    var delta = (to - from) % 360f
    if (delta > 180f) delta -= 360f
    if (delta < -180f) delta += 360f
    return delta
}

/**
 * Walks a snapped physical orientation (0/90/180/270, clockwise from natural,
 * as reported by OrientationEventListener) into a smooth counter-rotation.
 * Each turn is ~250 ms and always takes the short way around the circle.
 */
@Composable
internal fun rememberUprightRotation(orientationDegrees: Int, durationMs: Int = 250): State<Float> {
    val target = -orientationDegrees.toFloat()
    var goal by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(target) {
        goal += shortestAngleDelta(goal, target)
    }
    return animateFloatAsState(
        targetValue = goal,
        animationSpec = tween(durationMs, easing = FastOutSlowInEasing),
        label = "uprightRotation",
    )
}

/** The four clock faces offered by the Session clock sheet. */
internal enum class ClockStyle(val id: String, val label: String) {
    Classic("classic", "Classic clock"),
    Digital("digital", "Digital clock"),
    Ring("ring", "Ring clock"),
    Date("date", "Date clock");

    companion object {
        fun fromId(id: String?): ClockStyle = entries.firstOrNull { it.id == id } ?: Classic
    }
}

/**
 * The big session clock: Gambarino, warm white, M:SS under an hour then H:MM:SS.
 * Tabular figures plus an invisible wide-digit mask keep the box width constant
 * across digit changes, so the centred clock never jumps (most visible 0:59->1:00).
 */
@Composable
private fun ClockText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val clockStyle = style.copy(
        shadow = ScrimShadow,
        textAlign = TextAlign.Center,
        fontFeatureSettings = "tnum",
    )
    val mask = remember(text.length) {
        text.map { if (it.isDigit()) '8' else it }.joinToString("")
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            text = mask,
            color = LatentColors.Paper,
            style = clockStyle,
            modifier = Modifier.graphicsLayer { alpha = 0f },
        )
        Text(
            text = text,
            color = LatentColors.Paper,
            style = clockStyle,
        )
    }
}

/** The big session clock: warm white on the preview, in the chosen style. */
@Composable
internal fun SessionClock(
    text: String,
    caption: String?,
    modifier: Modifier = Modifier,
    style: ClockStyle = ClockStyle.Classic,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        when (style) {
            ClockStyle.Classic -> ClockText(
                text = text,
                style = LatentTypography.serif.copy(
                    fontSize = 68.sp,
                    lineHeight = 74.sp,
                    letterSpacing = (-1).sp,
                ),
            )
            ClockStyle.Digital -> ClockText(
                text = text,
                style = LatentTypography.mono.copy(
                    fontSize = 48.sp,
                    lineHeight = 60.sp,
                    letterSpacing = 7.sp,
                ),
            )
            ClockStyle.Ring -> Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(190.dp)) {
                    drawCircle(
                        color = LatentColors.Paper.copy(alpha = 0.42f),
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                }
                ClockText(
                    text = text,
                    style = LatentTypography.serif.copy(
                        fontSize = 52.sp,
                        lineHeight = 58.sp,
                        letterSpacing = (-1).sp,
                    ),
                )
            }
            ClockStyle.Date -> {
                val today = remember {
                    java.text.SimpleDateFormat("EEEE, MMMM d", java.util.Locale.getDefault())
                        .format(java.util.Date())
                }
                Text(
                    text = today,
                    color = LatentColors.Paper.copy(alpha = 0.82f),
                    style = LatentTypography.sans.copy(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        letterSpacing = 0.3.sp,
                        shadow = ScrimShadow,
                        textAlign = TextAlign.Center,
                    ),
                )
                Spacer(Modifier.height(2.dp))
                ClockText(
                    text = text,
                    style = LatentTypography.sansSemibold.copy(
                        fontSize = 50.sp,
                        lineHeight = 56.sp,
                        letterSpacing = (-1).sp,
                    ),
                )
            }
        }
        if (caption != null) {
            Text(
                text = caption.uppercase(),
                color = LatentColors.Paper.copy(alpha = 0.8f),
                style = LatentTypography.mono.copy(shadow = ScrimShadow),
            )
        }
    }
}

/** Minutes:seconds under an hour ("0:00"), then hours ("1:02:03"), as on native. */
internal fun formatRecordClock(totalSeconds: Long): String =
    com.blatant.latent.core.formatClock(totalSeconds)

/**
 * The top band to keep overlays out of: the display cutout and the status bar,
 * even while Record has the system bars hidden (their space still counts, so
 * the countdown pill and top icons never sit under the camera hole).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal val TopSafeInsets: androidx.compose.foundation.layout.WindowInsets
    @Composable get() = androidx.compose.foundation.layout.WindowInsets.displayCutout
        .union(androidx.compose.foundation.layout.WindowInsets.statusBarsIgnoringVisibility)
        .only(androidx.compose.foundation.layout.WindowInsetsSides.Top)

/** Pads by [TopSafeInsets]. */
@Composable
internal fun Modifier.topSafePadding(): Modifier =
    this.then(Modifier.windowInsetsPadding(TopSafeInsets))

/** A bare icon over the preview, with a generous touch target. */
@Composable
internal fun OverlayIcon(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Int = 24,
    tint: Color = LatentColors.Paper,
    sparkle: Boolean = false,
    uprightRotation: State<Float>? = null,
) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val iconTint = tint.copy(alpha = if (enabled) 1f else 0.35f)
        Box(
            Modifier
                .size(size.dp)
                .then(
                    if (uprightRotation != null) {
                        Modifier.uprightCounterRotation(uprightRotation)
                    } else Modifier
                )
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = iconTint,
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
 * The live "… locked in" pill under the clock: a red dot, a few overlapping
 * faces, and who is recording with you right now.
 */
@Composable
internal fun LockedInPill(
    users: List<LiveNowUser>,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    /** 0 = normal filled pill, 1 = dimmed outline style (no fill). */
    outline: Float = 0f,
    /** True while the live list is open (chevron down); otherwise chevron right. */
    expanded: Boolean = false,
) {
    if (users.isEmpty()) return
    val first = users.first()
    val firstName = first.displayName.trim().substringBefore(' ').ifBlank { first.handle }
    val label = if (users.size == 1) "$firstName locked in" else "$firstName + ${users.size - 1} locked in"
    Row(
        modifier
            .clip(CircleShape)
            .background(LatentColors.Ink.copy(alpha = 0.55f * (1f - outline.coerceIn(0f, 1f))))
            .border(
                1.dp,
                androidx.compose.ui.graphics.lerp(
                    LatentColors.Border.copy(alpha = 0.55f),
                    LatentColors.Paper.copy(alpha = 0.28f),
                    outline.coerceIn(0f, 1f),
                ),
                CircleShape,
            )
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(LatentColors.Recording))
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            users.take(3).forEach { user ->
                Avatar(
                    url = user.avatarUrl,
                    name = user.displayName.ifBlank { user.handle },
                    size = 22.dp,
                    modifier = Modifier.border(1.dp, LatentColors.Ink, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            color = LatentColors.Paper,
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            maxLines = 1,
        )
        Spacer(Modifier.width(2.dp))
        Icon(
            if (expanded) NativeIcons.ChevronDown else NativeIcons.ChevronRight,
            contentDescription = null,
            tint = LatentColors.Paper.copy(alpha = 0.55f),
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * The top-right Locked In switch: a ring that shows whether the pill is on
 * screen, not whether a session is recording. Pill showing = butter ring with
 * a red centre; pill hidden = a warm-white ring with a warm-white dot.
 */
@Composable
internal fun RecordStatusDot(
    pillVisible: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    clickLabel: String = "Toggle friends locked in",
    uprightRotation: State<Float>? = null,
) {
    Box(
        modifier
            .size(48.dp)
            .then(
                if (onClick != null) {
                    // A quiet button: it only shows/hides the locked-in pill.
                    Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClick)
                } else Modifier
            )
            .semantics {
                contentDescription = if (pillVisible) {
                    "Locked In pill shown. $clickLabel"
                } else {
                    "Locked In pill hidden. $clickLabel"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .size(28.dp)
                .then(
                    if (uprightRotation != null) {
                        Modifier.uprightCounterRotation(uprightRotation)
                    } else Modifier
                )
        ) {
            val radius = size.minDimension / 2f
            drawCircle(
                color = if (pillVisible) LatentColors.Accent else LatentColors.Paper,
                radius = radius - 1.dp.toPx(),
                style = Stroke(width = 2.dp.toPx()),
            )
            // Pill showing: red centre in a butter ring. Hidden: white dot in a white ring.
            drawCircle(
                color = if (pillVisible) LatentColors.Recording else LatentColors.Paper,
                radius = radius * 0.5f,
            )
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

/**
 * The live Record page's resume priming countdown (3-2-1): one big cream serif
 * numeral that replaces the clock while the preview and controls stay live
 * underneath. No label and no scrim; the record button's tick ring carries the
 * countdown animation. Counter-rotated so it reads upright in recording
 * orientation while the layout stays in device portrait.
 */
@Composable
internal fun RecordCountdownOverlay(
    secondsLeft: Int,
    modifier: Modifier = Modifier,
    uprightRotation: State<Float>? = null,
) {
    Box(
        modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = secondsLeft,
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
            label = "recordCountdown",
            modifier = if (uprightRotation != null) {
                Modifier.uprightCounterRotation(uprightRotation)
            } else {
                Modifier
            },
        ) { sec ->
            Text(
                sec.toString(),
                color = LatentColors.Paper,
                style = LatentTypography.serif.copy(
                    fontSize = 132.sp,
                    lineHeight = 140.sp,
                    shadow = ScrimShadow,
                ),
                modifier = Modifier.semantics {
                    contentDescription = "Recording starts in $sec"
                },
            )
        }
    }
}

internal val SpeedChoices = listOf(1f, 2f, 4f)

internal fun speedLabel(speed: Float): String = "%.1f×".format(speed)

internal val ZoomChoices = listOf(1f, 2f, 5f)

internal fun zoomLabel(ratio: Float): String = when (ratio) {
    1f -> "1.0×"
    2f -> "2"
    5f -> "5"
    else -> if (ratio == ratio.toInt().toFloat()) ratio.toInt().toString() else "%.1f×".format(ratio)
}

/**
 * The zoom stops — 1.0×  2  5 — in one rounded translucent capsule over the
 * bottom of the camera preview, with the current stop in a darker pill in
 * butter. Choices the lens cannot reach snap to the nearest ratio it supports.
 */
@Composable
internal fun ZoomPill(
    ratio: Float,
    minRatio: Float,
    maxRatio: Float,
    onPick: (Float) -> Unit,
    modifier: Modifier = Modifier,
    uprightRotation: State<Float>? = null,
) {
    val base = minRatio.coerceAtLeast(0.01f)
    val labelRatio = ratio / base
    val selected = when {
        ZoomChoices.any { kotlin.math.abs(it - labelRatio) < 0.01f } ->
            ZoomChoices.first { kotlin.math.abs(it - labelRatio) < 0.01f }
        else -> ZoomChoices.minByOrNull { choice ->
            kotlin.math.abs((base * choice).coerceIn(minRatio, maxRatio) - ratio)
        } ?: 1f
    }
    Row(
        modifier
            .clip(CircleShape)
            .background(LatentColors.Ink.copy(alpha = 0.48f))
            .border(1.dp, LatentColors.Paper.copy(alpha = 0.16f), CircleShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZoomChoices.forEach { choice ->
            val isSelected = choice == selected
            Box(
                Modifier
                    .clip(CircleShape)
                    .then(
                        if (isSelected) {
                            Modifier.background(LatentColors.Ink.copy(alpha = 0.85f))
                        } else Modifier
                    )
                    .clickable(role = Role.Button) { onPick(choice) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                // The capsule keeps its portrait position and shape in device
                // space; only each label turns in place to stay readable, with
                // enough padding that the turned glyphs stay inside the pill.
                Text(
                    zoomLabel(choice),
                    color = if (isSelected) LatentColors.Accent else LatentColors.Paper,
                    style = LatentTypography.mono.copy(fontSize = 13.sp),
                    modifier = Modifier
                        .then(
                            if (uprightRotation != null) {
                                Modifier.uprightCounterRotation(uprightRotation)
                            } else Modifier
                        ),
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
            NativeIcons.Lock,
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
 * The record button: a butter circle inside a still ring of short radial
 * dashes. Locking in morphs the circle into a smaller rounded-square stop
 * button, and the ring thins to sparse diamond ticks; ending morphs it back.
 * The ring never turns.
 */
@Composable
internal fun RecordButton(
    recording: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    ringProgress: Float = 1f,
) {
    val morph by animateFloatAsState(
        targetValue = if (recording) 1f else 0f,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "recordMorph",
    )
    // Circle (72dp, radius 36) -> squircle stop (34dp, radius 10).
    val side = 72f + (34f - 72f) * morph
    val corner = 36f + (10f - 36f) * morph
    val shape = RoundedCornerShape(corner.dp)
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
        TickRing(recording, ringProgress)
        Box(
            Modifier
                .size(side.dp)
                .shadow(10.dp, shape, spotColor = LatentColors.Accent)
                .background(LatentColors.Accent, shape)
        )
    }
}

/** Number of fine radial dashes around the idle / priming record button. */
internal const val IdleTickCount = 60

/**
 * Opacity of one ring tick when [progress] of the ring is left: 1 lights every
 * tick, 0 drains them all, and fractional progress fades the boundary tick so
 * the countdown ring depletes clockwise smoothly.
 */
internal fun recordRingTickAlpha(index: Int, count: Int, progress: Float): Float {
    if (count <= 0 || index !in 0 until count) return 0f
    val p = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    val sweep = p * count
    return (sweep - index).coerceIn(0f, 1f)
}

/**
 * The ring around the record button. Static: it never rotates.
 *
 * Idle, it is 60 short radial dashes; during resume priming [progress] drains
 * those same dashes down over the 3-2-1 countdown. While recording (stop
 * squircle showing) the native app thins it to a sparser ring of small
 * diamond-shaped ticks, each a rhombus elongated along the radius, so the gold
 * stop button reads as framed by dots rather than a dense dial.
 */
@Composable
private fun TickRing(recording: Boolean, progress: Float = 1f) {
    Canvas(Modifier.fillMaxSize()) {
        val c = center
        if (!recording) {
            val ticks = IdleTickCount
            val outer = size.minDimension / 2f - 2.dp.toPx()
            val inner = outer - 6.dp.toPx()
            for (i in 0 until ticks) {
                val lit = recordRingTickAlpha(i, ticks, progress)
                val a = (2 * PI * i / ticks).toFloat()
                drawLine(
                    color = LatentColors.Paper.copy(alpha = 0.12f + 0.58f * lit),
                    start = Offset(c.x + inner * cos(a), c.y + inner * sin(a)),
                    end = Offset(c.x + outer * cos(a), c.y + outer * sin(a)),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            return@Canvas
        }
        val ticks = RecordingTickCount
        val mid = size.minDimension / 2f - 6.dp.toPx()
        val halfLen = 2.4.dp.toPx() // along the radius
        val halfWid = 1.3.dp.toPx() // across it
        val color = LatentColors.Paper.copy(alpha = 0.9f)
        val diamond = Path()
        for (i in 0 until ticks) {
            val a = (2 * PI * i / ticks - PI / 2).toFloat()
            val ux = cos(a)
            val uy = sin(a)
            val cx = c.x + mid * ux
            val cy = c.y + mid * uy
            diamond.reset()
            diamond.moveTo(cx + halfLen * ux, cy + halfLen * uy)
            diamond.lineTo(cx - halfWid * uy, cy + halfWid * ux)
            diamond.lineTo(cx - halfLen * ux, cy - halfLen * uy)
            diamond.lineTo(cx + halfWid * uy, cy - halfWid * ux)
            diamond.close()
            drawPath(diamond, color)
        }
    }
}

/** Number of diamond ticks around the stop button while recording. */
internal const val RecordingTickCount = 24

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

/**
 * The Locked In list, dropped from its pill: a small arrow points up at the pill,
 * then one row per live friend with their face, a live dot, their name and how
 * long they have been recording. The card grows with its rows up to [maxHeight]
 * (the room left above the nav pill); past that only the rows scroll, and the
 * footer (Live settings, and Hide, which also folds the pill back into the
 * upper-right control) stays pinned at the bottom.
 */
@Composable
internal fun LockedInPopout(
    users: List<LiveNowUser>,
    onSettings: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeight: Dp = Dp.Unspecified,
    onProfile: ((String) -> Unit)? = null,
) {
    if (users.isEmpty()) return
    val now = com.blatant.latent.feature.home.rememberNowSecState()
    val shape = RoundedCornerShape(16.dp)
    val arrowW = 18.dp
    val arrowH = 8.dp
    Column(
        modifier
            .fillMaxWidth(0.8f)
            .widthIn(max = 340.dp)
            .then(if (maxHeight != Dp.Unspecified) Modifier.heightIn(max = maxHeight) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Arrow pointing up at the pill; overlaps the card by 1dp so the card's
        // top border does not cut across its base.
        Canvas(
            Modifier
                .size(arrowW, arrowH)
                .offset(y = 1.dp)
                .zIndex(1f),
        ) {
            val path = Path().apply {
                moveTo(0f, size.height)
                lineTo(size.width / 2f, 0f)
                lineTo(size.width, size.height)
            }
            drawPath(Path().apply { addPath(path); close() }, LatentColors.Surface)
            drawPath(path, LatentColors.Border, style = Stroke(width = 1.dp.toPx()))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .shadow(20.dp, shape, clip = false)
                .clip(shape)
                .background(LatentColors.Surface)
                .border(1.dp, LatentColors.Border, shape),
        ) {
            // Only the rows scroll; they take what is left after the footer.
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                users.forEachIndexed { i, user ->
                    if (i > 0) Hairline()
                    LockedInRow(user, now) { handle -> onProfile?.invoke(handle) }
                }
            }
            Hairline()
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onSettings)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Live settings",
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = LatentColors.Paper,
                    )
                    Icon(
                        NativeIcons.ChevronRight,
                        contentDescription = null,
                        tint = LatentColors.Paper.copy(alpha = 0.55f),
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "Hide",
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Paper,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onHide)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun LockedInRow(
    user: LiveNowUser,
    now: androidx.compose.runtime.State<Long>,
    onProfile: ((String) -> Unit)? = null,
) {
    val name = user.displayName.ifBlank { user.handle }
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onProfile != null && user.handle.isNotBlank()) {
                    Modifier.clickable(role = Role.Button, onClickLabel = "View profile") { onProfile(user.handle) }
                } else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Avatar(user.avatarUrl, name, 30.dp)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 1.dp, y = 1.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Surface)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Recording),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            name,
            style = LatentTypography.sans.copy(fontSize = 15.sp),
            color = LatentColors.Paper,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        com.blatant.latent.feature.home.LiveTimerText(
            user.startedAtSec,
            style = LatentTypography.mono.copy(fontSize = 12.sp),
            now = now,
        )
    }
}

@Composable
private fun Hairline() {
    // A single physical pixel at low contrast: a faint divider, not a rule.
    val px = with(LocalDensity.current) { 1f.toDp() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(px)
            .background(LatentColors.Paper.copy(alpha = 0.08f)),
    )
}
