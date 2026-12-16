package com.blatant.latent.core.qr

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Reads a QR code out of a greyscale picture (camera Y plane or a decoded
 * photo). Finds the three finder patterns, the bottom-right alignment pattern
 * when the version has one, samples the grid through a perspective transform,
 * then error-corrects and parses the payload. Any rotation works; mirrored
 * symbols (front camera, screenshots of mirrored previews) are tried too.
 */
object QrDecoder {

    /** [lum] is one byte per pixel, row-major, no padding. */
    fun decode(lum: ByteArray, width: Int, height: Int): String? {
        require(lum.size >= width * height)
        if (width < 21 || height < 21) return null
        val gray = IntArray(width * height) { lum[it].toInt() and 0xFF }
        return decodeGray(gray, width, height)
    }

    /** [argb] pixels as Android's Bitmap.getPixels hands them back. */
    fun decodeArgb(argb: IntArray, width: Int, height: Int): String? {
        if (width < 21 || height < 21) return null
        val gray = IntArray(width * height) { i ->
            val p = argb[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val a = (p ushr 24) and 0xFF
            // Transparent PNGs: treat clear as white paper.
            val y = (r * 299 + g * 587 + b * 114) / 1000
            (y * a + 255 * (255 - a)) / 255
        }
        return decodeGray(gray, width, height)
    }

    private fun decodeGray(gray: IntArray, width: Int, height: Int): String? {
        for (img in listOf(adaptive(gray, width, height), global(gray, width, height))) {
            decodeBinary(img)?.let { return it }
            // Light-on-dark codes (dark-mode screenshots).
            decodeBinary(img.inverted())?.let { return it }
        }
        return null
    }

    // ------------------------------------------------------------ binarizing

    internal class BitImage(val width: Int, val height: Int, val dark: BooleanArray) {
        fun get(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height && dark[y * width + x]
        fun inverted() = BitImage(width, height, BooleanArray(dark.size) { !dark[it] })
    }

    /** Local mean threshold over a window ~1/8 of the frame; handles uneven light. */
    private fun adaptive(gray: IntArray, w: Int, h: Int): BitImage {
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0L
            for (x in 0 until w) {
                rowSum += gray[y * w + x]
                integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + rowSum
            }
        }
        val r = max(8, max(w, h) / 16)
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - r)
            val y1 = min(h, y + r + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - r)
                val x1 = min(w, x + r + 1)
                val sum = integral[y1 * (w + 1) + x1] - integral[y0 * (w + 1) + x1] -
                    integral[y1 * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
                val mean = sum.toDouble() / ((x1 - x0) * (y1 - y0))
                out[y * w + x] = gray[y * w + x] < mean - max(4.0, mean * 0.05)
            }
        }
        return BitImage(w, h, out)
    }

    /** Otsu's threshold over the whole frame; best for clean screenshots. */
    private fun global(gray: IntArray, w: Int, h: Int): BitImage {
        val hist = IntArray(256)
        for (v in gray) hist[v]++
        val total = gray.size.toDouble()
        var sumAll = 0.0
        for (i in 0 until 256) sumAll += i * hist[i].toDouble()
        var sumB = 0.0
        var wB = 0.0
        var best = 0.0
        var threshold = 128
        for (t in 0 until 256) {
            wB += hist[t]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += t * hist[t].toDouble()
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) {
                best = between
                threshold = t
            }
        }
        return BitImage(w, h, BooleanArray(gray.size) { gray[it] <= threshold })
    }

    // -------------------------------------------------------- finder patterns

    internal class Finder(var x: Float, var y: Float, var module: Float, var count: Int = 1)

    private fun ratioOk(c: IntArray): Boolean {
        var total = 0
        for (v in c) {
            if (v == 0) return false
            total += v
        }
        if (total < 7) return false
        val ms = total / 7f
        val tol = ms * 0.6f
        return abs(ms - c[0]) < tol && abs(ms - c[1]) < tol && abs(3 * ms - c[2]) < 3 * tol &&
            abs(ms - c[3]) < tol && abs(ms - c[4]) < tol
    }

    /**
     * Walks through (cx, cy) along (dx, dy) and checks for 1:1:3:1:1.
     * Returns the pattern's centre on that axis (absolute) and its total length.
     */
    private fun crossCheck(img: BitImage, cx: Float, cy: Float, dx: Int, dy: Int, expected: Int): Pair<Float, Int>? {
        val ix = floor(cx).toInt()
        val iy = floor(cy).toInt()
        fun inside(t: Int) = (ix + t * dx) in 0 until img.width && (iy + t * dy) in 0 until img.height
        fun dark(t: Int) = img.get(ix + t * dx, iy + t * dy)
        if (!inside(0) || !dark(0)) return null
        val c = IntArray(5)
        val limit = expected * 2
        var i = 0
        while (inside(-i) && dark(-i)) { c[2]++; i++ }
        if (!inside(-i)) return null
        while (inside(-i) && !dark(-i) && c[1] <= limit) { c[1]++; i++ }
        if (!inside(-i) || c[1] > limit) return null
        while (inside(-i) && dark(-i) && c[0] <= limit) { c[0]++; i++ }
        if (c[0] > limit) return null
        var j = 1
        while (inside(j) && dark(j)) { c[2]++; j++ }
        if (!inside(j)) return null
        while (inside(j) && !dark(j) && c[3] <= limit) { c[3]++; j++ }
        if (!inside(j) || c[3] > limit) return null
        while (inside(j) && dark(j) && c[4] <= limit) { c[4]++; j++ }
        if (c[4] > limit) return null
        val total = c.sum()
        if (5 * abs(total - expected) >= 3 * expected) return null
        if (!ratioOk(c)) return null
        val rel = (j - c[4] - c[3]) - c[2] / 2f
        val base = if (dx != 0) ix else iy
        return (base + rel) to total
    }

    internal fun findFinders(img: BitImage): List<Finder> {
        val found = ArrayList<Finder>()
        val c = IntArray(5)

        fun consider(y: Int, end: Int) {
            if (!ratioOk(c)) return
            val total = c.sum()
            val cx = end - c[4] - c[3] - c[2] / 2f
            val (cy, vTotal) = crossCheck(img, cx, y + 0.5f, 0, 1, total) ?: return
            val (cx2, hTotal) = crossCheck(img, cx, cy, 1, 0, total) ?: return
            val (cy2, vTotal2) = crossCheck(img, cx2, cy, 0, 1, vTotal) ?: (cy to vTotal)
            val ms = (hTotal + vTotal2) / 14f
            val near = found.firstOrNull { f ->
                abs(f.x - cx2) <= max(ms, f.module) * 1.5f && abs(f.y - cy2) <= max(ms, f.module) * 1.5f &&
                    abs(f.module - ms) <= max(1f, f.module * 0.5f)
            }
            if (near == null) {
                found += Finder(cx2, cy2, ms)
            } else {
                val n = near.count
                near.x = (near.x * n + cx2) / (n + 1)
                near.y = (near.y * n + cy2) / (n + 1)
                near.module = (near.module * n + ms) / (n + 1)
                near.count = n + 1
            }
        }

        for (y in 0 until img.height) {
            c.fill(0)
            var state = 0
            for (x in 0 until img.width) {
                val d = img.dark[y * img.width + x]
                if (d) {
                    if (state and 1 == 1) state++
                    c[state]++
                } else {
                    if (state and 1 == 0) {
                        if (state == 4) {
                            consider(y, x)
                            c[0] = c[2]; c[1] = c[3]; c[2] = c[4]; c[3] = 1; c[4] = 0
                            state = 3
                        } else {
                            if (state == 0 && c[0] == 0) continue
                            state++
                            c[state]++
                        }
                    } else {
                        c[state]++
                    }
                }
            }
            if (state == 4) consider(y, img.width)
        }
        return found
    }

    private class Triple(val tl: Finder, val tr: Finder, val bl: Finder, val score: Float)

    private fun dist(a: Finder, b: Finder) = hypot(a.x - b.x, a.y - b.y)

    /** Plausible (top-left, top-right, bottom-left) sets, best first. */
    private fun triples(finders: List<Finder>): List<Triple> {
        val pool = finders.sortedByDescending { it.count }.take(14)
        val out = ArrayList<Triple>()
        for (i in pool.indices) for (j in i + 1 until pool.size) for (k in j + 1 until pool.size) {
            val p = listOf(pool[i], pool[j], pool[k])
            val ms = p.map { it.module }
            if (ms.max() / ms.min() > 1.6f) continue
            // The corner (top-left) is opposite the longest side.
            val d01 = dist(p[0], p[1]); val d02 = dist(p[0], p[2]); val d12 = dist(p[1], p[2])
            val (corner, a, c) = when {
                d12 >= d01 && d12 >= d02 -> Triple3(p[0], p[1], p[2])
                d02 >= d01 && d02 >= d12 -> Triple3(p[1], p[0], p[2])
                else -> Triple3(p[2], p[0], p[1])
            }
            // a = bottom-left, c = top-right when the turn is clockwise in image space.
            val cross = (c.x - corner.x) * (a.y - corner.y) - (c.y - corner.y) * (a.x - corner.x)
            val (bl, tr) = if (cross < 0) c to a else a to c
            val s1 = dist(corner, tr)
            val s2 = dist(corner, bl)
            val hyp = dist(tr, bl)
            val mean = (ms[0] + ms[1] + ms[2]) / 3f
            if (min(s1, s2) < mean * 12f) continue // finders of a 21-module code sit 14 modules apart
            val sideRatio = max(s1, s2) / min(s1, s2)
            if (sideRatio > 1.7f) continue
            val pyth = sqrt(s1 * s1 + s2 * s2)
            val angleErr = abs(hyp - pyth) / pyth
            if (angleErr > 0.3f) continue
            val sizeErr = (ms.max() - ms.min()) / mean
            val support = min(p.minOf { it.count }, 6) / 6f
            out += Triple(corner, tr, bl, (sideRatio - 1f) + angleErr * 2f + sizeErr - support * 0.5f)
        }
        return out.sortedBy { it.score }.take(6)
    }

    private data class Triple3(val first: Finder, val second: Finder, val third: Finder)

    // ---------------------------------------------------------------- sampling

    private fun decodeBinary(img: BitImage): String? {
        val finders = findFinders(img)
        if (finders.size < 3) return null
        for (t in triples(finders)) {
            val ms = (t.tl.module + t.tr.module + t.bl.module) / 3f
            val modulesAcross = (dist(t.tl, t.tr) + dist(t.tl, t.bl)) / 2f / ms
            val guess = ((modulesAcross + 7f - 17f) / 4f).roundToInt()
            for (v in listOf(guess, guess - 1, guess + 1)) {
                if (v !in 1..40) continue
                val matrix = sample(img, t, v) ?: continue
                QrMatrixDecoder.decode(matrix)?.let { return it }
            }
        }
        return null
    }

    private fun sample(img: BitImage, t: Triple, version: Int): Array<BooleanArray>? {
        val dim = version * 4 + 17
        val span = (dim - 7).toFloat()
        val ux = (t.tr.x - t.tl.x) / span; val uy = (t.tr.y - t.tl.y) / span
        val vx = (t.bl.x - t.tl.x) / span; val vy = (t.bl.y - t.tl.y) / span

        val src: DoubleArray
        val dst: DoubleArray
        if (version == 1) {
            src = doubleArrayOf(3.5, 3.5, dim - 3.5, 3.5, 3.5, dim - 3.5, dim - 3.5, dim - 3.5)
            dst = doubleArrayOf(
                t.tl.x.toDouble(), t.tl.y.toDouble(), t.tr.x.toDouble(), t.tr.y.toDouble(),
                t.bl.x.toDouble(), t.bl.y.toDouble(),
                (t.tr.x + t.bl.x - t.tl.x).toDouble(), (t.tr.y + t.bl.y - t.tl.y).toDouble(),
            )
        } else {
            // Affine estimate of the alignment centre, then search around it.
            val k = span - 3f
            val ex = t.tl.x + k * (ux + vx)
            val ey = t.tl.y + k * (uy + vy)
            val (ax, ay) = findAlignment(img, ex, ey, ux, uy, vx, vy) ?: (ex to ey)
            src = doubleArrayOf(3.5, 3.5, dim - 3.5, 3.5, 3.5, dim - 3.5, dim - 6.5, dim - 6.5)
            dst = doubleArrayOf(
                t.tl.x.toDouble(), t.tl.y.toDouble(), t.tr.x.toDouble(), t.tr.y.toDouble(),
                t.bl.x.toDouble(), t.bl.y.toDouble(), ax.toDouble(), ay.toDouble(),
            )
        }
        val h = Homography.fit(src, dst) ?: return null
        val out = Array(dim) { BooleanArray(dim) }
        var outside = 0
        for (y in 0 until dim) for (x in 0 until dim) {
            val (px, py) = h.map(x + 0.5, y + 0.5)
            val ix = floor(px).toInt()
            val iy = floor(py).toInt()
            if (ix !in 0 until img.width || iy !in 0 until img.height) {
                outside++
                if (outside > dim) return null
                continue
            }
            out[y][x] = img.dark[iy * img.width + ix]
        }
        return out
    }

    /** Best match of the 5x5 alignment pattern near (ex, ey), in the code's own axes. */
    private fun findAlignment(img: BitImage, ex: Float, ey: Float, ux: Float, uy: Float, vx: Float, vy: Float): Pair<Float, Float>? {
        val ms = (hypot(ux, uy) + hypot(vx, vy)) / 2f
        val radius = max(3, (ms * 4f).roundToInt())
        var best = -1
        var sx = 0f; var sy = 0f; var n = 0
        for (oy in -radius..radius) for (ox in -radius..radius) {
            val cx = ex + ox
            val cy = ey + oy
            var score = 0
            for (dy in -2..2) for (dx in -2..2) {
                val want = max(abs(dx), abs(dy)) != 1
                val px = floor(cx + dx * ux + dy * vx).toInt()
                val py = floor(cy + dx * uy + dy * vy).toInt()
                if (img.get(px, py) == want) score++
            }
            if (score > best) {
                best = score; sx = cx; sy = cy; n = 1
            } else if (score == best) {
                sx += cx; sy += cy; n++
            }
        }
        if (best < 22) return null
        return sx / n to sy / n
    }

    /** Planar homography from four point pairs. */
    private class Homography(private val m: DoubleArray) {
        fun map(x: Double, y: Double): Pair<Double, Double> {
            val d = m[6] * x + m[7] * y + 1.0
            return (m[0] * x + m[1] * y + m[2]) / d to (m[3] * x + m[4] * y + m[5]) / d
        }

        companion object {
            fun fit(src: DoubleArray, dst: DoubleArray): Homography? {
                val a = Array(8) { DoubleArray(9) }
                for (i in 0 until 4) {
                    val x = src[2 * i]; val y = src[2 * i + 1]
                    val X = dst[2 * i]; val Y = dst[2 * i + 1]
                    a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * X, -y * X, X)
                    a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * Y, -y * Y, Y)
                }
                for (col in 0 until 8) {
                    var piv = col
                    for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
                    if (abs(a[piv][col]) < 1e-12) return null
                    val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
                    for (r in 0 until 8) {
                        if (r == col) continue
                        val f = a[r][col] / a[col][col]
                        if (f == 0.0) continue
                        for (k in col until 9) a[r][k] -= f * a[col][k]
                    }
                }
                return Homography(DoubleArray(8) { a[it][8] / a[it][it] })
            }
        }
    }
}

