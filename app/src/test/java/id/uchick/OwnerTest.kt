package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerTest {
    @Test
    fun pinRules() {
        assertNull(OwnerPin.problem("482915"))
        assertTrue(OwnerPin.problem("12345") != null)    // too short
        assertTrue(OwnerPin.problem("12a456") != null)   // not digits
        assertTrue(OwnerPin.problem("000000") != null)   // all same
        assertTrue(OwnerPin.problem("123456") != null)   // ascending
        assertTrue(OwnerPin.problem("876543") != null)   // descending
    }

    @Test
    fun hashIsSaltedAndVerifies() {
        val s1 = OwnerPin.newSalt()
        val s2 = OwnerPin.newSalt()
        val h1 = OwnerPin.hash("482915", s1)
        assertNotEquals(h1, OwnerPin.hash("482915", s2))
        assertFalse("hash must not contain the PIN", h1.contains("482915"))
        assertTrue(OwnerPin.matches("482915", s1, h1))
        assertFalse(OwnerPin.matches("482916", s1, h1))
    }

    private class Clock(var now: Long = 1_000_000L) { fun get() = now }

    @Test
    fun unlockAndIdleTimeout() {
        val c = Clock()
        val s = OwnerSession(c::get)
        assertFalse(s.unlocked.value)
        assertTrue(s.attempt(true))
        c.now += OwnerSession.IDLE_MS - 1_000
        s.touch()                      // activity keeps it open
        c.now += OwnerSession.IDLE_MS - 1_000
        s.checkIdle()
        assertTrue(s.unlocked.value)
        c.now += 2_000
        s.checkIdle()
        assertFalse(s.unlocked.value)
    }

    @Test
    fun backgroundShortTripKeepsOwnerLongTripLocks() {
        val c = Clock()
        val s = OwnerSession(c::get)
        s.attempt(true)
        s.onBackground(); c.now += 30_000; s.onForeground()
        assertTrue("short trip to Android settings keeps owner mode", s.unlocked.value)
        s.onBackground(); c.now += OwnerSession.AWAY_MS + 1; s.onForeground()
        assertFalse(s.unlocked.value)
    }

    @Test
    fun lockoutAfterTooManyWrongPins() {
        val c = Clock()
        val s = OwnerSession(c::get)
        repeat(OwnerPin.MAX_TRIES) { assertFalse(s.attempt(false)) }
        assertEquals(OwnerPin.LOCKOUT_MS, s.blockedForMs())
        assertFalse("even the right PIN is refused while blocked", s.attempt(true))
        c.now += OwnerPin.LOCKOUT_MS
        assertTrue(s.attempt(true))
    }
}
