package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MiniJsonTest {
    @Test
    fun roundTripsNestedValues() {
        val v = linkedMapOf(
            "s" to "a\"b\\c\n\t\u0001é😀", "n" to 12_345_678_901L, "neg" to -5L, "d" to 1.5,
            "t" to true, "f" to false, "z" to null, "l" to listOf(1L, "x", null, listOf<Any?>(), mapOf<String, Any?>()),
        )
        val text = MiniJson.write(v)
        assertEquals(v, MiniJson.parse(text))
    }

    @Test
    fun parsesWhitespaceEscapesAndNumbers() {
        val o = MiniJson.parse(""" { "a" : [ 1 , 2.5e2, -0.5 ] , "u":"é\/", "e": {} } """).jsonObj()
        assertEquals(listOf(1L, 250.0, -0.5), o["a"])
        assertEquals("é/", o["u"])
        assertEquals(emptyMap<String, Any?>(), o["e"])
    }

    @Test
    fun rejectsBrokenJson() {
        for (bad in listOf("", "{", "[1,]", "{\"a\" 1}", "tru", "\"x", "{} x", "01x")) {
            try {
                MiniJson.parse(bad)
                fail("accepted: $bad")
            } catch (e: MiniJson.ParseException) {
                // expected
            } catch (e: NumberFormatException) {
                // expected
            }
        }
    }
}

class SyncProtocolTest {
    private val pay = Payment("k|1|Rp 15.000", 1_700_000_000_000, 15_000, "Urban Chickroll", "Pembayaran QRIS statis diterima", "Rp 15.000\nbaris 2", "com.gojek.gopaymerchant")
    private val order = Order(
        id = "o-1", number = 7, created = 1_700_000_000_000,
        lines = listOf(OrderLine("seed-keju", "Chickroll Keju", 18_000, 2, "pedas \"level 2\"")),
        method = PayMethod.QRIS, status = OrderStatus.ANTRI, dineIn = false, customer = "Budi", note = "",
        paidAt = 1_700_000_060_000, queue = 3, cashReceived = null, paymentId = "k|1|Rp 15.000", updated = 1_700_000_060_000,
    )

    @Test
    fun tokenMatchesServerVector() {
        // Same vector as pi/sync/test_sync_server.py (token_for_code("ABCD-EFGH-JKMN-PQRS")).
        assertEquals("11e4c2afee2b6107181a31fe24fbd31f818a14618058e2dd6be5bdf6aacefe7c", SyncProtocol.token("ABCD-EFGH-JKMN-PQRS"))
        assertEquals(SyncProtocol.token("ABCD-EFGH-JKMN-PQRS"), SyncProtocol.token(Relay.normalize("abcd efgh jkmn pqrs")!!))
    }

    @Test
    fun baseUrlAddsPrefix() {
        assertEquals("https://pi.ts.net/sync", SyncProtocol.baseUrl("https://pi.ts.net/"))
        assertEquals("https://pi.ts.net/sync", SyncProtocol.baseUrl(" https://pi.ts.net "))
    }

    @Test
    fun pushEncodesPaymentsAndOrders() {
        val o = MiniJson.parse(SyncProtocol.encodePush("kasir-1", listOf(pay), listOf(order))).jsonObj()
        assertEquals("kasir-1", o["device"])
        val p = o["payments"].jsonList()[0].jsonObj()
        assertEquals(pay, SyncProtocol.paymentFromMap(p))
        val wire = o["orders"].jsonList()[0].jsonObj()
        assertEquals("o-1", wire["id"])
        assertEquals(order.updated, wire["updated_at"])
        assertEquals(order, SyncProtocol.orderFromMap(wire["json"].jsonObj()))
    }

    @Test
    fun orderFromOldJsonWithoutUpdatedUsesCreated() {
        val m = SyncProtocol.orderToMap(order).toMutableMap().apply { remove("updated"); remove("customer"); put("status", "UNKNOWN") }
        val o = SyncProtocol.orderFromMap(m)
        assertEquals(order.created, o.updated)
        assertEquals("", o.customer)
        assertEquals(OrderStatus.SELESAI, o.status)
    }

    @Test
    fun menuRoundTripKeepsIcons() {
        val m = MenuStore.SEED
        assertEquals(m, SyncProtocol.menuFromMap(MiniJson.parse(MiniJson.write(SyncProtocol.menuToMap(m))).jsonObj()))
        // Menus from older phones have no icon field.
        val old = SyncProtocol.menuFromMap(MiniJson.parse("""{"categories":["A"],"items":[{"id":"x","name":"Es Teh","price":5000,"category":"A"}]}""").jsonObj())
        assertEquals("", old.items[0].icon)
        assertTrue(old.items[0].active)
    }

    @Test
    fun menuPutBody() {
        val o = MiniJson.parse(SyncProtocol.encodeMenuPut(4, MenuStore.SEED, "owner-1")).jsonObj()
        assertEquals(4L, o["base_version"])
        assertEquals("owner-1", o["device"])
        assertEquals(MenuStore.SEED, SyncProtocol.menuFromMap(o["json"].jsonObj()))
    }

    @Test
    fun decodesPullPage() {
        val menuJson = MiniJson.write(SyncProtocol.menuToMap(MenuStore.SEED))
        val orderJson = MiniJson.write(SyncProtocol.orderToMap(order))
        val text = """
            {"seq":42,"more":true,
             "payments":[{"id":"a","time":5,"amount":null,"merchant":null,"title":"t","text":"x","pkg":"p","device":"kasir","seq":40}],
             "orders":[{"id":"o-1","json":$orderJson,"updated_at":1,"seq":41},{"id":"bad","json":{"id":"bad"},"updated_at":1,"seq":42}],
             "menu":{"json":$menuJson,"version":3,"updated_at":9,"device":"owner-1","seq":39}}
        """.trimIndent()
        val page = SyncProtocol.decodePull(text)
        assertEquals(42L, page.seq)
        assertTrue(page.more)
        assertEquals(listOf(Payment("a", 5, null, null, "t", "x", "p")), page.payments)
        assertEquals(listOf(order), page.orders)
        assertEquals(1, page.skipped)
        assertEquals(3L, page.menu!!.version)
        assertEquals(MenuStore.SEED, page.menu!!.menu)
    }

    @Test
    fun decodesEmptyPullAndMenuStates() {
        val page = SyncProtocol.decodePull("""{"seq":0,"more":false,"payments":[],"orders":[],"menu":null}""")
        assertFalse(page.more)
        assertNull(page.menu)
        assertEquals(SyncProtocol.MenuState(0, null), SyncProtocol.decodeMenuState("""{"menu":null,"version":0}"""))
        assertEquals(SyncProtocol.MenuState(5, null), SyncProtocol.decodeMenuState("""{"menu":null,"version":5,"unchanged":true}"""))
        val conflict = SyncProtocol.decodeMenuState(
            """{"ok":false,"error":"conflict","version":2,"menu":{"json":{"categories":["B"],"items":[]},"version":2,"updated_at":1,"device":"x","seq":7}}""",
        )
        assertEquals(2L, conflict.version)
        assertEquals(listOf("B"), conflict.doc!!.menu.categories)
        assertEquals(9L, SyncProtocol.decodePushSeq("""{"ok":true,"seq":9,"changed":{"payments":1,"orders":0}}"""))
    }
}
