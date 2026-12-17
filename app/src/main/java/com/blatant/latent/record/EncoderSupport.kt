package com.blatant.latent.record

import kotlin.math.max
import kotlin.math.min

/**
 * Pure encoder-selection helpers. Kept free of Android media classes so the
 * fallback rules can be unit tested on the JVM.
 */

/**
 * Keep an existing session's segment dimensions so a session resumed after an
 * update (old 720p parts meet the new 1080p default) never mixes track sizes
 * inside one mp4. Falls back to the orientation-derived default for new clips.
 */
internal fun chooseEncoderDimensions(
    defaultWidth: Int,
    defaultHeight: Int,
    existingWidth: Int,
    existingHeight: Int,
): Pair<Int, Int> =
    if (existingWidth > 1 && existingHeight > 1) {
        existingWidth to existingHeight
    } else {
        defaultWidth to defaultHeight
    }

/**
 * Pick the requested encoder size if supported, otherwise step down the same
 * aspect ratio ladder (1080p -> 720p -> 540p -> 360p) keeping orientation.
 * Returns the requested pair when even the last fallback is not advertised so
 * the caller's normal configure failure path still applies.
 */
internal fun chooseEncoderSize(
    requestedWidth: Int,
    requestedHeight: Int,
    isSupported: (Int, Int) -> Boolean,
): Pair<Int, Int> {
    if (requestedWidth <= 1 || requestedHeight <= 1) return requestedWidth to requestedHeight
    val portrait = requestedHeight > requestedWidth
    val long = max(requestedWidth, requestedHeight)
    val short = min(requestedWidth, requestedHeight)
    val ladder = listOf(
        long to short,
        1920 to 1080,
        1280 to 720,
        960 to 540,
        640 to 360,
    )
    for ((l, s) in ladder) {
        // Only step down from the requested resolution; never upscale.
        if (l > long || s > short) continue
        val w = if (portrait) s else l
        val h = if (portrait) l else s
        if (runCatching { isSupported(w, h) }.getOrDefault(false)) return w to h
    }
    return requestedWidth to requestedHeight
}

/** Clamp a requested encoder bitrate into the codec's advertised range. */
internal fun clampBitrate(requested: Int, minBitrate: Int, maxBitrate: Int): Int {
    val lo = minBitrate.coerceAtLeast(0)
    val hi = maxBitrate.coerceAtLeast(lo)
    return requested.coerceIn(lo, hi)
}

/** True when two video track formats can share one mp4 sample entry. */
internal fun sameVideoFormat(
    widthA: Int,
    heightA: Int,
    mimeA: String?,
    widthB: Int,
    heightB: Int,
    mimeB: String?,
): Boolean {
    if (mimeA != null && mimeB != null && mimeA != mimeB) return false
    if (widthA > 0 && widthB > 0 && widthA != widthB) return false
    if (heightA > 0 && heightB > 0 && heightA != heightB) return false
    return true
}
