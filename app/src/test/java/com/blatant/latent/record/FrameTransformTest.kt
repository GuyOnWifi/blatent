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
}
