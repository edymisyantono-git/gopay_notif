package id.uchick

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/**
 * Wire format of the shop database on the Pi (pi/sync/sync_server.py). Pure JVM (uses
 * [MiniJson], not org.json), unit-tested in SyncProtocolTest.
 */
object SyncProtocol {
    /** Path prefix under the relay server (Tailscale Funnel) where the sync server lives. */
    const val PATH = "/sync"

    fun baseUrl(server: String): String = server.trim().trimEnd('/') + PATH

    /**
     * Bearer token for a normalized pairing code (as [Relay.normalize] returns it, with dashes).
     * Keeps the historical "gopaysuara" prefix, like [Relay]'s topic and key.
     */
    fun token(code: String): String =
        MessageDigest.getInstance("SHA-256").digest("gopaysuara/sync/$code".toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    // --- documents ---------------------------------------------------------------------------

    fun paymentToMap(p: Payment): Map<String, Any?> = linkedMapOf(
        "id" to p.id, "time" to p.time, "amount" to p.amount, "merchant" to p.merchant,
        "title" to p.title, "text" to p.text, "pkg" to p.pkg,
    )

    fun paymentFromMap(m: Map<String, Any?>): Payment = Payment(
        id = m.str("id"), time = m.long("time"), amount = m.longOrNull("amount"), merchant = m.strOrNull("merchant"),
        title = m.strOr("title"), text = m.strOr("text"), pkg = m.strOr("pkg"),
    )

    /** Same field names as orders.json on the phone. */
    fun orderToMap(o: Order): Map<String, Any?> = linkedMapOf(
        "id" to o.id, "number" to o.number, "created" to o.created,
        "lines" to o.lines.map { linkedMapOf("itemId" to it.itemId, "name" to it.name, "price" to it.price, "qty" to it.qty, "note" to it.note) },
        "method" to o.method.name, "status" to o.status.name, "dineIn" to o.dineIn,
        "customer" to o.customer, "note" to o.note, "paidAt" to o.paidAt, "queue" to o.queue,
        "cashReceived" to o.cashReceived, "paymentId" to o.paymentId, "updated" to o.updated,
    )

    fun orderFromMap(m: Map<String, Any?>): Order {
        val created = m.long("created")
        return Order(
            id = m.str("id"),
            number = m.long("number").toInt(),
            created = created,
            lines = (m["lines"] ?: emptyList<Any?>()).jsonList().map {
                val l = it.jsonObj()
                OrderLine(l.str("itemId"), l.strOr("name"), l.long("price"), l.long("qty").toInt(), l.strOr("note"))
            },
            method = runCatching { PayMethod.valueOf(m.str("method")) }.getOrDefault(PayMethod.TUNAI),
            status = runCatching { OrderStatus.valueOf(m.str("status")) }.getOrDefault(OrderStatus.SELESAI),
            dineIn = m.bool("dineIn", true),
            customer = m.strOr("customer"),
            note = m.strOr("note"),
            paidAt = m.longOrNull("paidAt"),
            queue = m.longOrNull("queue")?.toInt(),
            cashReceived = m.longOrNull("cashReceived"),
            paymentId = m.strOrNull("paymentId"),
            updated = m.longOrNull("updated") ?: created,
        )
    }

    fun menuToMap(menu: Menu): Map<String, Any?> = linkedMapOf(
        "categories" to menu.categories,
        "items" to menu.items.map {
            linkedMapOf("id" to it.id, "name" to it.name, "price" to it.price, "category" to it.category, "active" to it.active, "icon" to it.icon)
        },
    )

    fun menuFromMap(m: Map<String, Any?>): Menu = Menu(
        categories = (m["categories"] ?: emptyList<Any?>()).jsonList().mapNotNull { it as? String },
        items = (m["items"] ?: emptyList<Any?>()).jsonList().map {
            val x = it.jsonObj()
            MenuItem(x.str("id"), x.str("name"), x.long("price"), x.str("category"), x.bool("active", true), x.strOr("icon"))
        },
    )

    // --- requests ----------------------------------------------------------------------------

    fun encodePush(device: String, payments: List<Payment>, orders: List<Order>): String = MiniJson.write(
        linkedMapOf(
            "device" to device,
            "payments" to payments.map(::paymentToMap),
            "orders" to orders.map { linkedMapOf("id" to it.id, "updated_at" to it.updated, "json" to orderToMap(it)) },
        ),
    )

    fun encodeMenuPut(baseVersion: Long, menu: Menu, device: String): String =
        MiniJson.write(linkedMapOf("base_version" to baseVersion, "json" to menuToMap(menu), "device" to device))

    // --- responses ---------------------------------------------------------------------------

    data class MenuDoc(val menu: Menu, val version: Long, val updatedAt: Long, val device: String)

    data class PullPage(
        val seq: Long,
        val more: Boolean,
        val payments: List<Payment>,
        val orders: List<Order>,
        val menu: MenuDoc?,
        /** Orders the phone could not read (newer app version?); skipped, not fatal. */
        val skipped: Int = 0,
    )

    /** Server's view of the menu: its version (0 = none yet) and the document when sent. */
    data class MenuState(val version: Long, val doc: MenuDoc?)

    fun decodeMenuDoc(v: Any?): MenuDoc? {
        val m = v as? Map<*, *> ?: return null
        @Suppress("UNCHECKED_CAST")
        val o = m as Map<String, Any?>
        return MenuDoc(menuFromMap(o["json"].jsonObj()), o.long("version"), o.longOrNull("updated_at") ?: 0, o.strOr("device"))
    }

    fun decodePushSeq(text: String): Long = MiniJson.parse(text).jsonObj().long("seq")

    fun decodePull(text: String): PullPage {
        val o = MiniJson.parse(text).jsonObj()
        var skipped = 0
        val orders = (o["orders"] ?: emptyList<Any?>()).jsonList().mapNotNull {
            try {
                orderFromMap(it.jsonObj()["json"].jsonObj())
            } catch (e: Exception) {
                skipped++
                null
            }
        }
        return PullPage(
            seq = o.long("seq"),
            more = o.bool("more", false),
            payments = (o["payments"] ?: emptyList<Any?>()).jsonList().map { paymentFromMap(it.jsonObj()) },
            orders = orders,
            menu = decodeMenuDoc(o["menu"]),
            skipped = skipped,
        )
    }

    /** GET /menu and the body of a 409 from PUT /menu. */
    fun decodeMenuState(text: String): MenuState {
        val o = MiniJson.parse(text).jsonObj()
        val doc = decodeMenuDoc(o["menu"])
        return MenuState(o.longOrNull("version") ?: doc?.version ?: 0, doc)
    }
}

/**
 * Local list of what the cashier still has to send. Payments are immutable, so their id is
 * enough; orders change, so we remember the newest `updated` we have to deliver. [full] means
 * "send everything" (first sync, new server, or the outbox overflowed while offline).
 */
data class Outbox(
    val payments: Set<String> = emptySet(),
    val orders: Map<String, Long> = emptyMap(),
    val full: Boolean = false,
) {
    companion object {
        /** Beyond this many queued items we switch to one full (idempotent) upload instead. */
        const val MAX_ITEMS = 5_000

        fun decode(text: String?): Outbox = try {
            if (text.isNullOrBlank()) Outbox() else {
                val o = MiniJson.parse(text).jsonObj()
                Outbox(
                    payments = (o["payments"] ?: emptyList<Any?>()).jsonList().mapNotNull { it as? String }.toSet(),
                    orders = (o["orders"] as? Map<*, *>).orEmpty().entries
                        .mapNotNull { (k, v) -> (k as? String)?.let { key -> (v as? Number)?.let { key to it.toLong() } } }.toMap(),
                    full = o.bool("full", false),
                )
            }
        } catch (e: Exception) {
            // Unreadable outbox: upload everything again (the server ignores duplicates).
            Outbox(full = true)
        }
    }

    val size: Int get() = payments.size + orders.size
    val isEmpty: Boolean get() = !full && payments.isEmpty() && orders.isEmpty()

    fun encode(): String = MiniJson.write(linkedMapOf("payments" to payments.toList(), "orders" to orders, "full" to full))

    fun addPayment(id: String): Outbox = capped(copy(payments = payments + id))

    fun addOrders(changed: List<Order>): Outbox {
        if (changed.isEmpty()) return this
        val m = orders.toMutableMap()
        for (o in changed) m[o.id] = maxOf(m[o.id] ?: Long.MIN_VALUE, o.updated)
        return capped(copy(orders = m))
    }

    private fun capped(o: Outbox): Outbox = if (o.size > MAX_ITEMS) Outbox(full = true) else o

    /**
     * After the server accepted [sentPayments] and [sentOrders] (id -> updated sent). An order
     * changed again meanwhile (newer `updated` queued) stays in the outbox.
     */
    fun afterPush(sentPayments: Collection<String>, sentOrders: Map<String, Long>): Outbox = copy(
        payments = payments - sentPayments.toSet(),
        orders = orders.filter { (id, updated) -> val sent = sentOrders[id]; sent == null || updated > sent },
    )
}

/** Pure sync decisions and merges (no Android, no network), unit-tested in SyncLogicTest. */
object SyncLogic {
    const val BATCH = 300

