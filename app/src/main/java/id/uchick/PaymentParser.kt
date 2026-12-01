package id.uchick

data class ParsedPayment(val amount: Long?, val merchant: String?)

/**
 * Reads GoPay Merchant payment notifications.
 * Sample: title "Pembayaran QRIS statis diterima", text "Rp 7.000 di Urban Chickroll."
 */
object PaymentParser {
    private val TITLE = Regex("""pembayaran.*diterima""", RegexOption.IGNORE_CASE)
    private val BODY = Regex(
        """Rp\.?\s*(\d{1,3}(?:\.\d{3})+|\d+)(?:,\d{1,2})?(?:\s+di\s+(.+?))?\.?\s*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
    )

    fun isPayment(title: String?): Boolean = title != null && TITLE.containsMatchIn(title)

    fun parse(text: String?): ParsedPayment {
        val m = BODY.find(text.orEmpty()) ?: return ParsedPayment(null, null)
        val amount = m.groupValues[1].replace(".", "").toLongOrNull()
        val merchant = m.groupValues[2].trim().ifEmpty { null }
        return ParsedPayment(amount, merchant)
    }
}

object Phrases {
    fun announcement(amount: Long?, merchant: String?, sayMerchant: Boolean): String {
        val sb = StringBuilder("Pembayaran diterima")
        if (amount != null) sb.append(", ").append(Terbilang.of(amount)).append(" rupiah")
        if (sayMerchant && !merchant.isNullOrBlank()) sb.append(" di ").append(merchant)
        return sb.append(". Terima kasih.").toString()
    }

    /** POS queue call, e.g. "Nomor antrian dua belas, pesanan siap." */
    fun queueReady(queue: Int): String = "Nomor antrian ${Terbilang.of(queue.toLong())}, pesanan siap."
}
