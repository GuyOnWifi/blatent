package com.blatant.latent.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em
import com.blatant.latent.core.LatentColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A tiny copy of the record button: a butter rounded square, a clear gap, then
 * a ring of fine, dot-like radial ticks (the splash "L." and every wordmark).
 * Draws to whatever square it is given, so callers size it.
 */
@Composable
fun MiniRecordButton(
    modifier: Modifier = Modifier,
    color: Color = LatentColors.Accent,
    tickColor: Color = LatentColors.Paper.copy(alpha = 0.7f),
) {
    Canvas(modifier) {
        val d = size.minDimension
        // Right-aligned in a wider box: the spare width is the gap after the last letter.
        val c = Offset(size.width - d / 2f, size.height / 2f)
        // Ring: many short, thin ticks so it reads as a dotted ring, not spokes.
        val stroke = (d * MINI_TICK_STROKE).coerceAtLeast(0.6f)
        val outer = d / 2f - stroke / 2f
        val inner = outer - d * MINI_TICK_LENGTH
        for (i in 0 until MINI_TICKS) {
            val a = (2 * PI * i / MINI_TICKS).toFloat()
            drawLine(
                color = tickColor,
                start = Offset(c.x + inner * cos(a), c.y + inner * sin(a)),
                end = Offset(c.x + outer * cos(a), c.y + outer * sin(a)),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
        // Rounded square, sized so its corners keep a visible gap to the ring.
        val side = d * MINI_SQUARE
        drawRoundRect(
            color = color,
            topLeft = Offset(c.x - side / 2f, c.y - side / 2f),
            size = Size(side, side),
            cornerRadius = CornerRadius(side * MINI_SQUARE_CORNER),
        )
    }
}

/** Ring proportions, as fractions of the drawn diameter. */
private const val MINI_TICKS = 28
private const val MINI_TICK_LENGTH = 0.085f
private const val MINI_TICK_STROKE = 0.032f
private const val MINI_SQUARE = 0.48f
private const val MINI_SQUARE_CORNER = 0.28f

/** Inline-content id for the accent period; pair with [AccentPeriodInlineContent]. */
const val ACCENT_PERIOD_ID = "latent.accentPeriod"

/**
 * Appends the gold "period" as an inline [MiniRecordButton]. The alternate text
 * stays "." so accessibility and copy still read a full stop.
 */
fun AnnotatedString.Builder.appendAccentPeriod() {
    appendInlineContent(ACCENT_PERIOD_ID, ".")
}

/**
 * Sized in em so it scales with the text it ends. The placeholder sits on the
 * baseline (AboveBaseline: its bottom edge is the baseline), like a period would.
 * The extra width gives it the small gap a period has after the last letter.
 */
val AccentPeriodInlineContent: Map<String, InlineTextContent> = mapOf(
    ACCENT_PERIOD_ID to InlineTextContent(
        Placeholder(width = 0.48.em, height = 0.4.em, PlaceholderVerticalAlign.AboveBaseline),
    ) {
        MiniRecordButton(Modifier.fillMaxSize())
    },
)

/**
 * A serif wordmark/title ending in the mini record button: "Latent", "Messages",
 * "Activity". Same signature shape as [Text] for the bits the headers use.
 */
@Composable
fun AccentPeriodText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        buildAnnotatedString {
            append(text)
            appendAccentPeriod()
        },
        style = style,
        color = color,
        modifier = modifier,
        inlineContent = AccentPeriodInlineContent,
        maxLines = 1,
    )
}
