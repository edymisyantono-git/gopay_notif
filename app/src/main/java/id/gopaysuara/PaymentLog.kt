package id.gopaysuara

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale

data class Payment(
    /** Dedup key: notification key + its `when` + text, so a re-posted notification is spoken once. */
    val id: String,
    val time: Long,
    val amount: Long?,
    val merchant: String?,
    val title: String,
    val text: String,
    val pkg: String,
)

/** Newest-first payment history kept in a small JSON file in app storage. */
object PaymentLog {
    /** Enough for a busy day's total; the screen shows only the latest [SHOWN]. */
    private const val MAX_STORED = 500
    const val SHOWN = 50

    private lateinit var file: File
    private val _items = MutableStateFlow<List<Payment>>(emptyList())
    val items: StateFlow<List<Payment>> = _items

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "payments.json")
        _items.value = load()
    }

    /** Returns false when this notification was already recorded. */
    @Synchronized
    fun add(p: Payment): Boolean {
        if (_items.value.any { it.id == p.id }) return false
        val list = (listOf(p) + _items.value).take(MAX_STORED)
        _items.value = list
        save(list)
        return true
    }

    fun today(list: List<Payment>, now: Long = System.currentTimeMillis()): Pair<Long, Int> {
        val start = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val todays = list.filter { it.time >= start }
        return todays.sumOf { it.amount ?: 0L } to todays.size
    }

    private fun load(): List<Payment> = try {
        if (!file.exists()) emptyList() else {
            val arr = JSONArray(file.readText())
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Payment(
                    id = o.getString("id"),
                    time = o.getLong("time"),
                    amount = if (o.isNull("amount")) null else o.getLong("amount"),
                    merchant = if (o.isNull("merchant")) null else o.getString("merchant"),
                    title = o.optString("title"),
                    text = o.optString("text"),
                    pkg = o.optString("pkg"),
                )
            }
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun save(list: List<Payment>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject()
                    .put("id", p.id).put("time", p.time)
                    .put("amount", p.amount ?: JSONObject.NULL)
                    .put("merchant", p.merchant ?: JSONObject.NULL)
                    .put("title", p.title).put("text", p.text).put("pkg", p.pkg),
            )
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }
}

fun formatRupiah(amount: Long): String =
    "Rp " + String.format(Locale.US, "%,d", amount).replace(',', '.')
