package com.blatant.latent.core

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.R
import com.blatant.latent.data.TagStyles

/*
 * The Latent palette. Mirrors Sources/DesignSystem/Theme.swift on iOS:
 * an ink canvas, one warm white, ONE butter accent for record/action/emphasis.
 */
object LatentColors {
    val Ink = Color(0xFF0E0D0C)          // canvas
    val Surface = Color(0xFF181614)      // cards
    val Control = Color(0xFF22201D)      // buttons, chips
    val Border = Color(0x14FFFFFF)       // rgba(255,255,255,.08)
    val Paper = Color(0xFFF7F3EA)        // the one warm white
    val Text2 = Color(0xFFB5B0A7)        // secondary copy
    val Text3 = Color(0xFF6E6A64)        // labels, mono captions
    val Accent = Color(0xFFE8C95F)       // butter — record, action, emphasis
    val Butter = Accent                  // alias for the same butter accent, used for @mentions
    val OnAccent = Color(0xFF1A1508)     // text on butter
    val Recording = Color(0xFFF2555A)    // the red dot, live timers
}

/*
 * Tag colors: every session carries a tag, and a tag carries a color.
 * Used by the study-group leaderboard bars and the session sticker.
 */
object LatentTagPalette {
    val Clay = Color(0xFFC9704A)
    val Plum = Color(0xFF8A6FB8)
    val Sage = Color(0xFF8FAE72)
    val Butter = Color(0xFFE8C95F)
    val Slate = Color(0xFF6E8CA8)
    val Rose = Color(0xFFC4677E)

    val all = listOf(Clay, Plum, Sage, Butter, Slate, Rose)

    fun forTag(tag: String): Color {
        // stable hash so a tag always keeps its color
        return all[((tag.hashCode() % all.size) + all.size) % all.size]
    }

    /**
     * A tag's server-defined colour from [styles], falling back to the local
     * hash palette for tags the backend didn't style (or when the RPC failed).
     */
    fun colorFor(tag: String?, styles: TagStyles, fallback: Color = LatentColors.Text3): Color {
        if (tag == null) return fallback
        styles.argb(tag)?.let { return Color(it) }
        return forTag(tag)
    }
}

/**
 * Server tag colours in scope: app-wide from `TagColors` (provided in
 * LatentRoot), narrowed to one person's sheet on their profile.
 */
val LocalTagStyles = compositionLocalOf { TagStyles.Empty }

/** [tag]'s colour: the row's own server colour, then [LocalTagStyles], then the local palette. */
@Composable
@ReadOnlyComposable
fun tagColor(tag: String?, serverArgb: Int? = null, fallback: Color = LatentColors.Text3): Color {
    serverArgb?.let { return Color(it) }
    return LatentTagPalette.colorFor(tag, LocalTagStyles.current, fallback)
}

object LatentTypography {
    val serif = TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily(
            androidx.compose.ui.text.font.Font(R.font.gambarino)
        ),
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
    )
    val serifBig = TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily(
            androidx.compose.ui.text.font.Font(R.font.gambarino)
        ),
        fontSize = 44.sp,
        lineHeight = 50.sp,
        letterSpacing = (-0.5).sp,
    )
    val mono = TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily(
            androidx.compose.ui.text.font.Font(R.font.commitmono)
        ),
        fontSize = 12.sp,
        letterSpacing = 0.7.sp,
    )
    val monoBig = TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily(
            androidx.compose.ui.text.font.Font(R.font.commitmono)
        ),
        fontSize = 16.sp,
        letterSpacing = 0.8.sp,
    )
    val sans = TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily(
            androidx.compose.ui.text.font.Font(R.font.instrumentsans)
        ),
        fontSize = 15.sp,
        lineHeight = 21.sp,
    )
    val sansSemibold = TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily(
            androidx.compose.ui.text.font.Font(R.font.instrumentsans_semibold)
        ),
        fontSize = 15.sp,
        lineHeight = 21.sp,
    )
}

private val LocalShapes = staticCompositionLocalOf {
    androidx.compose.material3.Shapes()
}

@Composable
fun LatentTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = LatentColors.Accent,
        onPrimary = LatentColors.OnAccent,
        primaryContainer = LatentColors.Accent,
        onPrimaryContainer = LatentColors.OnAccent,
        secondary = LatentColors.Paper,
        onSecondary = LatentColors.Ink,
        background = LatentColors.Ink,
        onBackground = LatentColors.Paper,
        surface = LatentColors.Surface,
        onSurface = LatentColors.Paper,
        surfaceVariant = LatentColors.Control,
        onSurfaceVariant = LatentColors.Text2,
        outline = LatentColors.Border,
        outlineVariant = LatentColors.Border,
        error = LatentColors.Recording,
        onError = LatentColors.Paper,
        surfaceContainer = LatentColors.Surface,
        surfaceContainerHigh = LatentColors.Control,
    )
    val shapes = androidx.compose.material3.Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(32.dp),
    )
    CompositionLocalProvider(LocalShapes provides shapes) {
        MaterialTheme(
            colorScheme = scheme,
            typography = MaterialTheme.typography.copy(
                bodyLarge = LatentTypography.sans,
                bodyMedium = LatentTypography.sans,
                bodySmall = LatentTypography.sans,
                labelLarge = LatentTypography.sansSemibold,
                labelMedium = LatentTypography.mono,
                labelSmall = LatentTypography.mono,
            ),
            shapes = shapes,
            content = content,
        )
    }
}

/** Formats seconds as M:SS under an hour, then H:MM:SS — the honest clock. */
fun formatClock(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Whole hours only ("111h") — how the profile header shows All time. */
fun formatHours(totalSeconds: Long): String = "${totalSeconds.coerceAtLeast(0) / 3600}h"

/** Hours and minutes ("10h 25m", "0h 45m") — how the profile header shows All time. */
fun formatHoursMinutes(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0)
    return "${s / 3600}h ${(s % 3600) / 60}m"
}

/** Formats seconds as "5h 6m" / "61m 3s" — the friendly duration. */
fun formatDuration(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return when {
        h > 0 -> "${h}h ${m}m"
        m > 0 -> "${m}m ${s}s"
        else -> "${s}s"
    }
}
/**
 * [ownerId]'s server tag colours (falling back to everyone's), recomposing as
 * [com.blatant.latent.data.TagColors] learns more. For cards about one person.
 */
@Composable
fun ownerTagStyles(ownerId: String?): TagStyles {
    val all by com.blatant.latent.data.TagColors.styles.collectAsState()
    return androidx.compose.runtime.remember(all, ownerId) {
        if (ownerId.isNullOrBlank()) all else com.blatant.latent.data.TagColors.forOwner(ownerId)
    }
}

/** Ink or paper, whichever reads on [background] (a server colour can be light or dark). */
fun readableOn(background: Color): Color {
    val l = 0.2126f * background.red + 0.7152f * background.green + 0.0722f * background.blue
    return if (l > 0.55f) LatentColors.OnAccent else LatentColors.Paper
}
