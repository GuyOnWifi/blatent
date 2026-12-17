package com.blatant.latent.record

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure YUV frame transform: rotate/mirror a sensor NV21 frame (at its capture
 * resolution) and center-crop/scale it to [dstW] x [dstH] output NV21.
 *
 * Downscaling uses a weighted area (box) filter over each output pixel's
 * source footprint, not nearest-neighbour, so a 1440p/4K capture downsampled
 * to 1080p keeps clean detail instead of aliasing/jaggies. When the upright
 * source already matches the output size, an exact 1:1 copy path avoids any
 * resampling at all.
 */
internal fun transformNv21(
    src: ByteArray,
    srcW: Int,
    srcH: Int,
    rotation: Int,
    mirror: Boolean,
    dstW: Int,
    dstH: Int,
    out: ByteArray,
) {
    if (srcW <= 1 || srcH <= 1 || dstW <= 1 || dstH <= 1) return
    val srcSize = srcW * srcH * 3 / 2
    val dstSize = dstW * dstH * 3 / 2
    if (src.size < srcSize || out.size < dstSize) return
    val rot = ((rotation % 360) + 360) % 360
    val turned = rot == 90 || rot == 270
    val uprightW = if (turned) srcH else srcW
    val uprightH = if (turned) srcW else srcH
    val scale = max(dstW.toFloat() / uprightW, dstH.toFloat() / uprightH)
    if ((rot == 0 || rot == 90 || rot == 180 || rot == 270) &&
        kotlin.math.abs(scale - 1f) < 1e-4f && uprightW == dstW && uprightH == dstH
    ) {
        copyExactNv21(src, srcW, srcH, rot, mirror, dstW, dstH, out)
    } else {
        copyAreaNv21(src, srcW, srcH, uprightW, uprightH, rot, mirror, dstW, dstH, scale, out)
    }
}

private fun copyExactNv21(
    src: ByteArray,
    srcW: Int,
    srcH: Int,
    rot: Int,
    mirror: Boolean,
    dstW: Int,
    dstH: Int,
    out: ByteArray,
) {
    when (rot) {
        0 -> {
            for (oy in 0 until dstH) {
                val srcRow = oy * srcW
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sx = if (mirror) srcW - 1 - ox else ox
                    out[dstRow + ox] = src[srcRow + sx]
                }
            }
        }
        90 -> {
            for (oy in 0 until dstH) {
                val sx = oy // sensor x
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sy = if (mirror) ox else srcH - 1 - ox
                    out[dstRow + ox] = src[sy * srcW + sx]
                }
            }
        }
        180 -> {
            for (oy in 0 until dstH) {
                val srcRow = (srcH - 1 - oy) * srcW
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sx = if (mirror) ox else srcW - 1 - ox
                    out[dstRow + ox] = src[srcRow + sx]
                }
            }
        }
        else -> {
            for (oy in 0 until dstH) {
                val sx = srcW - 1 - oy
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sy = if (mirror) srcH - 1 - ox else ox
                    out[dstRow + ox] = src[sy * srcW + sx]
                }
            }
        }
    }

    val ySize = srcW * srcH
    val srcCW = srcW / 2
    val srcCH = srcH / 2
    val dstCW = dstW / 2
    val dstCH = dstH / 2
    val dstChroma = dstW * dstH
    fun srcU(cx: Int, cy: Int): Int = src[ySize + cy * srcW + cx * 2 + 1].toInt() and 0xFF
    fun srcV(cx: Int, cy: Int): Int = src[ySize + cy * srcW + cx * 2].toInt() and 0xFF
    when (rot) {
        0 -> for (oy in 0 until dstCH) for (ox in 0 until dstCW) {
            val sx = if (mirror) srcCW - 1 - ox else ox
            val o = dstChroma + (oy * dstCW + ox) * 2
            out[o] = srcV(sx, oy).toByte()
            out[o + 1] = srcU(sx, oy).toByte()
        }
        90 -> for (oy in 0 until dstCH) for (ox in 0 until dstCW) {
            val sx = oy // sensor x
            val sy = if (mirror) ox else srcCH - 1 - ox
            val o = dstChroma + (oy * dstCW + ox) * 2
            out[o] = srcV(sx, sy).toByte()
            out[o + 1] = srcU(sx, sy).toByte()
        }
        180 -> for (oy in 0 until dstCH) for (ox in 0 until dstCW) {
            val sx = if (mirror) ox else srcCW - 1 - ox
            val sy = srcCH - 1 - oy
            val o = dstChroma + (oy * dstCW + ox) * 2
            out[o] = srcV(sx, sy).toByte()
            out[o + 1] = srcU(sx, sy).toByte()
        }
        else -> for (oy in 0 until dstCH) for (ox in 0 until dstCW) {
            val sx = srcCW - 1 - oy
            val sy = if (mirror) srcCH - 1 - ox else ox
            val o = dstChroma + (oy * dstCW + ox) * 2
            out[o] = srcV(sx, sy).toByte()
            out[o + 1] = srcU(sx, sy).toByte()
        }
    }
}