/** Module grid → text. Separate so it can be tested without a picture. */
internal object QrMatrixDecoder {

    fun decode(matrix: Array<BooleanArray>): String? =
        decodeOnce(matrix) ?: decodeOnce(Array(matrix.size) { y -> BooleanArray(matrix.size) { x -> matrix[x][y] } })

    private fun decodeOnce(m: Array<BooleanArray>): String? {
        val size = m.size
        if (size < 21 || (size - 17) % 4 != 0) return null
        val version = (size - 17) / 4
        val (ecl, mask) = readFormat(m) ?: return null

        val template = QrTemplate(version)
        val layout = QrTables.Layout(version, ecl)
        val positions = template.dataModules()
        val stream = IntArray(layout.rawCodewords)
        for (i in 0 until layout.rawCodewords * 8) {
            val (x, y) = positions[i]
            val bit = m[y][x] xor QrTables.mask(mask, x, y)
            if (bit) stream[i ushr 3] = stream[i ushr 3] or (1 shl (7 - (i and 7)))
        }
        val blocks = Array(layout.numBlocks) { IntArray(layout.blockLen(it)) }
        for ((i, bp) in layout.order.withIndex()) blocks[bp.first][bp.second] = stream[i]
        val data = ArrayList<Int>()
        for ((b, block) in blocks.withIndex()) {
            if (!ReedSolomon.correct(block, layout.eccLen)) return null
            for (i in 0 until layout.dataLen(b)) data += block[i]
        }
        return parse(data.toIntArray(), version)
    }

