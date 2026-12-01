package id.uchick

/**
 * Customer self-order ("Mode pelanggan" / kiosk): pure rules, no Android, unit-tested in KioskTest.
 *
 * Flow: WELCOME -> MENU -> CHECKOUT -> (QRIS_WAIT -> PAID) or CASH_WAIT -> WELCOME.
 * Nothing here assumes it runs on the GoPay phone: the kiosk only creates orders and watches
 * their status, so a separate customer tablet that learns the status by sync works the same.
 */
enum class KioskStage {
    WELCOME,
    /** Menu grid + cart. */
    MENU,
    /** Review, dine-in / take-away, choose QRIS or cash. */
    CHECKOUT,
    /** Dynamic QRIS on screen, countdown running, order MENUNGGU_QRIS. */
    QRIS_WAIT,
    /** Paid: big queue number, back to welcome after a while. */
    PAID,
    /** Cash at the counter: order code shown, back to welcome after a while. */
    CASH_WAIT,
}

/** Timings of the customer screen (from the owner's settings, see [KioskRules.config]). */
data class KioskConfig(
    val idleMs: Long = 60_000,
    val askMs: Long = 10_000,
    val qrisMs: Long = 5 * 60_000,
    val paidMs: Long = 15_000,
    val cashMs: Long = 20_000,
)

/** What the customer screen must do now. */
sealed class KioskTick {
    /** Nothing to do. */
    data object None : KioskTick()
    /** Show "Masih di sini?" with [secondsLeft]. */
    data class AskStillHere(val secondsLeft: Int) : KioskTick()
    /** Idle too long: clear the cart, back to welcome. */
    data object Reset : KioskTick()
    /** A countdown is running (QRIS payment or the auto-return of a final screen). */
    data class Countdown(val secondsLeft: Int) : KioskTick()
    /** QRIS countdown over: cancel the order (unless it got paid meanwhile). */
    data object QrisExpired : KioskTick()
    /** Final screen shown long enough: back to welcome. */
    data object Done : KioskTick()
}

object KioskRules {
    const val MIN_IDLE_S = 20
    const val MAX_IDLE_S = 600
    const val DEFAULT_IDLE_S = 60
    const val MIN_QR_MIN = 1
    const val MAX_QR_MIN = 15
    const val DEFAULT_QR_MIN = 5

    fun clampIdleSeconds(s: Int): Int = s.coerceIn(MIN_IDLE_S, MAX_IDLE_S)
    fun clampQrMinutes(m: Int): Int = m.coerceIn(MIN_QR_MIN, MAX_QR_MIN)

    fun config(idleSeconds: Int, qrMinutes: Int): KioskConfig =
        KioskConfig(idleMs = clampIdleSeconds(idleSeconds) * 1000L, qrisMs = clampQrMinutes(qrMinutes) * 60_000L)

    private fun secondsCeil(ms: Long): Int = ((ms + 999) / 1000).toInt()

    /**
     * [lastTouch]: last touch anywhere on the customer screen; [stageSince]: when [stage] began.
     * Idle rules apply only while ordering (MENU / CHECKOUT); a pending QRIS uses its own countdown.
     */
    fun tick(stage: KioskStage, now: Long, lastTouch: Long, stageSince: Long, cfg: KioskConfig = KioskConfig()): KioskTick =
        when (stage) {
            KioskStage.WELCOME -> KioskTick.None
            KioskStage.MENU, KioskStage.CHECKOUT -> {
                val idle = now - maxOf(lastTouch, stageSince)
                when {
                    idle < cfg.idleMs -> KioskTick.None
                    idle < cfg.idleMs + cfg.askMs -> KioskTick.AskStillHere(secondsCeil(cfg.idleMs + cfg.askMs - idle))
                    else -> KioskTick.Reset
                }
            }
            KioskStage.QRIS_WAIT -> countdown(stageSince + cfg.qrisMs - now, KioskTick.QrisExpired)
            KioskStage.PAID -> countdown(stageSince + cfg.paidMs - now, KioskTick.Done)
            KioskStage.CASH_WAIT -> countdown(stageSince + cfg.cashMs - now, KioskTick.Done)
        }

    private fun countdown(left: Long, end: KioskTick): KioskTick = if (left <= 0) end else KioskTick.Countdown(secondsCeil(left))

    /**
     * Stage to switch to when the watched order's status is [status] (null = order gone), or null
     * to stay. Only the QRIS wait reacts: paid -> PAID, cancelled / gone -> WELCOME.
     */
    fun afterOrderStatus(stage: KioskStage, status: OrderStatus?): KioskStage? {
        if (stage != KioskStage.QRIS_WAIT) return null
        return when {
            status == null -> KioskStage.WELCOME
            status.isPaid -> KioskStage.PAID
            status == OrderStatus.BATAL -> KioskStage.WELCOME
            else -> null
        }
    }

    /** "4:59" for the QRIS countdown. */
    fun clock(secondsLeft: Int): String {
        val s = secondsLeft.coerceAtLeast(0)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** Which PIN leaves the customer screen: the cashier PIN when set, else the owner PIN; null = none set. */
    fun exitPinLength(hasCashierPin: Boolean, hasOwnerPin: Boolean): Int? = when {
        hasCashierPin -> CashierPin.LENGTH
        hasOwnerPin -> OwnerPin.LENGTH
        else -> null
    }

    /** The customer screen may only be opened when some PIN can close it again. */
    fun canEnter(hasCashierPin: Boolean, hasOwnerPin: Boolean): Boolean = exitPinLength(hasCashierPin, hasOwnerPin) != null
}

/** 4-digit cashier PIN that closes the customer screen. Hashed like the owner PIN ([OwnerPin.hash]). */
object CashierPin {
    const val LENGTH = 4

    /** Null if acceptable, else the reason (Indonesian). */
    fun problem(pin: String): String? = when {
        pin.length != LENGTH || !pin.all { it in '0'..'9' } -> "PIN kasir harus 4 angka."
        pin.toSet().size == 1 -> "PIN terlalu mudah ditebak (angka sama semua)."
        pin in "0123456789" || pin in "9876543210" -> "PIN terlalu mudah ditebak (angka berurutan)."
        else -> null
    }
}

/** Wrong-PIN counter: after [OwnerPin.MAX_TRIES] failures the keypad is blocked for [OwnerPin.LOCKOUT_MS]. */
class PinThrottle(private val clock: () -> Long = System::currentTimeMillis) {
    private var failures = 0
    private var lockedUntil = 0L

    fun blockedForMs(): Long = (lockedUntil - clock()).coerceAtLeast(0)

    /** Records one attempt; returns true only when [ok] and not blocked. */
    fun attempt(ok: Boolean): Boolean {
        if (blockedForMs() > 0) return false
        if (ok) { failures = 0; return true }
        failures++
        if (failures >= OwnerPin.MAX_TRIES) {
            failures = 0
            lockedUntil = clock() + OwnerPin.LOCKOUT_MS
        }
        return false
    }
}
