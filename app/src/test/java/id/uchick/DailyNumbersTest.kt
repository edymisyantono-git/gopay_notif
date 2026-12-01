package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DailyNumbersTest {
    private val zone = TimeZone.getTimeZone("Asia/Jakarta")

    private fun at(day: Int, hour: Int, minute: Int): Long = Calendar.getInstance(zone).apply {
        clear(); set(2026, Calendar.DECEMBER, day, hour, minute)
    }.timeInMillis

    private fun pay(id: String, time: Long) = Payment(id, time, 1_000, "Toko", "t", "x", "p")

    @Test
    fun numbersRestartEachDayAndNewestIsHighest() {
        // Newest first, like PaymentLog.items.
        val list = listOf(
            pay("d2-b", at(2, 9, 30)),
            pay("d2-a", at(2, 0, 5)),
            pay("d1-c", at(1, 23, 59)),
            pay("d1-b", at(1, 12, 0)),
            pay("d1-a", at(1, 8, 0)),
        )
        val n = dailyNumbers(list, zone)
        assertEquals(mapOf("d1-a" to 1, "d1-b" to 2, "d1-c" to 3, "d2-a" to 1, "d2-b" to 2), n)
    }

    @Test
    fun emptyList() {
        assertEquals(emptyMap<String, Int>(), dailyNumbers(emptyList<Payment>(), zone))
    }
}
