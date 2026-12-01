package id.uchick

/** Opening sounds played before the spoken announcement. Files come from tools/make_sounds.py. */
enum class Chime(val key: String, val label: String, val hint: String, val resId: Int?) {
    NONE("none", "Tanpa bunyi", "Langsung kalimat", null),
    CEKRING("cekring", "Cekring", "Mesin kasir", R.raw.cekring),
    KOIN("koin", "Koin jatuh", "Ramai, uang masuk", R.raw.koin),
    BEL("bel", "Bel meja", "Ting! Singkat dan jelas", R.raw.bel),
    DINGDONG("dingdong", "Ding-dong", "Lembut, sopan", R.raw.dingdong),
    CHIME("chime", "Chime do-mi-sol", "Ceria, terdengar sukses", R.raw.chime),
    GEMERINCING("gemerincing", "Gemerincing", "Koin + bel, meriah", R.raw.gemerincing),
    MARIMBA("marimba", "Marimba", "Hangat, tidak menusuk", R.raw.marimba);

    /** Name the sound is registered under in TextToSpeech (an earcon). */
    val earcon: String get() = "[$key]"

    companion object {
        val DEFAULT = CEKRING

        fun fromKey(key: String?): Chime = entries.firstOrNull { it.key == key } ?: DEFAULT

        const val SMALL_BELOW = 50_000L
        const val BIG_ABOVE = 500_000L

        /**
         * The sound for a payment. With [byAmount] the size of the payment picks it:
         * below Rp50.000 bell, up to Rp500.000 cash register, above that coins + bell.
         * An unknown amount falls back to [selected].
         */
        fun pick(amount: Long?, selected: Chime, byAmount: Boolean): Chime = when {
            !byAmount || amount == null -> selected
            amount < SMALL_BELOW -> BEL
            amount <= BIG_ABOVE -> CEKRING
            else -> GEMERINCING
        }
    }
}
