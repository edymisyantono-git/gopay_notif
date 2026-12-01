package id.uchick

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One day of the recap; [dayStart] is local midnight. */
data class DayTotal(val dayStart: Long, val count: Int, val total: Long)

data class RecapResult(
    /** Local midnight of the first day. */
    val start: Long,
    /** Local midnight after the last day (exclusive). */
    val endExclusive: Long,
    val total: Long,
    val count: Int,
    /** Only days with at least one payment, newest first. */
    val days: List<DayTotal>,
    /** Every payment in the range, newest first (for the detail list in the shared text). */
    val payments: List<Payment> = emptyList(),
)

/**
 * Date-range recap over the payment log. Pure JVM (java.util only, no Android APIs), so it is
 * unit-tested directly. Days are local calendar days in [tz].
 */
object Recap {
    enum class Preset(val label: String) {
        TODAY("Hari ini"),
        YESTERDAY("Kemarin"),
        LAST_7_DAYS("7 hari terakhir"),
        THIS_MONTH("Bulan ini"),
        LAST_MONTH("Bulan lalu"),
    }

    val ID: Locale = Locale.forLanguageTag("id-ID")

    fun startOfDay(time: Long, tz: TimeZone = TimeZone.getDefault()): Long = cal(time, tz).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Local midnight [days] calendar days after the day containing [time] (DST-safe). */
    fun addDays(time: Long, days: Int, tz: TimeZone = TimeZone.getDefault()): Long =
        cal(startOfDay(time, tz), tz).apply { add(Calendar.DAY_OF_MONTH, days) }.timeInMillis

    /**
     * Totals for the payments from the start of [firstDay]'s day to the end of [lastDay]'s day.
     * Both arguments may be any instant within the day; they are swapped if given in reverse.
     */
    fun compute(
        payments: List<Payment>,
        firstDay: Long,
        lastDay: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): RecapResult {
        val start = startOfDay(minOf(firstDay, lastDay), tz)
        val end = addDays(maxOf(firstDay, lastDay), 1, tz)
        val inRange = payments.filter { it.time in start until end }
        val days = inRange
            .groupBy { startOfDay(it.time, tz) }
            .map { (day, list) -> DayTotal(day, list.size, list.sumOf { it.amount ?: 0L }) }
            .sortedByDescending { it.dayStart }
        return RecapResult(start, end, inRange.sumOf { it.amount ?: 0L }, inRange.size, days, inRange.sortedByDescending { it.time })
    }

    /** (first day, last day) as local midnights for a quick-pick preset. */
    fun presetRange(preset: Preset, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): Pair<Long, Long> {
        val today = startOfDay(now, tz)
        return when (preset) {
            Preset.TODAY -> today to today
            Preset.YESTERDAY -> addDays(today, -1, tz).let { it to it }
            Preset.LAST_7_DAYS -> addDays(today, -6, tz) to today
            Preset.THIS_MONTH -> firstOfMonth(today, 0, tz) to today
            Preset.LAST_MONTH -> firstOfMonth(today, -1, tz) to addDays(firstOfMonth(today, 0, tz), -1, tz)
        }
    }

    /** Human range such as "1 Des 2026 – 7 Des 2026", or a single date for a one-day range. */
    fun rangeLabel(r: RecapResult, tz: TimeZone = TimeZone.getDefault()): String {
        val f = dateFormat("d MMM yyyy", tz)
        val first = f.format(Date(r.start))
        val last = f.format(Date(addDays(r.endExclusive, -1, tz)))
        return if (first == last) first else "$first – $last"
    }

    fun dayLabel(dayStart: Long, tz: TimeZone = TimeZone.getDefault()): String =
        dateFormat("EEE, d MMM yyyy", tz).format(Date(dayStart))

    /** "QRIS statis" / "QRIS dinamis" from a GoPay notification title, else the title itself. */
    fun paymentKind(title: String): String =
        Regex("""QRIS(\s+(statis|dinamis))?""", RegexOption.IGNORE_CASE).find(title)?.value?.let { m ->
            "QRIS" + m.drop(4).lowercase(ID)
        } ?: title.ifBlank { "-" }

    /**
     * Plain-text recap for the share sheet (WhatsApp etc.): summary, per-day totals, and every
     * transaction (daily number, time, amount, QR type) so it can be checked line by line against
     * the GoPay Merchant history. Newest first, like GoPay Merchant.
     */
    fun shareText(r: RecapResult, appName: String = "UChick", tz: TimeZone = TimeZone.getDefault()): String = buildString {
        appendLine("*Rekap pembayaran $appName*")
        appendLine(rangeLabel(r, tz))
        appendLine()
        appendLine("*RINGKASAN*")
        appendLine("Total: ${formatRupiah(r.total)}")
        appendLine("Transaksi: ${r.count}")
        if (r.days.isEmpty()) return@buildString
        appendLine()
        appendLine("*PER HARI*")
        for (d in r.days) appendLine("${dayLabel(d.dayStart, tz)}: ${d.count} trx, ${formatRupiah(d.total)}")

        appendLine()
        appendLine("*DETAIL TRANSAKSI*")
        val numbers = dailyNumbers(r.payments, tz)
        val time = dateFormat("HH:mm:ss", tz)
        for ((day, list) in r.payments.groupBy { startOfDay(it.time, tz) }) {
            appendLine()
            appendLine("${dayLabel(day, tz)} (${list.size} trx)")
            for (p in list) {
                val amount = p.amount?.let(::formatRupiah) ?: "nominal tidak terbaca"
                appendLine("#${numbers[p.id]}  ${time.format(Date(p.time))}  $amount  ${paymentKind(p.title)}")
            }
        }
    }.trimEnd()

    /** Local midnight -> UTC midnight of the same calendar date (what Material3 date pickers use). */
    fun toPickerMillis(localDay: Long, tz: TimeZone = TimeZone.getDefault()): Long {
        val c = cal(localDay, tz)
        return Calendar.getInstance(UTC, ID).apply {
            clear()
            set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }

    /** Inverse of [toPickerMillis]: UTC midnight from a date picker -> local midnight of that date. */
    fun fromPickerMillis(utcDay: Long, tz: TimeZone = TimeZone.getDefault()): Long {
        val u = cal(utcDay, UTC)
        return Calendar.getInstance(tz, ID).apply {
            clear()
            set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }

    private val UTC: TimeZone = TimeZone.getTimeZone("UTC")

    private fun firstOfMonth(time: Long, monthOffset: Int, tz: TimeZone): Long = cal(time, tz).apply {
        set(Calendar.DAY_OF_MONTH, 1)
        add(Calendar.MONTH, monthOffset)
    }.timeInMillis

    private fun cal(time: Long, tz: TimeZone): Calendar =
        Calendar.getInstance(tz, ID).apply { timeInMillis = time }

    private fun dateFormat(pattern: String, tz: TimeZone) =
        SimpleDateFormat(pattern, ID).apply { timeZone = tz }
}
