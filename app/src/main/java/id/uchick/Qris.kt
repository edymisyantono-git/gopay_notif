package id.uchick

/**
 * QRIS payloads (EMVCo merchant-presented QR, TLV: 2-digit tag, 2-digit length, value).
 *
 * The shop has a static QRIS (printed sticker): the customer types the amount. [toDynamic] turns
 * it into a dynamic one with the exact amount pre-filled, so the customer only confirms:
 * tag 01 "11" -> "12", tag 54 (amount) inserted right before tag 58, new CRC in tag 63.
 * Pure Kotlin, unit-tested in QrisTest.
 */
object Qris {
    /** Static QRIS of Urban Chickroll (public data from the sticker); default of the setting. */
    const val SHOP_STATIC =
        "00020101021126610014COM.GO-JEK.WWW01189360091435286444140210G5286444140303UMI51440014ID.CO.QRIS.WWW" +
            "0215ID10266464208890303UMI5204581253033605802ID5915Urban Chickroll6010BALIKPAPAN61057612262070703A01630446C7"

    /** Largest amount we put in tag 54 (13 characters is the EMV maximum; keep it sane). */
    const val MAX_AMOUNT = 9_999_999_999L

    data class Tlv(val tag: String, val value: String) {
        fun encode(): String = tag + value.length.toString().padStart(2, '0') + value
    }

    /** Invalid payload; [message] is Indonesian and shown in the settings. */
    class QrisException(message: String) : IllegalArgumentException(message)

    /** What the settings screen shows about a static QRIS. */
    data class Info(val merchant: String?, val city: String?, val dynamic: Boolean)

    /**
     * Removes line breaks/tabs and surrounding spaces that come with copy-paste. Inner spaces stay:
     * they are data (e.g. the merchant name "Urban Chickroll").
     */
    fun clean(payload: String): String = payload.filterNot { it == '\n' || it == '\r' || it == '\t' }.trim()

    /** Splits a payload into its top-level TLV fields. Throws [QrisException] when malformed. */
    fun parse(payload: String): List<Tlv> {
        val s = clean(payload)
        if (s.isEmpty()) throw QrisException("Teks QRIS kosong.")
        val out = mutableListOf<Tlv>()
        var i = 0
        while (i < s.length) {
            if (i + 4 > s.length) throw QrisException("Teks QRIS terpotong di posisi ${i + 1}.")
            val tag = s.substring(i, i + 2)
            val lenText = s.substring(i + 2, i + 4)
            if (!tag.all { it in '0'..'9' } || !lenText.all { it in '0'..'9' }) {
                throw QrisException("Format QRIS salah di posisi ${i + 1} (tag/panjang harus angka).")
            }
            val len = lenText.toInt()
            if (i + 4 + len > s.length) throw QrisException("Teks QRIS terpotong (tag $tag kurang panjang).")
            out += Tlv(tag, s.substring(i + 4, i + 4 + len))
            i += 4 + len
        }
        return out
    }

    /** CRC-16/CCITT-FALSE (init 0xFFFF, poly 0x1021, no reflection, no final xor) over UTF-8 bytes. */
    fun crc16(text: String): Int {
        var crc = 0xFFFF
        for (b in text.toByteArray(Charsets.UTF_8)) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return crc
    }

    fun crcHex(text: String): String = crc16(text).toString(16).uppercase().padStart(4, '0')

    /**
     * Checks a (static or dynamic) QRIS: well-formed TLV, tag 01 present, tag 58 present, ends in
     * tag 63 with a correct CRC. Returns the parsed fields or throws [QrisException].
     */
    fun check(payload: String): List<Tlv> {
        val s = clean(payload)
        val fields = parse(s)
        if (fields.first().tag != "00") throw QrisException("QRIS harus diawali tag 00.")
        val init = fields.firstOrNull { it.tag == "01" } ?: throw QrisException("Tag 01 (jenis QR) tidak ada.")
        if (init.value != "11" && init.value != "12") throw QrisException("Tag 01 harus 11 (statis) atau 12 (dinamis).")
        if (fields.none { it.tag == "58" }) throw QrisException("Tag 58 (negara) tidak ada.")
        val last = fields.last()
        if (last.tag != "63" || last.value.length != 4) throw QrisException("QRIS harus diakhiri tag 63 (CRC).")
        if (fields.count { it.tag == "63" } != 1) throw QrisException("Tag 63 (CRC) muncul lebih dari sekali.")
        val expected = crcHex(s.dropLast(4))
        if (!last.value.equals(expected, ignoreCase = true)) {
            throw QrisException("CRC salah (tertulis ${last.value}, seharusnya $expected). Teks mungkin salah ketik.")
        }
        return fields
    }

    /** Null when [payload] is a valid QRIS, else the reason (Indonesian). */
    fun problem(payload: String): String? = try {
        check(payload); null
    } catch (e: QrisException) {
        e.message
    }

    fun info(payload: String): Info {
        val f = check(payload)
        return Info(
            merchant = f.firstOrNull { it.tag == "59" }?.value,
            city = f.firstOrNull { it.tag == "60" }?.value,
            dynamic = f.first { it.tag == "01" }.value == "12",
        )
    }

    /**
     * Dynamic QRIS for exactly [amount] rupiah (integer, no decimals) from the shop's QRIS
     * [static]. Throws [QrisException] for an invalid payload or amount.
     */
    fun toDynamic(static: String, amount: Long): String {
        if (amount < 1 || amount > MAX_AMOUNT) throw QrisException("Nominal QRIS harus 1 sampai ${Receipt.number(MAX_AMOUNT)}.")
        val fields = check(static)
        val body = StringBuilder()
        for (f in fields) {
            when (f.tag) {
                "54", "63" -> {} // old amount and CRC are replaced
                "01" -> body.append(Tlv("01", "12").encode())
                "58" -> {
                    body.append(Tlv("54", amount.toString()).encode())
                    body.append(f.encode())
                }
                else -> body.append(f.encode())
            }
        }
        body.append("6304")
        return body.toString() + crcHex(body.toString())
    }
}
