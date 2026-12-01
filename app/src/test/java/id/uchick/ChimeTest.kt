package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Test

class ChimeTest {
    @Test
    fun fixedChoiceIgnoresAmount() {
        assertEquals(Chime.MARIMBA, Chime.pick(1_000_000, Chime.MARIMBA, byAmount = false))
        assertEquals(Chime.NONE, Chime.pick(7_000, Chime.NONE, byAmount = false))
    }

    @Test
    fun byAmountThresholds() {
        assertEquals(Chime.BEL, Chime.pick(49_999, Chime.MARIMBA, byAmount = true))
        assertEquals(Chime.CEKRING, Chime.pick(50_000, Chime.MARIMBA, byAmount = true))
        assertEquals(Chime.CEKRING, Chime.pick(500_000, Chime.MARIMBA, byAmount = true))
        assertEquals(Chime.GEMERINCING, Chime.pick(500_001, Chime.MARIMBA, byAmount = true))
    }

    @Test
    fun unknownAmountUsesSelected() {
        assertEquals(Chime.KOIN, Chime.pick(null, Chime.KOIN, byAmount = true))
    }

    @Test
    fun keysRoundTrip() {
        Chime.entries.forEach { assertEquals(it, Chime.fromKey(it.key)) }
        assertEquals(Chime.DEFAULT, Chime.fromKey("hilang"))
        assertEquals(Chime.DEFAULT, Chime.fromKey(null))
    }
}
