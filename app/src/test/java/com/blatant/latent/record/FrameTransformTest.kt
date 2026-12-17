package com.blatant.latent.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTransformTest {

    private fun nv21(w: Int, h: Int, u: Int = 128, v: Int = 128, y: (Int, Int) -> Int): ByteArray {
        val out = ByteArray(w * h * 3 / 2)
        for (row in 0 until h) for (col in 0 until w) out[row * w + col] = y(col, row).coerceIn(0, 255).toByte()
        val ySize = w * h
        for (cy in 0 until h / 2) for (cx in 0 until w / 2) {
            val i = ySize + cy * w + cx * 2
            out[i] = v.toByte()
            out[i + 1] = u.toByte()
        }
        return out
    }

    private fun luma(frame: ByteArray, w: Int, x: Int, y: Int): Int = frame[y * w + x].toInt() and 0xFF
    private fun chromaU(frame: ByteArray, w: Int, h: Int, x: Int, y: Int): Int =
        frame[w * h + (y / 2) * w + (x / 2) * 2 + 1].toInt() and 0xFF

    @Test fun exactCopyRotatesAndMirrors() {
        val src = nv21(4, 2) { x, y -> y * 40 + x * 10 }
        // rot 90 upright dims: srcH x srcW = 2 x 4
        val out = ByteArray(2 * 4 * 3 / 2)
        transformNv21(src, 4, 2, rotation = 90, mirror = false, dstW = 2, dstH = 4, out = out)
        // output (ox, oy) -> sensor (sx=oy, sy=srcH-1-ox=1-ox)
        for (oy in 0 until 4) for (ox in 0 until 2) {
            val expected = luma(src, 4, oy, 1 - ox)
            assertEquals(expected, luma(out, 2, ox, oy))
        }
    }

    @Test fun downscaleUsesAreaAverageNotNearest() {
        // Vertical stripes 0 / 200 every source column; 4x4 -> 2x2 footprint is 2x2,
        // so each output luma pixel must be the 100 average (nearest would be 0 or 200).
        val src = nv21(4, 4, u = 100, v = 150) { x, _ -> if (x % 2 == 0) 0 else 200 }
        val out = ByteArray(2 * 2 * 3 / 2)
        transformNv21(src, 4, 4, rotation = 0, mirror = false, dstW = 2, dstH = 2, out = out)
        for (y in 0 until 2) for (x in 0 until 2) {
            assertTrue("got ${luma(out, 2, x, y)}", luma(out, 2, x, y) in 99..101)
            assertTrue(chromaU(out, 2, 2, x, y) in 99..101)
        }
        // Chroma plane preserves mean V too.
        assertEquals(150.0, (out[4].toInt() and 0xFF).toDouble(), 2.0)
    }

    @Test fun uniformFrameSurvivesDownscaleAndMirror() {
        val src = nv21(16, 8, u = 140, v = 90) { _, _ -> 123 }
        val out = ByteArray(8 * 4 * 3 / 2)
        transformNv21(src, 16, 8, rotation = 180, mirror = true, dstW = 8, dstH = 4, out = out)
        for (i in 0 until 8 * 4) assertEquals(123, out[i].toInt() and 0xFF)
        assertEquals(140, out[8 * 4 + 1].toInt() and 0xFF)
        assertEquals(90, out[8 * 4].toInt() and 0xFF)
    }

    @Test fun downscaleChromaAndLumaMatchReferenceForEveryRotationAndMirror() {
        val sw = 16
        val sh = 16
        val dw = 8
        val dh = 8
        val src = ByteArray(sw * sh * 3 / 2)
        for (y in 0 until sh) for (x in 0 until sw) {
            src[y * sw + x] = (20 + (x * 7 + y * 13) % 200).toByte()
        }
        val ySize = sw * sh
        val cw = sw / 2
        val ch = sh / 2
        for (cy in 0 until ch) for (cx in 0 until cw) {
            val i = ySize + cy * sw + cx * 2
            src[i] = (40 + cx * 17 + cy * 5).toByte() // V
            src[i + 1] = (30 + cy * 19 + cx * 3).toByte() // U
        }

        fun sensorBox(
            x0: Int, x1: Int, y0: Int, y1: Int,
            rot: Int, mirror: Boolean,
        ): IntArray {
            val upW = if (rot == 90 || rot == 270) sh else sw
            val mx0 = if (mirror) upW - x1 else x0
            val mx1 = if (mirror) upW - x0 else x1
            return when (rot) {
                90 -> intArrayOf(y0, y1, sh - mx1, sh - mx0)
                180 -> intArrayOf(sw - mx1, sw - mx0, sh - y1, sh - y0)
                270 -> intArrayOf(sw - y1, sw - y0, mx0, mx1)
                else -> intArrayOf(mx0, mx1, y0, y1)
            }
        }

        for (rot in intArrayOf(0, 90, 180, 270)) {
            for (mirror in booleanArrayOf(false, true)) {
                val out = ByteArray(dw * dh * 3 / 2)
                transformNv21(src, sw, sh, rot, mirror, dw, dh, out)

                // Reference: 16 -> 8 is an exact 2x box, so each output luma
                // pixel covers 2x2 source pixels and each output chroma cell
                // covers 2x2 source chroma cells, in upright coordinates.
                for (oy in 0 until dh) for (ox in 0 until dw) {
                    val b = sensorBox(ox * 2, ox * 2 + 2, oy * 2, oy * 2 + 2, rot, mirror)
                    var sum = 0
                    var n = 0
                    for (y in b[2] until b[3]) for (x in b[0] until b[1]) {
                        sum += src[y * sw + x].toInt() and 0xFF
                        n++
                    }
                    val expected = (sum + n / 2) / n
                    assertEquals("Y rot=$rot mirror=$mirror at ($ox,$oy)", expected, luma(out, dw, ox, oy))
                }
                val dstCW = dw / 2
                val dstCH = dh / 2
                for (oy in 0 until dstCH) for (ox in 0 until dstCW) {
                    val b = sensorBox(ox * 4, ox * 4 + 4, oy * 4, oy * 4 + 4, rot, mirror)
                    val cx0 = b[0] / 2
                    val cx1 = b[1] / 2
                    val cy0 = b[2] / 2
                    val cy1 = b[3] / 2
                    var vSum = 0
                    var uSum = 0
                    var n = 0
                    for (cy in cy0 until cy1) for (cx in cx0 until cx1) {
                        val i = ySize + cy * sw + cx * 2
                        vSum += src[i].toInt() and 0xFF
                        uSum += src[i + 1].toInt() and 0xFF
                        n++
                    }
                    val o = dw * dh + (oy * dstCW + ox) * 2
                    val expV = (vSum + n / 2) / n
                    val expU = (uSum + n / 2) / n
                    assertEquals("V rot=$rot mirror=$mirror at ($ox,$oy)", expV, out[o].toInt() and 0xFF)
                    assertEquals("U rot=$rot mirror=$mirror at ($ox,$oy)", expU, out[o + 1].toInt() and 0xFF)
                }
            }
        }
    }
}
