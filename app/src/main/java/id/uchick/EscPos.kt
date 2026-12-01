package id.uchick

import java.io.ByteArrayOutputStream

/**
 * ESC/POS bytes for common 58/80 mm thermal printers. Pure JVM, unit-tested in EscPosTest.
 * Only the basic, widely supported commands are used.
 */
object EscPos {
    private const val ESC = 0x1B
    private const val GS = 0x1D
    private const val LF = 0x0A

    val INIT = byteArrayOf(ESC.toByte(), '@'.code.toByte())

    fun align(a: RAlign) = byteArrayOf(ESC.toByte(), 'a'.code.toByte(), a.escPos.toByte())
    fun bold(on: Boolean) = byteArrayOf(ESC.toByte(), 'E'.code.toByte(), if (on) 1 else 0)
    fun size(s: RSize) = byteArrayOf(GS.toByte(), '!'.code.toByte(), s.escPos.toByte())

    /** Prints the buffer and feeds [n] lines (`ESC d n`). */
    fun feed(n: Int) = byteArrayOf(ESC.toByte(), 'd'.code.toByte(), n.coerceIn(0, 255).toByte())

    /** Partial cut (`GS V 1`). Printers without a cutter ignore it. */
    val CUT = byteArrayOf(GS.toByte(), 'V'.code.toByte(), 1)

    /**
     * One receipt: init, every line with its alignment/bold/size, then a feed so the paper can be
     * torn off past the cutter bar, and an optional cut. Text is forced to ASCII.
     */
    fun build(lines: List<RLine>, cut: Boolean = false, feedLines: Int = 4): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(INIT)
        var align: RAlign? = null
        var bold: Boolean? = null
        var size: RSize? = null
        for (l in lines) {
            if (l.align != align) { out.write(align(l.align)); align = l.align }
            if (l.bold != bold) { out.write(bold(l.bold)); bold = l.bold }
            if (l.size != size) { out.write(size(l.size)); size = l.size }
            out.write(Receipt.ascii(l.text).toByteArray(Charsets.US_ASCII))
            out.write(LF)
        }
        out.write(size(RSize.NORMAL))
        out.write(bold(false))
        out.write(align(RAlign.LEFT))
        out.write(feed(feedLines))
        if (cut) out.write(CUT)
        return out.toByteArray()
    }
}
