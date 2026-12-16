package com.blatant.latent.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blatant.latent.core.LatentColors

/**
 * Where every back chevron sits: its 44dp touch box starts this far from the
 * screen edge, so the glyph's left stroke lands on the 20dp page margin.
 * Every top bar places the chevron with this one value so it never shifts
 * between pages.
 */
val BackChevronEdgeInset: Dp = 8.dp

private val GlyphStart = 12.dp

/**
 * The app's one back control: a thin, bare chevron (no circle, no fill), the way the
 * native navigation bar draws it. 44dp touch target; the glyph is drawn near the box's
 * start so the visible stroke aligns with page content at the 20dp margin when the box
 * is placed [BackChevronEdgeInset] from the screen edge.
 */
@Composable
fun BackChevron(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LatentColors.Paper,
    label: String = "Back",
) {
    Box(
        modifier
            .size(44.dp)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.padding(start = GlyphStart).size(width = 12.dp, height = 21.dp)) {
            val stroke = 2.dp.toPx()
            val inset = stroke / 2
            val path = Path().apply {
                moveTo(size.width - inset, inset)
                lineTo(inset, size.height / 2)
                lineTo(size.width - inset, size.height - inset)
            }
            drawPath(
                path,
                color = tint,
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
