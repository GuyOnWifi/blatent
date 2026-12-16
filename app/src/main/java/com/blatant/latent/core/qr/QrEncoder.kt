package com.blatant.latent.core.qr

/** A finished QR symbol: `size` x `size` modules, `dark[y][x]`. */
class QrCode internal constructor(val version: Int, val ecl: QrEcl, val mask: Int, private val modules: Array<BooleanArray>) {
    val size: Int get() = modules.size

    fun isDark(x: Int, y: Int): Boolean = modules[y][x]

    companion object {
        /**
         * Encodes [text] (UTF-8, byte mode) at the smallest version that fits
         * [ecl]. The invite QR uses H so the "L." mark can sit over the middle.
         */
        fun encode(text: String, ecl: QrEcl = QrEcl.M): QrCode = encodeBytes(text.toByteArray(Charsets.UTF_8), ecl)

        fun encodeBytes(data: ByteArray, ecl: QrEcl): QrCode {
            val version = (1..40).firstOrNull { v ->
                4 + QrTables.charCountBits(QrTables.MODE_BYTE, v) + data.size * 8 <= QrTables.numDataCodewords(v, ecl) * 8 &&
                    data.size < (1 shl QrTables.charCountBits(QrTables.MODE_BYTE, v))
            } ?: throw IllegalArgumentException("Data too long for a QR code")

            val bits = BitWriter()
            bits.put(QrTables.MODE_BYTE, 4)
            bits.put(data.size, QrTables.charCountBits(QrTables.MODE_BYTE, version))
            for (b in data) bits.put(b.toInt() and 0xFF, 8)
            val capacity = QrTables.numDataCodewords(version, ecl) * 8
            bits.put(0, minOf(4, capacity - bits.size))
            bits.put(0, (8 - bits.size % 8) % 8)
            var pad = 0xEC
            while (bits.size < capacity) {
                bits.put(pad, 8)
                pad = pad xor 0xEC xor 0x11
            }
            val codewords = bits.toBytes()

            // Split into blocks, add ECC, interleave.
            val layout = QrTables.Layout(version, ecl)
            val blocks = Array(layout.numBlocks) { IntArray(layout.blockLen(it)) }
            var k = 0
            for (b in 0 until layout.numBlocks) {
                val dat = IntArray(layout.dataLen(b)) { codewords[k + it] }
                k += dat.size
                val ecc = ReedSolomon.ecc(dat, layout.eccLen)
                dat.copyInto(blocks[b])
                ecc.copyInto(blocks[b], dat.size)
            }
            val stream = layout.order.map { (b, p) -> blocks[b][p] }

            val template = QrTemplate(version)
            val positions = template.dataModules()
            val base = Array(template.size) { y -> template.fixed[y].copyOf() }
            for ((i, xy) in positions.withIndex()) {
                val (x, y) = xy
                base[y][x] = i < stream.size * 8 && (stream[i ushr 3] ushr (7 - (i and 7))) and 1 == 1
            }

            var best: Array<BooleanArray>? = null
            var bestMask = 0
            var bestPenalty = Int.MAX_VALUE
            for (mask in 0 until 8) {
                val m = Array(template.size) { y -> base[y].copyOf() }
                for ((x, y) in positions) if (QrTables.mask(mask, x, y)) m[y][x] = !m[y][x]
                drawFormat(m, ecl, mask)
                drawVersion(m, version)
                val p = penalty(m)
                if (p < bestPenalty) {
                    bestPenalty = p
                    best = m
                    bestMask = mask
                }
            }
            return QrCode(version, ecl, bestMask, best!!)
        }

        private fun drawFormat(m: Array<BooleanArray>, ecl: QrEcl, mask: Int) {
            val bits = QrTables.formatBits(ecl, mask)
            val size = m.size
            for (i in 0 until 15) {
                val bit = (bits ushr i) and 1 == 1
                val (x1, y1) = QrTemplate.formatCopy1(i)
                m[y1][x1] = bit
                val (x2, y2) = QrTemplate.formatCopy2(i, size)
                m[y2][x2] = bit
            }
            m[size - 8][8] = true
        }

        private fun drawVersion(m: Array<BooleanArray>, version: Int) {
            if (version < 7) return
            val bits = QrTables.versionBits(version)
            val size = m.size
            for (i in 0 until 18) {
                val bit = (bits ushr i) and 1 == 1
                val a = size - 11 + i % 3
                val b = i / 3
                m[b][a] = bit
                m[a][b] = bit
            }
        }

        /** The standard's mask penalty (N1 runs, N2 boxes, N3 finder look-alikes, N4 balance). */
        private fun penalty(m: Array<BooleanArray>): Int {
            val size = m.size
            var result = 0
            fun line(get: (Int) -> Boolean) {
                var run = 1
                for (i in 1 until size) {
                    if (get(i) == get(i - 1)) {
                        run++
                        if (run == 5) result += 3 else if (run > 5) result++
                    } else run = 1
                }
                // 1:1:3:1:1 with four light modules on either side.
                for (i in 0..size - 11) {
                    val a = get(i) && !get(i + 1) && get(i + 2) && get(i + 3) && get(i + 4) && !get(i + 5) && get(i + 6)
                    if (a && (i + 10 < size) && (7..10).all { !get(i + it) }) result += 40
                    val b = (0..3).all { !get(i + it) } && get(i + 4) && !get(i + 5) && get(i + 6) && get(i + 7) && get(i + 8) && !get(i + 9) && get(i + 10)
                    if (b) result += 40
                }
            }
            for (y in 0 until size) line { m[y][it] }
            for (x in 0 until size) line { m[it][x] }
            for (y in 0 until size - 1) for (x in 0 until size - 1) {
                val c = m[y][x]
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) result += 3
            }
            val dark = m.sumOf { row -> row.count { it } }
            val total = size * size
            val k = (kotlin.math.abs(dark * 20 - total * 10) + total - 1) / total - 1
            result += maxOf(0, k) * 10
            return result
        }
    }
}

private class BitWriter {
    private val bits = ArrayList<Boolean>()
    val size get() = bits.size

    fun put(value: Int, len: Int) {
        for (i in len - 1 downTo 0) bits += (value ushr i) and 1 == 1
    }

    fun toBytes(): IntArray = IntArray(bits.size / 8) { i ->
        var v = 0
        for (j in 0 until 8) v = (v shl 1) or if (bits[i * 8 + j]) 1 else 0
        v
    }
}
