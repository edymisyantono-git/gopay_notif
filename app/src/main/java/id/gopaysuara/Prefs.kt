package id.gopaysuara

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    /** Append "di <toko>" to the announcement. */
    var sayMerchant: Boolean
        get() = sp.getBoolean("say_merchant", false)
        set(v) = sp.edit().putBoolean("say_merchant", v).apply()

    /** Speak every announcement twice, for a noisy shop. */
    var repeatTwice: Boolean
        get() = sp.getBoolean("repeat_twice", false)
        set(v) = sp.edit().putBoolean("repeat_twice", v).apply()

    val repeatCount: Int get() = if (repeatTwice) 2 else 1
}
