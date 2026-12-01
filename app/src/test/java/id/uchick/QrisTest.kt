package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrisTest {
    private val static = Qris.SHOP_STATIC

    private val dynamic1000 =
        "00020101021226610014COM.GO-JEK.WWW01189360091435286444140210G5286444140303UMI51440014ID.CO.QRIS.WWW" +
            "0215ID10266464208890303UMI520458125303360540410005802ID5915Urban Chickroll6010BALIKPAPAN61057612262070703A0163040F70"

    @Test
    fun crcStandardCheckValue() {
        // CRC-16/CCITT-FALSE check value.
        assertEquals(0x29B1, Qris.crc16("123456789"))
    }

    @Test
    fun staticCrcMatchesSticker() {
        assertEquals("46C7", Qris.crcHex(static.dropLast(4)))
        assertNull(Qris.problem(static))
        val info = Qris.info(static)
        assertEquals("Urban Chickroll", info.merchant)
        assertEquals("BALIKPAPAN", info.city)
        assertFalse(info.dynamic)
    }

    @Test
    fun dynamicRp1000IsExact() {
        assertEquals(dynamic1000, Qris.toDynamic(static, 1_000))
        assertNull(Qris.problem(dynamic1000))
        assertTrue(Qris.info(dynamic1000).dynamic)
    }

    @Test
    fun dynamicRp33000HasAmountBeforeCountry() {
        val d = Qris.toDynamic(static, 33_000)
        assertTrue(d.contains("5303360" + "540533000" + "5802ID"))
        assertTrue(d.startsWith("000201010212"))
        assertNull(Qris.problem(d))
        assertEquals(Qris.crcHex(d.dropLast(4)), d.takeLast(4))
    }

    @Test
    fun amountEdgeCases() {
        assertTrue(Qris.toDynamic(static, 1).contains("54011" + "5802ID"))
        assertTrue(Qris.toDynamic(static, 999_999_999).contains("5409999999999" + "5802ID"))
        for (bad in listOf(0L, -5L, Qris.MAX_AMOUNT + 1)) {
            try {
                Qris.toDynamic(static, bad)
                throw AssertionError("amount $bad accepted")
            } catch (e: Qris.QrisException) { /* expected */ }
        }
    }

    @Test
    fun existingAmountIsReplacedNotDuplicated() {
        val again = Qris.toDynamic(dynamic1000, 2_500)
        assertEquals(Qris.toDynamic(static, 2_500), again)
        assertEquals(1, Qris.parse(again).count { it.tag == "54" })
    }

    @Test
    fun whitespaceFromCopyPasteIsIgnored() {
        val pasted = " " + static.substring(0, 40) + "\n" + static.substring(40) + "\n"
        assertNull(Qris.problem(pasted))
        assertEquals(dynamic1000, Qris.toDynamic(pasted, 1_000))
    }

    @Test
    fun parseErrors() {
        assertNotNull(Qris.problem(""))
        assertNotNull("truncated", Qris.problem(static.dropLast(10)))
        assertNotNull("bad length", Qris.problem("00XX01"))
        assertNotNull("wrong crc", Qris.problem(static.dropLast(4) + "0000"))
        assertNotNull("typo changes crc", Qris.problem(static.replace("Urban", "Urbon")))
        // Valid TLV and CRC but no tag 01.
        val no01 = "000201" + "5802ID" + "6304"
        assertNotNull(Qris.problem(no01 + Qris.crcHex(no01)))
        // No tag 58 to put the amount before.
        val no58 = "000201" + "010211" + "6304"
        assertNotNull(Qris.problem(no58 + Qris.crcHex(no58)))
        // Minimal valid payload.
        val ok = "000201" + "010211" + "5802ID" + "6304"
        assertNull(Qris.problem(ok + Qris.crcHex(ok)))
        assertEquals("000201010212540512345" + "5802ID", Qris.toDynamic(ok + Qris.crcHex(ok), 12_345).dropLast(8))
    }

    @Test
    fun parseGivesFields() {
        val f = Qris.parse(static)
        assertEquals(listOf("00", "01", "26", "51", "52", "53", "58", "59", "60", "61", "62", "63"), f.map { it.tag })
        assertEquals("11", f[1].value)
        assertEquals(static, f.joinToString("") { it.encode() })
    }
}
