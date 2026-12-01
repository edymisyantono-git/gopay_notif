package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayTest {
    private val code = Relay.newCode()

    @Test
    fun codeShape() {
        assertTrue(code, Regex("[0-9A-Z]{4}(-[0-9A-Z]{4}){3}").matches(code))
        assertNotEquals(code, Relay.newCode())
    }

    @Test
    fun normalizeAcceptsSloppyInput() {
        assertEquals(code, Relay.normalize(code.lowercase().replace("-", " ")))
        assertEquals("0000-1111-2222-3333", Relay.normalize("oooo-iiii-2222-3333"))
        assertEquals("0000-1111-2222-3333", Relay.normalize("OOOOLLLL22223333"))
        assertNull(Relay.normalize("ABCD-EFGH"))
        assertNull(Relay.normalize("UUUU-UUUU-UUUU-UUUU")) // U is not in the alphabet
    }

    @Test
    fun topicIsStableAndValidForNtfy() {
        val t = Relay.topic(code)
        assertEquals(t, Relay.topic(code))
        assertNotEquals(t, Relay.topic(Relay.newCode()))
        assertTrue(t, Regex("[-_A-Za-z0-9]{1,64}").matches(t))
        assertTrue("topic must not contain the code", !t.contains(code))
    }

    @Test
    fun serverAddress() {
        assertEquals("https://ntfy.sh", Relay.normalizeServer(" ntfy.sh/ "))
        assertEquals("https://raspberrypi.tail1234.ts.net", Relay.normalizeServer("https://raspberrypi.tail1234.ts.net/"))
        assertEquals("http://192.168.1.12:2586", Relay.normalizeServer("http://192.168.1.12:2586"))
        assertNull(Relay.normalizeServer(""))
        assertNull(Relay.normalizeServer("localhost"))
        assertNull(Relay.normalizeServer("ntfy sh"))
    }

    @Test
    fun roundTrip() {
        val m = Relay.Message(Relay.Kind.PAYMENT, "abc|123|Rp 7.000", 1_764_576_000_000, 7_000, "Urban Chickroll", "Pembayaran QRIS statis diterima")
        val enc = Relay.encrypt(code, m)
        assertTrue("ciphertext must not leak the merchant", !enc.contains("Urban"))
        assertEquals(m, Relay.decrypt(code, enc))
    }

    @Test
    fun roundTripWithEmptyFields() {
        val m = Relay.Message(Relay.Kind.TEST, "t1", 5)
        assertEquals(m, Relay.decrypt(code, Relay.encrypt(code, m)))
    }

    @Test
    fun separatorInsideFieldIsNeutralised() {
        val m = Relay.Message(Relay.Kind.PAYMENT, "x", 1, 1, "A\u001FB", "t")
        assertEquals("A B", Relay.decrypt(code, Relay.encrypt(code, m))?.merchant)
    }

    @Test
    fun wrongCodeOrGarbageIsRejected() {
        val enc = Relay.encrypt(code, Relay.Message(Relay.Kind.TEST, "t", 1))
        assertNull(Relay.decrypt(Relay.newCode(), enc))
        assertNull(Relay.decrypt(code, "hello world"))
        val tampered = enc.dropLast(1) + (if (enc.last() == '0') '1' else '0')
        assertNull(Relay.decrypt(code, tampered))
    }
}
