package id.uchick

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

class QrCodeTest {
    @Test
    fun formatBitsLevelM() {
        // ISO 18004 table C.1, error correction level M, masks 0..7.
        val expected = listOf(
            "101010000010010", "101000100100101", "101111001111100", "101101101001011",
            "100010111111001", "100000011001110", "100111110010111", "100101010100000",
        )
        for (mask in 0..7) {
            assertEquals("mask $mask", expected[mask], QrCode.formatBits(mask).toString(2).padStart(15, '0'))
        }
    }

    @Test
    fun versionBits() {
        assertEquals(0x07C94, QrCode.versionBits(7))
        assertEquals(0x085BC, QrCode.versionBits(8))
    }

    @Test
    fun reedSolomonHelloWorld1M() {
        // Version 1-M "HELLO WORLD" (thonky.com tutorial): data codewords -> 10 ECC codewords.
        val data = intArrayOf(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17)
        val ecc = QrCode.rsRemainder(data, QrCode.rsDivisor(10))
        assertArrayEquals(intArrayOf(196, 35, 39, 119, 235, 215, 231, 226, 93, 23), ecc)
    }

    @Test
    fun capacitiesAndVersionSelection() {
        // Byte-mode capacity at level M (ISO 18004 table 7).
        val cap = mapOf(1 to 14, 2 to 26, 3 to 42, 4 to 62, 5 to 84, 6 to 106, 7 to 122, 8 to 152, 9 to 180, 10 to 213, 20 to 666)
        cap.forEach { (v, n) -> assertEquals("v$v", n, QrCode.byteCapacity(v)) }
        assertEquals(1, QrCode.versionFor(14))
        assertEquals(2, QrCode.versionFor(15))
        assertEquals(10, QrCode.versionFor(181))
        assertEquals(20, QrCode.versionFor(666))
        assertEquals(null, QrCode.versionFor(667))
        // Our dynamic QRIS (215-216 characters) needs version 11 (61 x 61, with version info).
        assertEquals(11, QrCode.versionFor(Qris.toDynamic(Qris.SHOP_STATIC, 33_000).length))
    }

    @Test
    fun blockTableMatchesGeometry() {
        for (v in 1..20) assertEquals("v$v", QrCode.rawDataModules(v) / 8, QrCode.totalCodewords(v))
    }

    @Test
    fun alignmentPositions() {
        assertEquals(listOf<Int>(), QrCode.alignmentPositions(1).toList())
        assertEquals(listOf(6, 18), QrCode.alignmentPositions(2).toList())
        assertEquals(listOf(6, 22, 38), QrCode.alignmentPositions(7).toList())
        assertEquals(listOf(6, 26, 46, 66), QrCode.alignmentPositions(14).toList())
        assertEquals(listOf(6, 26, 50, 74), QrCode.alignmentPositions(16).toList())
        assertEquals(listOf(6, 34, 62, 90), QrCode.alignmentPositions(20).toList())
    }

    @Test
    fun dataCodewordsPadding() {
        // "A" in version 1 byte mode: 0100 00000001 01000001 0000 then pad 0xEC 0x11 ...
        val cw = QrCode.dataCodewordsFor("A".toByteArray(), 1)
        assertEquals(16, cw.size)
        assertEquals(listOf(0x40, 0x14, 0x10, 0xEC, 0x11, 0xEC), cw.take(6).toList())
    }

    @Test
    fun symbolStructure() {
        val m = QrCode.encode(Qris.toDynamic(Qris.SHOP_STATIC, 1_000))
        assertEquals(61, m.size)
        // Finder pattern corners and centres.
        for ((cx, cy) in listOf(3 to 3, m.size - 4 to 3, 3 to m.size - 4)) {
            assertTrue(m[cx, cy])
            assertTrue(m[cx - 3, cy - 3])
            assertTrue(!m[cx - 2, cy - 2])
        }
        // Timing pattern and the dark module.
        for (i in 8 until m.size - 8) assertEquals(i % 2 == 0, m[6, i])
        assertTrue(m[8, m.size - 8])
        // Both copies of the format bits agree and decode to level M with some mask.
        var a = 0
        for (i in 0..5) a = a or ((if (m[8, i]) 1 else 0) shl i)
        a = a or ((if (m[8, 7]) 1 else 0) shl 6) or ((if (m[8, 8]) 1 else 0) shl 7) or ((if (m[7, 8]) 1 else 0) shl 8)
        for (i in 9 until 15) a = a or ((if (m[14 - i, 8]) 1 else 0) shl i)
        var b = 0
        for (i in 0 until 8) b = b or ((if (m[m.size - 1 - i, 8]) 1 else 0) shl i)
        for (i in 8 until 15) b = b or ((if (m[8, m.size - 15 + i]) 1 else 0) shl i)
        assertEquals(a, b)
        assertTrue((0..7).any { QrCode.formatBits(it) == a })
    }

