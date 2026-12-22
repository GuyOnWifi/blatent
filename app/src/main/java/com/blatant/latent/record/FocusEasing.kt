package com.blatant.latent.record

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign

// Camera2 CONTROL_AF_MODE values, kept local so this file stays pure JVM logic.
internal const val AF_MODE_OFF = 0
internal const val AF_MODE_AUTO = 1
internal const val AF_MODE_MACRO = 2
internal const val AF_MODE_CONTINUOUS_VIDEO = 3
internal const val AF_MODE_CONTINUOUS_PICTURE = 4

internal enum class FocusFallback { CONTINUOUS_VIDEO, CONTINUOUS_PICTURE, TRIGGERED_AF, FIXED_FOCUS }

/**
 * A lens supports manual LENS_FOCUS_DISTANCE only when it advertises
 * AF_MODE_OFF and has a finite positive minimum focus distance (0 means a
 * fixed-focus lens whose focus distance cannot be driven).
 */
internal fun supportsManualFocus(availableAfModes: IntArray, minimumFocusDistance: Float): Boolean =
    minimumFocusDistance.isFinite() &&
        minimumFocusDistance > 0f &&
        availableAfModes.contains(AF_MODE_OFF)

/**
 * When manual focus is unavailable we must never permanently lock. Prefer a
 * continuous AF mode (self-recovering), then triggered AUTO, and only treat a
 * lens with no usable AF mode as fixed-focus.
 */
internal fun pickFocusFallback(availableAfModes: IntArray, maxAfRegions: Int): FocusFallback = when {
    availableAfModes.contains(AF_MODE_CONTINUOUS_VIDEO) -> FocusFallback.CONTINUOUS_VIDEO
    availableAfModes.contains(AF_MODE_CONTINUOUS_PICTURE) -> FocusFallback.CONTINUOUS_PICTURE
    availableAfModes.contains(AF_MODE_AUTO) || availableAfModes.contains(AF_MODE_MACRO) ->
        FocusFallback.TRIGGERED_AF
    else -> FocusFallback.FIXED_FOCUS
}

/** Normalized face box (0..1 of the active sensor array). */
internal data class FaceBox(
    val cx: Float,
    val cy: Float,
    val width: Float,
    val height: Float,
)

internal enum class RefocusReason { NONE, FACE_CHANGED, SOFT }

/**
 * Pure refocus decision logic.
 *
 * Hold focus by default. Ask for a refocus only when:
 *  - a detected face stays clearly different in size or position for
 *    [faceHoldMs] (a few seconds), or
 *  - sharpness stays below either [softRatio] of the recent sharp baseline or
 *    an absolute floor for [softHoldMs].
 * Anything transient or jittery is ignored. A cooldown after each trigger
 * prevents repeated hunting, but never blocks recovery forever because the
 * softness condition can fire again after the cooldown.
 */
