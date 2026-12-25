package com.blatant.latent.feature.edit

import com.blatant.latent.data.Song
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** The native picker defaults to a 15 s window starting 1 s into a ~30 s preview. */
internal const val DEFAULT_CLIP_START_SEC = 1.0
internal const val DEFAULT_CLIP_LENGTH_SEC = 15.0
internal const val MIN_CLIP_LENGTH_SEC = 1.0

/** Clip-length button options, cycled in this order. */
internal val CLIP_LENGTH_OPTIONS: List<Double> = listOf(5.0, 10.0, 15.0, 30.0)

/** iTunes previews are ~30 s; used until the player reports the exact clip length. */
internal const val FALLBACK_PREVIEW_DURATION_SEC = 30.0

/**
 * The selected window inside a song's preview, in seconds from the start of the preview.
 * Always kept inside `0..durationSec` and at least [MIN_CLIP_LENGTH_SEC] long (or the whole
 * preview when it is shorter than that).
 */
internal data class ClipWindow(
    val startSec: Double,
    val lengthSec: Double,
    val durationSec: Double = FALLBACK_PREVIEW_DURATION_SEC,
) {
    val endSec: Double get() = startSec + lengthSec

    /** Whole seconds shown in the circular clip-length button ("15", "8", …). */
    val lengthRoundedSec: Int get() = lengthSec.roundToInt().coerceAtLeast(1)
}

private fun sanitizeDuration(durationSec: Double): Double =
    if (durationSec.isFinite() && durationSec > 0.0) durationSec else FALLBACK_PREVIEW_DURATION_SEC

private fun effectiveMinLength(durationSec: Double): Double =
    minOf(MIN_CLIP_LENGTH_SEC, durationSec)

/** Clamps any start/length/duration triple into a valid [ClipWindow]. */
internal fun clampClipWindow(startSec: Double, lengthSec: Double, durationSec: Double): ClipWindow {
    val duration = sanitizeDuration(durationSec)
    val minLength = effectiveMinLength(duration)
    val requestedLength = if (lengthSec.isFinite()) lengthSec else DEFAULT_CLIP_LENGTH_SEC
    val length = if (duration < minLength) duration else requestedLength.coerceIn(minLength, duration)
    val requestedStart = if (startSec.isFinite()) startSec else 0.0
    val start = requestedStart.coerceIn(0.0, (duration - length).coerceAtLeast(0.0))
    return ClipWindow(start, length, duration)
}

/** The picker's starting window: 1 s in, 15 s long, clamped to a shorter preview. */
internal fun defaultClipWindow(
    durationSec: Double = FALLBACK_PREVIEW_DURATION_SEC,
    startSec: Double = DEFAULT_CLIP_START_SEC,
    lengthSec: Double = DEFAULT_CLIP_LENGTH_SEC,
): ClipWindow = clampClipWindow(startSec, lengthSec, durationSec)

/** Re-validates this window (e.g. after the player reports the real preview duration). */
internal fun ClipWindow.clamped(): ClipWindow = clampClipWindow(startSec, lengthSec, durationSec)

/** Moves the left handle, keeping the right edge fixed and the window at least 1 s long. */
internal fun ClipWindow.resizeStart(newStartSec: Double): ClipWindow {
    if (!newStartSec.isFinite()) return this
    val duration = sanitizeDuration(durationSec)
    val minLength = effectiveMinLength(duration)
    val maxStart = (endSec - minLength).coerceAtLeast(0.0)
    val start = newStartSec.coerceIn(0.0, maxStart)
    return ClipWindow(start, endSec - start, duration)
}

/** Moves the right handle, keeping the left edge fixed and the window at least 1 s long. */
internal fun ClipWindow.resizeEnd(newEndSec: Double): ClipWindow {
    if (!newEndSec.isFinite()) return this
    val duration = sanitizeDuration(durationSec)
    val minLength = effectiveMinLength(duration)
    val minEnd = (startSec + minLength).coerceAtMost(duration)
    val end = newEndSec.coerceIn(minEnd, duration)
    return ClipWindow(startSec, end - startSec, duration)
}