    private fun readFormat(m: Array<BooleanArray>): Pair<QrEcl, Int>? {
        val size = m.size
        var f1 = 0
        var f2 = 0
        for (i in 0 until 15) {
            val (x1, y1) = QrTemplate.formatCopy1(i)
            if (m[y1][x1]) f1 = f1 or (1 shl i)
            val (x2, y2) = QrTemplate.formatCopy2(i, size)
            if (m[y2][x2]) f2 = f2 or (1 shl i)
        }
        var best: Pair<QrEcl, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (ecl in QrEcl.entries) for (mask in 0 until 8) {
            val code = QrTables.formatBits(ecl, mask)
            val d = min(Integer.bitCount(code xor f1), Integer.bitCount(code xor f2))
            if (d < bestDist) {
                bestDist = d
                best = ecl to mask
            }
        }
        return if (bestDist <= 3) best else null
    }

    private class Bits(private val data: IntArray) {
        var pos = 0
        val remaining get() = data.size * 8 - pos
        fun read(n: Int): Int {
            var v = 0
            repeat(n) {
                val b = (data[pos ushr 3] ushr (7 - (pos and 7))) and 1
                v = (v shl 1) or b
                pos++
            }
            return v
        }
    }

    private const val ALNUM = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

    private fun parse(data: IntArray, version: Int): String? {
        val bits = Bits(data)
        val out = StringBuilder()
        val bytes = java.io.ByteArrayOutputStream()
        fun flush() {
            if (bytes.size() == 0) return
            val raw = bytes.toByteArray()
            out.append(decodeBytes(raw))
            bytes.reset()
        }
        while (bits.remaining >= 4) {
            val mode = bits.read(4)
            if (mode == 0) break
            when (mode) {
                QrTables.MODE_NUMERIC -> {
                    flush()
                    var count = bits.read(QrTables.charCountBits(mode, version))
                    while (count >= 3) {
                        if (bits.remaining < 10) return null
                        out.append(bits.read(10).toString().padStart(3, '0')); count -= 3
                    }
                    if (count == 2) out.append(bits.read(7).toString().padStart(2, '0'))
                    if (count == 1) out.append(bits.read(4).toString())
                }
                QrTables.MODE_ALPHANUMERIC -> {
                    flush()
                    var count = bits.read(QrTables.charCountBits(mode, version))
                    while (count >= 2) {
                        if (bits.remaining < 11) return null
                        val v = bits.read(11)
                        if (v / 45 >= 45) return null
                        out.append(ALNUM[v / 45]).append(ALNUM[v % 45]); count -= 2
                    }
                    if (count == 1) {
                        val v = bits.read(6)
                        if (v >= 45) return null
                        out.append(ALNUM[v])
                    }
                }
                QrTables.MODE_BYTE -> {
                    val count = bits.read(QrTables.charCountBits(mode, version))
                    if (bits.remaining < count * 8) return null
                    repeat(count) { bytes.write(bits.read(8)) }
                }
                QrTables.MODE_KANJI -> {
                    flush()
                    val count = bits.read(QrTables.charCountBits(mode, version))
                    if (bits.remaining < count * 13) return null
                    val sjis = java.io.ByteArrayOutputStream()
                    repeat(count) {
                        val v = bits.read(13)
                        var a = ((v / 0xC0) shl 8) or (v % 0xC0)
                        a += if (a < 0x1F00) 0x8140 else 0xC140
                        sjis.write(a ushr 8); sjis.write(a and 0xFF)
                    }
                    out.append(runCatching { String(sjis.toByteArray(), charset("Shift_JIS")) }.getOrDefault(""))
                }
                QrTables.MODE_ECI -> {
                    val first = bits.read(8)
                    when {
                        first and 0x80 == 0 -> Unit
                        first and 0xC0 == 0x80 -> bits.read(8)
                        first and 0xE0 == 0xC0 -> bits.read(16)
                        else -> return null
                    }
                }
                0x3 -> bits.read(16) // structured append header
                0x5 -> Unit // FNC1 first position
                0x9 -> bits.read(8) // FNC1 second position
                else -> return null
            }
        }
        flush()
        return out.toString()
    }

    private fun decodeBytes(raw: ByteArray): String {
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return runCatching { dec.decode(java.nio.ByteBuffer.wrap(raw)).toString() }
            .getOrElse { String(raw, Charsets.ISO_8859_1) }
    }
}
