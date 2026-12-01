package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnRulesTest {
    @Test
    fun levels() {
        assertEquals(ConnLevel.OFFLINE, ConnRules.level(internet = false, serverOk = true))
        assertEquals(ConnLevel.OFFLINE, ConnRules.level(internet = false, serverOk = null))
        assertEquals(ConnLevel.SERVER_DOWN, ConnRules.level(internet = true, serverOk = false))
        assertEquals(ConnLevel.ONLINE, ConnRules.level(internet = true, serverOk = true))
        assertEquals("phone without a server is online when it has internet", ConnLevel.ONLINE, ConnRules.level(true, null))
    }

    @Test
    fun text() {
        assertEquals("Online", ConnRules.text(ConnLevel.ONLINE, 0))
        assertEquals("Offline · 3 tertunda", ConnRules.text(ConnLevel.OFFLINE, 3))
        assertEquals("Server Pi? · 1 tertunda", ConnRules.text(ConnLevel.SERVER_DOWN, 1))
    }
}