/** Slides the whole window (used when dragging inside the selection), keeping its length. */
internal fun ClipWindow.shiftedBy(deltaSec: Double): ClipWindow {
    if (!deltaSec.isFinite()) return this
    val duration = sanitizeDuration(durationSec)
    val length = lengthSec.coerceIn(effectiveMinLength(duration), duration)
    val maxStart = (duration - length).coerceAtLeast(0.0)
    val start = (startSec + deltaSec).coerceIn(0.0, maxStart)
    return ClipWindow(start, length, duration)
}

/** Adapts the window when the real preview duration becomes known. */
internal fun ClipWindow.withDuration(newDurationSec: Double): ClipWindow =
    clampClipWindow(startSec, lengthSec, newDurationSec)

/** Resets the length to the 15 s default while keeping the current start when possible. */
internal fun ClipWindow.resetLength(lengthSec: Double = DEFAULT_CLIP_LENGTH_SEC): ClipWindow =
    withLength(lengthSec)

/**
 * The next clip-length option for the circular button: 5 -> 10 -> 15 -> 30 -> 5.
 * A length between options moves to the next larger one (wrapping past 30 to 5).
 */
internal fun nextClipLength(currentLengthSec: Double): Double {
    val current = currentLengthSec.takeIf { it.isFinite() && it > 0.0 } ?: DEFAULT_CLIP_LENGTH_SEC
    val exactIndex = CLIP_LENGTH_OPTIONS.indexOfFirst { abs(it - current) < 0.01 }
    if (exactIndex >= 0) return CLIP_LENGTH_OPTIONS[(exactIndex + 1) % CLIP_LENGTH_OPTIONS.size]
    return CLIP_LENGTH_OPTIONS.firstOrNull { it > current } ?: CLIP_LENGTH_OPTIONS.first()
}

/**
 * Changes the window length while keeping the start when possible, clamping the
 * start/length into the preview duration. A chosen length longer than the preview
 * safely shrinks to the preview instead of overflowing it.
 */
internal fun ClipWindow.withLength(lengthSec: Double): ClipWindow =
    clampClipWindow(startSec, lengthSec, durationSec)

/** Attaches the chosen window to the song returned to the caller. */
internal fun ClipWindow.applyTo(song: Song): Song =
    song.copy(startSec = startSec, lengthSec = lengthSec)

/** The window a song opens with in step 2; reopening the current song keeps its pick. */
internal fun initialClipWindow(
    song: Song,
    current: Song?,
    durationSec: Double = FALLBACK_PREVIEW_DURATION_SEC,
): ClipWindow {
    if (current != null && current.id == song.id) {
        return clampClipWindow(current.startSec, current.lengthSec, durationSec)
    }
    return defaultClipWindow(durationSec)
}

/**
 * A decorative waveform that is stable for a song id: same id, same bars, every time.
 * Values are in 0.12..1.0 and gently tapered at both ends.
 */
internal fun waveformFor(songId: String, bars: Int = 56): List<Float> {
    if (bars <= 0) return emptyList()
    var seed = songId.fold(2166136261L) { acc, c ->
        ((acc xor c.code.toLong()) * 16777619L) and 0xFFFFFFFFL
    }
    if (seed == 0L) seed = 1L
    return List(bars) { i ->
        seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL
        val noise = ((seed ushr 8) and 0xFFFF).toFloat() / 65535f
        val t = i.toFloat() / (bars - 1).coerceAtLeast(1)
        val envelope = 0.55f + 0.45f * sin(t * PI.toFloat())
        val amplitude = (0.28f + 0.72f * noise) * envelope
        amplitude.coerceIn(0.12f, 1f)
    }
}
