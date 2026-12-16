package com.blatant.latent.core.qr

/**
 * The parts of ISO/IEC 18004 (QR Code) that the encoder and decoder share:
 * error-correction tables, GF(256) arithmetic, Reed-Solomon, masks, and the
 * layout of function patterns for a version.
 *
 * Hand-written because no barcode library (ZXing, ML Kit) is available to the
 * build; the invite QR only needs byte mode, but the decoder reads any mode.
 */
enum class QrEcl(val formatBits: Int) {
    L(1), M(0), Q(3), H(2);

    companion object {
        fun fromFormatBits(bits: Int): QrEcl = entries.first { it.formatBits == bits }
    }
}

internal object QrTables {

    private val ECC_CODEWORDS_PER_BLOCK = arrayOf(
        intArrayOf(-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28),
        intArrayOf(-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
    )

    private val NUM_ERROR_CORRECTION_BLOCKS = arrayOf(
        intArrayOf(-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25),
        intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49),
        intArrayOf(-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68),
        intArrayOf(-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81),
    )

    fun eccPerBlock(ver: Int, ecl: QrEcl) = ECC_CODEWORDS_PER_BLOCK[ecl.ordinal][ver]
    fun numBlocks(ver: Int, ecl: QrEcl) = NUM_ERROR_CORRECTION_BLOCKS[ecl.ordinal][ver]

    /** Modules left for data and ECC once every function pattern is drawn (remainder bits included). */
    fun numRawDataModules(ver: Int): Int {
        var result = (16 * ver + 128) * ver + 64
        if (ver >= 2) {
            val numAlign = ver / 7 + 2
            result -= (25 * numAlign - 10) * numAlign - 55
            if (ver >= 7) result -= 36
        }
        return result
    }

    fun numDataCodewords(ver: Int, ecl: QrEcl): Int =
        numRawDataModules(ver) / 8 - eccPerBlock(ver, ecl) * numBlocks(ver, ecl)

    fun alignmentPositions(ver: Int): IntArray {
        if (ver == 1) return IntArray(0)
        val numAlign = ver / 7 + 2
        val size = ver * 4 + 17
        val step = (ver * 8 + numAlign * 3 + 5) / (numAlign * 4 - 4) * 2
        val result = IntArray(numAlign)
        result[0] = 6
        var pos = size - 7
        for (i in numAlign - 1 downTo 1) {
            result[i] = pos
            pos -= step
        }
        return result
    }

    /** The 15-bit format word (with BCH and mask) for an ECC level and mask. */
    fun formatBits(ecl: QrEcl, mask: Int): Int {
        val data = (ecl.formatBits shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        return ((data shl 10) or rem) xor 0x5412
    }

    fun versionBits(ver: Int): Int {
        var rem = ver
        repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
        return (ver shl 12) or rem
    }

    fun charCountBits(mode: Int, ver: Int): Int {
        val idx = when {
            ver <= 9 -> 0
            ver <= 26 -> 1
            else -> 2
        }
        return when (mode) {
            MODE_NUMERIC -> intArrayOf(10, 12, 14)[idx]
            MODE_ALPHANUMERIC -> intArrayOf(9, 11, 13)[idx]
            MODE_BYTE -> intArrayOf(8, 16, 16)[idx]
            MODE_KANJI -> intArrayOf(8, 10, 12)[idx]
            else -> 0
        }
    }

    const val MODE_NUMERIC = 0x1
    const val MODE_ALPHANUMERIC = 0x2
    const val MODE_BYTE = 0x4
    const val MODE_ECI = 0x7
    const val MODE_KANJI = 0x8

    fun mask(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (x / 3 + y / 2) % 2 == 0
        5 -> x * y % 2 + x * y % 3 == 0
        6 -> (x * y % 2 + x * y % 3) % 2 == 0
        7 -> ((x + y) % 2 + x * y % 3) % 2 == 0
        else -> throw IllegalArgumentException("mask $mask")
    }

    /**
     * Where each interleaved codeword belongs: for transmitted index i,
     * `blockOf[i]` and `posOf[i]` (position inside that block, data then ECC).
     */
    class Layout(val ver: Int, val ecl: QrEcl) {
        val numBlocks = numBlocks(ver, ecl)
        val eccLen = eccPerBlock(ver, ecl)
        val rawCodewords = numRawDataModules(ver) / 8
        val numShortBlocks = numBlocks - rawCodewords % numBlocks
        val shortBlockLen = rawCodewords / numBlocks

        /** Data codewords in block [b]. */
        fun dataLen(b: Int) = shortBlockLen - eccLen + if (b < numShortBlocks) 0 else 1

        /** Total length (data + ECC) of block [b]. */
        fun blockLen(b: Int) = dataLen(b) + eccLen

        /**
         * Transmission order as (block, position) pairs. Every block is padded to
         * shortBlockLen + 1 with a placeholder in short blocks right after their
         * data, which is skipped; real positions shift down by one after it.
         */
        val order: List<Pair<Int, Int>> = buildList {
            val gap = shortBlockLen - eccLen
            for (i in 0..shortBlockLen) {
                for (j in 0 until numBlocks) {
                    val short = j < numShortBlocks
                    if (short && i == gap) continue
                    add(j to if (short && i > gap) i - 1 else i)
                }
            }
        }
    }
}

/** GF(2^8) with the QR polynomial x^8 + x^4 + x^3 + x^2 + 1. */
internal object Gf256 {
    val exp = IntArray(512)
    val log = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            exp[i] = x
            log[x] = i
            x = x shl 1
            if (x >= 0x100) x = x xor 0x11D
        }
        for (i in 255 until 512) exp[i] = exp[i - 255]
    }

    fun mul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]
    fun div(a: Int, b: Int): Int {
        require(b != 0)
        return if (a == 0) 0 else exp[(log[a] + 255 - log[b]) % 255]
    }
    fun inv(a: Int): Int = div(1, a)
    fun pow2(e: Int): Int = exp[((e % 255) + 255) % 255]
}

