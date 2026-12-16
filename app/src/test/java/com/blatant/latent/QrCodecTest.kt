package com.blatant.latent

import com.blatant.latent.core.qr.QrCode
import com.blatant.latent.core.qr.QrDecoder
import com.blatant.latent.core.qr.QrEcl
import com.blatant.latent.feature.friends.InviteLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

class QrCodecTest {

    private val link = "https://trylatent.co/i/3NTWUJ"

    /**
     * Renders [qr] into a greyscale frame through an inverse map, so tests can
     * scale, rotate and tilt it the way a camera would.
     */
    private fun render(
        qr: QrCode,
        w: Int = 400,
        h: Int = 400,
        modulePx: Double = 6.0,
        angleDeg: Double = 0.0,
        tilt: Double = 0.0,
        mirror: Boolean = false,
        invert: Boolean = false,
        hole: Double = 0.0,
        noise: Int = 0,
    ): ByteArray {
        val out = ByteArray(w * h)
        val a = Math.toRadians(angleDeg)
        val size = qr.size
        val rnd = Random(7)
        val holeLo = size * (0.5 - hole / 2)
        val holeHi = size * (0.5 + hole / 2)
        for (py in 0 until h) for (px in 0 until w) {
            // Frame → code space (centred), with a mild projective tilt.
            var x = (px - w / 2.0)
            var y = (py - h / 2.0)
            val d = 1.0 + tilt * y / h
            x /= d; y /= d
            val rx = x * cos(a) + y * sin(a)
            val ry = -x * sin(a) + y * cos(a)
            var mx = rx / modulePx + size / 2.0
            val my = ry / modulePx + size / 2.0
            if (mirror) mx = size - mx
            val ix = floor(mx).toInt()
            val iy = floor(my).toInt()
            val inHole = mx in holeLo..holeHi && my in holeLo..holeHi
            var dark = ix in 0 until size && iy in 0 until size && !inHole && qr.isDark(ix, iy)
            if (invert) dark = !dark
            var v = if (dark) 30 else 225
            if (noise > 0) v = (v + rnd.nextInt(-noise, noise + 1)).coerceIn(0, 255)
            out[py * w + px] = v.toByte()
        }
        return out
    }

    @Test fun `invite link round trips at H`() {
        val qr = QrCode.encode(link, QrEcl.H)
        assertEquals(4, qr.version)
        assertEquals(link, QrDecoder.decode(render(qr), 400, 400))
    }

    @Test fun `every level and a long payload round trip`() {
        for (ecl in QrEcl.entries) {
            for (text in listOf("hi", link, "x".repeat(150) + " ünïcødé ✓")) {
                val qr = QrCode.encode(text, ecl)
                val px = if (qr.size > 60) 4.0 else 6.0
                val dim = ((qr.size + 10) * px).toInt()
                assertEquals("$ecl ${qr.version}", text, QrDecoder.decode(render(qr, dim, dim, px), dim, dim))
            }
        }
    }

    @Test fun `version 7 and up carries version info and still reads`() {
        val text = "https://trylatent.co/" + "a".repeat(140)
        val qr = QrCode.encode(text, QrEcl.M)
        assert(qr.version >= 7) { "got v${qr.version}" }
        val dim = (qr.size + 12) * 5
        assertEquals(text, QrDecoder.decode(render(qr, dim, dim, 5.0), dim, dim))
    }

    @Test fun `rotated, tilted, odd scale and noisy frames read`() {
        val qr = QrCode.encode(link, QrEcl.H)
        for (angle in listOf(0.0, 17.0, 90.0, 180.0, 233.0)) {
            val img = render(qr, 480, 360, modulePx = 4.7, angleDeg = angle, tilt = 0.25, noise = 25)
            assertEquals("angle $angle", link, QrDecoder.decode(img, 480, 360))
        }
    }

    @Test fun `logo over the middle is corrected away`() {
        val qr = QrCode.encode(link, QrEcl.H)
        assertEquals(link, QrDecoder.decode(render(qr, hole = 0.24), 400, 400))
    }

    @Test fun `mirrored and inverted codes read`() {
        val qr = QrCode.encode(link, QrEcl.H)
        assertEquals(link, QrDecoder.decode(render(qr, mirror = true), 400, 400))
        assertEquals(link, QrDecoder.decode(render(qr, invert = true), 400, 400))
    }

    @Test fun `data capacities match the standard`() {
        val cases = listOf(
            Triple(1, QrEcl.L, 19), Triple(1, QrEcl.H, 9), Triple(5, QrEcl.Q, 62),
            Triple(10, QrEcl.M, 216), Triple(40, QrEcl.L, 2956), Triple(40, QrEcl.H, 1276),
        )
        for ((v, ecl, want) in cases) {
            assertEquals("v$v $ecl", want, com.blatant.latent.core.qr.QrTables.numDataCodewords(v, ecl))
        }
    }

    @Test fun `blank frame reads nothing`() {
        assertNull(QrDecoder.decode(ByteArray(300 * 300) { 200.toByte() }, 300, 300))
    }

    @Test fun `invite code is pulled out of a scanned link`() {
        assertEquals("3NTWUJ", InviteLinks.codeFrom("https://trylatent.co/i/3NTWUJ"))
        assertEquals("3NTWUJ", InviteLinks.codeFrom("trylatent.co/i/3ntwuj?ref=qr"))
        assertEquals("3NTWUJ", InviteLinks.codeFrom("https://www.trylatent.co/i/3NTWUJ/"))
        assertNull(InviteLinks.codeFrom("https://example.com/i/3NTWUJ"))
        assertNull(InviteLinks.codeFrom("hello"))
    }
}
