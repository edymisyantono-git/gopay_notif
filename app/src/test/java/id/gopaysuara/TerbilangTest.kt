package id.gopaysuara

import org.junit.Assert.assertEquals
import org.junit.Test

class TerbilangTest {
    private val cases = listOf(
        0L to "nol", 1L to "satu", 10L to "sepuluh", 11L to "sebelas", 12L to "dua belas",
        19L to "sembilan belas", 20L to "dua puluh", 21L to "dua puluh satu",
        99L to "sembilan puluh sembilan", 100L to "seratus", 101L to "seratus satu",
        111L to "seratus sebelas", 250L to "dua ratus lima puluh", 1_000L to "seribu",
        1_001L to "seribu satu", 1_500L to "seribu lima ratus", 2_000L to "dua ribu",
        4_000L to "empat ribu", 7_000L to "tujuh ribu", 8_000L to "delapan ribu",
        11_000L to "sebelas ribu", 12_500L to "dua belas ribu lima ratus", 15_000L to "lima belas ribu",
        100_000L to "seratus ribu", 101_000L to "seratus satu ribu",
        111_111L to "seratus sebelas ribu seratus sebelas",
        999_999L to "sembilan ratus sembilan puluh sembilan ribu sembilan ratus sembilan puluh sembilan",
        1_000_000L to "satu juta", 1_200_000L to "satu juta dua ratus ribu", 1_001_000L to "satu juta seribu",
        25_750_000L to "dua puluh lima juta tujuh ratus lima puluh ribu", 1_000_000_000L to "satu miliar",
    )

    @Test
    fun spellsAmounts() {
        for ((n, want) in cases) assertEquals("amount $n", want, Terbilang.of(n))
    }
}
