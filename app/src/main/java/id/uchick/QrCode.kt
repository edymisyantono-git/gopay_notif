package id.uchick

/** Square grid of QR modules; `true` = dark. [get] takes column [x], row [y]. */
class BitMatrix(val size: Int) {
    private val bits = BooleanArray(size * size)

    operator fun get(x: Int, y: Int): Boolean = bits[y * size + x]

    operator fun set(x: Int, y: Int, dark: Boolean) {
        bits[y * size + x] = dark
    }

    fun copy(): BitMatrix = BitMatrix(size).also { System.arraycopy(bits, 0, it.bits, 0, bits.size) }

    /** Rows as text ("#" dark, "." light), handy in tests. */
    override fun toString(): String = (0 until size).joinToString("\n") { y ->
        (0 until size).joinToString("") { x -> if (get(x, y)) "#" else "." }
    }
}

/**
 * QR Code Model 2 encoder, no dependencies: byte mode, error correction level M, versions 1-20
 * (the smallest that fits is used), Reed-Solomon ECC, block interleaving, all 8 masks scored with
 * the standard penalty rules, format and version information. Follows ISO/IEC 18004.
 * Unit-tested in QrCodeTest (including PNG files decoded by OpenCV).
 */
object QrCode {
    const val MIN_VERSION = 1
    const val MAX_VERSION = 20

    /** Format-info bits for level M (ISO 18004 table: M = 00). */
    private const val EC_LEVEL_M_BITS = 0

    /**
     * Level M block structure per version 1..20:
     * EC codewords per block, blocks in group 1, data codewords per group-1 block, blocks in
     * group 2 (each holding one more data codeword).
     */
    private val M_BLOCKS = arrayOf(
        intArrayOf(10, 1, 16, 0), intArrayOf(16, 1, 28, 0), intArrayOf(26, 1, 44, 0), intArrayOf(18, 2, 32, 0),
        intArrayOf(24, 2, 43, 0), intArrayOf(16, 4, 27, 0), intArrayOf(18, 4, 31, 0), intArrayOf(22, 2, 38, 2),
        intArrayOf(22, 3, 36, 2), intArrayOf(26, 4, 43, 1), intArrayOf(30, 1, 50, 4), intArrayOf(22, 6, 36, 2),
        intArrayOf(22, 8, 37, 1), intArrayOf(24, 4, 40, 5), intArrayOf(24, 5, 41, 5), intArrayOf(28, 7, 45, 3),
        intArrayOf(28, 10, 46, 1), intArrayOf(26, 9, 43, 4), intArrayOf(26, 3, 44, 11), intArrayOf(26, 3, 41, 13),
    )

    fun size(version: Int): Int = version * 4 + 17

    /** Data codewords (after removing ECC) of a version at level M. */
    fun dataCodewords(version: Int): Int {
        val b = M_BLOCKS[version - 1]
        return b[1] * b[2] + b[3] * (b[2] + 1)
    }

    fun ecCodewordsPerBlock(version: Int): Int = M_BLOCKS[version - 1][0]

    fun blockCount(version: Int): Int = M_BLOCKS[version - 1].let { it[1] + it[3] }

    /** All codewords of a version (data + ECC), from the table. */
    fun totalCodewords(version: Int): Int = dataCodewords(version) + blockCount(version) * ecCodewordsPerBlock(version)

    /** Modules available for data and ECC bits (geometry only); /8 = total codewords. */
    fun rawDataModules(version: Int): Int {
        var result = (16 * version + 128) * version + 64
        if (version >= 2) {
            val numAlign = version / 7 + 2
            result -= (25 * numAlign - 10) * numAlign - 55
            if (version >= 7) result -= 36
        }
        return result
    }

    /** Bits of the byte-mode character count field. */
    fun charCountBits(version: Int): Int = if (version <= 9) 8 else 16

    /** Most bytes that fit in a version at level M (byte mode). */
    fun byteCapacity(version: Int): Int = (dataCodewords(version) * 8 - 4 - charCountBits(version)) / 8

    /** Smallest version 1..20 holding [byteCount] bytes, or null when too long. */
    fun versionFor(byteCount: Int): Int? = (MIN_VERSION..MAX_VERSION).firstOrNull { byteCapacity(it) >= byteCount }

    /** Centres of the alignment patterns along one axis. */
    fun alignmentPositions(version: Int): IntArray {
        if (version == 1) return IntArray(0)
        val numAlign = version / 7 + 2
        val step = (version * 4 + numAlign * 2 + 1) / (numAlign * 2 - 2) * 2
        val result = IntArray(numAlign)
        result[0] = 6
        var pos = version * 4 + 10
        for (i in numAlign - 1 downTo 1) {
            result[i] = pos
            pos -= step
        }
        return result
    }

    // --- BCH codes -------------------------------------------------------------------------------

