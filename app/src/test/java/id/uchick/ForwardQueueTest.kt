package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardQueueTest {
    private fun pay(id: String, amount: Long? = 25_000, merchant: String? = "Urban Chickroll") =
        Relay.Message(Relay.Kind.PAYMENT, id, 1_764_576_000_000 + id.hashCode(), amount, merchant, "Pembayaran QRIS statis diterima")

    @Test
    fun keepsOrderAndRejectsDuplicates() {
        val q = ForwardQueue()
        assertTrue(q.add(pay("a")))
        assertTrue(q.add(pay("b")))
        assertFalse("same payment queued twice", q.add(pay("a")))
        assertEquals(listOf("a", "b"), q.snapshot().map { it.id })
        q.remove("a")
        assertEquals("b", q.peek()?.id)
        q.remove("b")
        assertNull(q.peek())
    }

    @Test
    fun dropsOldestBeyondMax() {
        val q = ForwardQueue(max = 3)
        listOf("1", "2", "3", "4").forEach { q.add(pay(it)) }
        assertEquals(listOf("2", "3", "4"), q.snapshot().map { it.id })
    }

    @Test
    fun survivesSaveAndLoadIncludingNullsAndOddCharacters() {
        val q = ForwardQueue()
        q.add(pay("0|com.gojek.gopaymerchant|41|null|10429|1764|Rp 25.000 di Urban Chickroll."))
        q.add(pay("x", amount = null, merchant = null))
        q.add(pay("tab", merchant = "Toko\tdengan\ntab"))
        val back = ForwardQueue.decode(q.encode())
        assertEquals(3, back.size)
        assertEquals(q.snapshot()[0], back.snapshot()[0])
        assertEquals(q.snapshot()[1], back.snapshot()[1])
        assertEquals("Toko dengan tab", back.snapshot()[2].merchant)
    }

    @Test
    fun corruptLinesAreSkipped() {
        val good = ForwardQueue().apply { add(pay("ok")) }.encode()
        val q = ForwardQueue.decode("rusak\n$good\nPAYMENT\tx\tbukan-angka\t\t\tt\n")
        assertEquals(listOf("ok"), q.snapshot().map { it.id })
    }
}
