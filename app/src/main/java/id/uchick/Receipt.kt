package id.uchick

import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Character size of a receipt line (ESC/POS `GS !`). */
enum class RSize(val escPos: Int, val widthFactor: Int) {
    NORMAL(0x00, 1),
    /** Double height only: still the full number of characters per line. */
    TALL(0x01, 1),
    /** Double width and height: half the characters per line. */
    DOUBLE(0x11, 2),
}

enum class RAlign(val escPos: Int) { LEFT(0), CENTER(1), RIGHT(2) }

/** One printed line. [text] is plain ASCII and already fits the paper for its [size]. */
data class RLine(
    val text: String,
    val align: RAlign = RAlign.LEFT,
    val bold: Boolean = false,
    val size: RSize = RSize.NORMAL,
)

/** Shop texts printed on the customer receipt (set in Pengaturan > Printer struk). */
data class ShopInfo(val name: String, val address: String = "", val footer: String = "")

/**
 * Receipt layouts for a 58 mm (32 characters, Font A) or 80 mm (48 characters) thermal printer.
 * Pure JVM, unit-tested in ReceiptTest; turned into printer bytes by [EscPos] and shown on
 * screen as a monospace preview.
 */
object Receipt {
    const val WIDTH_58 = 32
    const val WIDTH_80 = 48

    /**
     * Thermal printers print one byte per character from a code page we do not control, so
     * every text becomes plain printable ASCII: accents dropped, dashes/bullets/quotes replaced,
     * emoji and anything else removed.
     */
    fun ascii(s: String): String {
        val replaced = buildString {
            for (ch in s) {
                append(
                    when (ch) {
                        '–', '—', '−', '‐', '‑' -> "-"
                        '·', '•', '‧' -> "-"
                        '‘', '’', '‚', '′' -> "'"
                        '“', '”', '„', '″' -> "\""
                        '…' -> "..."
                        '×' -> "x"
                        ' ', '\t' -> " "
                        'ß' -> "ss"
                        'Æ' -> "AE"
                        'æ' -> "ae"
                        'Ø' -> "O"
                        'ø' -> "o"
                        '\n', '\r' -> " "
                        else -> ch.toString()
                    },
                )
            }
        }
        val decomposed = Normalizer.normalize(replaced, Normalizer.Form.NFD)
        return decomposed.filter { it in ' '..'~' }
    }

    /** "15.000" (no currency sign), for item columns. */
    fun number(amount: Long): String = String.format(Locale.US, "%,d", amount).replace(',', '.')

    /** "Rp15.000", for totals. */
    fun rupiah(amount: Long): String = (if (amount < 0) "-Rp" else "Rp") + number(kotlin.math.abs(amount))

    /** Splits [text] into lines of at most [width] characters, breaking at spaces when possible. */
    fun wrap(text: String, width: Int): List<String> {
        require(width > 0)
        val out = mutableListOf<String>()
        var line = StringBuilder()
        for (word in text.trim().split(Regex(" +"))) {
            if (word.isEmpty()) continue
            var w = word
            while (w.length > width) {
                if (line.isNotEmpty()) {
                    val room = width - line.length - 1
                    if (room > 0) {
                        line.append(' ').append(w, 0, room)
                        w = w.substring(room)
                    }
                    out += line.toString(); line = StringBuilder()
                } else {
                    out += w.substring(0, width); w = w.substring(width)
                }
            }
            if (w.isEmpty()) continue
            if (line.isEmpty()) line.append(w)
            else if (line.length + 1 + w.length <= width) line.append(' ').append(w)
            else { out += line.toString(); line = StringBuilder(w) }
        }
        if (line.isNotEmpty()) out += line.toString()
        return out.ifEmpty { listOf("") }
    }

    /**
     * [left] and [right] on one line of exactly [width] characters, right column flush right.
     * A long [left] wraps; the right text stays on the first line and the following lines keep
     * clear of the right column.
     */
    fun leftRight(left: String, right: String, width: Int): List<String> {
        val r = right.take(width)
        val leftWidth = width - r.length - 1
        if (leftWidth < 4) return wrap(left, width) + listOf(r.padStart(width))
        val parts = wrap(left, leftWidth)
        return parts.mapIndexed { i, p ->
            if (i == 0) p.padEnd(width - r.length) + r else p
        }
    }

    /** [text] wrapped behind [prefix] on the first line and aligned under it on the next ones. */
    fun indented(prefix: String, text: String, width: Int): List<String> =
        wrap(text, width - prefix.length).mapIndexed { i, s -> (if (i == 0) prefix else " ".repeat(prefix.length)) + s }

    fun separator(width: Int, ch: Char = '-'): String = ch.toString().repeat(width)

    private fun lines(texts: List<String>, align: RAlign = RAlign.LEFT, bold: Boolean = false, size: RSize = RSize.NORMAL) =
        texts.map { RLine(it, align, bold, size) }

    private fun timeText(t: Long, tz: TimeZone) = SimpleDateFormat("dd/MM/yyyy HH:mm", Recap.ID).apply { timeZone = tz }.format(Date(t))

    private fun dineText(o: Order) = if (o.dineIn) "Makan di sini" else "Bawa pulang"

