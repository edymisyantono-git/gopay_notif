package id.uchick

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * An order being put together: [Cart] at the counter, [KioskCart] on the customer screen. Kept in
 * objects (not screen state) so it survives leaving the screen, e.g. to check the queue.
 */
open class CartState {
    val lines = mutableStateListOf<OrderLine>()
    var dineIn by mutableStateOf(true)
    var customer by mutableStateOf("")
    var note by mutableStateOf("")

    val total: Long get() = lines.sumOf { it.total }
    val count: Int get() = lines.sumOf { it.qty }

    fun qtyOf(itemId: String) = lines.filter { it.itemId == itemId }.sumOf { it.qty }

    fun add(item: MenuItem) {
        val i = lines.indexOfFirst { it.itemId == item.id }
        if (i >= 0) lines[i] = lines[i].copy(qty = lines[i].qty + 1)
        else lines += OrderLine(item.id, item.displayName, item.price, 1)
    }

    fun change(index: Int, delta: Int) {
        val l = lines.getOrNull(index) ?: return
        val q = l.qty + delta
        if (q <= 0) lines.removeAt(index) else lines[index] = l.copy(qty = q)
    }

    fun setNote(index: Int, note: String) {
        lines.getOrNull(index)?.let { lines[index] = it.copy(note = note.trim()) }
    }

    fun clear() {
        lines.clear(); dineIn = true; customer = ""; note = ""
    }

    /** Lines without a price (menu item still at 0): checkout must wait. */
    val unpriced: List<OrderLine> get() = PosLogic.unpricedLines(lines)

    /** Puts a cancelled order back into the cart so it can be paid another way. */
    fun restore(o: Order) {
        clear()
        lines.addAll(o.lines)
        dineIn = o.dineIn; customer = o.customer; note = o.note
    }
}

/** The cashier's cart. */
object Cart : CartState()

/** The customer screen's own cart (the cashier's cart is left alone while customers order). */
object KioskCart : CartState()

/** POS actions used by the screens and by [PaymentListenerService]. */
object Pos {
    fun init(ctx: Context) {
        PosPrefs.init(ctx)
        MenuStore.init(ctx)
        OrderStore.init(ctx)
        PosPrinter.init(ctx)
    }

    /** Cash confirmed: the order is paid, gets its queue number and is printed. */
    fun payCash(received: Long): Order {
        val o = OrderStore.createCash(Cart.lines.toList(), Cart.dineIn, Cart.customer, Cart.note, received)
        Cart.clear()
        PosPrinter.onPaid(o)
        return o
    }

    /** QRIS chosen: the order waits for the GoPay payment notification. */
    fun startQris(): Order {
        val o = OrderStore.createQris(Cart.lines.toList(), Cart.dineIn, Cart.customer, Cart.note)
        Cart.clear()
        return o
    }

    /** Customer screen, QRIS chosen: waits for the GoPay payment like a cashier QRIS order. */
    fun kioskQris(cart: CartState = KioskCart): Order {
        val o = OrderStore.createQris(cart.lines.toList(), cart.dineIn, cart.customer, cart.note)
        cart.clear()
        return o
    }

    /** Customer screen, "Tunai di kasir": waits for the cashier ([acceptPendingCash]). */
    fun kioskCash(cart: CartState = KioskCart): Order {
        val o = OrderStore.createCashPending(cart.lines.toList(), cart.dineIn, cart.customer, cart.note)
        cart.clear()
        return o
    }

    /** Cashier took the money for a customer-screen order: paid, queue number, receipts. */
    fun acceptPendingCash(id: String, received: Long): Order? =
        OrderStore.acceptCash(id, received)?.also { PosPrinter.onPaid(it) }

    /** Cancels an order still waiting for payment (QRIS or cash). */
    fun cancelPending(id: String) = OrderStore.cancel(id)

    /** "Tandai lunas": the cashier saw the payment arrive in GoPay Merchant. */
    fun markQrisPaid(id: String): Order? = OrderStore.settleQris(id, null)?.also { PosPrinter.onPaid(it) }

    fun cancelQris(id: String, restoreCart: Boolean) {
        val o = OrderStore.get(id) ?: return
        OrderStore.cancel(id)
        if (restoreCart && Cart.lines.isEmpty()) Cart.restore(o)
    }

    /** After a GoPay payment is logged (any thread). */
    fun onGopayPayment(p: Payment) {
        try {
            OrderStore.onGopayPayment(p)?.let { PosPrinter.onPaid(it) }
        } catch (e: Exception) {
            // The POS must never break payment announcements.
            android.util.Log.w("UChick", "POS QRIS match failed", e)
        }
    }

    fun setStatus(id: String, status: OrderStatus, announce: Boolean = true) {
        val o = OrderStore.setStatus(id, status) ?: return
        if (announce && status == OrderStatus.SIAP && PosPrefs.announceReady && o.queue != null) announceReady(o.queue)
    }

    fun announceReady(queue: Int) {
        Announcer.announce(Phrases.queueReady(queue), 1, Prefs.chime, VoiceClips.queueTokens(queue))
    }
}
