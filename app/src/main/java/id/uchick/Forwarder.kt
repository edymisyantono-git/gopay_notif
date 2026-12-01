package id.uchick

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sender side of the remote speaker: encrypts each payment and publishes it to ntfy.sh.
 * Runs off the main thread and never delays the local announcement. A failed send is retried
 * with backoff until the payment is too old to be worth speaking ([Relay.SPEAK_WITHIN_MS]).
 */
object Forwarder {
    private const val TAG = "UChick"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.forLanguageTag("id-ID"))

    /** Human-readable result of the latest send, for the settings screen. */
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    fun forward(p: Payment) {
        if (Prefs.role != Prefs.Role.SENDER) return
        send(Relay.Message(Relay.Kind.PAYMENT, p.id, p.time, p.amount, p.merchant, p.title), label = p.amount?.let(::formatRupiah) ?: "pembayaran")
    }

    fun sendTest() = send(Relay.Message(Relay.Kind.TEST, "test-${System.currentTimeMillis()}", System.currentTimeMillis()), label = "tes")

    private fun send(m: Relay.Message, label: String) {
        val code = Prefs.senderCode
        scope.launch {
            var wait = 2_000L
            var attempt = 1
            while (true) {
                try {
                    NtfyClient.publish(Relay.topic(code), Relay.encrypt(code, m))
                    _status.value = "Terkirim $label, ${now()}"
                    return@launch
                } catch (e: Exception) {
                    Log.w(TAG, "forward attempt $attempt failed", e)
                    if (System.currentTimeMillis() - m.time + wait > Relay.SPEAK_WITHIN_MS) {
                        _status.value = "Gagal kirim $label (${e.javaClass.simpleName}), ${now()}"
                        return@launch
                    }
                    _status.value = "Mencoba ulang $label (percobaan $attempt)..."
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(60_000L)
                    attempt++
                }
            }
        }
    }

    private fun now() = synchronized(clock) { clock.format(Date()) }
}