    data class Batch(
        val payments: List<Payment>,
        val orders: List<Order>,
        /** Queued ids no longer stored locally (pruned); just dropped from the outbox. */
        val missingPayments: List<String>,
        val missingOrders: Map<String, Long>,
    ) {
        val isEmpty: Boolean get() = payments.isEmpty() && orders.isEmpty() && missingPayments.isEmpty() && missingOrders.isEmpty()
        val sentPaymentIds: List<String> get() = payments.map { it.id } + missingPayments
        val sentOrders: Map<String, Long> get() = orders.associate { it.id to it.updated } + missingOrders
    }

    /** Next batch of queued items (at most [max] payments + [max] orders), oldest first. */
    fun nextBatch(outbox: Outbox, payments: List<Payment>, orders: List<Order>, max: Int = BATCH): Batch {
        val byId = payments.associateBy { it.id }
        val queued = outbox.payments.take(max)
        val ps = queued.mapNotNull { byId[it] }.sortedBy { it.time }
        val missingP = queued.filter { it !in byId }
        val ordersById = orders.associateBy { it.id }
        val queuedO = outbox.orders.entries.take(max)
        val os = queuedO.mapNotNull { ordersById[it.key] }.sortedBy { it.updated }
        val missingO = queuedO.filter { it.key !in ordersById }.associate { it.key to it.value }
        return Batch(ps, os, missingP, missingO)
    }

