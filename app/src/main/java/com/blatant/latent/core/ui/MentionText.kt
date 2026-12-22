package com.blatant.latent.core.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import com.blatant.latent.core.LatentColors

/** One `@handle` occurrence in a piece of text. [range] includes the leading `@`. */
data class MentionMatch(val range: IntRange, val handle: String)

/**
 * `@` followed by ASCII letters, digits, underscores, or dot-separated parts.
 * A mention cannot start inside an email/word or include trailing sentence
 * punctuation (the final dot in "hi @oonna." is not part of the handle).
 */
private val MENTION_PATTERN = Regex("(?<![A-Za-z0-9_.])@([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*)")

/** Every `@handle` in [text], in order, with the leading `@` stripped from [MentionMatch.handle]. */
fun parseMentions(text: String): List<MentionMatch> =
    MENTION_PATTERN.findAll(text).map { match ->
        MentionMatch(
            range = match.range.first..match.range.last,
            handle = match.groupValues[1],
        )
    }.toList()

/**
 * Builds [text] with every `@handle` in butter and clickable through [onProfile].
 * An optional bold [leadingName] can precede the text (e.g. the feed card's
 * "Daniel  note" preview) and open the author's profile when tapped.
 */
private fun buildMentionString(
    text: String,
    onProfile: ((String) -> Unit)?,
    leadingName: String?,
    onLeadingNameClick: (() -> Unit)?,
    leadingSeparator: String,
): AnnotatedString = buildAnnotatedString {
    if (!leadingName.isNullOrBlank()) {
        val bold = SpanStyle(fontWeight = FontWeight.SemiBold)
        if (onLeadingNameClick != null) {
            withLink(
                LinkAnnotation.Clickable(
                    tag = "name:$leadingName",
                    styles = TextLinkStyles(style = bold),
                    linkInteractionListener = { onLeadingNameClick() },
                )
            ) { append(leadingName) }
        } else {
            withStyle(bold) { append(leadingName) }
        }
        append(leadingSeparator)
    }

    var cursor = 0
    for (mention in parseMentions(text)) {
        if (mention.range.first > cursor) append(text.substring(cursor, mention.range.first))
        val raw = text.substring(mention.range.first, mention.range.last + 1)
        val handle = mention.handle
        if (onProfile != null && handle.isNotBlank()) {
            withLink(
                LinkAnnotation.Clickable(
                    tag = "mention:$handle:${mention.range.first}",
                    styles = TextLinkStyles(style = SpanStyle(color = LatentColors.Butter)),
                    linkInteractionListener = { onProfile(handle) },
                )
            ) { append(raw) }
        } else {
            withStyle(SpanStyle(color = LatentColors.Butter)) { append(raw) }
        }
        cursor = mention.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

/**
 * Text with butter, tappable `@handles`. Only the mention spans (and the
 * optional [leadingName]) are links; the rest of the copy is not clickable.
 */
@Composable
fun MentionText(
    text: String,
    style: TextStyle,
    color: Color = LatentColors.Paper,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onProfile: ((String) -> Unit)? = null,
    leadingName: String? = null,
    onLeadingNameClick: (() -> Unit)? = null,
    leadingSeparator: String = "  ",
) {
    val annotated = remember(text, onProfile, leadingName, onLeadingNameClick, leadingSeparator) {
        buildMentionString(
            text = text,
            onProfile = onProfile,
            leadingName = leadingName,
            onLeadingNameClick = onLeadingNameClick,
            leadingSeparator = leadingSeparator,
        )
    }
    Text(
        text = annotated,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}