internal class RefocusDecider(
    private val faceSizeChange: Float = 0.22f,
    private val faceMove: Float = 0.12f,
    private val faceHoldMs: Long = 2500L,
    private val softRatio: Float = 0.62f,
    private val softAbsolute: Float = 0.035f,
    private val softHoldMs: Long = 1500L,
    private val cooldownMs: Long = 5000L,
) {
    private var baselineFace: FaceBox? = null
    private var faceChangedSinceMs: Long? = null
    private var baselineSharpness: Float? = null
    private var softSinceMs: Long? = null
    private var lastTriggerAtMs = Long.MIN_VALUE / 4

    fun reset() {
        baselineFace = null
        faceChangedSinceMs = null
        baselineSharpness = null
        softSinceMs = null
        lastTriggerAtMs = Long.MIN_VALUE / 4
    }

    /** Feed the largest detected face, or null when no face is visible. */
    fun onFace(box: FaceBox?, nowMs: Long): RefocusReason {
        if (box == null || box.width <= 0f || box.height <= 0f) {
            faceChangedSinceMs = null
            return RefocusReason.NONE
        }
        val base = baselineFace
        if (base == null) {
            baselineFace = box
            faceChangedSinceMs = null
            return RefocusReason.NONE
        }
        if (!clearlyChanged(base, box)) {
            faceChangedSinceMs = null
            return RefocusReason.NONE
        }
        val since = faceChangedSinceMs ?: nowMs.also { faceChangedSinceMs = it }
        if (nowMs - since >= faceHoldMs && nowMs - lastTriggerAtMs >= cooldownMs) {
            baselineFace = box
            faceChangedSinceMs = null
            lastTriggerAtMs = nowMs
            // Let sharpness relearn after the face-driven move.
            baselineSharpness = null
            softSinceMs = null
            return RefocusReason.FACE_CHANGED
        }
        return RefocusReason.NONE
    }

    /** Feed normalized sharpness of the latest frame. */
    fun onSharpness(sharpness: Float, nowMs: Long): RefocusReason {
        if (sharpness <= 0f || !sharpness.isFinite()) return RefocusReason.NONE
        val base = baselineSharpness
        if (base == null) {
            baselineSharpness = sharpness
            softSinceMs = if (sharpness < softAbsolute) nowMs else null
            return maybeSoftTrigger(nowMs)
        }
        val relativeSoft = sharpness < base * softRatio
        val absoluteSoft = sharpness < softAbsolute
        if (!relativeSoft && !absoluteSoft) {
            softSinceMs = null
            baselineSharpness = if (sharpness > base) sharpness else base * 0.998f
            return RefocusReason.NONE
        }
        if (softSinceMs == null) softSinceMs = nowMs
        return maybeSoftTrigger(nowMs)
    }

    private fun maybeSoftTrigger(nowMs: Long): RefocusReason {
        val since = softSinceMs ?: return RefocusReason.NONE
        if (nowMs - since >= softHoldMs && nowMs - lastTriggerAtMs >= cooldownMs) {
            softSinceMs = null
            lastTriggerAtMs = nowMs
            // Relearn baseline from scratch; absolute softness still applies so
            // a lens that stayed soft can be retried after the cooldown.
            baselineSharpness = null
            return RefocusReason.SOFT
        }
        return RefocusReason.NONE
    }

    private fun clearlyChanged(base: FaceBox, now: FaceBox): Boolean {
        val baseSize = faceSize(base).coerceAtLeast(1e-4f)
        val nowSize = faceSize(now)
        val sizeChange = abs(nowSize / baseSize - 1f)
        val moved = hypot(now.cx - base.cx, now.cy - base.cy)
        return sizeChange > faceSizeChange || moved > faceMove
    }
}

/**
 * Moves the lens in small constant diopter steps instead of an AF jump.
 * Focus distance is in diopters: 0 is infinity, max is closest focus.
 */
internal class FocusGlide(
    private val minDiopters: Float = 0f,
    private val maxDiopters: Float,
    private val stepDiopters: Float = 0.2f,
) {
    var currentDiopters: Float = 0f
        private set
    private var target: Float? = null

    val isMoving: Boolean get() = target != null

    fun setInitial(diopters: Float) {
        currentDiopters = diopters.coerceIn(minDiopters, maxDiopters)
        target = null
    }

    fun glideTo(diopters: Float) {
        target = diopters.coerceIn(minDiopters, maxDiopters)
    }

    /** Advance one small step; returns the new distance or null when settled. */
    fun step(): Float? {
        val t = target ?: return null
        val diff = t - currentDiopters
        if (abs(diff) <= 1e-4f) {
            currentDiopters = t
            target = null
            return null
        }
        val delta = diff.coerceIn(-stepDiopters, stepDiopters)
        currentDiopters = (currentDiopters + delta).coerceIn(minDiopters, maxDiopters)
        if (abs(t - currentDiopters) <= 1e-4f) {
            currentDiopters = t
            target = null
        }
        return currentDiopters
    }
}

