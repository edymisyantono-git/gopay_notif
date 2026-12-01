package id.uchick

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Two access levels: the cashier (default, no login) and the owner (6-digit PIN).
 * Owner-only: menu & prices, and settings (⚙). Everything else is open to the cashier.
 *
 * The PIN is stored only as a salted, iterated SHA-256 hash. Owner mode ends after
 * [IDLE_MS] without interaction or when the app has been in the background for [AWAY_MS].
 */
object OwnerPin {
    const val LENGTH = 6
    const val MAX_TRIES = 5
    const val LOCKOUT_MS = 30_000L
    private const val ROUNDS = 20_000

    /** Null if the PIN is acceptable, else the reason (Indonesian, shown to the user). */
    fun problem(pin: String): String? = when {
        pin.length != LENGTH || !pin.all { it in '0'..'9' } -> "PIN harus 6 angka."
        pin.toSet().size == 1 -> "PIN terlalu mudah ditebak (angka sama semua)."
        pin in "0123456789" || pin in "9876543210" -> "PIN terlalu mudah ditebak (angka berurutan)."
        else -> null
    }

    fun newSalt(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()

    fun hash(pin: String, salt: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        var h = (salt + ":" + pin).toByteArray()
        repeat(ROUNDS) { h = md.digest(h + salt.toByteArray()) }
        return h.toHex()
    }

    /** Constant-time comparison of the typed PIN against the stored hash. */
    fun matches(pin: String, salt: String, storedHash: String): Boolean =
        MessageDigest.isEqual(hash(pin, salt).toByteArray(), storedHash.toByteArray())

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

/** Owner session state; [clock] is injectable for tests. */
class OwnerSession(private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        const val IDLE_MS = 5 * 60_000L
        const val AWAY_MS = 2 * 60_000L
    }

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked

    private var lastActive = 0L
    private var wentAway = 0L
    private var failures = 0
    private var lockedUntil = 0L

    /** Milliseconds the keypad stays blocked after too many wrong PINs (0 = not blocked). */
    fun blockedForMs(): Long = (lockedUntil - clock()).coerceAtLeast(0)

    /** Returns true and opens owner mode if [ok]; counts failures otherwise. */
    fun attempt(ok: Boolean): Boolean {
        if (blockedForMs() > 0) return false
        if (ok) {
            failures = 0
            _unlocked.value = true
            lastActive = clock()
            return true
        }
        failures++
        if (failures >= OwnerPin.MAX_TRIES) {
            failures = 0
            lockedUntil = clock() + OwnerPin.LOCKOUT_MS
        }
        return false
    }

    fun touch() {
        if (_unlocked.value) lastActive = clock()
    }

    /** Locks if idle too long; call periodically. */
    fun checkIdle() {
        if (_unlocked.value && clock() - lastActive > IDLE_MS) lock()
    }

    fun onBackground() { wentAway = clock() }

    fun onForeground() {
        if (wentAway != 0L && clock() - wentAway > AWAY_MS) lock()
        wentAway = 0L
        checkIdle()
    }

    fun lock() { _unlocked.value = false }
}

/** App-wide owner session backed by the PIN in [Prefs]. */
object Owner {
    val session = OwnerSession()

    val hasPin: Boolean get() = Prefs.ownerPinHash != null

    fun setPin(pin: String) {
        val salt = OwnerPin.newSalt()
        Prefs.setOwnerPin(salt, OwnerPin.hash(pin, salt))
        session.attempt(true)
    }

    fun tryPin(pin: String): Boolean {
        val salt = Prefs.ownerPinSalt ?: return false
        val hash = Prefs.ownerPinHash ?: return false
        if (session.blockedForMs() > 0) return false
        return session.attempt(OwnerPin.matches(pin, salt, hash))
    }
}
