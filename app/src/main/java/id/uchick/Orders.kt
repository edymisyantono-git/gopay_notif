package id.uchick

import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/** Payment method at the POS: cash, or the shop's static GoPay QRIS sticker. */
enum class PayMethod(val label: String) { TUNAI("Tunai"), QRIS("QRIS GoPay") }

/**
 * Lifecycle of an order. A QRIS order waits in [MENUNGGU_QRIS] until the GoPay payment arrives
 * (or the cashier marks it paid / cancels it). A customer-screen order paid in cash waits in
 * [MENUNGGU_TUNAI] until the cashier takes the money ("Terima tunai") or cancels it. Only paid
 * orders get a queue number and reach the kitchen: [ANTRI] -> [DIPROSES] -> [SIAP] -> [SELESAI].
 * Stored and synced by [name]; older app versions read unknown names as SELESAI.
 */
enum class OrderStatus(val label: String) {
    MENUNGGU_QRIS("Menunggu QRIS"),
    MENUNGGU_TUNAI("Menunggu bayar tunai"),
    ANTRI("Antri"),
    DIPROSES("Diproses"),
    SIAP("Siap"),
    SELESAI("Selesai"),
    BATAL("Batal");

    val isPaid: Boolean get() = this == ANTRI || this == DIPROSES || this == SIAP || this == SELESAI

    /** Not paid yet but still open (kept whatever its age, cancellable). */
    val isAwaitingPayment: Boolean get() = this == MENUNGGU_QRIS || this == MENUNGGU_TUNAI

    /** The next kitchen step, or null when there is none. */
    val next: OrderStatus?
        get() = when (this) {
            ANTRI -> DIPROSES
            DIPROSES -> SIAP
            SIAP -> SELESAI
            else -> null
        }
}

data class OrderLine(
    val itemId: String,
    val name: String,
    val price: Long,
    val qty: Int,
    val note: String = "",
) {
    val total: Long get() = price * qty
}

data class Order(
    /** Stable unique id. */
    val id: String,
    /** Order number within its creation day (1, 2, ...), shown as [PosLogic.orderCode]. */
    val number: Int,
    val created: Long,
    val lines: List<OrderLine>,
    val method: PayMethod,
    val status: OrderStatus,
    val dineIn: Boolean = true,
    val customer: String = "",
    val note: String = "",
    /** When it became paid (cash confirmed or QRIS settled). */
    val paidAt: Long? = null,
    /** Daily queue number, assigned when paid. */
    val queue: Int? = null,
    /** Cash handed over by the customer (Tunai only). */
    val cashReceived: Long? = null,
    /** GoPay [Payment.id] that settled this QRIS order; null when marked paid by hand. */
    val paymentId: String? = null,
    /** Last status change. */
    val updated: Long = created,
) {
    val total: Long get() = lines.sumOf { it.total }
    val change: Long? get() = cashReceived?.let { it - total }
    val itemCount: Int get() = lines.sumOf { it.qty }
}

/** Totals for a set of paid orders. */
data class PosSummary(val count: Int, val tunai: Long, val qris: Long) {
    val total: Long get() = tunai + qris
}

/** Pure order rules (no Android APIs), unit-tested in PosLogicTest. */
object PosLogic {
    /** A GoPay payment only settles QRIS orders created at most this long before it. */
    const val QRIS_WINDOW_MS = 30L * 60 * 1000

    /**
     * The QRIS order a GoPay payment of [amount] settles: the oldest order still waiting for QRIS
     * with exactly that total, created within [windowMs] before [paymentTime]. Returns null when
     * the amount is unknown, nothing matches, or this payment already settled an order (a GoPay
     * payment settles at most one order).
     */
    fun matchQris(
        orders: List<Order>,
        amount: Long?,
        paymentId: String,
        paymentTime: Long,
        windowMs: Long = QRIS_WINDOW_MS,
    ): Order? {
        if (amount == null || amount <= 0) return null
        if (orders.any { it.paymentId == paymentId }) return null
        return orders
            .filter {
                it.status == OrderStatus.MENUNGGU_QRIS && it.method == PayMethod.QRIS &&
                    it.total == amount && it.paymentId == null &&
                    it.created <= paymentTime && paymentTime - it.created <= windowMs
            }
            .minByOrNull { it.created }
    }