    /** 15 format bits (level M + [mask]), already XOR-ed with 101010000010010. */
    fun formatBits(mask: Int): Int {
        val data = (EC_LEVEL_M_BITS shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        return ((data shl 10) or rem) xor 0x5412
    }

    /** 18 version bits (versions 7+). */
    fun versionBits(version: Int): Int {
        var rem = version
        repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
        return (version shl 12) or rem
    }

    // --- Reed-Solomon over GF(256), polynomial 0x11D ------------------------------------------------

    private fun gfMul(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z and 0xFF
    }

    /** Generator polynomial of [degree] (leading 1 omitted), highest power first. */
    fun rsDivisor(degree: Int): IntArray {
        val result = IntArray(degree)
        result[degree - 1] = 1
        var root = 1
        repeat(degree) {
            for (j in 0 until degree) {
                result[j] = gfMul(result[j], root)
                if (j + 1 < degree) result[j] = result[j] xor result[j + 1]
            }
            root = gfMul(root, 0x02)
        }
        return result
    }

    /** ECC codewords for [data] with the generator [divisor]. */
    fun rsRemainder(data: IntArray, divisor: IntArray): IntArray {
        val result = IntArray(divisor.size)
        for (b in data) {
            val factor = (b and 0xFF) xor result[0]
            System.arraycopy(result, 1, result, 0, result.size - 1)
            result[result.size - 1] = 0
            for (i in result.indices) result[i] = result[i] xor gfMul(divisor[i], factor)
        }
        return result
    }

    // --- encoding --------------------------------------------------------------------------------

    /** Data codewords (mode, count, bytes, terminator, padding) for [bytes] in [version]. */
    fun dataCodewordsFor(bytes: ByteArray, version: Int): IntArray {
        val capacityBits = dataCodewords(version) * 8
        val bits = ArrayList<Boolean>(capacityBits)
        fun put(value: Int, n: Int) { for (i in n - 1 downTo 0) bits += ((value ushr i) and 1) == 1 }
        put(0b0100, 4)
        put(bytes.size, charCountBits(version))
        for (b in bytes) put(b.toInt() and 0xFF, 8)
        require(bits.size <= capacityBits) { "data too long for version $version" }
        put(0, minOf(4, capacityBits - bits.size))
        put(0, (8 - bits.size % 8) % 8)
        var pad = 0xEC
        while (bits.size < capacityBits) { put(pad, 8); pad = pad xor 0xEC xor 0x11 }
        return IntArray(bits.size / 8) { i ->
            var v = 0
            for (j in 0 until 8) v = (v shl 1) or (if (bits[i * 8 + j]) 1 else 0)
            v
        }
    }

    /** Splits into blocks, adds ECC, interleaves (ISO 18004 8.6). */
    fun interleave(data: IntArray, version: Int): IntArray {
        val b = M_BLOCKS[version - 1]
        val ecLen = b[0]
        val shortLen = b[2]
        val numBlocks = b[1] + b[3]
        val divisor = rsDivisor(ecLen)
        val blocks = ArrayList<IntArray>(numBlocks)
        val eccs = ArrayList<IntArray>(numBlocks)
        var k = 0
        for (i in 0 until numBlocks) {
            val len = shortLen + if (i < b[1]) 0 else 1
            val block = data.copyOfRange(k, k + len)
            k += len
            blocks += block
            eccs += rsRemainder(block, divisor)
        }
        val out = ArrayList<Int>(totalCodewords(version))
        for (i in 0..shortLen) for (blk in blocks) if (i < blk.size) out += blk[i]
        for (i in 0 until ecLen) for (e in eccs) out += e[i]
        return out.toIntArray()
    }

    /** Encodes UTF-8 [text]. Throws [IllegalArgumentException] when longer than version 20 allows. */
    fun encode(text: String): BitMatrix = encodeBytes(text.toByteArray(Charsets.UTF_8))

    fun encodeBytes(bytes: ByteArray, forceMask: Int? = null): BitMatrix {
        val version = versionFor(bytes.size)
            ?: throw IllegalArgumentException("Teks terlalu panjang untuk QR (maks. ${byteCapacity(MAX_VERSION)} byte)")
        val codewords = interleave(dataCodewordsFor(bytes, version), version)
        val base = Builder(version)
        base.drawFunctionPatterns()
        base.drawCodewords(codewords)
        val masks = if (forceMask != null) listOf(forceMask) else (0..7).toList()
        var best: BitMatrix? = null
        var bestScore = Int.MAX_VALUE
        for (mask in masks) {
            val m = base.withMask(mask)
            val score = penalty(m)
            if (score < bestScore) { bestScore = score; best = m }
        }
        return best!!
    }

    fun maskBit(mask: Int, x: Int, y: Int): Boolean = when (mask) {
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

    /** Builds one symbol: function patterns, data, then a mask with its format bits. */
    private class Builder(val version: Int) {
        val size = size(version)
        val modules = BitMatrix(size)
        val isFunction = BitMatrix(size)

        fun setFunction(x: Int, y: Int, dark: Boolean) {
            modules[x, y] = dark
            isFunction[x, y] = true
        }

        fun drawFunctionPatterns() {
            for (i in 0 until size) {
                setFunction(6, i, i % 2 == 0)
                setFunction(i, 6, i % 2 == 0)
            }
            drawFinder(3, 3)
            drawFinder(size - 4, 3)
            drawFinder(3, size - 4)
            val pos = alignmentPositions(version)
            val n = pos.size
            for (i in 0 until n) for (j in 0 until n) {
                if ((i == 0 && j == 0) || (i == 0 && j == n - 1) || (i == n - 1 && j == 0)) continue
                drawAlignment(pos[i], pos[j])
            }
            drawFormat(modules, 0, mark = true) // reserve the areas (real bits come with the mask)
            drawVersion()
        }

        private fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until size && y in 0 until size) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunction(x, y, dist != 2 && dist != 4)
                }
            }
        }

        private fun drawAlignment(cx: Int, cy: Int) {
            for (dy in -2..2) for (dx in -2..2) {
                setFunction(cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
            }
        }

        /** Writes the format bits for [mask] into [target]; [mark] also flags them as function modules. */
        fun drawFormat(target: BitMatrix, mask: Int, mark: Boolean) {
            val bits = formatBits(mask)
            fun bit(i: Int) = ((bits ushr i) and 1) != 0
            fun set(x: Int, y: Int, dark: Boolean) {
                target[x, y] = dark
                if (mark) isFunction[x, y] = true
            }
            // Around the top-left finder.
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6))
            set(8, 8, bit(7))
            set(7, 8, bit(8))
            for (i in 9 until 15) set(14 - i, 8, bit(i))
            // Split between the other two finders.
            for (i in 0 until 8) set(size - 1 - i, 8, bit(i))
            for (i in 8 until 15) set(8, size - 15 + i, bit(i))
            set(8, size - 8, true) // the dark module
        }

        private fun drawVersion() {
            if (version < 7) return
            val bits = versionBits(version)
            for (i in 0 until 18) {
                val dark = ((bits ushr i) and 1) != 0
                val a = size - 11 + i % 3
                val b = i / 3
                setFunction(a, b, dark)
                setFunction(b, a, dark)
            }
        }

        fun drawCodewords(data: IntArray) {
            var i = 0
            val totalBits = data.size * 8
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) {
                    for (j in 0..1) {
                        val x = right - j
                        val upward = ((right + 1) and 2) == 0
                        val y = if (upward) size - 1 - vert else vert
                        if (!isFunction[x, y] && i < totalBits) {
                            modules[x, y] = ((data[i ushr 3] ushr (7 - (i and 7))) and 1) != 0
                            i++
                        }
                        // Remainder bits (if any) stay light.
                    }
                }
                right -= 2
            }
        }

        fun withMask(mask: Int): BitMatrix {
            val m = modules.copy()
            for (y in 0 until size) for (x in 0 until size) {
                if (!isFunction[x, y] && maskBit(mask, x, y)) m[x, y] = !m[x, y]
            }
            drawFormat(m, mask, mark = false)
            return m
        }
    }

    // --- mask penalty (ISO 18004 7.8.3) -----------------------------------------------------------

    private const val N1 = 3
    private const val N2 = 3
    private const val N3 = 40
    private const val N4 = 10

    fun penalty(m: BitMatrix): Int {
        val n = m.size
        var score = 0
        // Rule 1: runs of 5+ same-colour modules in a row or column.
        for (horizontal in listOf(true, false)) {
            for (a in 0 until n) {
                var run = 1
                for (b in 1 until n) {
                    val cur = if (horizontal) m[b, a] else m[a, b]
                    val prev = if (horizontal) m[b - 1, a] else m[a, b - 1]
                    if (cur == prev) run++ else {
                        if (run >= 5) score += N1 + run - 5
                        run = 1
                    }
                }
                if (run >= 5) score += N1 + run - 5
            }
        }
        // Rule 2: 2x2 blocks of one colour.
        for (y in 0 until n - 1) for (x in 0 until n - 1) {
            val c = m[x, y]
            if (c == m[x + 1, y] && c == m[x, y + 1] && c == m[x + 1, y + 1]) score += N2
        }
        // Rule 3: finder-like 1:1:3:1:1 with 4 light modules on one side (outside = light).
        fun dark(x: Int, y: Int) = x in 0 until n && y in 0 until n && m[x, y]
        val pattern = booleanArrayOf(true, false, true, true, true, false, true)
        for (y in 0 until n) for (x in 0 until n) {
            for (horizontal in listOf(true, false)) {
                fun at(k: Int) = if (horizontal) dark(x + k, y) else dark(x, y + k)
                var match = true
                for (k in 0 until 7) if (at(k) != pattern[k]) { match = false; break }
                if (!match) continue
                val lightBefore = (1..4).all { !at(-it) }
                val lightAfter = (7..10).all { !at(it) }
                if (lightBefore || lightAfter) score += N3
            }
        }
        // Rule 4: balance of dark and light.
        var darkCount = 0
        for (y in 0 until n) for (x in 0 until n) if (m[x, y]) darkCount++
        val total = n * n
        val k = kotlin.math.abs(darkCount * 20 - total * 10) / total
        score += k * N4
        return score
    }
}
