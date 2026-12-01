package id.gopaysuara

/** Spells a non-negative number in Indonesian words, e.g. 7000 -> "tujuh ribu". */
object Terbilang {
    private val SATUAN = arrayOf(
        "", "satu", "dua", "tiga", "empat", "lima", "enam",
        "tujuh", "delapan", "sembilan", "sepuluh", "sebelas",
    )

    fun of(n: Long): String {
        require(n >= 0) { "negative amount: $n" }
        return if (n == 0L) "nol" else words(n)
    }

    private fun words(n: Long): String = when {
        n < 12 -> SATUAN[n.toInt()]
        n < 20 -> words(n - 10) + " belas"
        n < 100 -> words(n / 10) + " puluh" + tail(n % 10)
        n < 200 -> "seratus" + tail(n - 100)
        n < 1_000 -> words(n / 100) + " ratus" + tail(n % 100)
        n < 2_000 -> "seribu" + tail(n - 1_000)
        n < 1_000_000 -> words(n / 1_000) + " ribu" + tail(n % 1_000)
        n < 1_000_000_000 -> words(n / 1_000_000) + " juta" + tail(n % 1_000_000)
        n < 1_000_000_000_000 -> words(n / 1_000_000_000) + " miliar" + tail(n % 1_000_000_000)
        else -> words(n / 1_000_000_000_000) + " triliun" + tail(n % 1_000_000_000_000)
    }

    private fun tail(rest: Long): String = if (rest == 0L) "" else " " + words(rest)
}
