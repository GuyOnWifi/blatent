package com.blatant.latent.feature.edit

import kotlin.math.roundToLong
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.blatant.latent.R
import com.blatant.latent.core.formatClock
import com.blatant.latent.core.formatDuration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What sits in the middle of the story. One choice, five ways to tell time. */
enum class TimerStyle(val label: String) {
    None("None"),
    Timer("Timer"),
    Stopwatch("Stopwatch"),
    Clock("Clock"),
    Ring("Ring"),
}

/** The stickers you can peel on and off. Each one is a single toggle. */
enum class Sticker(val label: String) {
    Clock("Clock"),
    Tag("Tag"),
    Duration("Duration"),
    Date("Date stamp"),
    Wordmark("Wordmark"),
    Streak("Streak"),
}

/**
 * Everything the editor decides, in one value. The preview and the export both
 * read from this, so what you see is what you post.
 */
data class StorySpec(
    val durationSec: Long,
    val startedAtSec: Long,
    val tag: String?,
    val streakWeeks: Int,
    val timerStyle: TimerStyle = TimerStyle.Ring,
    val stickers: Set<Sticker> = setOf(Sticker.Clock, Sticker.Tag, Sticker.Duration, Sticker.Date, Sticker.Wordmark),
    /** Playback multiplier applied on top of the timelapse. */
    val speed: Float = 1f,
    /** Trim window as fractions of the source clip, 0..1. */
    val trimIn: Float = 0f,
    val trimOut: Float = 1f,
    /** Real wall-clock end, epoch seconds; null falls back to startedAtSec + durationSec. */
    val endedAtSec: Long? = null,
)

/**
 * Paints the overlays onto a plain [android.graphics.Canvas].
 *
 * Deliberately framework-graphics, not Compose: the export pipeline composes
 * frames off the main thread with no composition around, and the preview calls
 * the very same function through `drawIntoCanvas { it.nativeCanvas }`. One
 * painter, no drift between what the editor shows and what lands in the mp4.
 *
 * Sizes are expressed as fractions of the frame width so a 300dp preview and a
 * 1080px export come out identical, just scaled.
 */
class StoryOverlayPainter(context: Context) {

    private val serif: Typeface = context.resources.getFont(R.font.gambarino)
    private val mono: Typeface = context.resources.getFont(R.font.commitmono)
    private val sans: Typeface = context.resources.getFont(R.font.instrumentsans)

    private val paper = Color.rgb(0xF7, 0xF3, 0xEA)
    private val shadow = Color.argb(110, 0, 0, 0)

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = paper
        textAlign = Paint.Align.CENTER
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = paper
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val arc = RectF()
    private val flame = Path()

    private val clockFmt = DateTimeFormatter.ofPattern("h:mm:ss", Locale.US)
    private val ampmFmt = DateTimeFormatter.ofPattern("a", Locale.US)
    private val dateFmt = DateTimeFormatter.ofPattern("MMM d · h:mm a", Locale.US)

    /**
     * @param progress how far through the session this frame is, 0..1. The
     *   timelapse compresses hours into seconds, so frame position maps
     *   linearly back onto the real clock.
     */
    fun draw(canvas: Canvas, w: Float, h: Float, spec: StorySpec, progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        // Round, don't floor: the last frame sits a hair under p=1, and flooring there
        // showed 0:00:06 on a session the summary (formatDuration) calls 7s.
        val elapsed = (spec.durationSec * p).roundToLong().coerceIn(0L, spec.durationSec)
        text.setShadowLayer(w * 0.012f, 0f, w * 0.003f, shadow)
        stroke.setShadowLayer(w * 0.012f, 0f, w * 0.003f, shadow)

        if (Sticker.Clock in spec.stickers) drawCenter(canvas, w, h, spec, elapsed, p)
        drawBottomStack(canvas, w, h, spec)
    }

