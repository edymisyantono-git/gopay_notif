package id.gopaysuara

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentParserTest {
    @Test
    fun parsesBody() {
        val cases = listOf(
            "Rp 7.000 di Urban Chickroll." to ParsedPayment(7_000, "Urban Chickroll"),
            "Rp 4.000 di Urban Chickroll." to ParsedPayment(4_000, "Urban Chickroll"),
            "Rp7.000 di Urban Chickroll." to ParsedPayment(7_000, "Urban Chickroll"),
            "Rp 1.250.000 di Toko A.B." to ParsedPayment(1_250_000, "Toko A.B"),
            "Rp 500 di Warung" to ParsedPayment(500, "Warung"),
            "Rp 15.000,00 di Kedai Kopi." to ParsedPayment(15_000, "Kedai Kopi"),
            "Rp. 20.000 di Kedai." to ParsedPayment(20_000, "Kedai"),
            "Rp 7.000" to ParsedPayment(7_000, null),
            "Ada pembayaran masuk" to ParsedPayment(null, null),
            "" to ParsedPayment(null, null),
        )
        for ((text, want) in cases) assertEquals(text, want, PaymentParser.parse(text))
    }

    @Test
    fun recognisesTitle() {
        assertTrue(PaymentParser.isPayment("Pembayaran QRIS statis diterima"))
        assertTrue(PaymentParser.isPayment("Pembayaran QRIS dinamis diterima"))
        assertFalse(PaymentParser.isPayment("Promo hari ini"))
        assertFalse(PaymentParser.isPayment(null))
    }

    @Test
    fun buildsAnnouncement() {
        assertEquals(
            "Pembayaran diterima, tujuh ribu rupiah. Terima kasih.",
            Phrases.announcement(7_000, "Urban Chickroll", sayMerchant = false),
        )
        assertEquals(
            "Pembayaran diterima, tujuh ribu rupiah di Urban Chickroll. Terima kasih.",
            Phrases.announcement(7_000, "Urban Chickroll", sayMerchant = true),
        )
        assertEquals("Pembayaran diterima. Terima kasih.", Phrases.announcement(null, null, sayMerchant = true))
    }
}
