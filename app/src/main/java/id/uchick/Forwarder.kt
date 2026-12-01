package id.uchick

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Payments waiting to be published for the remote speaker and the Pi WhatsApp bridge.
 * Pure JVM (no Android APIs) so it is unit-tested; [Forwarder] persists it to a file.
 */
class ForwardQueue(private val max: Int = 2_000) {
    private val items = ArrayList<Relay.Message>()

    val size: Int get() = synchronized(items) { items.size }
    fun peek(): Relay.Message? = synchronized(items) { items.firstOrNull() }
    fun snapshot(): List<Relay.Message> = synchronized(items) { items.toList() }

    /** Adds [m] unless a message with the same id is already waiting. Oldest first; drops the oldest beyond [max]. */
    fun add(m: Relay.Message): Boolean = synchronized(items) {
        if (items.any { it.id == m.id }) return false
        items += m
        while (items.size > max) items.removeAt(0)
        true
    }

    fun remove(id: String) = synchronized(items) { items.removeAll { it.id == id } }

    /** One message per line, tab-separated; tabs/newlines inside fields become spaces. */
    fun encode(): String = synchronized(items) {
        items.joinToString("\n") { m ->
            listOf(m.kind.name, m.id, m.time.toString(), m.amount?.toString().orEmpty(), m.merchant.orEmpty(), m.title)
                .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
        }
    }

    companion object {
        fun decode(text: String, max: Int = 2_000): ForwardQueue {
            val q = ForwardQueue(max)
            text.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val f = line.split('\t')
                if (f.size == 6) runCatching {
                    q.add(
                        Relay.Message(
                            kind = Relay.Kind.valueOf(f[0]), id = f[1], time = f[2].toLong(),
                            amount = f[3].toLongOrNull(), merchant = f[4].ifEmpty { null }, title = f[5],
                        ),
                    )
                }
            }
            return q
        }
    }
}

/**
 * Sender side of the remote speaker and WhatsApp reports: encrypts each payment and publishes it
 * to the ntfy relay. Never delays the local announcement. Payments are kept in a persistent queue
 * and retried until they are delivered — also after a long internet outage or a phone restart.
 * Late payments are handled at the receiving end: the speaker logs them without speaking, the
 * WhatsApp bridge sends one "pembayaran tertunda" summary.
 */
object Forwarder {
    private const val TAG = "UChick"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.forLanguageTag("id-ID"))

    private var file: File? = null
    private var queue = ForwardQueue()
    private var worker: Job? = null

    /** Human-readable result of the latest send, for the settings screen. */
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    /** Payments still waiting to be sent (for the online/offline badge). */
    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending

    /** False while the last publish attempt failed (relay server unreachable). */
    private val _lastOk = MutableStateFlow(true)
    val lastOk: StateFlow<Boolean> = _lastOk

    /** Loads payments that were still waiting when the app stopped and resumes sending them. */
    @Synchronized
    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "forward_queue.txt")
        file = f
        queue = runCatching { ForwardQueue.decode(if (f.exists()) f.readText() else "") }.getOrElse { ForwardQueue() }
        _pending.value = queue.size
        if (queue.size > 0) {
            _status.value = "${queue.size} pembayaran menunggu dikirim"
            kick()
        }
    }

    fun forward(p: Payment) {
        if (Prefs.role != Prefs.Role.SENDER) return
        if (queue.add(Relay.Message(Relay.Kind.PAYMENT, p.id, p.time, p.amount, p.merchant, p.title))) save()
        kick()
    }

    /** A test is only useful live: tried for a short while, never queued. */
    fun sendTest() {
        val m = Relay.Message(Relay.Kind.TEST, "test-${System.currentTimeMillis()}", System.currentTimeMillis())
        scope.launch {
            var wait = 2_000L
            repeat(5) { attempt ->
                try {
                    publish(m)
                    _status.value = "Terkirim tes, ${now()}"
                    return@launch
                } catch (e: Exception) {
                    Log.w(TAG, "test send attempt ${attempt + 1} failed", e)
                    _status.value = "Tes belum terkirim (${e.javaClass.simpleName}), mencoba lagi..."
                    delay(wait)
                    wait *= 2
                }
            }
            _status.value = "Tes gagal terkirim: periksa internet dan server perantara, ${now()}"
        }
    }

    /** Starts the single worker that drains the queue, if it is not running. */
    @Synchronized
    private fun kick() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            var wait = 2_000L
            while (true) {
                val m = queue.peek() ?: break
                try {
                    publish(m)
                    queue.remove(m.id)
                    save()
                    _lastOk.value = true
                    wait = 2_000L
                    val left = queue.size
                    _status.value = "Terkirim ${m.amount?.let(::formatRupiah) ?: "pembayaran"}, ${now()}" +
                        if (left > 0) " · $left lagi menunggu" else ""
                } catch (e: Exception) {
                    Log.w(TAG, "forward failed, ${queue.size} waiting", e)
                    _lastOk.value = false
                    _status.value = "${queue.size} pembayaran tertunda (internet/server). Mencoba lagi otomatis..."
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(60_000L)
                }
            }
        }
    }

    private fun publish(m: Relay.Message) {
        val code = Prefs.senderCode
        NtfyClient.publish(Relay.topic(code), Relay.encrypt(code, m))
    }

    @Synchronized
    private fun save() {
        _pending.value = queue.size
        val f = file ?: return
        try {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(queue.encode())
            tmp.renameTo(f)
        } catch (e: Exception) {
            Log.w(TAG, "forward queue not saved", e)
        }
    }

    private fun now() = synchronized(clock) { clock.format(Date()) }
}
