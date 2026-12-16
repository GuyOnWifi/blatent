package com.blatant.latent.feature.record

import kotlin.math.roundToInt

/**
 * How the two "while dimmed" sliders become a panel backlight level and two
 * per-pixel alphas. Pure math, so it can be unit tested.
 *
 * Video Brightness is an absolute screen level (0..1). Clock Brightness is
 * rescaled into a very dim range: 100 lands at [CLOCK_MAX], about what 7 used
 * to look like, so a fully lit clock no longer drives the whole panel to full.
 * Nothing is ever raised above the phone's own brightness ([system]).
 */
internal data class DimLevels(
    /** Backlight while dimmed, 0..1, never above the phone's own brightness. */
    val panel: Float,
    /** Alpha of every non-clock pixel relative to [panel]. */
    val nonClockAlpha: Float,
    /** Alpha of the clock relative to [panel]. */
    val clockAlpha: Float,
) {
    companion object {
        /** Clock Brightness 100 maps to this absolute level. */
        const val CLOCK_MAX = 0.07f

        /** Video Brightness at (or rounding to) 100 never dims anything. */
        fun neverDims(video: Float): Boolean = percent(video) >= 100

        fun percent(v: Float): Int = (v.coerceIn(0f, 1f) * 100).roundToInt()

        fun of(video: Float, clock: Float, system: Float): DimLevels {
            val sys = system.coerceIn(0f, 1f)
            val v = video.coerceIn(0f, 1f).coerceAtMost(sys)
            val c = (clock.coerceIn(0f, 1f) * CLOCK_MAX).coerceAtMost(sys)
            val panel = maxOf(v, c)
            if (panel <= 0f) return DimLevels(0f, 0f, 0f)
            return DimLevels(
                panel = panel,
                nonClockAlpha = (v / panel).coerceIn(0f, 1f),
                clockAlpha = (c / panel).coerceIn(0f, 1f),
            )
        }

        /**
         * The same levels shown on top of an undimmed panel (the settings
         * pane's live preview): alphas are relative to the phone's brightness.
         */
        fun preview(video: Float, clock: Float, system: Float): DimLevels {
            val sys = system.coerceIn(0.01f, 1f)
            val d = of(video, clock, sys)
            return DimLevels(
                panel = sys,
                nonClockAlpha = (d.nonClockAlpha * d.panel / sys).coerceIn(0f, 1f),
                clockAlpha = (d.clockAlpha * d.panel / sys).coerceIn(0f, 1f),
            )
        }
    }
}

/** Exact copy for the Record display pane. */
internal object DimCopy {
    fun video(v: Float): String = when (val p = DimLevels.percent(v)) {
        0 -> "The screen goes fully dark while dimmed."
        100 -> "The screen never dims."
        else -> "The screen is $p% bright while dimmed."
    }

    fun clock(c: Float): String = when (val p = DimLevels.percent(c)) {
        0 -> "The clock goes fully dark while dimmed."
        100 -> "The clock stays fully lit."
        else -> "The clock is $p% bright while dimmed."
    }

    fun automatic(delaySec: Int, video: Float): String =
        if (DimLevels.neverDims(video)) "Nothing dims at 100 brightness"
        else "The screen dims after $delaySec seconds"

    fun alarm(mode: String): String = when (mode) {
        "vibrate" -> "Buzzes until you stop it."
        "off" -> "No sound or buzz when the timer ends."
        else -> "Rings until you stop it, even in Silent."
    }
}
