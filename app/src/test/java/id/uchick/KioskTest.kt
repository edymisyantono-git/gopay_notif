package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskTest {
    private val cfg = KioskConfig()
    private val t0 = 1_000_000L

    // --- idle / countdown rules ------------------------------------------------------------------

    @Test
    fun welcomeNeverTimesOut() {
        assertEquals(KioskTick.None, KioskRules.tick(KioskStage.WELCOME, t0 + 3_600_000, t0, t0, cfg))
    }

    @Test
    fun idleAskThenReset() {
        for (stage in listOf(KioskStage.MENU, KioskStage.CHECKOUT)) {
            assertEquals(KioskTick.None, KioskRules.tick(stage, t0 + 59_999, t0, t0, cfg))
            assertEquals(KioskTick.AskStillHere(10), KioskRules.tick(stage, t0 + 60_000, t0, t0, cfg))
            assertEquals(KioskTick.AskStillHere(1), KioskRules.tick(stage, t0 + 69_500, t0, t0, cfg))
            assertEquals(KioskTick.Reset, KioskRules.tick(stage, t0 + 70_000, t0, t0, cfg))
        }
    }

    @Test
    fun touchRestartsIdle() {
        val touched = t0 + 50_000
        assertEquals(KioskTick.None, KioskRules.tick(KioskStage.MENU, t0 + 100_000, touched, t0, cfg))
        assertEquals(KioskTick.AskStillHere(10), KioskRules.tick(KioskStage.MENU, touched + 60_000, touched, t0, cfg))
        // Entering a stage counts as activity even if the last touch is older.
        assertEquals(KioskTick.None, KioskRules.tick(KioskStage.CHECKOUT, t0 + 90_000, t0, t0 + 40_000, cfg))
    }

    @Test
    fun qrisUsesPaymentCountdownNotIdle() {
        val c = KioskRules.config(60, 5)
        // No touches for 4 minutes: still counting down, no "Masih di sini?".
        assertEquals(KioskTick.Countdown(60), KioskRules.tick(KioskStage.QRIS_WAIT, t0 + 240_000, t0, t0, c))
        assertEquals(KioskTick.Countdown(300), KioskRules.tick(KioskStage.QRIS_WAIT, t0, t0, t0, c))
        assertEquals(KioskTick.QrisExpired, KioskRules.tick(KioskStage.QRIS_WAIT, t0 + 300_000, t0, t0, c))
    }

    @Test
    fun finalScreensReturnToWelcome() {
        assertEquals(KioskTick.Countdown(15), KioskRules.tick(KioskStage.PAID, t0, t0, t0, cfg))
        assertEquals(KioskTick.Done, KioskRules.tick(KioskStage.PAID, t0 + 15_000, t0, t0, cfg))
        assertEquals(KioskTick.Countdown(20), KioskRules.tick(KioskStage.CASH_WAIT, t0, t0, t0, cfg))
        assertEquals(KioskTick.Done, KioskRules.tick(KioskStage.CASH_WAIT, t0 + 20_000, t0, t0, cfg))
    }

    @Test
    fun configIsClamped() {
        assertEquals(KioskRules.MIN_IDLE_S * 1000L, KioskRules.config(1, 5).idleMs)
        assertEquals(KioskRules.MAX_IDLE_S * 1000L, KioskRules.config(99_999, 5).idleMs)
        assertEquals(60_000L, KioskRules.config(60, 0).qrisMs)
        assertEquals(15 * 60_000L, KioskRules.config(60, 100).qrisMs)
    }

    @Test
    fun orderStatusMovesTheQrisScreen() {
        assertEquals(KioskStage.PAID, KioskRules.afterOrderStatus(KioskStage.QRIS_WAIT, OrderStatus.ANTRI))
        assertEquals(KioskStage.PAID, KioskRules.afterOrderStatus(KioskStage.QRIS_WAIT, OrderStatus.SIAP))
        assertEquals(KioskStage.WELCOME, KioskRules.afterOrderStatus(KioskStage.QRIS_WAIT, OrderStatus.BATAL))
        assertEquals(KioskStage.WELCOME, KioskRules.afterOrderStatus(KioskStage.QRIS_WAIT, null))
        assertNull(KioskRules.afterOrderStatus(KioskStage.QRIS_WAIT, OrderStatus.MENUNGGU_QRIS))
        // Other stages ignore status changes (cash screen leaves on its own timer).
        assertNull(KioskRules.afterOrderStatus(KioskStage.CASH_WAIT, OrderStatus.ANTRI))
        assertNull(KioskRules.afterOrderStatus(KioskStage.PAID, OrderStatus.SELESAI))
    }

    @Test
    fun clockText() {
        assertEquals("5:00", KioskRules.clock(300))
        assertEquals("0:09", KioskRules.clock(9))
        assertEquals("0:00", KioskRules.clock(-3))
    }

    // --- PINs ------------------------------------------------------------------------------------

    @Test
    fun cashierPinRules() {
        assertNull(CashierPin.problem("4829"))
        assertNotNull(CashierPin.problem("482"))
        assertNotNull(CashierPin.problem("48291"))
        assertNotNull(CashierPin.problem("48a9"))
        assertNotNull(CashierPin.problem("7777"))
        assertNotNull(CashierPin.problem("1234"))
        assertNotNull(CashierPin.problem("6543"))
        // Stored like the owner PIN: salted hash only.
        val salt = OwnerPin.newSalt()
        val h = OwnerPin.hash("4829", salt)
        assertFalse(h.contains("4829"))
        assertTrue(OwnerPin.matches("4829", salt, h))
        assertFalse(OwnerPin.matches("4828", salt, h))
    }

    @Test
    fun exitPinChoice() {
        assertEquals(4, KioskRules.exitPinLength(hasCashierPin = true, hasOwnerPin = true))
        assertEquals(4, KioskRules.exitPinLength(hasCashierPin = true, hasOwnerPin = false))
        assertEquals(6, KioskRules.exitPinLength(hasCashierPin = false, hasOwnerPin = true))
        assertNull(KioskRules.exitPinLength(hasCashierPin = false, hasOwnerPin = false))
        assertFalse(KioskRules.canEnter(hasCashierPin = false, hasOwnerPin = false))
        assertTrue(KioskRules.canEnter(hasCashierPin = false, hasOwnerPin = true))
    }

    @Test
    fun throttleBlocksAfterFiveWrongPins() {
        var now = 0L
        val th = PinThrottle { now }
        repeat(OwnerPin.MAX_TRIES - 1) { assertFalse(th.attempt(false)) }
        assertEquals(0L, th.blockedForMs())
        assertFalse(th.attempt(false))
        assertEquals(OwnerPin.LOCKOUT_MS, th.blockedForMs())
        assertFalse("right PIN refused while blocked", th.attempt(true))
        now += OwnerPin.LOCKOUT_MS
        assertTrue(th.attempt(true))
        // Success resets the counter.
        repeat(OwnerPin.MAX_TRIES - 1) { th.attempt(false) }
        th.attempt(true)
        assertFalse(th.attempt(false))
        assertEquals(0L, th.blockedForMs())
    }

    // --- "Menunggu bayar tunai" orders -------------------------------------------------------------

    private fun pendingCash(number: Int = 7, total: Long = 33_000) = Order(
        id = "k$number", number = number, created = t0,
        lines = listOf(OrderLine("x", "Chickroll Hot Lava", total, 1, "tidak pedas")),
        method = PayMethod.TUNAI, status = OrderStatus.MENUNGGU_TUNAI, dineIn = false,
    )

    @Test
    fun shortCode() {
        assertEquals("P-07", PosLogic.shortCode(pendingCash(7)))
        assertEquals("P-12", PosLogic.shortCode(pendingCash(12)))
        assertEquals("P-123", PosLogic.shortCode(pendingCash(123)))
    }

    @Test
    fun acceptCashGivesQueueAndChange() {
        val o = pendingCash()
        assertFalse(o.status.isPaid)
        assertTrue(o.status.isAwaitingPayment)
        assertNull("not enough cash", PosLogic.payPendingCash(o, 30_000, t0 + 1, 4))
        val paid = PosLogic.payPendingCash(o, 50_000, t0 + 5_000, 4)!!
        assertEquals(OrderStatus.ANTRI, paid.status)
        assertEquals(4, paid.queue)
        assertEquals(t0 + 5_000, paid.paidAt)
        assertEquals(17_000L, paid.change)
        assertEquals(t0 + 5_000, paid.updated)
        assertNull("already paid", PosLogic.payPendingCash(paid, 50_000, t0 + 6_000, 5))
    }

    @Test
    fun cancelOnlyWhileWaiting() {
        assertEquals(OrderStatus.BATAL, PosLogic.cancelPending(pendingCash(), t0 + 1)!!.status)
        val qris = pendingCash().copy(method = PayMethod.QRIS, status = OrderStatus.MENUNGGU_QRIS)
        assertEquals(OrderStatus.BATAL, PosLogic.cancelPending(qris, t0 + 1)!!.status)
        assertNull(PosLogic.cancelPending(pendingCash().copy(status = OrderStatus.ANTRI), t0 + 1))
        assertNull(PosLogic.cancelPending(pendingCash().copy(status = OrderStatus.BATAL), t0 + 1))
    }

    @Test
    fun cashOrdersNeverSettleByGopayAndDoNotCountAsSales() {
        val o = pendingCash(total = 15_000)
        assertNull(PosLogic.matchQris(listOf(o), 15_000, "p1", t0 + 60_000))
        assertEquals(0, PosLogic.summary(listOf(o), 0, Long.MAX_VALUE).count)
    }

    @Test
    fun newStatusRoundTripsThroughSync() {
        val o = pendingCash()
        assertEquals(o, SyncProtocol.orderFromMap(SyncProtocol.orderToMap(o)))
        // Through the wire format too (push body -> pull page).
        val push = MiniJson.parse(SyncProtocol.encodePush("kasir-1", emptyList(), listOf(o))).jsonObj()
        val pull = MiniJson.write(linkedMapOf("seq" to 9L, "more" to false, "payments" to emptyList<Any?>(), "orders" to push["orders"]))
        val back = SyncProtocol.decodePull(pull).orders.single()
        assertEquals(OrderStatus.MENUNGGU_TUNAI, back.status)
        assertEquals(o, back)
        assertEquals("Menunggu bayar tunai", back.status.label)
    }

    // --- menu: sections, names, prices -------------------------------------------------------------

    @Test
    fun displayNamePrefixesCategory() {
        assertEquals("Chickroll Hot Lava", MenuNames.display("Chickroll", "Hot Lava"))
        assertEquals("Ayam Gunting Barbeque", MenuNames.display("Ayam Gunting", "Barbeque"))
        assertEquals("Crispy Potato Rumput Laut", MenuNames.display("Crispy Potato", "Rumput Laut"))
        assertEquals("Air Mineral", MenuNames.display("Minuman", "Air Mineral"))
        assertEquals("Chickroll Original", MenuNames.display("Chickroll", "Chickroll Original"))
        assertEquals("Es Teh", MenuNames.display("", "Es Teh"))
    }

    @Test
    fun seedMenuIsTheShopsMenu() {
        val s = MenuStore.SEED.sections()
        assertEquals(listOf("Chickroll", "Ayam Gunting", "Crispy Potato", "Minuman"), s.map { it.first })
        assertEquals(listOf("Hot Lava", "Rumput Laut", "Barbeque"), s[0].second.map { it.name })
        assertEquals(listOf(25_000L, 25_000L, 25_000L), s[1].second.map { it.price })
        assertEquals(listOf(20_000L, 20_000L, 20_000L), s[2].second.map { it.price })
        assertEquals(5_000L, s[3].second.single().price)
        assertEquals("💧", MenuIcons.category("Minuman"))
        assertEquals("🍗", MenuIcons.category("Ayam Gunting"))
        assertEquals("🍟", MenuIcons.category("Crispy Potato"))
        assertEquals("🌯", MenuIcons.category("Chickroll"))
    }

    @Test
    fun sectionsSkipInactiveAndEmpty() {
        val m = Menu(
            listOf("A", "B", "C"),
            listOf(MenuItem("1", "x", 1, "A"), MenuItem("2", "y", 1, "B", active = false), MenuItem("3", "z", 1, "C")),
        )
        assertEquals(listOf("A", "C"), m.sections().map { it.first })
    }

    @Test
    fun unpricedLinesBlockCheckout() {
        val lines = listOf(OrderLine("a", "Chickroll Hot Lava", 25_000, 1), OrderLine("b", "Air Mineral", 0, 2))
        assertEquals(listOf("Air Mineral"), PosLogic.unpricedLines(lines).map { it.name })
        assertTrue(PosLogic.unpricedLines(lines.take(1)).isEmpty())
        assertFalse(MenuItem("z", "Baru", 0, "Minuman").hasPrice)
    }
}