    /** Customer payment receipt (struk pembayaran). */
    fun customer(o: Order, shop: ShopInfo, width: Int, tz: TimeZone = TimeZone.getDefault()): List<RLine> {
        val out = mutableListOf<RLine>()
        val name = ascii(shop.name).ifBlank { "Urban Chickroll" }
        out += lines(wrap(name.uppercase(Locale.ROOT), width / 2), RAlign.CENTER, bold = true, size = RSize.DOUBLE)
        if (shop.address.isNotBlank()) out += lines(wrap(ascii(shop.address), width), RAlign.CENTER)
        out += RLine(separator(width))
        out += lines(leftRight("Tanggal", timeText(o.paidAt ?: o.created, tz), width))
        out += lines(leftRight("No. order", PosLogic.orderCode(o, tz), width))
        if (o.queue != null) out += lines(leftRight("No. antrian", o.queue.toString(), width), bold = true)
        if (o.customer.isNotBlank()) out += lines(leftRight("Pelanggan", ascii(o.customer).take(width - 11), width))
        out += RLine(dineText(o))
        out += RLine(separator(width))
        for (l in o.lines) {
            out += lines(leftRight("${l.qty} x ${ascii(l.name)}", number(l.total), width))
            if (l.qty > 1) out += RLine("    @" + number(l.price))
            if (l.note.isNotBlank()) out += lines(indented("  * ", ascii(l.note), width))
        }
        out += RLine(separator(width))
        out += lines(leftRight("TOTAL", rupiah(o.total), width), bold = true)
        out += lines(leftRight("Bayar", o.method.label, width))
        if (o.method == PayMethod.TUNAI && o.cashReceived != null) {
            out += lines(leftRight("Tunai", rupiah(o.cashReceived), width))
            out += lines(leftRight("Kembali", rupiah(o.change ?: 0), width))
        }
        out += RLine(separator(width))
        out += RLine(if (o.status.isPaid) "LUNAS" else o.status.label.uppercase(Locale.ROOT), RAlign.CENTER, bold = true)
        out += RLine("Terima kasih", RAlign.CENTER)
        if (shop.footer.isNotBlank()) out += lines(wrap(ascii(shop.footer), width), RAlign.CENTER)
        return out
    }

    /** Kitchen / order ticket (struk order) with a big queue number. */
    fun kitchen(o: Order, width: Int, tz: TimeZone = TimeZone.getDefault()): List<RLine> {
        val out = mutableListOf<RLine>()
        out += RLine("ORDER DAPUR", RAlign.CENTER, bold = true)
        out += RLine("NO. ANTRIAN", RAlign.CENTER)
        out += RLine(o.queue?.toString() ?: "-", RAlign.CENTER, bold = true, size = RSize.DOUBLE)
        out += RLine(dineText(o).uppercase(Locale.ROOT), RAlign.CENTER, bold = true, size = RSize.TALL)
        val time = SimpleDateFormat("HH:mm", Recap.ID).apply { timeZone = tz }.format(Date(o.paidAt ?: o.created))
        out += lines(leftRight("Jam $time", "No. ${PosLogic.orderCode(o, tz)}", width))
        if (o.customer.isNotBlank()) out += lines(wrap("Pelanggan: " + ascii(o.customer), width))
        out += RLine(separator(width))
        for (l in o.lines) {
            out += lines(wrap("${l.qty} x ${ascii(l.name)}", width), bold = true, size = RSize.TALL)
            if (l.note.isNotBlank()) out += lines(indented("   * ", ascii(l.note), width))
        }
        out += RLine(separator(width))
        out += RLine("Jumlah item: ${o.itemCount}")
        if (o.note.isNotBlank()) out += lines(wrap("Catatan: " + ascii(o.note), width), bold = true)
        return out
    }

    /** Test page for the printer settings. */
    fun test(shop: ShopInfo, width: Int, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): List<RLine> {
        val out = mutableListOf<RLine>()
        out += RLine("TES CETAK", RAlign.CENTER, bold = true, size = RSize.DOUBLE)
        out += lines(wrap(ascii(shop.name).ifBlank { "Urban Chickroll" }, width), RAlign.CENTER)
        out += RLine(timeText(now, tz), RAlign.CENTER)
        out += RLine(separator(width))
        out += RLine("1234567890".repeat(width / 10 + 1).take(width))
        out += lines(leftRight("Kiri", "Kanan", width))
        out += RLine("Tebal", bold = true)
        out += RLine("Tinggi", size = RSize.TALL)
        out += RLine("12", RAlign.CENTER, bold = true, size = RSize.DOUBLE)
        out += RLine(separator(width))
        out += RLine("Printer siap dipakai", RAlign.CENTER)
        return out
    }

    /**
     * Plain-text rendering (as it would look on paper, double-width text spaced out), for tests
     * and for sharing. Each line is at most [width] characters.
     */
    fun plainText(lines: List<RLine>, width: Int): String = lines.joinToString("\n") { l ->
        val text = if (l.size.widthFactor == 2) l.text.toCharArray().joinToString(" ") else l.text
        when (l.align) {
            RAlign.LEFT -> text
            RAlign.CENTER -> " ".repeat(((width - text.length) / 2).coerceAtLeast(0)) + text
            RAlign.RIGHT -> text.padStart(width)
        }.trimEnd()
    }
}
