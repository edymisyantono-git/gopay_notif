package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PosLogicTest {
    private val zone = TimeZone.getTimeZone("Asia/Jakarta")
    private val min = 60_000L

    private fun at(day: Int, hour: Int, minute: Int): Long = Calendar.getInstance(zone).apply {
        clear(); set(2026, Calendar.DECEMBER, day, hour, minute)
    }.timeInMillis

    private fun qris(id: String, total: Long, created: Long, status: OrderStatus = OrderStatus.MENUNGGU_QRIS, paymentId: String? = null) =
        Order(
            id = id, number = 1, created = created,
            lines = listOf(OrderLine("x", "Item", total, 1)),
            method = PayMethod.QRIS, status = status, paymentId = paymentId,
        )

    private fun paid(id: String, method: PayMethod, total: Long, paidAt: Long, queue: Int, status: OrderStatus = OrderStatus.ANTRI) =
        Order(
            id = id, number = queue, created = paidAt,
            lines = listOf(OrderLine("x", "Item", total, 1)),
            method = method, status = status, paidAt = paidAt, queue = queue,
        )

    @Test
    fun equalAmountMatches() {
        val t = at(1, 12, 0)
        val orders = listOf(qris("a", 15_000, t - 2 * min), qris("b", 20_000, t - 1 * min))
        assertEquals("a", PosLogic.matchQris(orders, 15_000, "p1", t)?.id)
        assertEquals("b", PosLogic.matchQris(orders, 20_000, "p1", t)?.id)
        assertNull(PosLogic.matchQris(orders, 15_001, "p1", t))
    }

    @Test
    fun twoOrdersSameAmountOldestFirst() {
        val t = at(1, 12, 0)
        // Newest first, as stored.
        val orders = listOf(qris("new", 30_000, t - 1 * min), qris("old", 30_000, t - 5 * min))
        assertEquals("old", PosLogic.matchQris(orders, 30_000, "p1", t)?.id)
        // Once the old one is settled by p1, the next payment settles the newer one.
        val after = listOf(orders[0], orders[1].copy(status = OrderStatus.ANTRI, paymentId = "p1"))
        assertEquals("new", PosLogic.matchQris(after, 30_000, "p2", t + min)?.id)
    }

    @Test
    fun expiredWindowDoesNotMatch() {
        val t = at(1, 12, 0)
        assertNull(PosLogic.matchQris(listOf(qris("a", 15_000, t - 31 * min)), 15_000, "p", t))
        assertEquals("a", PosLogic.matchQris(listOf(qris("a", 15_000, t - 30 * min)), 15_000, "p", t)?.id)
        // A payment from before the order was made cannot pay for it.
        assertNull(PosLogic.matchQris(listOf(qris("a", 15_000, t + min)), 15_000, "p", t))
    }

    @Test
    fun alreadyLinkedPaymentIsNotReused() {
        val t = at(1, 12, 0)
        val orders = listOf(
            qris("waiting", 15_000, t - min),
            qris("done", 15_000, t - 2 * min, OrderStatus.ANTRI, paymentId = "p1"),
        )
        assertNull(PosLogic.matchQris(orders, 15_000, "p1", t))
        assertEquals("waiting", PosLogic.matchQris(orders, 15_000, "p2", t)?.id)
    }

    @Test
    fun nullOrZeroAmountNeverMatches() {
        val t = at(1, 12, 0)
        val orders = listOf(qris("a", 15_000, t - min))
        assertNull(PosLogic.matchQris(orders, null, "p", t))
        assertNull(PosLogic.matchQris(orders, 0, "p", t))
    }

    @Test
    fun onlyWaitingQrisOrdersMatch() {
        val t = at(1, 12, 0)
        val orders = listOf(
            qris("cancelled", 15_000, t - min, OrderStatus.BATAL),
            paid("cash", PayMethod.TUNAI, 15_000, t - min, 1).copy(status = OrderStatus.MENUNGGU_QRIS),
        )
        assertNull(PosLogic.matchQris(orders, 15_000, "p", t))
    }

    @Test
    fun queueStartsAtOneAndResetsAtMidnight() {
        assertEquals(1, PosLogic.nextQueue(emptyList(), at(1, 9, 0), zone))
        val orders = listOf(
            paid("c", PayMethod.QRIS, 1, at(1, 23, 50), 3),
            paid("b", PayMethod.TUNAI, 1, at(1, 12, 0), 2),
            paid("a", PayMethod.TUNAI, 1, at(1, 9, 0), 1),
            // Waiting QRIS orders have no queue number and do not count.
            qris("w", 5, at(1, 23, 55)),
        )
        assertEquals(4, PosLogic.nextQueue(orders, at(1, 23, 59), zone))
        assertEquals(1, PosLogic.nextQueue(orders, at(2, 0, 1), zone))
    }

    @Test
    fun orderNumberCountsAllOrdersOfTheDay() {
        val orders = listOf(qris("w", 5, at(1, 10, 0)).copy(number = 2), qris("v", 5, at(1, 9, 0)).copy(number = 1))
        assertEquals(3, PosLogic.nextNumber(orders, at(1, 11, 0), zone))
        assertEquals(1, PosLogic.nextNumber(orders, at(2, 8, 0), zone))
        assertEquals("261201-002", PosLogic.orderCode(orders[0], zone))
    }

    @Test
    fun summarySplitsTunaiAndQris() {
        val orders = listOf(
            paid("a", PayMethod.TUNAI, 15_000, at(1, 9, 0), 1),
            paid("b", PayMethod.QRIS, 20_000, at(1, 10, 0), 2, OrderStatus.SELESAI),
            paid("c", PayMethod.TUNAI, 5_000, at(2, 10, 0), 1),
            qris("w", 7_000, at(1, 11, 0)),
        )
        val day1 = PosLogic.summary(orders, at(1, 0, 0), at(2, 0, 0))
        assertEquals(PosSummary(2, 15_000, 20_000), day1)
        assertEquals(35_000, day1.total)
        assertEquals(PosSummary(1, 5_000, 0), PosLogic.today(orders, at(2, 18, 0), zone))
    }

    @Test
    fun cashRules() {
        assertTrue(PosLogic.canConfirmCash(15_000, 15_000))
        assertTrue(PosLogic.canConfirmCash(15_000, 20_000))
        assertFalse(PosLogic.canConfirmCash(15_000, 14_999))
        assertFalse(PosLogic.canConfirmCash(15_000, null))
        assertFalse(PosLogic.canConfirmCash(0, 0))
        assertEquals(listOf(15_000L, 20_000L, 50_000L, 100_000L), PosLogic.cashSuggestions(15_000))
        assertEquals(listOf(20_000L, 50_000L, 100_000L), PosLogic.cashSuggestions(20_000))
        assertEquals(listOf(120_000L), PosLogic.cashSuggestions(120_000))
        val o = paid("a", PayMethod.TUNAI, 15_000, at(1, 9, 0), 1).copy(cashReceived = 50_000)
        assertEquals(35_000L, o.change)
    }

    @Test
    fun statusFlow() {
        assertEquals(OrderStatus.DIPROSES, OrderStatus.ANTRI.next)
        assertEquals(OrderStatus.SIAP, OrderStatus.DIPROSES.next)
        assertEquals(OrderStatus.SELESAI, OrderStatus.SIAP.next)
        assertNull(OrderStatus.SELESAI.next)
        assertNull(OrderStatus.MENUNGGU_QRIS.next)
        assertFalse(OrderStatus.MENUNGGU_QRIS.isPaid)
        assertFalse(OrderStatus.BATAL.isPaid)
    }
}
