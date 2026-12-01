package id.uchick

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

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
    /**
     * Kept for the recap screen: about a year of a small shop's payments (entries older than
     * [RETENTION_DAYS] are dropped), with a hard cap so the file stays a few MB at most.
     * The main screen still shows only the latest [SHOWN].
     */
    const val RETENTION_DAYS = 400
    const val MAX_STORED = 20_000
    const val SHOWN = 50
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Writes happen off the caller's thread, one at a time and in order. */
    private val writer = Executors.newSingleThreadExecutor()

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
        val list = prune(listOf(p) + _items.value)
        _items.value = list
        writer.execute { save(list) }
        Sync.onLocalPayment(p)
        return true
    }

    /**
     * Payments pulled from the shop database (owner phone). Idempotent by id; never announced,
     * forwarded or matched to orders. Returns how many were new.
     */
    @Synchronized
    fun mergeRemote(incoming: List<Payment>): Int {
        val merged = SyncLogic.mergePayments(_items.value, incoming) ?: return 0
        val list = prune(merged)
        val added = list.size - _items.value.size
        _items.value = list
        writer.execute { save(list) }
        return added
    }

    /** Drops entries past the retention window and beyond the hard cap (list is newest first). */
    fun prune(list: List<Payment>, now: Long = System.currentTimeMillis()): List<Payment> {
        val cutoff = now - RETENTION_DAYS * DAY_MS
        return list.asSequence().filter { it.time >= cutoff }.take(MAX_STORED).toList()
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
            }.let { prune(it) }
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

/**
 * Sequence number of each payment within its own (local) day: the day's first payment is 1,
 * so the newest payment of today has the highest number. Keyed by [Payment.id].
 */
fun dailyNumbers(list: List<Payment>, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Map<String, Int> {
    val cal = Calendar.getInstance(zone)
    val perDay = HashMap<Int, Int>()
    val out = HashMap<String, Int>(list.size * 2)
    for (p in list.sortedBy { it.time }) {
        cal.timeInMillis = p.time
        val day = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        val n = (perDay[day] ?: 0) + 1
        perDay[day] = n
        out[p.id] = n
    }
    return out
}

fun formatRupiah(amount: Long): String =
    "Rp " + String.format(Locale.US, "%,d", amount).replace(',', '.')