internal object ReedSolomon {

    /** Generator with roots α^0 .. α^(degree-1), highest term implied (monic), as Nayuki/ISO do. */
    private fun divisor(degree: Int): IntArray {
        val result = IntArray(degree)
        result[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                result[j] = Gf256.mul(result[j], root)
                if (j + 1 < degree) result[j] = result[j] xor result[j + 1]
            }
            root = Gf256.mul(root, 0x02)
        }
        return result
    }

    fun ecc(data: IntArray, degree: Int): IntArray {
        val div = divisor(degree)
        val result = IntArray(degree)
        for (b in data) {
            val factor = b xor result[0]
            System.arraycopy(result, 1, result, 0, degree - 1)
            result[degree - 1] = 0
            for (i in 0 until degree) result[i] = result[i] xor Gf256.mul(div[i], factor)
        }
        return result
    }

    /**
     * Corrects [block] (data then [eccLen] ECC codewords) in place.
     * Returns false when there are more errors than the code can fix.
     */
    fun correct(block: IntArray, eccLen: Int): Boolean {
        val n = block.size
        // S_j = r(α^j), r's coefficient of x^(n-1-i) is block[i].
        val syn = IntArray(eccLen) { j ->
            var s = 0
            val a = Gf256.pow2(j)
            for (i in 0 until n) s = Gf256.mul(s, a) xor block[i]
            s
        }
        if (syn.all { it == 0 }) return true

        // Berlekamp-Massey: error locator Λ(x), Λ[0] = 1.
        var c = IntArray(eccLen + 1).also { it[0] = 1 }
        var b = IntArray(eccLen + 1).also { it[0] = 1 }
        var l = 0
        var m = 1
        var bb = 1
        for (k in 0 until eccLen) {
            var d = syn[k]
            for (i in 1..l) d = d xor Gf256.mul(c[i], syn[k - i])
            if (d == 0) {
                m++
                continue
            }
            val coef = Gf256.div(d, bb)
            val t = c.copyOf()
            for (i in 0..eccLen - m) c[i + m] = c[i + m] xor Gf256.mul(coef, b[i])
            if (2 * l <= k) {
                l = k + 1 - l
                b = t
                bb = d
                m = 1
            } else {
                m++
            }
        }
        if (l == 0 || 2 * l > eccLen) return false

        // Chien search: degree p is in error when Λ(α^-p) == 0.
        val positions = ArrayList<Int>()
        for (p in 0 until n) {
            val xinv = Gf256.pow2(-p)
            var v = 0
            for (i in l downTo 0) v = Gf256.mul(v, xinv) xor c[i]
            if (v == 0) positions += p
        }
        if (positions.size != l) return false

        // Magnitudes: solve S_j = Σ e_k · X_k^j (j < l) by Gaussian elimination.
        val mat = Array(l) { j -> IntArray(l + 1) { k -> if (k < l) Gf256.pow2(positions[k] * j) else syn[j] } }
        for (col in 0 until l) {
            val pivot = (col until l).firstOrNull { mat[it][col] != 0 } ?: return false
            val tmp = mat[col]; mat[col] = mat[pivot]; mat[pivot] = tmp
            val inv = Gf256.inv(mat[col][col])
            for (k in col..l) mat[col][k] = Gf256.mul(mat[col][k], inv)
            for (r in 0 until l) {
                if (r == col || mat[r][col] == 0) continue
                val f = mat[r][col]
                for (k in col..l) mat[r][k] = mat[r][k] xor Gf256.mul(f, mat[col][k])
            }
        }
        for (k in 0 until l) {
            val idx = n - 1 - positions[k]
            block[idx] = block[idx] xor mat[k][l]
        }
        // Verify: every syndrome must now vanish.
        for (j in 0 until eccLen) {
            var s = 0
            val a = Gf256.pow2(j)
            for (i in 0 until n) s = Gf256.mul(s, a) xor block[i]
            if (s != 0) return false
        }
        return true
    }
}