/**
 * Slow contrast hill-climb in manual-focus diopters, used when the picture
 * goes soft and no face-size estimate is available. It steps [step] diopters
 * at a time, tracks the sharpest sample, reverses once when sharpness falls,
 * and returns to the best distance. Never jumps.
 */
internal class FocusSearch(
    private val minDiopters: Float = 0f,
    private val maxDiopters: Float,
    private val step: Float = 0.25f,
) {
    var active: Boolean = false
        private set
    var position: Float = 0f
        private set
    var bestPosition: Float = 0f
        private set
    var bestScore: Float = -1f
        private set
    private var direction = 1f
    private var reversed = false
    private var falls = 0
    private var returning = false

    fun start(currentDiopters: Float, preferredDirection: Float = 0f) {
        position = currentDiopters.coerceIn(minDiopters, maxDiopters)
        bestPosition = position
        bestScore = -1f
        direction = when {
            preferredDirection > 0f -> 1f
            preferredDirection < 0f -> -1f
            position <= (minDiopters + maxDiopters) / 2f -> 1f
            else -> -1f
        }
        reversed = false
        falls = 0
        returning = false
        active = true
    }

    fun cancel() {
        active = false
    }

    /**
     * Report sharpness measured at [position] (the lens has settled there),
     * and return the next diopter to glide to, or null when the search ended.
     */
    fun next(score: Float): Float? {
        if (!active) return null
        if (score > bestScore) {
            bestScore = score
            bestPosition = position
            falls = 0
        } else if (!returning) {
            falls++
        }
        if (returning) {
            if (abs(position - bestPosition) <= 1e-3f) {
                position = bestPosition
                active = false
                return null
            }
            position = moveToward(position, bestPosition)
            return position
        }
        val nextPos = (position + direction * step).coerceIn(minDiopters, maxDiopters)
        val atBoundary = abs(nextPos - position) <= 1e-4f
        if (atBoundary || falls >= 2) {
            if (reversed) {
                returning = true
                if (abs(position - bestPosition) <= 1e-3f) {
                    position = bestPosition
                    active = false
                    return null
                }
                position = moveToward(position, bestPosition)
                return position
            }
            reversed = true
            fallingBack()
            direction = -direction
            val back = (position + direction * step).coerceIn(minDiopters, maxDiopters)
            if (abs(back - position) <= 1e-4f) {
                returning = true
                if (abs(position - bestPosition) <= 1e-3f) {
                    active = false
                    return null
                }
                position = moveToward(position, bestPosition)
                return position
            }
            falls = 0
            position = back
            return position
        }
        position = nextPos
        falls = 0
        return position
    }

    private fun fallingBack() {
        // Reserved for clarity; direction reversal happens in next().
    }

    private fun moveToward(from: Float, to: Float): Float {
        val diff = to - from
        return from + diff.coerceIn(-step, step)
    }
}

/**
 * Manual exposure helpers: pick the local mains frequency, keep the sensor
 * exposure on an anti-banding-safe short shutter (1/100 s on 50 Hz, 1/120 s
 * on 60 Hz), and raise ISO instead of lengthening exposure.
 */