    @Test
    fun deterministicAndMaskDependent() {
        val t = "Urban Chickroll"
        assertEquals(QrCode.encode(t).toString(), QrCode.encode(t).toString())
        assertNotEquals(QrCode.encodeBytes(t.toByteArray(), 0).toString(), QrCode.encodeBytes(t.toByteArray(), 1).toString())
    }

    @Test(expected = IllegalArgumentException::class)
    fun tooLongIsRejected() {
        QrCode.encode("x".repeat(667))
    }

    // --- PNG files (app/build/qr-test/*.png + expected *.txt) for an end-to-end decode with OpenCV --

    /** Minimal PNG writer (8-bit greyscale), since java.awt/ImageIO are not on the Android test classpath. */
    private fun png(width: Int, height: Int, pixel: (Int, Int) -> Boolean): ByteArray {
        val raw = ByteArrayOutputStream()
        for (y in 0 until height) {
            raw.write(0) // filter: none
            for (x in 0 until width) raw.write(if (pixel(x, y)) 0x00 else 0xFF)
        }
        val deflater = Deflater(9).apply { setInput(raw.toByteArray()); finish() }
        val idat = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (!deflater.finished()) idat.write(buf, 0, deflater.deflate(buf))
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        fun chunk(type: String, body: ByteArray) {
            data.writeInt(body.size)
            val tb = type.toByteArray(Charsets.US_ASCII)
            data.write(tb); data.write(body)
            data.writeInt(CRC32().apply { update(tb); update(body) }.value.toInt())
        }
        val ihdr = ByteArrayOutputStream().also { b ->
            DataOutputStream(b).apply { writeInt(width); writeInt(height); write(8); write(0); write(0); write(0); write(0) }
        }.toByteArray()
        chunk("IHDR", ihdr)
        chunk("IDAT", idat.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writePng(m: BitMatrix, name: String, scale: Int = 8) {
        val quiet = 4
        val px = (m.size + 2 * quiet) * scale
        val bytes = png(px, px) { x, y ->
            val mx = x / scale - quiet
            val my = y / scale - quiet
            mx in 0 until m.size && my in 0 until m.size && m[mx, my]
        }
        val dir = File("build/qr-test").apply { mkdirs() }
        File(dir, "$name.png").writeBytes(bytes)
        // Expected text next to the image, compared by the decoder script.
        File(dir, "$name.txt").writeText(expectedTexts.getValue(name), Charsets.UTF_8)
    }

    private val longText = (1..12).joinToString(" ") { "Urban Chickroll Balikpapan pesanan nomor $it;" }

    private val expectedTexts = linkedMapOf(
        "qris-1000" to Qris.toDynamic(Qris.SHOP_STATIC, 1_000),
        "qris-33000" to Qris.toDynamic(Qris.SHOP_STATIC, 33_000),
        "text-short" to "Halo UChick 123",
        "text-long" to longText,
    ).also { m -> (0..7).forEach { m["qris-33000-mask$it"] = Qris.toDynamic(Qris.SHOP_STATIC, 33_000) } }

    @Test
    fun writePngsForDecoding() {
        for ((name, text) in expectedTexts) {
            val mask = name.substringAfter("-mask", "").toIntOrNull()
            val m = if (mask != null) QrCode.encodeBytes(text.toByteArray(Charsets.UTF_8), mask) else QrCode.encode(text)
            writePng(m, name)
        }
        assertTrue(QrCode.versionFor(longText.length)!! >= 10)
    }
}
