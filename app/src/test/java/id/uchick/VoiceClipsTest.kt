package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceClipsTest {
    @Test
    fun tokensForAmount() {
        assertEquals(
            listOf("pembayaran_diterima", "tujuh", "ribu", "rupiah", "terima_kasih"),
            VoiceClips.tokens(7_000),
        )
        assertEquals(
            listOf("pembayaran_diterima", "satu", "juta", "dua", "ratus", "lima", "puluh", "ribu", "rupiah", "terima_kasih"),
            VoiceClips.tokens(1_250_000),
        )
        assertEquals(listOf("pembayaran_diterima", "terima_kasih"), VoiceClips.tokens(null))
    }

    @Test
    fun queueTokens() {
        assertEquals(listOf("nomor_antrian", "dua", "belas", "pesanan_siap"), VoiceClips.queueTokens(12))
        assertEquals(listOf("nomor_antrian", "seratus", "satu", "pesanan_siap"), VoiceClips.queueTokens(101))
        assertEquals("Nomor antrian dua belas, pesanan siap.", Phrases.queueReady(12))
    }

    /** Every word Terbilang can produce must have a recorded clip. */
    @Test
    fun everyWordHasAClip() {
        val samples = (0L..2_100L) + listOf(11_000L, 15_500L, 99_999L, 100_000L, 1_000_000L, 12_345_678L, 2_000_000_000L, 3_000_000_000_000L)
        val words = samples.flatMap { VoiceClips.tokens(it) }.toSet() + VoiceClips.TEST_TOKENS +
            (1..999).flatMap { VoiceClips.queueTokens(it) }
        val missing = words - VoiceClips.ALL.toSet()
        assertTrue("no clip for $missing", missing.isEmpty())
    }

    /** The clips listed in ALL must actually be in res/raw (unit tests run from the app module). */
    @Test
    fun clipFilesExist() {
        val raw = File("src/main/res/raw")
        val missing = VoiceClips.ALL.filterNot { File(raw, VoiceClips.clipName(it) + ".wav").exists() }
        assertTrue("missing files for $missing", missing.isEmpty())
    }
}