    /**
     * Payments merged from the shop database, newest first. Idempotent by id: an id already
     * present is not added again (and the local copy is kept). Null when nothing changed.
     */
    fun mergePayments(local: List<Payment>, incoming: List<Payment>): List<Payment>? {
        if (incoming.isEmpty()) return null
        val known = HashSet<String>(local.size * 2).apply { local.forEach { add(it.id) } }
        val fresh = incoming.filter { known.add(it.id) }
        if (fresh.isEmpty()) return null
        return (local + fresh).sortedByDescending { it.time }
    }

    /** Orders merged last-write-wins by `updated` (ties keep the local copy), newest created first. Null when unchanged. */
    fun mergeOrders(local: List<Order>, incoming: List<Order>): List<Order>? {
        if (incoming.isEmpty()) return null
        val map = LinkedHashMap<String, Order>(local.size * 2)
        local.forEach { map[it.id] = it }
        var changed = false
        for (o in incoming) {
            val cur = map[o.id]
            if (cur == null || o.updated > cur.updated) {
                map[o.id] = o
                changed = true
            }
        }
        if (!changed) return null
        return map.values.sortedByDescending { it.created }
    }

    /** What to do with the menu after learning the server's version. */
    sealed class MenuStep {
        data object None : MenuStep()
        /** Send the local menu as the next version of [baseVersion]. */
        data class Push(val baseVersion: Long) : MenuStep()
        /** Take the server's menu. */
        data object Apply : MenuStep()
    }

    /**
     * [localVersion]: server version the local menu is based on (0 = never synced).
     * [dirty]: edited on this phone and not yet accepted by the server.
     * [cashier]: the cashier phone owns the initial menu; owner phones never seed the server.
     */
    fun menuStep(localVersion: Long, dirty: Boolean, serverVersion: Long, cashier: Boolean): MenuStep = when {
        dirty -> when {
            // Server database was reset/restored to an older state: offer our menu on top of it.
            serverVersion < localVersion && (cashier || serverVersion > 0) -> MenuStep.Push(serverVersion)
            // Equal: normal edit. Greater: someone else changed it; the server answers 409.
            else -> MenuStep.Push(localVersion)
        }
        serverVersion == 0L -> if (cashier) MenuStep.Push(0) else MenuStep.None
        cashier && serverVersion < localVersion -> MenuStep.Push(serverVersion)
        serverVersion != localVersion -> MenuStep.Apply
        else -> MenuStep.None
    }

    /** Owner phones may edit the menu only once they hold the shop's menu from the server. */
    fun canEditMenu(cashier: Boolean, localVersion: Long): Boolean = cashier || localVersion > 0

    /** Delay before the next retry after [failures] failed attempts in a row: 5 s doubling up to 5 min. */
    fun backoffMs(failures: Int): Long = if (failures <= 0) 0 else minOf(5_000L shl minOf(failures - 1, 10), 300_000L)

    /** One-line status, e.g. "Tersinkron 14:05 · 3 menunggu". */
    fun statusLine(lastOk: Long?, error: String?, pending: Int, running: Boolean, tz: TimeZone = TimeZone.getDefault()): String {
        val time = lastOk?.let { SimpleDateFormat("HH:mm", Recap.ID).apply { timeZone = tz }.format(Date(it)) }
        val head = when {
            running -> "Menyinkronkan..."
            error != null -> "Gagal sinkron: $error" + (time?.let { " (terakhir berhasil $it)" } ?: "")
            time != null -> "Tersinkron $time"
            else -> "Belum pernah sinkron"
        }
        return if (pending > 0) "$head · $pending menunggu dikirim" else head
    }
}