private fun copyAreaNv21(
    src: ByteArray,
    srcW: Int,
    srcH: Int,
    uprightW: Int,
    uprightH: Int,
    rot: Int,
    mirror: Boolean,
    dstW: Int,
    dstH: Int,
    scale: Float,
    out: ByteArray,
) {
    val invScale = 1f / scale
    val halfW = dstW / 2f
    val halfH = dstH / 2f
    val upHalfW = uprightW / 2f
    val upHalfH = uprightH / 2f
    val ySize = srcW * srcH
    val srcCW = srcW / 2
    val srcCH = srcH / 2
    val dstCW = dstW / 2
    val dstCH = dstH / 2
    val dstChroma = dstW * dstH

    // Reusable box in sensor continuous coordinates.
    var sx0 = 0f
    var sx1 = 0f
    var sy0 = 0f
    var sy1 = 0f

    fun sensorBox(ox: Int, oy: Int, spanW: Int = 1, spanH: Int = 1, half: Boolean = false) {
        val ux0 = ((ox - halfW) * invScale + upHalfW).coerceIn(0f, uprightW.toFloat())
        val ux1 = ((ox + spanW - halfW) * invScale + upHalfW).coerceIn(0f, uprightW.toFloat())
        val uy0 = ((oy - halfH) * invScale + upHalfH).coerceIn(0f, uprightH.toFloat())
        val uy1 = ((oy + spanH - halfH) * invScale + upHalfH).coerceIn(0f, uprightH.toFloat())
        val mx0 = if (mirror) uprightW - ux1 else ux0
        val mx1 = if (mirror) uprightW - ux0 else ux1
        when (rot) {
            90 -> {
                sx0 = uy0; sx1 = uy1
                sy0 = srcH - mx1; sy1 = srcH - mx0
            }
            180 -> {
                sx0 = srcW - mx1; sx1 = srcW - mx0
                sy0 = srcH - uy1; sy1 = srcH - uy0
            }
            270 -> {
                sx0 = srcW - uy1; sx1 = srcW - uy0
                sy0 = mx0; sy1 = mx1
            }
            else -> {
                sx0 = mx0; sx1 = mx1
                sy0 = uy0; sy1 = uy1
            }
        }
        if (half) {
            sx0 /= 2f; sx1 /= 2f; sy0 /= 2f; sy1 /= 2f
        }
    }

    // Luma: weighted area average over each output pixel's source footprint.
    for (oy in 0 until dstH) {
        val dstRow = oy * dstW
        for (ox in 0 until dstW) {
            sensorBox(ox, oy)
            val x0 = floor(sx0).toInt().coerceIn(0, srcW - 1)
            val x1 = (ceil(sx1).toInt() - 1).coerceIn(0, srcW - 1)
            val y0 = floor(sy0).toInt().coerceIn(0, srcH - 1)
            val y1 = (ceil(sy1).toInt() - 1).coerceIn(0, srcH - 1)
            var sum = 0f
            var wsum = 0f
            for (y in y0..y1) {
                val wy = min(y + 1f, sy1) - max(y.toFloat(), sy0)
                if (wy <= 0f) continue
                val row = y * srcW
                for (x in x0..x1) {
                    val wx = min(x + 1f, sx1) - max(x.toFloat(), sx0)
                    if (wx <= 0f) continue
                    val w = wx * wy
                    sum += (src[row + x].toInt() and 0xFF) * w
                    wsum += w
                }
            }
            val value = if (wsum > 0f) (sum / wsum).toInt() else {
                val cx = ((sx0 + sx1) * 0.5f).toInt().coerceIn(0, srcW - 1)
                val cy = ((sy0 + sy1) * 0.5f).toInt().coerceIn(0, srcH - 1)
                src[cy * srcW + cx].toInt() and 0xFF
            }
            out[dstRow + ox] = value.coerceIn(0, 255).toByte()
        }
    }

    // Chroma: same weighted area in the half-resolution chroma grid.
    for (oy in 0 until dstCH) {
        for (ox in 0 until dstCW) {
            // A chroma cell spans two output luma pixels in each direction; map
            // that whole footprint (not just its first pixel) so rotations and
            // mirrors that reverse an axis still extend the right source edge.
            sensorBox(ox * 2, oy * 2, spanW = 2, spanH = 2, half = true)
            val bx0 = sx0
            val bx1 = sx1
            val by0 = sy0
            val by1 = sy1
            val cx0 = floor(bx0).toInt().coerceIn(0, srcCW - 1)
            val cx1 = (ceil(bx1).toInt() - 1).coerceIn(0, srcCW - 1)
            val cy0 = floor(by0).toInt().coerceIn(0, srcCH - 1)
            val cy1 = (ceil(by1).toInt() - 1).coerceIn(0, srcCH - 1)
            var sumV = 0f
            var sumU = 0f
            var wsum = 0f
            for (y in cy0..cy1) {
                val wy = min(y + 1f, by1) - max(y.toFloat(), by0)
                if (wy <= 0f) continue
                for (x in cx0..cx1) {
                    val wx = min(x + 1f, bx1) - max(x.toFloat(), bx0)
                    if (wx <= 0f) continue
                    val w = wx * wy
                    val i = ySize + y * srcW + x * 2
                    sumV += (src[i].toInt() and 0xFF) * w
                    sumU += (src[i + 1].toInt() and 0xFF) * w
                    wsum += w
                }
            }
            val v: Int
            val u: Int
            if (wsum > 0f) {
                v = (sumV / wsum).toInt().coerceIn(0, 255)
                u = (sumU / wsum).toInt().coerceIn(0, 255)
            } else {
                val cx = ((bx0 + bx1) * 0.5f).toInt().coerceIn(0, srcCW - 1)
                val cy = ((by0 + by1) * 0.5f).toInt().coerceIn(0, srcCH - 1)
                val i = ySize + cy * srcW + cx * 2
                v = src[i].toInt() and 0xFF
                u = src[i + 1].toInt() and 0xFF
            }
            val o = dstChroma + (oy * dstCW + ox) * 2
            out[o] = v.toByte()
            out[o + 1] = u.toByte()
        }
    }
}
