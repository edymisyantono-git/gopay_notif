package id.uchick

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Recorded Indonesian voice for phones without an Indonesian TTS voice (e.g. Galaxy J2 Prime on
 * Android 6, where the voice data can no longer be downloaded).
 *
 * Each word is a short clip in res/raw/v_*.wav (made by tools/make_voice.py). An announcement is
 * the clips for its words joined into one WAV file, played as a single earcon so it sounds
 * continuous. The merchant name cannot be recorded in advance, so it is never said in this mode.
 */
object VoiceClips {
    /** Words of an announcement, as clip names (see [clipName]). Pure, unit-tested. */
    fun tokens(amount: Long?): List<String> = buildList {
        add("pembayaran_diterima")
        if (amount != null) {
            addAll(Terbilang.of(amount).split(' '))
            add("rupiah")
        }
        add("terima_kasih")
    }

    val TEST_TOKENS = listOf("tes_speaker_berhasil", "terima_kasih")

    /** POS queue call: "Nomor antrian <number>, pesanan siap." */
    fun queueTokens(queue: Int): List<String> = buildList {
        add("nomor_antrian")
        addAll(Terbilang.of(queue.toLong()).split(' '))
        add("pesanan_siap")
    }

    /** Every clip that must exist in res/raw, for the build-time check and tools/make_voice.py. */
    val ALL = listOf(
        "pembayaran_diterima", "rupiah", "terima_kasih", "tes_speaker_berhasil",
        "nomor_antrian", "pesanan_siap",
        "nol", "satu", "dua", "tiga", "empat", "lima", "enam", "tujuh", "delapan", "sembilan",
        "sepuluh", "sebelas", "belas", "puluh", "seratus", "ratus", "seribu", "ribu", "juta", "miliar", "triliun",
    )

    fun clipName(token: String) = "v_$token"

    /** Pause after each clip; longer after the opening and before "terima kasih" like a comma. */
    private fun gapMs(token: String, next: String?) = when {
        next == null -> 0
        token == "pembayaran_diterima" || token == "rupiah" || next == "pesanan_siap" -> 220
        token == "nomor_antrian" -> 120
        else -> 40
    }

    private class Pcm(val rate: Int, val data: ByteArray)

    private val cache = HashMap<String, Pcm>()

    /**
     * Joins the clips for [tokens] into a WAV file in the app cache and returns it.
     * The same sentence reuses the same file.
     */
    @Synchronized
    fun render(ctx: Context, tokens: List<String>): File {
        val file = File(ctx.cacheDir, "voice/" + tokens.joinToString("_").take(180) + ".wav")
        if (file.exists()) return file
        file.parentFile?.mkdirs()
        val clips = tokens.map { load(ctx, it) }
        val rate = clips.first().rate
        val out = ByteArrayOutputStream()
        clips.forEachIndexed { i, c ->
            out.write(c.data)
            val gap = gapMs(tokens[i], tokens.getOrNull(i + 1))
            out.write(ByteArray(rate * gap / 1000 * 2))
        }
        val pcm = out.toByteArray()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { it.write(wavHeader(rate, pcm.size)); it.write(pcm) }
        tmp.renameTo(file)
        return file
    }

    private fun load(ctx: Context, token: String): Pcm = cache.getOrPut(token) {
        val id = ctx.resources.getIdentifier(clipName(token), "raw", ctx.packageName)
        require(id != 0) { "missing voice clip ${clipName(token)}" }
        ctx.resources.openRawResource(id).use(::readWav)
    }

    /** Reads a 16-bit mono PCM WAV, skipping any extra chunks before "data". */
    private fun readWav(input: InputStream): Pcm {
        val bytes = input.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var rate = 22050
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = b.getInt(pos + 4)
            if (id == "fmt ") rate = b.getInt(pos + 12)
            if (id == "data") return Pcm(rate, bytes.copyOfRange(pos + 8, minOf(bytes.size, pos + 8 + size)))
            pos += 8 + size + (size and 1)
        }
        error("no data chunk")
    }

    private fun wavHeader(rate: Int, dataSize: Int): ByteArray =
        ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataSize); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataSize)
        }.array()
}