    /** Next daily queue number for an order paid at [paidAt]: 1 + the highest queue of that local day. */
    fun nextQueue(orders: List<Order>, paidAt: Long, tz: TimeZone = TimeZone.getDefault()): Int {
        val day = Recap.startOfDay(paidAt, tz)
        val end = Recap.addDays(day, 1, tz)
        return 1 + (orders.filter { o -> o.queue != null && o.paidAt != null && o.paidAt in day until end }
            .maxOfOrNull { it.queue!! } ?: 0)
    }

    /** Next daily order number for an order created at [created]. */
    fun nextNumber(orders: List<Order>, created: Long, tz: TimeZone = TimeZone.getDefault()): Int {
        val day = Recap.startOfDay(created, tz)
        val end = Recap.addDays(day, 1, tz)
        return 1 + (orders.filter { it.created in day until end }.maxOfOrNull { it.number } ?: 0)
    }

    /** Short daily code the customer tells the cashier, e.g. "P-07" (from the daily order number). */
    fun shortCode(o: Order): String = "P-" + o.number.toString().padStart(2, '0')

    /**
     * "Terima tunai" for a customer-screen order waiting for cash: paid now, with its queue
     * number. Null when the order is not waiting for cash or [received] is not enough.
     */
    fun payPendingCash(o: Order, received: Long, now: Long, queue: Int): Order? {
        if (o.status != OrderStatus.MENUNGGU_TUNAI || !canConfirmCash(o.total, received)) return null
        return o.copy(
            method = PayMethod.TUNAI, status = OrderStatus.ANTRI, paidAt = now, queue = queue,
            cashReceived = received, updated = now,
        )
    }

    /** Cancels an order still waiting for its payment (QRIS or cash); null when not allowed. */
    fun cancelPending(o: Order, now: Long): Order? =
        if (o.status.isAwaitingPayment) o.copy(status = OrderStatus.BATAL, updated = now) else null

    /** Cart lines whose item has no price yet (price 0): checkout is blocked until it is set. */
    fun unpricedLines(lines: List<OrderLine>): List<OrderLine> = lines.filter { it.price <= 0 }

    /** Order code printed on receipts, e.g. "261201-007". */
    fun orderCode(o: Order, tz: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyMMdd", Recap.ID).apply { timeZone = tz }.format(Date(o.created)) +
            "-" + o.number.toString().padStart(3, '0')

    /** Paid orders whose payment time falls in [start, endExclusive). */
    fun summary(orders: List<Order>, start: Long, endExclusive: Long): PosSummary {
        val paid = orders.filter { it.status.isPaid && it.paidAt != null && it.paidAt in start until endExclusive }
        return PosSummary(
            count = paid.size,
            tunai = paid.filter { it.method == PayMethod.TUNAI }.sumOf { it.total },
            qris = paid.filter { it.method == PayMethod.QRIS }.sumOf { it.total },
        )
    }

    fun today(orders: List<Order>, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): PosSummary {
        val day = Recap.startOfDay(now, tz)
        return summary(orders, day, Recap.addDays(day, 1, tz))
    }

    /** Cash can be confirmed only when there is something to pay and the customer gave enough. */
    fun canConfirmCash(total: Long, received: Long?): Boolean = total > 0 && received != null && received >= total

    /** Quick cash buttons: exact amount, then the usual notes that cover the total. */
    fun cashSuggestions(total: Long): List<Long> =
        (listOf(total) + listOf(20_000L, 50_000L, 100_000L).filter { it > total }).distinct()
}
