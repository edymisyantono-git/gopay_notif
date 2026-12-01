package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ReceiptTest {
    private val zone = TimeZone.getTimeZone("Asia/Jakarta")
    private val t = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.DECEMBER, 1, 13, 5) }.timeInMillis

    private val order = Order(
        id = "x", number = 7, created = t,
        lines = listOf(
            OrderLine("o", "Chickroll Original", 15_000, 2),
            OrderLine("k", "Chickroll Keju Mozzarella Super Lumer Spesial", 18_000, 1, "tanpa saus – pedas"),
            OrderLine("t", "Es Teh", 5_000, 1),
        ),
        method = PayMethod.TUNAI, status = OrderStatus.ANTRI, dineIn = false,
        customer = "Budi", note = "Cepat ya", paidAt = t, queue = 12, cashReceived = 60_000,
    )

    @Test
    fun asciiReplacesSpecialCharacters() {
        assertEquals("a - b - c", Receipt.ascii("a – b · c"))
        assertEquals("Kafe creme", Receipt.ascii("Kafé crème"))
        assertEquals("\"hi\" 'x' ...", Receipt.ascii("“hi” ‘x’ …"))
        assertEquals("Mantap ", Receipt.ascii("Mantap 😀"))
        assertEquals("2x3", Receipt.ascii("2×3"))
    }

    @Test
    fun rupiahFormatting() {
        assertEquals("15.000", Receipt.number(15_000))
        assertEquals("1.250.000", Receipt.number(1_250_000))
        assertEquals("0", Receipt.number(0))
        assertEquals("Rp15.000", Receipt.rupiah(15_000))
        assertEquals("-Rp5.000", Receipt.rupiah(-5_000))
    }

    @Test
    fun wrapBreaksAtSpacesAndSplitsLongWords() {
        assertEquals(listOf("Chickroll", "Original"), Receipt.wrap("Chickroll Original", 12))
        assertEquals(listOf("abcdefghij", "klm"), Receipt.wrap("abcdefghijklm", 10))
        assertEquals(listOf(""), Receipt.wrap("   ", 10))
        Receipt.wrap("satu dua tiga empat lima enam tujuh delapan sembilan sepuluh", 7).forEach { assertTrue(it.length <= 7) }
    }

    @Test
    fun leftRightAlignsToWidth() {
        for (w in listOf(Receipt.WIDTH_58, Receipt.WIDTH_80)) {
            val line = Receipt.leftRight("TOTAL", "Rp45.000", w)
            assertEquals(1, line.size)
            assertEquals(w, line[0].length)
            assertTrue(line[0].startsWith("TOTAL "))
            assertTrue(line[0].endsWith("Rp45.000"))
        }
        val long = Receipt.leftRight("1 x Chickroll Keju Mozzarella Super Lumer", "18.000", 32)
        assertTrue(long.size > 1)
        assertEquals(32, long[0].length)
        assertTrue(long[0].endsWith("18.000"))
        // Continuation lines stay left of the price column.
        long.drop(1).forEach { assertTrue(it.length <= 32 - 7) }
    }

    @Test
    fun customerReceiptFitsPaperAndHasEverything() {
        for (w in listOf(Receipt.WIDTH_58, Receipt.WIDTH_80)) {
            val lines = Receipt.customer(order, ShopInfo("Urban Chickroll", "Jl. Mawar 1", "Sampai jumpa"), w, zone)
            lines.forEach { l ->
                assertTrue("too wide at $w: '${l.text}'", l.text.length * l.size.widthFactor <= w)
                assertTrue("non-ascii: ${l.text}", l.text.all { it in ' '..'~' })
            }
            val text = Receipt.plainText(lines, w)
            assertTrue(text.contains("U R B A N"))
            assertTrue(text.contains("01/12/2026 13:05"))
            assertTrue(text.contains("261201-007"))
            assertTrue(text.contains("No. antrian"))
            assertTrue(text.contains("2 x Chickroll Original"))
            assertTrue(text.contains("30.000"))
            assertTrue(text.contains("@15.000"))
            assertTrue(text.contains("tanpa saus - pedas"))
            assertTrue(text.contains("Rp53.000"))
            assertTrue(text.contains("Rp60.000"))
            assertTrue(text.contains("Rp7.000"))
            assertTrue(text.contains("Tunai"))
            assertTrue(text.contains("Terima kasih"))
            assertTrue(text.contains("Sampai jumpa"))
            assertTrue(text.contains("Bawa pulang"))
        }
    }

    @Test
    fun qrisReceiptHasNoCashLines() {
        val q = order.copy(method = PayMethod.QRIS, cashReceived = null)
        val text = Receipt.plainText(Receipt.customer(q, ShopInfo("Urban Chickroll"), 32, zone), 32)
        assertTrue(text.contains("QRIS GoPay"))
        assertTrue(!text.contains("Kembali"))
    }

    @Test
    fun kitchenTicketHasBigQueueNumber() {
        val lines = Receipt.kitchen(order, 32, zone)
        val big = lines.first { it.size == RSize.DOUBLE }
        assertEquals("12", big.text)
        assertEquals(RAlign.CENTER, big.align)
        val text = Receipt.plainText(lines, 32)
        assertTrue(text.contains("BAWA PULANG"))
        assertTrue(text.contains("Jam 13:05"))
        assertTrue(text.contains("2 x Chickroll Original"))
        assertTrue(text.contains("Catatan: Cepat ya"))
        assertTrue(text.contains("Pelanggan: Budi"))
        lines.forEach { assertTrue(it.text.length * it.size.widthFactor <= 32) }
        // Item lines are tall and bold so quantities stand out.
        assertTrue(lines.any { it.text.startsWith("2 x") && it.bold && it.size == RSize.TALL })
    }
}