    private fun drawCenter(canvas: Canvas, w: Float, h: Float, spec: StorySpec, elapsed: Long, p: Float) {
        val cx = w / 2f
        val cy = h * 0.30f
        val r = w * 0.17f
        val remaining = (spec.durationSec - elapsed).coerceAtLeast(0)
        when (spec.timerStyle) {
            TimerStyle.None -> Unit
            TimerStyle.Timer, TimerStyle.Stopwatch -> {
                stroke.strokeWidth = w * 0.007f
                stroke.alpha = 255
                canvas.drawCircle(cx, cy, r, stroke)
                val s = if (spec.timerStyle == TimerStyle.Timer) remaining else elapsed
                centeredText(canvas, formatClock(s), cx, cy, sans, w * 0.075f)
            }
            TimerStyle.Clock -> {
                val realEnd = spec.endedAtSec ?: (spec.startedAtSec + spec.durationSec)
                val span = (realEnd - spec.startedAtSec).coerceAtLeast(0L)
                val atSec = spec.startedAtSec + (span * p.toDouble()).roundToLong()
                val now = Instant.ofEpochSecond(atSec).atZone(ZoneId.systemDefault())
                val main = clockFmt.format(now)
                val ampm = ampmFmt.format(now).lowercase(Locale.US)
                text.typeface = sans
                text.textSize = w * 0.10f
                val mainW = text.measureText(main)
                text.textSize = w * 0.04f
                val ampmW = text.measureText(ampm)
                val gap = w * 0.012f
                val left = cx - (mainW + gap + ampmW) / 2f
                text.textAlign = Paint.Align.LEFT
                text.textSize = w * 0.10f
                val base = cy + w * 0.035f
                canvas.drawText(main, left, base, text)
                text.textSize = w * 0.04f
                canvas.drawText(ampm, left + mainW + gap, base, text)
                text.textAlign = Paint.Align.CENTER
            }
            TimerStyle.Ring -> {
                stroke.strokeWidth = w * 0.006f
                stroke.alpha = 70
                canvas.drawCircle(cx, cy, r, stroke)
                stroke.alpha = 255
                stroke.strokeWidth = w * 0.009f
                arc.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(arc, -90f, 360f * p.coerceAtLeast(0.002f), false, stroke)
                centeredText(canvas, formatClock(elapsed), cx, cy, sans, w * 0.07f)
            }
        }
    }

    private fun drawBottomStack(canvas: Canvas, w: Float, h: Float, spec: StorySpec) {
        val cx = w / 2f
        var y = h * 0.70f
        val st = spec.stickers

        if (Sticker.Streak in st && spec.streakWeeks > 0) {
            drawFlame(canvas, cx - w * 0.11f, y - w * 0.012f, w * 0.032f)
            text.typeface = mono
            text.textSize = w * 0.032f
            text.letterSpacing = 0.12f
            text.textAlign = Paint.Align.LEFT
            canvas.drawText("${spec.streakWeeks}-WEEK STREAK", cx - w * 0.085f, y, text)
            text.textAlign = Paint.Align.CENTER
            y += w * 0.07f
        }
        if (Sticker.Tag in st && !spec.tag.isNullOrBlank()) {
            text.typeface = mono
            text.textSize = w * 0.036f
            text.letterSpacing = 0.16f
            canvas.drawText(spec.tag.uppercase(Locale.US), cx, y, text)
            y += w * 0.10f
        }
        text.letterSpacing = 0f
        if (Sticker.Duration in st) {
            text.typeface = serif
            text.textSize = w * 0.095f
            canvas.drawText(formatDuration(spec.durationSec), cx, y, text)
            y += w * 0.065f
        }
        if (Sticker.Date in st) {
            val at = Instant.ofEpochSecond(spec.startedAtSec).atZone(ZoneId.systemDefault())
            text.typeface = mono
            text.textSize = w * 0.03f
            text.letterSpacing = 0.1f
            canvas.drawText(
                dateFmt.format(at).uppercase(Locale.US).replace(" AM", " am").replace(" PM", " pm"),
                cx, y, text,
            )
            text.letterSpacing = 0f
            y += w * 0.085f
        }
        if (Sticker.Wordmark in st) {
            text.typeface = serif
            text.textSize = w * 0.07f
            canvas.drawText("Latent.", cx, y, text)
        }
        text.letterSpacing = 0f
    }

    private fun centeredText(canvas: Canvas, s: String, cx: Float, cy: Float, face: Typeface, size: Float) {
        text.typeface = face
        text.textSize = size
        text.letterSpacing = 0f
        val fm = text.fontMetrics
        canvas.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, text)
    }

    /** A two-lobe flame, butter on the outside, paper core. */
    private fun drawFlame(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        flame.reset()
        flame.moveTo(cx, cy - s)
        flame.cubicTo(cx + s * 0.9f, cy - s * 0.2f, cx + s * 0.8f, cy + s * 0.8f, cx, cy + s * 0.8f)
        flame.cubicTo(cx - s * 0.8f, cy + s * 0.8f, cx - s * 0.9f, cy - s * 0.1f, cx - s * 0.25f, cy - s * 0.45f)
        flame.cubicTo(cx - s * 0.2f, cy - s * 0.1f, cx, cy - s * 0.3f, cx, cy - s)
        flame.close()
        fill.color = Color.rgb(0xE8, 0xC9, 0x5F)
        canvas.drawPath(flame, fill)
        fill.color = paper
        canvas.drawCircle(cx, cy + s * 0.35f, s * 0.28f, fill)
    }
}
