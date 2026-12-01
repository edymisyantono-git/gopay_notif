package id.uchick

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Remote speaker link: the phone with GoPay Merchant (sender) forwards each payment through
 * ntfy.sh to a speaker phone (e.g. an old Galaxy J2 Prime that cannot run GoPay Merchant).
 *
 * Both phones share a pairing code. From it we derive the ntfy topic (where messages go) and an
 * AES-256-GCM key, so ntfy.sh only ever sees ciphertext. Pure JVM code, unit-tested.
 */
object Relay {
    /** Public ntfy server used unless the shop runs its own (e.g. on the Raspberry Pi). */
    const val DEFAULT_SERVER = "https://ntfy.sh"

    /** Cleans a server address typed by the user: adds https://, drops a trailing slash. Null if invalid. */
    fun normalizeServer(input: String): String? {
        var s = input.trim().trimEnd('/')
        if (s.isEmpty()) return null
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        val host = s.substringAfter("://").substringBefore('/').substringBefore(':')
        if (host.isEmpty() || host.any { it.isWhitespace() } || !host.contains('.')) return null
        return s
    }

    /** Payments older than this are logged on the speaker but not spoken (e.g. after a long outage). */
    const val SPEAK_WITHIN_MS = 10 * 60 * 1000L

    private const val CODE_BYTES = 10 // 80 bits -> 16 characters
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ" // Crockford base32, no I L O U
    private val random = SecureRandom()

    // --- pairing code ------------------------------------------------------------------------

    /** A new random pairing code, shown as XXXX-XXXX-XXXX-XXXX. */
    fun newCode(): String = format(encode(ByteArray(CODE_BYTES).also { random.nextBytes(it) }))

    /** Normalises user input (case, dashes, look-alike letters). Null if it is not a valid code. */
    fun normalize(input: String): String? {
        val chars = input.uppercase()
            .replace('O', '0').replace('I', '1').replace('L', '1')
            .filter { it.isLetterOrDigit() }
        if (chars.length != 16 || chars.any { it !in ALPHABET }) return null
        return format(chars)
    }

    private fun format(s: String) = s.chunked(4).joinToString("-")

    private fun encode(bytes: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    // --- derived topic and key ---------------------------------------------------------------

    private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    /** ntfy topic for a (normalized) code. Long and random, so nobody can guess it. */
    fun topic(code: String): String = "gopaysuara-" + sha256("gopaysuara/topic/$code").toHex().take(32)

    private fun key(code: String) = SecretKeySpec(sha256("gopaysuara/key/$code"), "AES")

    // --- messages ----------------------------------------------------------------------------

    enum class Kind { PAYMENT, TEST }

    data class Message(
        val kind: Kind,
        val id: String,
        val time: Long,
        val amount: Long? = null,
        val merchant: String? = null,
        val title: String = "",
    )

    private const val SEP = '\u001F'

    fun encrypt(code: String, m: Message): String {
        val fields = listOf(
            "v1", m.kind.name, m.id, m.time.toString(), m.amount?.toString().orEmpty(), m.merchant.orEmpty(), m.title,
        ).joinToString(SEP.toString()) { it.replace(SEP, ' ') }
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(code), GCMParameterSpec(128, nonce))
        return (nonce + cipher.doFinal(fields.toByteArray())).toHex()
    }

    /** Null when the text was not made with this code (wrong pairing, tampered, or not ours). */
    fun decrypt(code: String, text: String): Message? = try {
        val raw = text.trim().hexToBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(code), GCMParameterSpec(128, raw, 0, 12))
        val f = String(cipher.doFinal(raw, 12, raw.size - 12)).split(SEP)
        if (f.size != 7 || f[0] != "v1") null
        else Message(
            kind = Kind.valueOf(f[1]),
            id = f[2],
            time = f[3].toLong(),
            amount = f[4].toLongOrNull(),
            merchant = f[5].ifEmpty { null },
            title = f[6],
        )
    } catch (e: Exception) {
        null
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun String.hexToBytes(): ByteArray {
        require(length % 2 == 0)
        return ByteArray(length / 2) { i -> substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }
}
