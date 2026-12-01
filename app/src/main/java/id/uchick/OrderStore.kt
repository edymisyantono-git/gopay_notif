package id.uchick

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** POS orders, newest first, kept in orders.json in app storage (same pattern as [PaymentLog]). */
object OrderStore {
    const val RETENTION_DAYS = 400
    const val MAX_STORED = 15_000
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private val writer = Executors.newSingleThreadExecutor()
    private lateinit var file: File
    private val _orders = MutableStateFlow<List<Order>>(emptyList())
    val orders: StateFlow<List<Order>> = _orders

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "orders.json")
        _orders.value = load()
    }

    fun get(id: String): Order? = _orders.value.firstOrNull { it.id == id }

    private fun commit(list: List<Order>, local: Boolean = true) {
        val cutoff = System.currentTimeMillis() - RETENTION_DAYS * DAY_MS
        // Keep unfinished orders whatever their age; drop old finished ones.
        val pruned = list.filter { it.created >= cutoff || it.status.isAwaitingPayment }.take(MAX_STORED)
        val before = _orders.value.associateBy { it.id }
        _orders.value = pruned
        writer.execute { save(pruned) }
        // New or changed orders go to the shop database (see Sync); merges from it do not.
        if (local) pruned.filter { before[it.id] != it }.takeIf { it.isNotEmpty() }?.let(Sync::onLocalOrders)
    }

    /** Orders pulled from the shop database (owner phone): last write wins by [Order.updated]. */
    @Synchronized
    fun mergeRemote(incoming: List<Order>): Boolean {
        val merged = SyncLogic.mergeOrders(_orders.value, incoming) ?: return false
        commit(merged, local = false)
        return true
    }

    private fun replace(o: Order) {
        commit(_orders.value.map { if (it.id == o.id) o else it })
    }

    /** New cash order, paid immediately (gets its queue number now). */
    @Synchronized
    fun createCash(lines: List<OrderLine>, dineIn: Boolean, customer: String, note: String, received: Long, now: Long = System.currentTimeMillis()): Order {
        val list = _orders.value
        val o = Order(
            id = UUID.randomUUID().toString(),
            number = PosLogic.nextNumber(list, now),
            created = now,
            lines = lines,
            method = PayMethod.TUNAI,
            status = OrderStatus.ANTRI,
            dineIn = dineIn,
            customer = customer.trim(),
            note = note.trim(),
            paidAt = now,
            queue = PosLogic.nextQueue(list, now),
            cashReceived = received,
            updated = now,
        )
        commit(listOf(o) + list)
        return o
    }

    /** New QRIS order waiting for the GoPay payment (no queue number yet). */
    @Synchronized
    fun createQris(lines: List<OrderLine>, dineIn: Boolean, customer: String, note: String, now: Long = System.currentTimeMillis()): Order {
        val list = _orders.value
        val o = Order(
            id = UUID.randomUUID().toString(),
            number = PosLogic.nextNumber(list, now),
            created = now,
            lines = lines,
            method = PayMethod.QRIS,
            status = OrderStatus.MENUNGGU_QRIS,
            dineIn = dineIn,
            customer = customer.trim(),
            note = note.trim(),
        )
        commit(listOf(o) + list)
        return o
    }

    /** New customer-screen order to be paid in cash at the counter (no queue number yet). */
    @Synchronized
    fun createCashPending(lines: List<OrderLine>, dineIn: Boolean, customer: String, note: String, now: Long = System.currentTimeMillis()): Order {
        val list = _orders.value
        val o = Order(
            id = UUID.randomUUID().toString(),
            number = PosLogic.nextNumber(list, now),
            created = now,
            lines = lines,
            method = PayMethod.TUNAI,
            status = OrderStatus.MENUNGGU_TUNAI,
            dineIn = dineIn,
            customer = customer.trim(),
            note = note.trim(),
        )
        commit(listOf(o) + list)
        return o
    }

    /** "Terima tunai": the waiting cash order is paid now (see [PosLogic.payPendingCash]). */
    @Synchronized
    fun acceptCash(id: String, received: Long, now: Long = System.currentTimeMillis()): Order? {
        val o = get(id) ?: return null
        val paid = PosLogic.payPendingCash(o, received, now, PosLogic.nextQueue(_orders.value, now)) ?: return null
        replace(paid)
        return paid
    }

    /** Marks a waiting QRIS order paid; [paymentId] links the GoPay payment (null = by hand). */
    @Synchronized
    fun settleQris(id: String, paymentId: String?, now: Long = System.currentTimeMillis()): Order? {
        val o = get(id) ?: return null
        if (o.status != OrderStatus.MENUNGGU_QRIS) return null
        val paid = o.copy(
            status = OrderStatus.ANTRI,
            paidAt = now,
            queue = PosLogic.nextQueue(_orders.value, now),
            paymentId = paymentId,
            updated = now,
        )
        replace(paid)
        return paid
    }

    /**
     * Called after a GoPay payment is logged: settles the matching QRIS order, if any
     * (see [PosLogic.matchQris]). Returns the settled order.
     */
    @Synchronized
    fun onGopayPayment(p: Payment): Order? {
        val match = PosLogic.matchQris(_orders.value, p.amount, p.id, p.time) ?: return null
        Log.i("UChick", "QRIS order ${match.number} settled by payment ${p.amount}")
        return settleQris(match.id, p.id, p.time)
    }

    @Synchronized
    fun cancel(id: String) {
        val o = get(id) ?: return
        replace(PosLogic.cancelPending(o, System.currentTimeMillis()) ?: return)
    }

    /** Kitchen step: Antri -> Diproses -> Siap -> Selesai. Returns the updated order. */
    @Synchronized
    fun setStatus(id: String, status: OrderStatus): Order? {
        val o = get(id) ?: return null
        if (!o.status.isPaid || !status.isPaid) return null
        val u = o.copy(status = status, updated = System.currentTimeMillis())
        replace(u)
        return u
    }

    // --- JSON ---------------------------------------------------------------------------------

    private fun load(): List<Order> = try {
        if (!file.exists()) emptyList() else {
            val arr = JSONArray(file.readText())
            List(arr.length()) { i -> fromJson(arr.getJSONObject(i)) }
        }
    } catch (e: Exception) {
        Log.w("UChick", "orders.json unreadable", e)
        emptyList()
    }

    private fun JSONObject.longOrNull(k: String): Long? = if (isNull(k)) null else getLong(k)
    private fun JSONObject.stringOrNull(k: String): String? = if (isNull(k)) null else getString(k)

    private fun fromJson(o: JSONObject): Order {
        val lines = o.getJSONArray("lines").let { a ->
            List(a.length()) { i ->
                val l = a.getJSONObject(i)
                OrderLine(l.getString("itemId"), l.getString("name"), l.getLong("price"), l.getInt("qty"), l.optString("note"))
            }
        }
        return Order(
            id = o.getString("id"),
            number = o.getInt("number"),
            created = o.getLong("created"),
            lines = lines,
            method = runCatching { PayMethod.valueOf(o.getString("method")) }.getOrDefault(PayMethod.TUNAI),
            status = runCatching { OrderStatus.valueOf(o.getString("status")) }.getOrDefault(OrderStatus.SELESAI),
            dineIn = o.optBoolean("dineIn", true),
            customer = o.optString("customer"),
            note = o.optString("note"),
            paidAt = o.longOrNull("paidAt"),
            queue = if (o.isNull("queue")) null else o.getInt("queue"),
            cashReceived = o.longOrNull("cashReceived"),
            paymentId = o.stringOrNull("paymentId"),
            updated = o.optLong("updated", o.getLong("created")),
        )
    }

    private fun toJson(o: Order): JSONObject = JSONObject()
        .put("id", o.id).put("number", o.number).put("created", o.created)
        .put(
            "lines",
            JSONArray().apply {
                o.lines.forEach {
                    put(JSONObject().put("itemId", it.itemId).put("name", it.name).put("price", it.price).put("qty", it.qty).put("note", it.note))
                }
            },
        )
        .put("method", o.method.name).put("status", o.status.name)
        .put("dineIn", o.dineIn).put("customer", o.customer).put("note", o.note)
        .put("paidAt", o.paidAt ?: JSONObject.NULL)
        .put("queue", o.queue ?: JSONObject.NULL)
        .put("cashReceived", o.cashReceived ?: JSONObject.NULL)
        .put("paymentId", o.paymentId ?: JSONObject.NULL)
        .put("updated", o.updated)

    private fun save(list: List<Order>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }
}
