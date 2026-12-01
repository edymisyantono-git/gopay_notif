package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RecapTest {
    private val wib = TimeZone.getTimeZone("Asia/Jakarta") // UTC+7, no DST

    private fun at(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0, s: Int = 0, ms: Int = 0, tz: TimeZone = wib): Long =
        Calendar.getInstance(tz).apply {
            clear()
            set(y, m - 1, d, h, min, s)
            set(Calendar.MILLISECOND, ms)
        }.timeInMillis

    private var seq = 0
    private fun pay(time: Long, amount: Long?) =
        Payment(id = "p${seq++}", time = time, amount = amount, merchant = null, title = "Pembayaran diterima", text = "", pkg = "x")

    @Test
    fun boundariesAreStartOfFirstDayToEndOfLastDayLocal() {
        val list = listOf(
            pay(at(2026, 12, 1, 0, 0, 0, 0) - 1, 1_000),   // 30 Nov 23:59:59.999 WIB: outside
            pay(at(2026, 12, 1, 0, 0, 0, 0), 2_000),       // first instant of 1 Dec: inside
            pay(at(2026, 12, 3, 23, 59, 59, 999), 4_000),  // last instant of 3 Dec: inside
            pay(at(2026, 12, 4, 0, 0, 0, 0), 8_000),       // 4 Dec 00:00: outside
        )
        // Any instant within the first/last day selects the whole day.
        val r = Recap.compute(list, at(2026, 12, 1, 15), at(2026, 12, 3, 9), wib)
        assertEquals(6_000L, r.total)
        assertEquals(2, r.count)
        assertEquals(at(2026, 12, 1), r.start)
        assertEquals(at(2026, 12, 4), r.endExclusive)
    }

    @Test
    fun usesLocalDaysNotUtc() {
        // 06:30 WIB on 2 Dec is still 1 Dec in UTC; it must count as 2 Dec locally.
        val list = listOf(pay(at(2026, 12, 2, 6, 30), 5_000))
        assertEquals(0, Recap.compute(list, at(2026, 12, 1), at(2026, 12, 1), wib).count)
        val r = Recap.compute(list, at(2026, 12, 2), at(2026, 12, 2), wib)
        assertEquals(1, r.count)
        assertEquals(at(2026, 12, 2), r.days.single().dayStart)
    }

    @Test
    fun emptyRange() {
        val list = listOf(pay(at(2026, 11, 20, 10), 10_000))
        val r = Recap.compute(list, at(2026, 12, 1), at(2026, 12, 7), wib)
        assertEquals(0L, r.total)
        assertEquals(0, r.count)
        assertTrue(r.days.isEmpty())
        val empty = Recap.compute(emptyList(), at(2026, 12, 1), at(2026, 12, 1), wib)
        assertEquals(0, empty.count)
    }

    @Test
    fun nullAmountsCountButAddZero() {
        val list = listOf(
            pay(at(2026, 12, 1, 9), 10_000),
            pay(at(2026, 12, 1, 10), null),
            pay(at(2026, 12, 1, 11), 5_000),
        )
        val r = Recap.compute(list, at(2026, 12, 1), at(2026, 12, 1), wib)
        assertEquals(15_000L, r.total)
        assertEquals(3, r.count)
        assertEquals(DayTotal(at(2026, 12, 1), 3, 15_000), r.days.single())
    }

    @Test
    fun perDayBreakdownNewestFirstSkippingEmptyDays() {
        val list = listOf(
            pay(at(2026, 12, 5, 20), 3_000),
            pay(at(2026, 12, 5, 8), 2_000),
            pay(at(2026, 12, 1, 12), 7_000),
        )
        val r = Recap.compute(list, at(2026, 12, 1), at(2026, 12, 7), wib)
        assertEquals(
            listOf(DayTotal(at(2026, 12, 5), 2, 5_000), DayTotal(at(2026, 12, 1), 1, 7_000)),
            r.days,
        )
    }

    @Test
    fun reversedArgumentsAreSwapped() {
        val list = listOf(pay(at(2026, 12, 2, 12), 1_000))
        val r = Recap.compute(list, at(2026, 12, 3), at(2026, 12, 1), wib)
        assertEquals(1, r.count)
        assertEquals(at(2026, 12, 1), r.start)
    }

    @Test
    fun daylightSavingDayIsOneWholeDay() {
        // Europe/Berlin springs forward on 29 Mar 2026: that day has 23 hours.
        val berlin = TimeZone.getTimeZone("Europe/Berlin")
        val list = listOf(
            pay(at(2026, 3, 29, 23, 30, tz = berlin), 1_000),
            pay(at(2026, 3, 30, 0, 0, tz = berlin), 2_000),
        )
        val r = Recap.compute(list, at(2026, 3, 29, 12, tz = berlin), at(2026, 3, 29, 12, tz = berlin), berlin)
        assertEquals(1, r.count)
        assertEquals(at(2026, 3, 30, tz = berlin), r.endExclusive)
    }

    @Test
    fun presets() {
        val now = at(2026, 12, 10, 14, 30)
        fun range(p: Recap.Preset) = Recap.presetRange(p, now, wib)
        assertEquals(at(2026, 12, 10) to at(2026, 12, 10), range(Recap.Preset.TODAY))
        assertEquals(at(2026, 12, 9) to at(2026, 12, 9), range(Recap.Preset.YESTERDAY))
        assertEquals(at(2026, 12, 4) to at(2026, 12, 10), range(Recap.Preset.LAST_7_DAYS))
        assertEquals(at(2026, 12, 1) to at(2026, 12, 10), range(Recap.Preset.THIS_MONTH))
        assertEquals(at(2026, 11, 1) to at(2026, 11, 30), range(Recap.Preset.LAST_MONTH))
        // January: last month is December of the previous year.
        assertEquals(at(2025, 12, 1) to at(2025, 12, 31), Recap.presetRange(Recap.Preset.LAST_MONTH, at(2026, 1, 15), wib))
    }

    @Test
    fun shareTextIsIndonesian() {
        val list = listOf(pay(at(2026, 12, 1, 9), 1_250_000), pay(at(2026, 12, 2, 9), null))
        val r = Recap.compute(list, at(2026, 12, 1), at(2026, 12, 7), wib)
        val text = Recap.shareText(r, tz = wib)
        assertTrue(text, text.startsWith("*Rekap pembayaran UChick*\n1 Des 2026 – 7 Des 2026"))
        assertTrue(text, text.contains("Total: Rp 1.250.000"))
        assertTrue(text, text.contains("Transaksi: 2"))
        assertTrue(text, !text.contains("Rata-rata"))
        assertTrue(text, text.contains("2 Des 2026: 1 trx, Rp 0"))
        assertTrue(text, text.indexOf("2 Des 2026: 1") < text.indexOf("1 Des 2026: 1"))
    }

    @Test
    fun shareTextListsEveryTransactionForReconciliation() {
        fun gopay(time: Long, amount: Long?, title: String = "Pembayaran QRIS statis diterima") =
            Payment(id = "g${seq++}", time = time, amount = amount, merchant = "Urban Chickroll", title = title, text = "", pkg = "x")
        val list = listOf(
            gopay(at(2026, 12, 2, 8, 15, 30), 1_000),
            gopay(at(2026, 12, 1, 20, 8, 5), 1_200),
            gopay(at(2026, 12, 1, 19, 55, 0), null, "Pembayaran QRIS dinamis diterima"),
            gopay(at(2026, 12, 1, 9, 0, 0), 5_000),
        )
        val text = Recap.shareText(Recap.compute(list, at(2026, 12, 1), at(2026, 12, 2), wib), tz = wib)
        val detail = text.substringAfter("*DETAIL TRANSAKSI*")
        // Grouped per day, newest day first; numbers restart per day, newest (highest) first.
        assertTrue(detail, detail.contains("Rab, 2 Des 2026 (1 trx)\n#1  08:15:30  Rp 1.000  QRIS statis"))
        assertTrue(
            detail,
            detail.contains(
                "Sel, 1 Des 2026 (3 trx)\n" +
                    "#3  20:08:05  Rp 1.200  QRIS statis\n" +
                    "#2  19:55:00  nominal tidak terbaca  QRIS dinamis\n" +
                    "#1  09:00:00  Rp 5.000  QRIS statis",
            ),
        )
        assertTrue(detail, detail.indexOf("2 Des 2026") < detail.indexOf("1 Des 2026"))
    }

    @Test
    fun paymentKindFromTitle() {
        assertEquals("QRIS statis", Recap.paymentKind("Pembayaran QRIS statis diterima"))
        assertEquals("QRIS dinamis", Recap.paymentKind("Pembayaran QRIS Dinamis diterima"))
        assertEquals("QRIS", Recap.paymentKind("Pembayaran QRIS diterima"))
        assertEquals("Pembayaran diterima", Recap.paymentKind("Pembayaran diterima"))
    }

    @Test
    fun pruneKeepsRetentionWindowAndCap() {
        val now = at(2026, 12, 1, 12)
        val day = 24L * 60 * 60 * 1000
        val list = listOf(pay(now, 1), pay(now - 399 * day, 2), pay(now - 401 * day, 3))
        assertEquals(listOf(1L, 2L), PaymentLog.prune(list, now).map { it.amount })
        val many = List(PaymentLog.MAX_STORED + 5) { pay(now - it, 1) }
        assertEquals(PaymentLog.MAX_STORED, PaymentLog.prune(many, now).size)
    }

    @Test
    fun pickerMillisRoundTrip() {
        val local = at(2026, 12, 1) // 30 Nov 17:00 UTC
        val utc = Recap.toPickerMillis(local, wib)
        assertEquals(at(2026, 12, 1, tz = TimeZone.getTimeZone("UTC")), utc)
        assertEquals(local, Recap.fromPickerMillis(utc, wib))
    }
}
