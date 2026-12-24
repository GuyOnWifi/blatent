package com.blatant.latent.record

/**
 * SENSOR_FRAME_DURATION for a steady [fps], or null when it must not be sent:
 * [maxNs] is the lens's SENSOR_INFO_MAX_FRAME_DURATION, 0 when the lens has no
 * manual sensor control. The HAL ignores the value while auto exposure is on.
 */
internal fun frameDurationNs(fps: Int, maxNs: Long): Long? {
    if (fps <= 0 || maxNs <= 0L) return null
    return (1_000_000_000L / fps).coerceAtMost(maxNs)
}