internal fun mainsHzForCountry(countryCode: String?): Int {
    val c = countryCode?.uppercase()?.trim().orEmpty()
    if (c.isEmpty()) return 60
    val fifty = setOf(
        "AD", "AE", "AF", "AL", "AM", "AO", "AR", "AT", "AU", "AZ", "BA", "BD", "BE", "BF", "BG",
        "BH", "BI", "BJ", "BN", "BO", "BR", "BS", "BT", "BW", "BY", "CD", "CF", "CG", "CH", "CI",
        "CL", "CM", "CN", "CO", "CR", "CU", "CV", "CY", "CZ", "DE", "DJ", "DK", "DO", "DZ", "EC",
        "EE", "EG", "ES", "ET", "FI", "FJ", "FO", "FR", "GA", "GB", "GE", "GH", "GM", "GN", "GR",
        "GT", "GW", "HK", "HN", "HR", "HU", "ID", "IE", "IL", "IN", "IQ", "IR", "IS", "IT", "JO",
        "KE", "KG", "KH", "KR", "KW", "KZ", "LA", "LB", "LI", "LK", "LR", "LS", "LT", "LU", "LV",
        "LY", "MA", "MC", "MD", "ME", "MG", "MK", "ML", "MM", "MN", "MO", "MR", "MT", "MU", "MV",
        "MW", "MX", "MY", "MZ", "NA", "NE", "NG", "NI", "NL", "NO", "NP", "NZ", "OM", "PA", "PE",
        "PG", "PH", "PK", "PL", "PT", "PY", "QA", "RO", "RS", "RU", "RW", "SA", "SD", "SE", "SG",
        "SI", "SK", "SL", "SM", "SN", "SO", "SR", "ST", "SV", "SY", "SZ", "TD", "TG", "TH", "TJ",
        "TM", "TN", "TR", "TT", "TW", "TZ", "UA", "UG", "UY", "UZ", "VA", "VE", "VN", "YE", "ZA",
        "ZM", "ZW",
    )
    return if (c in fifty) 50 else 60
}

/** Choose mains Hz from advertised antibanding modes when only one is present. */
internal fun chooseMainsHz(availableAntibandingModes: IntArray, countryCode: String?): Int {
    val has50 = availableAntibandingModes.contains(1) // CONTROL_AE_ANTIBANDING_MODE_50HZ
    val has60 = availableAntibandingModes.contains(2) // CONTROL_AE_ANTIBANDING_MODE_60HZ
    return when {
        has50 && !has60 -> 50
        has60 && !has50 -> 60
        else -> mainsHzForCountry(countryCode)
    }
}

/** One full mains flicker period: 10 ms for 50 Hz, 8.333 ms for 60 Hz. */
internal fun antiBandingPeriodNs(mainsHz: Int): Long =
    if (mainsHz == 50) 10_000_000L else 8_333_333L

/**
 * Shortest-safe anti-banding exposure near [preferredNs] (1/100 or 1/120 s)
 * inside the sensor's advertised range, snapped to a whole number of mains
 * periods so rolling bands cannot appear.
 */
internal fun pickShortExposureNs(
    mainsHz: Int,
    minExposureNs: Long,
    maxExposureNs: Long,
    preferredNs: Long = antiBandingPeriodNs(mainsHz),
): Long {
    val period = antiBandingPeriodNs(mainsHz)
    val lo = minExposureNs.coerceAtLeast(1L)
    val hi = maxExposureNs.coerceAtLeast(lo)
    val target = preferredNs.coerceIn(lo, hi)
    var periods = (target / period).coerceAtLeast(1L)
    var candidate = periods * period
    // If one period is shorter than the sensor's minimum, snap upward to the
    // first whole period that fits (still avoiding rolling bands).
    if (candidate < lo) {
        periods = (lo + period - 1L) / period
        candidate = periods * period
    }
    if (candidate > hi) {
        val maxPeriods = hi / period
        candidate = if (maxPeriods >= 1L && maxPeriods * period >= lo) {
            maxPeriods * period
        } else {
            hi
        }
    }
    return candidate.coerceIn(lo, hi)
}

/**
 * ISO controller for manual exposure: hold shutter fixed (short and
 * anti-banding-safe) and scale sensitivity toward [targetLuma].
 *
 * Each request is a bounded step ([maxStepRatio]) and callers apply only one
 * request per feedback round. Saturating at an ISO limit must persist for
 * [fallbackHoldMs] before requesting auto AE, so a brief hand occlusion cannot
 * hand the rest of the session to slow auto-exposure convergence.
 */
