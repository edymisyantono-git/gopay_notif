package id.uchick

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

    /** Opening sound chosen by the user. */
    var chime: Chime
        get() = Chime.fromKey(sp.getString("chime", null))
        set(v) = sp.edit().putString("chime", v.key).apply()

    /** Let the payment amount pick the opening sound (small / medium / large). */
    var chimeByAmount: Boolean
        get() = sp.getBoolean("chime_by_amount", false)
        set(v) = sp.edit().putBoolean("chime_by_amount", v).apply()

    fun chimeFor(amount: Long?): Chime = Chime.pick(amount, chime, chimeByAmount)

    // --- remote speaker (see Relay) ---------------------------------------------------------

    enum class Role { OFF, SENDER, SPEAKER, OWNER }

    /**
     * OFF = normal cashier; SENDER = cashier that also forwards to a speaker; SPEAKER = this phone
     * only speaks; OWNER = owner/manager phone elsewhere that shows the shop's synced data.
     */
    var role: Role
        get() = runCatching { Role.valueOf(sp.getString("role", null) ?: "OFF") }.getOrDefault(Role.OFF)
        set(v) = sp.edit().putString("role", v.name).apply()

    /** Pairing code this sender publishes with; created on first use. */
    val senderCode: String
        get() = sp.getString("sender_code", null) ?: Relay.newCode().also { sp.edit().putString("sender_code", it).apply() }

    fun renewSenderCode(): String = Relay.newCode().also { sp.edit().putString("sender_code", it).apply() }

    /** Sender: also speak on this phone (off when the owner carries it around). */
    var speakLocal: Boolean
        get() = sp.getBoolean("speak_local", true)
        set(v) = sp.edit().putBoolean("speak_local", v).apply()

    /** Speaker: the pairing code typed in from the sender. */
    var speakerCode: String?
        get() = sp.getString("speaker_code", null)
        set(v) = sp.edit().putString("speaker_code", v).remove("speaker_since").apply()

    /** ntfy server both phones use; must be the same on sender and speaker. */
    var relayServer: String
        get() = sp.getString("relay_server", null) ?: Relay.DEFAULT_SERVER
        set(v) = sp.edit().putString("relay_server", v).remove("speaker_since").apply()

    /** Speaker: id of the last ntfy message handled, to resume after a reconnect without gaps. */
    var speakerSince: String?
        get() = sp.getString("speaker_since", null)
        set(v) = sp.edit().putString("speaker_since", v).apply()

    val isCashier: Boolean get() = role == Role.OFF || role == Role.SENDER

    // --- shop database sync (see Sync.kt) ---------------------------------------------------

    /** Cashier: "Sinkron ke database toko". Default on once a server other than ntfy.sh is set. */
    var syncEnabled: Boolean
        get() = sp.getBoolean("sync_enabled", relayServer != Relay.DEFAULT_SERVER)
        set(v) = sp.edit().putBoolean("sync_enabled", v).apply()

    /** Owner phone: the shop's pairing code copied from the cashier phone. */
    var shopCode: String?
        get() = sp.getString("shop_code", null)
        set(v) = sp.edit().putString("shop_code", v).apply()

    /** Random id of this phone, sent along with pushes (shown on the server for diagnosis). */
    val deviceId: String
        get() = sp.getString("device_id", null)
            ?: java.util.UUID.randomUUID().toString().take(8).also { sp.edit().putString("device_id", it).apply() }

    /** Server + token the sync state below belongs to; a change restarts sync from scratch. */
    var syncIdentity: String?
        get() = sp.getString("sync_identity", null)
        set(v) = sp.edit().putString("sync_identity", v).apply()

    /** Owner phone: server `seq` up to which payments/orders were pulled. */
    var syncCursor: Long
        get() = sp.getLong("sync_cursor", 0)
        set(v) = sp.edit().putLong("sync_cursor", v).apply()

    /** Server menu version the local menu is based on (0 = never synced). */
    var menuVersion: Long
        get() = sp.getLong("menu_version", 0)
        set(v) = sp.edit().putLong("menu_version", v).apply()

    /** Menu edited on this phone and not yet accepted by the server. */
    var menuDirty: Boolean
        get() = sp.getBoolean("menu_dirty", false)
        set(v) = sp.edit().putBoolean("menu_dirty", v).apply()

    var lastSyncOk: Long
        get() = sp.getLong("last_sync_ok", 0)
        set(v) = sp.edit().putLong("last_sync_ok", v).apply()

    // --- owner PIN (see Owner.kt); only a salted hash is stored -------------------------------

    val ownerPinHash: String? get() = sp.getString("owner_pin_hash", null)
    val ownerPinSalt: String? get() = sp.getString("owner_pin_salt", null)

    fun setOwnerPin(salt: String, hash: String) =
        sp.edit().putString("owner_pin_salt", salt).putString("owner_pin_hash", hash).apply()

    // --- customer screen / kiosk (see Kiosk.kt, KioskScreen.kt) --------------------------------

    /** The phone shows the customer screen; survives app restarts. */
    var kioskMode: Boolean
        get() = sp.getBoolean("kiosk_mode", false)
        set(v) {
            // Written at once: the app may be killed right after switching.
            sp.edit().putBoolean("kiosk_mode", v).commit()
        }

    /** 4-digit cashier PIN that closes the customer screen (salted hash only). */
    val kioskPinHash: String? get() = sp.getString("kiosk_pin_hash", null)
    val kioskPinSalt: String? get() = sp.getString("kiosk_pin_salt", null)

    fun setKioskPin(salt: String, hash: String) =
        sp.edit().putString("kiosk_pin_salt", salt).putString("kiosk_pin_hash", hash).apply()

    fun clearKioskPin() = sp.edit().remove("kiosk_pin_salt").remove("kiosk_pin_hash").apply()

    var kioskIdleSeconds: Int
        get() = KioskRules.clampIdleSeconds(sp.getInt("kiosk_idle_s", KioskRules.DEFAULT_IDLE_S))
        set(v) = sp.edit().putInt("kiosk_idle_s", KioskRules.clampIdleSeconds(v)).apply()

    var kioskQrMinutes: Int
        get() = KioskRules.clampQrMinutes(sp.getInt("kiosk_qr_min", KioskRules.DEFAULT_QR_MIN))
        set(v) = sp.edit().putInt("kiosk_qr_min", KioskRules.clampQrMinutes(v)).apply()

    /** Android screen pinning (startLockTask) while the customer screen is shown. */
    var kioskPinning: Boolean
        get() = sp.getBoolean("kiosk_pinning", false)
        set(v) = sp.edit().putBoolean("kiosk_pinning", v).apply()

    /** The shop's static QRIS text; dynamic QR codes with the amount are made from it. */
    var qrisStatic: String
        get() = sp.getString("qris_static", null) ?: Qris.SHOP_STATIC
        set(v) = sp.edit().putString("qris_static", Qris.clean(v)).apply()

    /** TextToSpeech voice name, or null for the engine's default Indonesian voice. */
    var voice: String?
        get() = sp.getString("voice", null)
        set(v) = sp.edit().putString("voice", v).apply()
}
