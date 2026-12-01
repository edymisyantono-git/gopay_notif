package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class SyncLogicTest {
    private fun pay(id: String, time: Long) = Payment(id, time, 1000, null, "t", "", "p")
    private fun order(id: String, updated: Long, created: Long = updated, status: OrderStatus = OrderStatus.ANTRI) =
        Order(id, 1, created, emptyList(), PayMethod.TUNAI, status, updated = updated)

    // --- outbox ---

    @Test
    fun outboxTracksPaymentsAndNewestOrderVersion() {
        val o = Outbox().addPayment("p1").addPayment("p1").addOrders(listOf(order("o1", 10))).addOrders(listOf(order("o1", 20), order("o2", 5)))
        assertEquals(setOf("p1"), o.payments)
        assertEquals(mapOf("o1" to 20L, "o2" to 5L), o.orders)
        assertEquals(3, o.size)
        // An older update arriving late does not lower what must be delivered.
        assertEquals(20L, o.addOrders(listOf(order("o1", 15))).orders["o1"])
    }

    @Test
    fun afterPushKeepsOrdersChangedDuringThePush() {
        val o = Outbox(payments = setOf("p1", "p2"), orders = mapOf("o1" to 30L, "o2" to 10L))
        val after = o.afterPush(listOf("p1"), mapOf("o1" to 20L, "o2" to 10L))
        assertEquals(setOf("p2"), after.payments)
        assertEquals(mapOf("o1" to 30L), after.orders) // o1 changed again (30 > 20 sent)
        assertTrue(Outbox().isEmpty)
        assertFalse(Outbox(full = true).isEmpty)
    }

    @Test
    fun outboxOverflowSwitchesToFullUpload() {
        var o = Outbox()
        repeat(Outbox.MAX_ITEMS) { o = o.addPayment("p$it") }
        assertFalse(o.full)
        o = o.addPayment("one-more")
        assertTrue(o.full)
        assertEquals(0, o.size)
    }

    @Test
    fun outboxEncodesAndDecodes() {
        val o = Outbox(payments = setOf("k|1|Rp 1.000\nx", "b"), orders = mapOf("o1" to 1_700_000_000_000L), full = true)
        assertEquals(o, Outbox.decode(o.encode()))
        assertEquals(Outbox(), Outbox.decode(null))
        assertEquals(Outbox(full = true), Outbox.decode("{broken"))
    }

    @Test
    fun nextBatchPicksQueuedItemsAndDropsPrunedOnes() {
        val payments = listOf(pay("p3", 3), pay("p2", 2), pay("p1", 1))
        val orders = listOf(order("o2", 20), order("o1", 10))
        val outbox = Outbox(payments = setOf("p3", "p1", "gone"), orders = mapOf("o1" to 10L, "lost" to 5L))
        val b = SyncLogic.nextBatch(outbox, payments, orders)
        assertEquals(listOf("p1", "p3"), b.payments.map { it.id }) // oldest first
        assertEquals(listOf("o1"), b.orders.map { it.id })
        assertEquals(listOf("gone"), b.missingPayments)
        assertEquals(mapOf("lost" to 5L), b.missingOrders)
        val after = outbox.afterPush(b.sentPaymentIds, b.sentOrders)
        assertTrue(after.isEmpty)
        assertTrue(SyncLogic.nextBatch(after, payments, orders).isEmpty)
    }

    @Test
    fun nextBatchRespectsMax() {
        val payments = (1..10).map { pay("p$it", it.toLong()) }
        val b = SyncLogic.nextBatch(Outbox(payments = payments.map { it.id }.toSet()), payments, emptyList(), max = 4)
        assertEquals(4, b.payments.size)
    }

    // --- merges ---

    @Test
    fun mergePaymentsIsIdempotentAndNewestFirst() {
        val local = listOf(pay("b", 20), pay("a", 10))
        val merged = SyncLogic.mergePayments(local, listOf(pay("c", 15), pay("a", 10), pay("d", 30)))!!
        assertEquals(listOf("d", "b", "c", "a"), merged.map { it.id })
        assertNull(SyncLogic.mergePayments(merged, listOf(pay("c", 15), pay("d", 30))))
        assertNull(SyncLogic.mergePayments(merged, emptyList()))
        // Duplicates inside one page are added once.
        assertEquals(3, SyncLogic.mergePayments(local, listOf(pay("x", 1), pay("x", 1)))!!.size)
    }

    @Test
    fun mergeOrdersLastWriteWins() {
        val local = listOf(order("o1", 20, created = 1), order("o2", 10, created = 2))
        val merged = SyncLogic.mergeOrders(
            local,
            listOf(order("o1", 15, created = 1, status = OrderStatus.BATAL), order("o2", 30, created = 2, status = OrderStatus.SELESAI), order("o3", 5, created = 3)),
        )!!
        assertEquals(listOf("o3", "o2", "o1"), merged.map { it.id }) // newest created first
        assertEquals(OrderStatus.ANTRI, merged.first { it.id == "o1" }.status) // older ignored
        assertEquals(OrderStatus.SELESAI, merged.first { it.id == "o2" }.status) // newer wins
        assertNull(SyncLogic.mergeOrders(merged, listOf(order("o1", 20, created = 1, status = OrderStatus.BATAL)))) // tie keeps local
    }

    // --- menu ---

    @Test
    fun menuSteps() {
        val push = { v: Long -> SyncLogic.MenuStep.Push(v) }
        // Cashier seeds an empty server; owner phones never do.
        assertEquals(push(0), SyncLogic.menuStep(0, dirty = false, serverVersion = 0, cashier = true))
        assertEquals(SyncLogic.MenuStep.None, SyncLogic.menuStep(0, dirty = false, serverVersion = 0, cashier = false))
        // In step: nothing to do.
        assertEquals(SyncLogic.MenuStep.None, SyncLogic.menuStep(3, dirty = false, serverVersion = 3, cashier = true))
        // Server moved on: take it.
        assertEquals(SyncLogic.MenuStep.Apply, SyncLogic.menuStep(3, dirty = false, serverVersion = 5, cashier = true))
        assertEquals(SyncLogic.MenuStep.Apply, SyncLogic.menuStep(0, dirty = false, serverVersion = 5, cashier = false))
        // Local edit: send on top of the version it was based on (server answers 409 if stale).
        assertEquals(push(3), SyncLogic.menuStep(3, dirty = true, serverVersion = 3, cashier = false))
        assertEquals(push(3), SyncLogic.menuStep(3, dirty = true, serverVersion = 4, cashier = true))
        // Server reset to an older/empty database: the cashier re-seeds it.
        assertEquals(push(0), SyncLogic.menuStep(4, dirty = false, serverVersion = 0, cashier = true))
        assertEquals(push(2), SyncLogic.menuStep(4, dirty = false, serverVersion = 2, cashier = true))
        assertEquals(push(0), SyncLogic.menuStep(4, dirty = true, serverVersion = 0, cashier = true))
        assertEquals(SyncLogic.MenuStep.Apply, SyncLogic.menuStep(4, dirty = false, serverVersion = 2, cashier = false))
    }

    @Test
    fun ownerEditsMenuOnlyAfterReceivingIt() {
        assertTrue(SyncLogic.canEditMenu(cashier = true, localVersion = 0))
        assertFalse(SyncLogic.canEditMenu(cashier = false, localVersion = 0))
        assertTrue(SyncLogic.canEditMenu(cashier = false, localVersion = 1))
    }

    // --- retry and status ---

    @Test
    fun backoffDoublesUpToFiveMinutes() {
        assertEquals(0L, SyncLogic.backoffMs(0))
        assertEquals(5_000L, SyncLogic.backoffMs(1))
        assertEquals(10_000L, SyncLogic.backoffMs(2))
        assertEquals(160_000L, SyncLogic.backoffMs(6))
        assertEquals(300_000L, SyncLogic.backoffMs(7))
        assertEquals(300_000L, SyncLogic.backoffMs(100))
    }

    @Test
    fun statusLine() {
        val tz = TimeZone.getTimeZone("Asia/Jakarta")
        val t = 1_700_000_000_000L // 05:13 WIB
        assertEquals("Belum pernah sinkron", SyncLogic.statusLine(null, null, 0, false, tz))
        assertEquals("Tersinkron 05:13", SyncLogic.statusLine(t, null, 0, false, tz))
        assertEquals("Tersinkron 05:13 · 2 menunggu dikirim", SyncLogic.statusLine(t, null, 2, false, tz))
        assertEquals("Gagal sinkron: HTTP 500 (terakhir berhasil 05:13)", SyncLogic.statusLine(t, "HTTP 500", 0, false, tz))
        assertEquals("Menyinkronkan...", SyncLogic.statusLine(t, "x", 0, true, tz))
    }

    @Test
    fun menuIconGuess() {
        assertEquals("💧", MenuIcons.guess("Air Mineral"))
        assertEquals("🌶️", MenuIcons.guess("Chickroll Pedas"))
        assertEquals("🧀", MenuIcons.guess("Chickroll Keju"))
        assertEquals("🧋", MenuIcons.guess("Es Teh"))
        assertEquals("🍹", MenuIcons.guess("Es Jeruk"))
        assertEquals("🌯", MenuIcons.guess("Chickroll Original"))
        assertEquals("🥤", MenuIcons.guess("Sesuatu", "Minuman"))
        assertEquals("🧀", MenuItem("x", "Roti Keju", 1, "A").shownIcon)
        assertEquals("⭐", MenuItem("x", "Roti Keju", 1, "A", icon = "⭐").shownIcon)
    }
}