internal class ManualExposureController(
    private val minIso: Int,
    private val maxIso: Int,
    private val targetLuma: Float = 112f,
    private val maxStepRatio: Float = 1.4f,
    private val maxWarmupStepRatio: Float = 2.2f,
    private val fallbackHoldMs: Long = 1500L,
) {
    @Volatile var iso: Int = minIso.coerceIn(minIso, maxIso)
        private set
    private var lastUpdateMs = Long.MIN_VALUE / 4
    private var saturatedSinceMs = Long.MIN_VALUE / 4
    private var saturatedDirection = 0
    /** Larger steps are allowed only until the first stable exposure is found. */
    private var settled = false
    /** True when shutter/ISO cannot reach the target tone and auto AE should take over. */
    @Volatile var wantsAutoFallback: Boolean = false
        private set

    fun reset() {
        iso = minIso.coerceIn(minIso, maxIso)
        settled = false
        resetTimers()
        wantsAutoFallback = false
    }

    /** Resume capture on the same lens: keep adapted ISO, clear stale timers/fallback. */
    fun onCaptureResumed() {
        resetTimers()
        wantsAutoFallback = false
    }

    /** Match the last auto-exposed frame when entering fixed shutter mode. */
    fun seedFromAuto(autoIso: Int, autoExposureNs: Long, fixedExposureNs: Long) {
        if (autoIso <= 0 || autoExposureNs <= 0 || fixedExposureNs <= 0) return
        iso = (autoIso.toDouble() * autoExposureNs / fixedExposureNs)
            .coerceIn(minIso.toDouble(), maxIso.toDouble()).roundToInt()
    }

    private fun resetTimers() {
        lastUpdateMs = Long.MIN_VALUE / 4
        saturatedSinceMs = Long.MIN_VALUE / 4
        saturatedDirection = 0
    }

    private fun markSaturated(direction: Int, nowMs: Long) {
        if (saturatedDirection != direction) {
            saturatedDirection = direction
            saturatedSinceMs = nowMs
            return
        }
        if (nowMs - saturatedSinceMs >= fallbackHoldMs) wantsAutoFallback = true
    }

    /**
     * Returns the ISO to request, or null when no meaningful change is needed.
     * [nowMs] and [minIntervalMs] throttle request churn. If the fixed shutter
     * is too long/short for the scene even at the ISO limits for a sustained
     * period, request a fallback to auto exposure instead of leaving the
     * preview/recording permanently too dark or blown out.
     */
    fun update(measuredLuma: Float, nowMs: Long, minIntervalMs: Long = 100L): Int? {
        if (!measuredLuma.isFinite() || nowMs - lastUpdateMs < minIntervalMs) return null
        if (wantsAutoFallback) return null
        val luma = measuredLuma.coerceAtLeast(1f)
        val wantedRatio = targetLuma / luma
        val tooDarkAtMax = iso >= maxIso && wantedRatio > 1.15f
        val tooBrightAtMin = iso <= minIso && wantedRatio < 0.8f
        if (tooDarkAtMax || tooBrightAtMin) {
            lastUpdateMs = nowMs
            markSaturated(if (tooDarkAtMax) 1 else -1, nowMs)
            return null
        }
        saturatedDirection = 0
        saturatedSinceMs = Long.MIN_VALUE / 4
        if (abs(wantedRatio - 1f) <= 0.15f) settled = true
        // A fresh capture may start from the ISO floor in a dim room; converge
        // quickly once. After that, bounded steps keep occlusions gradual.
        val stepHi = if (settled) maxStepRatio else maxWarmupStepRatio
        val ratio = wantedRatio.coerceIn(1f / stepHi, stepHi)
        val rawNext = (iso * ratio).roundToInt().coerceIn(minIso, maxIso)
        if (abs(rawNext - iso).toFloat() / max(iso, 1) < 0.04f) return null
        iso = rawNext
        lastUpdateMs = nowMs
        return iso
    }
}

/** A new refocus trigger should not abort a glide/search that is already moving the lens. */
internal fun shouldStartRefocus(reason: RefocusReason, lensMoving: Boolean): Boolean =
    !lensMoving || reason == RefocusReason.FACE_CHANGED