/** Which modules of a version are function patterns (never data). */
internal class QrTemplate(val version: Int) {
    val size = version * 4 + 17
    /** [y][x] */
    val isFunction = Array(size) { BooleanArray(size) }
    /** Light/dark of the fixed patterns (format/version areas left light, filled later). */
    val fixed = Array(size) { BooleanArray(size) }

    init {
        for (i in 0 until size) {
            set(6, i, i % 2 == 0)
            set(i, 6, i % 2 == 0)
        }
        finder(3, 3)
        finder(size - 4, 3)
        finder(3, size - 4)
        val align = QrTables.alignmentPositions(version)
        val n = align.size
        for (i in 0 until n) for (j in 0 until n) {
            if ((i == 0 && j == 0) || (i == 0 && j == n - 1) || (i == n - 1 && j == 0)) continue
            alignment(align[i], align[j])
        }
        // Format areas (reserved; content written by the encoder).
        for (i in 0..8) {
            reserve(8, i)
            reserve(i, 8)
        }
        for (i in 0 until 8) {
            reserve(size - 1 - i, 8)
            reserve(8, size - 1 - i)
        }
        set(8, size - 8, true)
        if (version >= 7) {
            for (i in 0 until 18) {
                reserve(size - 11 + i % 3, i / 3)
                reserve(i / 3, size - 11 + i % 3)
            }
        }
    }

    private fun set(x: Int, y: Int, dark: Boolean) {
        fixed[y][x] = dark
        isFunction[y][x] = true
    }

    private fun reserve(x: Int, y: Int) {
        if (!isFunction[y][x]) set(x, y, false)
    }

    private fun finder(cx: Int, cy: Int) {
        for (dy in -4..4) for (dx in -4..4) {
            val x = cx + dx
            val y = cy + dy
            if (x !in 0 until size || y !in 0 until size) continue
            val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
            set(x, y, dist != 2 && dist != 4)
        }
    }

    private fun alignment(cx: Int, cy: Int) {
        for (dy in -2..2) for (dx in -2..2) {
            set(cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        }
    }

    /** Data module coordinates (x, y) in placement order. */
    fun dataModules(): List<Pair<Int, Int>> = buildList {
        // Inside buildList `size` would be the list's; name the grid's explicitly.
        val size = this@QrTemplate.size
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunction[y][x]) add(x to y)
                }
            }
            right -= 2
        }
    }

    companion object {
        /** Format bit i lives at these (x, y) in copy 1 and copy 2. */
        fun formatCopy1(i: Int): Pair<Int, Int> = when {
            i < 6 -> 8 to i
            i == 6 -> 8 to 7
            i == 7 -> 8 to 8
            i == 8 -> 7 to 8
            else -> (14 - i) to 8
        }

        fun formatCopy2(i: Int, size: Int): Pair<Int, Int> =
            if (i < 8) (size - 1 - i) to 8 else 8 to (size - 15 + i)
    }
}
