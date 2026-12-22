package com.blatant.latent.record

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Per-frame average tone measured from an NV21 frame. */
internal data class FrameTone(val luma: Float, val u: Float, val v: Float)

/**
 * How to nudge an encoded frame toward the eased reference tone.
 * Y is multiplied by [yGain]; U/V are shifted by offsets around neutral 128.
 */
internal data class ToneCorrection(
    val yGain: Float = 1f,
    val uOffset: Float = 0f,
    val vOffset: Float = 0f,
) {
    val isIdentity: Boolean get() = abs(yGain - 1f) < 1e-4f && abs(uOffset) < 0.01f && abs(vOffset) < 0.01f

    companion object {
        val NONE = ToneCorrection()
    }
}

/**
 * Video-time brightness / white-balance easing.
 *
 * `update` is called once per *encoded* timelapse frame, so every frame is
 * 1/30 s of final video regardless of how long the real capture interval has
 * grown. Small shifts pass through untouched. A large shift is held for a few
 * frames to reject one-frame flicker, then the correction fades over about
 * 1.5 s of final video (30-45 frames) toward the new true exposure. The
 * correction is clamped so output never drifts far from the real frame.
 */
internal class ToneEasing(
    private val lumaDeadband: Float = 0.06f,
    private val chromaDeadband: Float = 3f,
    private val confirmFrames: Int = 3,
    private val transitionFrames: Int = 45,
    private val maxLumaDrift: Float = 0.25f,
    private val maxChromaDrift: Float = 18f,
) {
    private var initialized = false
    private var ref = FrameTone(128f, 128f, 128f)
    private var lastMeasured = FrameTone(128f, 128f, 128f)
    private var pending = 0
    private var fading = false
    private var fadeStart = FrameTone(128f, 128f, 128f)
    private var fadeTarget = FrameTone(128f, 128f, 128f)
    private var fadeFrame = 0

    /** Current eased reference luma (for diagnostics/tests). */
    val referenceLuma: Float get() = ref.luma

    fun reset() {
        initialized = false
        pending = 0
        fading = false
        fadeFrame = 0
    }

    fun update(measured: FrameTone): ToneCorrection {
        if (measured.luma <= 1f) return ToneCorrection.NONE
        if (!initialized) {
            initialized = true
            ref = measured
            lastMeasured = measured
            return ToneCorrection.NONE
        }
        val big = isBig(measured, ref)
        // Once a transition starts, finish it even inside the deadband;
        // otherwise the remaining correction disappears in a visible jump.
        if (!big && !fading) {
            pending = 0
            fading = false
            fadeFrame = 0
            // Small shifts are ignored: pass the real frame through.
            ref = measured
            lastMeasured = measured
            return ToneCorrection.NONE
        }
        if (!fading) {
            pending++
            if (pending < confirmFrames) {
                // Hold the old reference in place while confirming. Moving ref
                // toward the sample here let one covered frame corrupt the
                // reference and leave a long false fade after the next normal
                // frame (a dark flash followed by a slow recovery).
                lastMeasured = measured
                return correction(measured, ref)
            }
            fading = true
            pending = 0
            fadeFrame = 0
            // Begin at the drift-clamped old reference so the first eased
            // frame matches the hold above instead of jolting.
            fadeStart = clampNearTrue(ref, measured)
            fadeTarget = measured
        } else if (changedSuddenly(measured, lastMeasured)) {
            // A reversal or new abrupt shift mid-fade (e.g. the hand leaves):
            // re-anchor at the current eased tone and ease from here.
            fadeStart = clampNearTrue(ref, measured)
            fadeFrame = 0
        }
        lastMeasured = measured
        fadeFrame++
        // Keep the target following the current true frame while fading.
        fadeTarget = measured
        val t = (fadeFrame.toFloat() / transitionFrames).coerceIn(0f, 1f)
        val s = t * t * (3f - 2f * t) // smoothstep ease in/out
        ref = FrameTone(
            lerp(fadeStart.luma, fadeTarget.luma, s),
            lerp(fadeStart.u, fadeTarget.u, s),
            lerp(fadeStart.v, fadeTarget.v, s),
        )
        if (fadeFrame >= transitionFrames) {
            ref = measured
            fading = false
            fadeFrame = 0
        }
        ref = clampNearTrue(ref, measured)
        return correction(measured, ref)
    }

    private fun isBig(m: FrameTone, r: FrameTone): Boolean {
        val bigLuma = r.luma > 1f && abs(m.luma - r.luma) / r.luma > lumaDeadband
        return bigLuma || abs(m.u - r.u) > chromaDeadband || abs(m.v - r.v) > chromaDeadband
    }

    private fun changedSuddenly(m: FrameTone, prev: FrameTone): Boolean {
        val lumaJump = prev.luma > 1f &&
            abs(m.luma - prev.luma) / max(prev.luma, 1f) > lumaDeadband * 2f
        return lumaJump || abs(m.u - prev.u) > chromaDeadband * 2f || abs(m.v - prev.v) > chromaDeadband * 2f
    }

    private fun clampNearTrue(r: FrameTone, m: FrameTone): FrameTone {
        val minY = m.luma * (1f - maxLumaDrift)
        val maxY = m.luma * (1f + maxLumaDrift)
        return FrameTone(
            luma = r.luma.coerceIn(minY, maxY),
            u = r.u.coerceIn(m.u - maxChromaDrift, m.u + maxChromaDrift),
            v = r.v.coerceIn(m.v - maxChromaDrift, m.v + maxChromaDrift),
        )
    }

    private fun correction(m: FrameTone, r: FrameTone): ToneCorrection = ToneCorrection(
        yGain = (r.luma / max(m.luma, 1f)).coerceIn(1f - maxLumaDrift, 1f + maxLumaDrift),
        uOffset = (r.u - m.u).coerceIn(-maxChromaDrift, maxChromaDrift),
        vOffset = (r.v - m.v).coerceIn(-maxChromaDrift, maxChromaDrift),
    )

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

/** Mean luma and chroma of an NV21 frame, sampled every [step] pixels. */
internal fun measureFrameTone(nv21: ByteArray, width: Int, height: Int, step: Int = 4): FrameTone {
    val ySize = width * height
    val s = step.coerceAtLeast(1)
    var ySum = 0L
    var yCount = 0
    var y = 0
    while (y < height) {
        val row = y * width
        var x = 0
        while (x < width) {
            ySum += nv21[row + x].toInt() and 0xFF
            yCount++
            x += s
        }
        y += s
    }
    var uSum = 0L
    var vSum = 0L
    var cCount = 0
    val cw = width / 2
    val ch = height / 2
    var cy = 0
    while (cy < ch) {
        val row = ySize + cy * width
        var cx = 0
        while (cx < cw) {
            val i = row + cx * 2
            if (i + 1 < nv21.size) {
                vSum += nv21[i].toInt() and 0xFF
                uSum += nv21[i + 1].toInt() and 0xFF
                cCount++
            }
            cx += s
        }
        cy += s
    }
    return FrameTone(
        luma = if (yCount > 0) ySum.toFloat() / yCount else 128f,
        u = if (cCount > 0) uSum.toFloat() / cCount else 128f,
        v = if (cCount > 0) vSum.toFloat() / cCount else 128f,
    )
}

/** Applies [correction] in place to an NV21 frame using small lookup tables. */
internal fun applyToneCorrection(nv21: ByteArray, width: Int, height: Int, correction: ToneCorrection) {
    if (correction.isIdentity) return
    val ySize = width * height
    val size = min(nv21.size, ySize + width * height / 2)
    if (abs(correction.yGain - 1f) > 1e-4f) {
        val yLut = ByteArray(256) { v ->
            (v * correction.yGain).roundToInt().coerceIn(0, 255).toByte()
        }
        for (i in 0 until min(ySize, size)) {
            nv21[i] = yLut[nv21[i].toInt() and 0xFF]
        }
    }
    if (abs(correction.uOffset) > 0.01f || abs(correction.vOffset) > 0.01f) {
        val uLut = ByteArray(256) { v ->
            (v + correction.uOffset).roundToInt().coerceIn(0, 255).toByte()
        }
        val vLut = ByteArray(256) { v ->
            (v + correction.vOffset).roundToInt().coerceIn(0, 255).toByte()
        }
        var i = ySize
        var odd = true // NV21 interleaved chroma is V, U, V, U...
        while (i < size) {
            if (odd) nv21[i] = vLut[nv21[i].toInt() and 0xFF]
            else nv21[i] = uLut[nv21[i].toInt() and 0xFF]
            odd = !odd
            i++
        }
    }
}

/**
 * Laplacian sharpness of the luma plane, normalized by mean luma so dark and
 * bright frames can be compared. Higher is crisper. [rowStride] and
 * [pixelStride] let callers measure directly from a Camera2 Y plane.
 */
internal fun lumaSharpness(
    y: ByteArray,
    width: Int,
    height: Int,
    rowStride: Int = width,
    pixelStride: Int = 1,
    step: Int = 4,
): Float {
    if (width < 3 || height < 3) return 0f
    val s = step.coerceAtLeast(1)
    var lapSum = 0L
    var count = 0
    var ySum = 0L
    var yCount = 0
    var yy = 1
    while (yy < height - 1) {
        val row = yy * rowStride
        val up = (yy - 1) * rowStride
        val down = (yy + 1) * rowStride
        var xx = 1
        while (xx < width - 1) {
            val c = y[row + xx * pixelStride].toInt() and 0xFF
            val l = y[row + (xx - 1) * pixelStride].toInt() and 0xFF
            val r = y[row + (xx + 1) * pixelStride].toInt() and 0xFF
            val u = y[up + xx * pixelStride].toInt() and 0xFF
            val d = y[down + xx * pixelStride].toInt() and 0xFF
            lapSum += abs(4 * c - l - r - u - d)
            ySum += c
            count++
            yCount++
            xx += s
        }
        yy += s
    }
    if (count == 0 || yCount == 0) return 0f
    val meanLuma = ySum.toFloat() / yCount
    return (lapSum.toFloat() / count) / max(meanLuma, 8f)
}

/** Mean absolute luma difference (0..255) between two NV21 frames. */
internal fun frameMotion(a: ByteArray, b: ByteArray, width: Int, height: Int, step: Int = 8): Float {
    val ySize = min(width * height, min(a.size, b.size))
    if (ySize <= 0) return 0f
    val s = step.coerceAtLeast(1)
    var sum = 0L
    var count = 0
    var yy = 0
    while (yy < height) {
        val row = yy * width
        var xx = 0
        while (xx < width) {
            val i = row + xx
            if (i < ySize) {
                sum += abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
                count++
            }
            xx += s
        }
        yy += s
    }
    return if (count > 0) sum.toFloat() / count else 0f
}

/** Index of the sharpest candidate (ties keep the earliest). -1 if empty. */
internal fun pickSharpest(candidates: FloatArray): Int {
    var best = -1
    var bestScore = Float.NEGATIVE_INFINITY
    for (i in candidates.indices) {
        if (candidates[i] > bestScore) {
            bestScore = candidates[i]
            best = i
        }
    }
    return best
}

/**
 * Only blend frames when the whole window is essentially static. Moving
 * subjects stay a single sharp frame so timelapse frames look like stills,
 * not motion-smeared averages.
 */
internal fun canAverageStatic(motion: Float, threshold: Float = 2.5f): Boolean = motion <= threshold

/** Best focus distance (diopters) estimated from a normalized face box. */
internal fun estimateFocusDiopters(
    face: FaceBox,
    focalLengthMm: Float,
    sensorWidthMm: Float,
    minFocusDistance: Float,
    faceWidthMeters: Float = 0.16f,
): Float? {
    if (face.width <= 0f || focalLengthMm <= 0f || sensorWidthMm <= 0f || minFocusDistance <= 0f) return null
    val widthOnSensorMm = sensorWidthMm * face.width.coerceIn(0.02f, 1f)
    val distanceM = faceWidthMeters * focalLengthMm / widthOnSensorMm
    if (!distanceM.isFinite() || distanceM <= 0f) return null
    return (1f / distanceM).coerceIn(0.05f, minFocusDistance)
}

/** Frame-time (video) duration helper: at 30 fps, 45 frames = 1.5 s. */
internal fun videoFramesForSeconds(seconds: Float, fps: Int = 30): Int =
    max(1, (seconds * fps).roundToInt())

/** True when the frame is reasonably sharp (used only by tests/helpers). */
internal fun sharpnessRatio(current: Float, baseline: Float): Float =
    if (baseline > 0f) current / baseline else 1f

// Keep sqrt referenced for callers/tests of face size helpers.
internal fun faceSize(face: FaceBox): Float = sqrt(face.width * face.height)
