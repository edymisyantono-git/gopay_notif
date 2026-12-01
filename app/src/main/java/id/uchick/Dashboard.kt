package id.uchick

import java.util.Calendar
import java.util.TimeZone

/** Revenue of one local day, split by how it was paid. */
data class DayRevenue(val dayStart: Long, val qris: Long, val tunai: Long) {
    val total: Long get() = qris + tunai
}

/** One product in the best-sellers list (from POS orders). */
data class ProductSales(val name: String, val qty: Int, val revenue: Long)

data class DashboardData(
    val start: Long,
    val endExclusive: Long,
    /** QRIS = every GoPay payment notification (POS QRIS orders are already among them). */
    val qris: Long,
    /** Tunai = paid POS cash orders. */
    val tunai: Long,
    /** GoPay payments + paid cash orders. */
    val transactions: Int,
    /** Same-length period right before [start], for the comparison. */
    val previousTotal: Long,
    /** Every day of the range, oldest first, zero days included. */
    val days: List<DayRevenue>,
    /** Revenue per hour of day 0..23 over the whole range. */
    val hours: List<Long>,
    /** Best sellers by quantity (POS orders only), at most 8. */
    val products: List<ProductSales>,
) {
    val total: Long get() = qris + tunai

    /** Change versus the previous period in percent, null when there is nothing to compare. */
    val changePercent: Int? get() = if (previousTotal <= 0) null else Math.round((total - previousTotal) * 100.0 / previousTotal).toInt()

    val busiestHour: Int? get() = hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 }
}

/**
 * Owner dashboard numbers over the shop's synced data. Pure JVM (java.util only), unit-tested.
 * Revenue = QRIS (GoPay notifications) + Tunai (paid POS cash orders) — never counts a QRIS POS
 * order twice.
 */
object Dashboard {
    enum class Period(val label: String) {
        TODAY("Hari ini"), LAST_7("7 hari"), LAST_30("30 hari"), THIS_MONTH("Bulan ini"), LAST_MONTH("Bulan lalu"),
    }

    /** (first day, last day) as local midnights. */
    fun range(p: Period, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): Pair<Long, Long> {
        val today = Recap.startOfDay(now, tz)
        return when (p) {
            Period.TODAY -> today to today
            Period.LAST_7 -> Recap.addDays(today, -6, tz) to today
            Period.LAST_30 -> Recap.addDays(today, -29, tz) to today
            Period.THIS_MONTH -> Recap.presetRange(Recap.Preset.THIS_MONTH, now, tz)
            Period.LAST_MONTH -> Recap.presetRange(Recap.Preset.LAST_MONTH, now, tz)
        }
    }

    fun compute(
        payments: List<Payment>,
        orders: List<Order>,
        firstDay: Long,
        lastDay: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): DashboardData {
        val start = Recap.startOfDay(minOf(firstDay, lastDay), tz)
        val end = Recap.addDays(maxOf(firstDay, lastDay), 1, tz)
        val dayCount = daysBetween(start, end, tz)
        val prevStart = Recap.addDays(start, -dayCount, tz)

        fun pays(a: Long, b: Long) = payments.filter { it.time in a until b }
        fun cash(a: Long, b: Long) = orders.filter {
            it.method == PayMethod.TUNAI && it.status.isPaid && it.paidAt != null && it.paidAt in a until b
        }

        val p = pays(start, end)
        val c = cash(start, end)
        val prevTotal = pays(prevStart, start).sumOf { it.amount ?: 0L } + cash(prevStart, start).sumOf { it.total }

        val qrisByDay = p.groupBy { Recap.startOfDay(it.time, tz) }.mapValues { (_, l) -> l.sumOf { it.amount ?: 0L } }
        val cashByDay = c.groupBy { Recap.startOfDay(it.paidAt!!, tz) }.mapValues { (_, l) -> l.sumOf { it.total } }
        val days = (0 until dayCount).map { i ->
            val d = Recap.addDays(start, i, tz)
            DayRevenue(d, qrisByDay[d] ?: 0L, cashByDay[d] ?: 0L)
        }

        val hours = LongArray(24)
        val cal = Calendar.getInstance(tz)
        fun hourOf(t: Long): Int { cal.timeInMillis = t; return cal.get(Calendar.HOUR_OF_DAY) }
        p.forEach { hours[hourOf(it.time)] += it.amount ?: 0L }
        c.forEach { hours[hourOf(it.paidAt!!)] += it.total }

        val paidInRange = orders.filter { it.status.isPaid && it.paidAt != null && it.paidAt in start until end }
        val products = paidInRange.flatMap { it.lines }
            .groupBy { it.name }
            .map { (name, lines) -> ProductSales(name, lines.sumOf { it.qty }, lines.sumOf { it.total }) }
            .sortedWith(compareByDescending<ProductSales> { it.qty }.thenByDescending { it.revenue }.thenBy { it.name })
            .take(8)

        return DashboardData(
            start = start, endExclusive = end,
            qris = p.sumOf { it.amount ?: 0L },
            tunai = c.sumOf { it.total },
            transactions = p.size + c.size,
            previousTotal = prevTotal,
            days = days, hours = hours.toList(), products = products,
        )
    }

    private fun daysBetween(start: Long, end: Long, tz: TimeZone): Int {
        var n = 0
        var d = start
        while (d < end && n < 400) { d = Recap.addDays(d, 1, tz); n++ }
        return n
    }

    /** Short axis label for amounts: 1.250.000 -> "1,2 jt", 85.000 -> "85 rb". */
    fun shortRupiah(v: Long): String = when {
        v >= 1_000_000 -> String.format(Recap.ID, "%.1f jt", v / 1_000_000.0).replace(",0 jt", " jt")
        v >= 1_000 -> "${v / 1_000} rb"
        else -> v.toString()
    }

    /** A "nice" axis maximum (1, 2, 2.5, 5 × 10^n) at or above [max]. */
    fun niceMax(max: Long): Long {
        if (max <= 0) return 1
        var step = 1L
        while (step * 10 <= max) step *= 10
        for (m in longArrayOf(1, 2, 5, 10)) {
            val v = step * m
            if (v >= max) return v
            if (m == 2L && step * 25 / 10 >= max) return step * 25 / 10
        }
        return step * 10
    }
}
