package id.uchick

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EscPosTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun indexOf(hay: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    @Test
    fun commands() {
        assertArrayEquals(bytes(0x1B, 0x40), EscPos.INIT)
        assertArrayEquals(bytes(0x1B, 0x61, 1), EscPos.align(RAlign.CENTER))
        assertArrayEquals(bytes(0x1B, 0x45, 1), EscPos.bold(true))
        assertArrayEquals(bytes(0x1B, 0x45, 0), EscPos.bold(false))
        assertArrayEquals(bytes(0x1D, 0x21, 0x11), EscPos.size(RSize.DOUBLE))
        assertArrayEquals(bytes(0x1D, 0x21, 0x01), EscPos.size(RSize.TALL))
        assertArrayEquals(bytes(0x1D, 0x21, 0x00), EscPos.size(RSize.NORMAL))
        assertArrayEquals(bytes(0x1B, 0x64, 4), EscPos.feed(4))
        assertArrayEquals(bytes(0x1D, 0x56, 1), EscPos.CUT)
    }

    @Test
    fun buildStartsWithInitAndEndsWithFeed() {
        val out = EscPos.build(listOf(RLine("Halo")), cut = false, feedLines = 3)
        assertArrayEquals(EscPos.INIT, out.copyOfRange(0, 2))
        assertArrayEquals(EscPos.feed(3), out.copyOfRange(out.size - 3, out.size))
        assertTrue(indexOf(out, "Halo\n".toByteArray()) > 0)
        assertEquals(-1, indexOf(out, EscPos.CUT))
    }

    @Test
    fun cutOnlyWhenAsked() {
        val out = EscPos.build(listOf(RLine("x")), cut = true)
        assertArrayEquals(EscPos.CUT, out.copyOfRange(out.size - 3, out.size))
    }

    @Test
    fun stylesAreSetBeforeTheirLineAndOnlyWhenChanged() {
        val out = EscPos.build(
            listOf(
                RLine("12", RAlign.CENTER, bold = true, size = RSize.DOUBLE),
                RLine("a"),
                RLine("b"),
            ),
        )
        val big = indexOf(out, EscPos.size(RSize.DOUBLE))
        val twelve = indexOf(out, "12\n".toByteArray())
        assertTrue(big in 0 until twelve)
        assertTrue(indexOf(out, EscPos.align(RAlign.CENTER)) < twelve)
        // Between "a" and "b" nothing changes, so no command bytes in between.
        val a = indexOf(out, "a\n".toByteArray())
        assertArrayEquals("a\nb\n".toByteArray(), out.copyOfRange(a, a + 4))
    }

    @Test
    fun textIsAsciiOnly() {
        val out = EscPos.build(listOf(RLine("Kafé – 5×")))
        assertTrue(indexOf(out, "Kafe - 5x\n".toByteArray()) > 0)
        // Printable text bytes are all 7-bit.
        assertTrue(out.all { it >= 0 })
    }

    @Test
    fun fullReceiptBuilds() {
        val o = Order(
            id = "x", number = 1, created = 0, lines = listOf(OrderLine("a", "Es Teh", 5_000, 2)),
            method = PayMethod.QRIS, status = OrderStatus.ANTRI, paidAt = 0, queue = 3,
        )
        val out = EscPos.build(Receipt.kitchen(o, 32))
        assertTrue(indexOf(out, "2 x Es Teh\n".toByteArray()) > 0)
        assertTrue(indexOf(out, "3\n".toByteArray()) > 0)
    }
}
