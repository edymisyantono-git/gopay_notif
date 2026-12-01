package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DashboardTest {
    private val wita = TimeZone.getTimeZone("Asia/Makassar")

    private fun at(d: Int, h: Int = 0, m: Int = 0): Long = Calendar.getInstance(wita).apply {
        clear(); set(2026, Calendar.DECEMBER, d, h, m)
    }.timeInMillis

    private var seq = 0
    private fun pay(time: Long, amount: Long?) = Payment("p${seq++}", time, amount, "Urban Chickroll", "Pembayaran QRIS statis diterima", "", "x")

    private fun order(paidAt: Long?, method: PayMethod, status: OrderStatus, vararg lines: Pair<String, Int>) = Order(
        id = "o${seq++}", number = seq, created = (paidAt ?: at(1)) - 60_000,
        lines = lines.map { (name, qty) -> OrderLine(name, name, 25_000, qty) },
        method = method, status = status, paidAt = paidAt,
    )

    @Test
    fun revenueIsQrisPaymentsPlusPaidCashOrdersWithoutDoubleCounting() {
        val payments = listOf(pay(at(2, 10), 25_000), pay(at(2, 12), 50_000), pay(at(2, 13), null))
        val orders = listOf(
            order(at(2, 10), PayMethod.QRIS, OrderStatus.SELESAI, "Chickroll Hot Lava" to 1), // already in payments
            order(at(2, 11), PayMethod.TUNAI, OrderStatus.ANTRI, "Ayam Gunting Barbeque" to 2), // 50.000 cash
            order(null, PayMethod.TUNAI, OrderStatus.MENUNGGU_TUNAI, "Chickroll Hot Lava" to 4), // not paid
            order(at(2, 15), PayMethod.TUNAI, OrderStatus.BATAL, "Chickroll Hot Lava" to 9), // cancelled
        )
        val d = Dashboard.compute(payments, orders, at(2), at(2), wita)
        assertEquals(75_000L, d.qris)
        assertEquals(50_000L, d.tunai)
        assertEquals(125_000L, d.total)
        assertEquals(4, d.transactions) // 3 GoPay payments + 1 paid cash order
        assertEquals(listOf(ProductSales("Ayam Gunting Barbeque", 2, 50_000), ProductSales("Chickroll Hot Lava", 1, 25_000)), d.products)
    }

    @Test
    fun daysIncludeZeroDaysAndHoursBucketLocalTime() {
        val payments = listOf(pay(at(1, 9, 30), 10_000), pay(at(3, 9, 59), 5_000), pay(at(3, 20), 7_000))
        val d = Dashboard.compute(payments, emptyList(), at(1), at(3), wita)
        assertEquals(listOf(10_000L, 0L, 12_000L), d.days.map { it.total })
        assertEquals(listOf(at(1), at(2), at(3)), d.days.map { it.dayStart })
        assertEquals(15_000L, d.hours[9])
        assertEquals(7_000L, d.hours[20])
        assertEquals(9, d.busiestHour)
    }

    @Test
    fun comparesWithPreviousPeriodOfSameLength() {
        val payments = listOf(pay(at(5, 10), 100_000), pay(at(3, 10), 40_000), pay(at(4, 10), 40_000))
        val d = Dashboard.compute(payments, emptyList(), at(5), at(5), wita) // previous = 4 Dec
        assertEquals(40_000L, d.previousTotal)
        assertEquals(150, d.changePercent)
        val two = Dashboard.compute(payments, emptyList(), at(4), at(5), wita) // previous = 2–3 Dec
        assertEquals(40_000L, two.previousTotal)
        assertNull(Dashboard.compute(payments, emptyList(), at(3), at(3), wita).changePercent)
    }

    @Test
    fun periodsAndAxisHelpers() {
        val now = at(10, 14)
        assertEquals(at(4) to at(10), Dashboard.range(Dashboard.Period.LAST_7, now, wita))
        assertEquals(at(10) to at(10), Dashboard.range(Dashboard.Period.TODAY, now, wita))
        assertEquals(30, Dashboard.compute(emptyList(), emptyList(), Dashboard.range(Dashboard.Period.LAST_30, now, wita).first, at(10), wita).days.size)
        assertEquals(100_000L, Dashboard.niceMax(87_000))
        assertEquals(250_000L, Dashboard.niceMax(210_000))
        assertEquals(500_000L, Dashboard.niceMax(260_000))
        assertEquals(1L, Dashboard.niceMax(0))
        assertEquals("85 rb", Dashboard.shortRupiah(85_000))
        assertEquals("1,3 jt", Dashboard.shortRupiah(1_250_000)) // rounded half up
        assertEquals("1,2 jt", Dashboard.shortRupiah(1_240_000))
        assertEquals("2 jt", Dashboard.shortRupiah(2_000_000))
    }
}
