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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Plain HTTPS JSON calls to the sync server (blocking; call from Dispatchers.IO only). */
object SyncHttp {
    class Response(val code: Int, val body: String)

    fun call(method: String, url: String, token: String, body: String? = null): Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        NtfyClient.secure(conn)
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.requestMethod = method
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", "UChick")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            return Response(code, text)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Shop database sync (server: pi/sync/sync_server.py, reached at relay server + "/sync").
 *
 * - Cashier phone (roles OFF/SENDER, switch on): pushes new/changed payments and orders from a
 *   persistent [Outbox], keeps the menu in step with the server.
 * - Owner phone (role OWNER): pulls payments, orders and the menu into the local stores, so the
 *   existing screens show the shop's data. Pulled data is never announced, forwarded, matched
 *   to QRIS orders or printed.
 * - Menu edits on any phone: PUT with the base version; on 409 the server's menu wins and the
 *   user is told.
 *
 * Runs on Dispatchers.IO, one run at a time; failures retry with backoff, nothing is lost
 * while offline (the outbox and menu flag are on disk).
 */
object Sync {
    private const val TAG = "UChick"
    private const val TICK_MS = 60_000L
    private const val PULL_LIMIT = 500

    data class State(
        val active: Boolean = false,
        val running: Boolean = false,
        val lastOk: Long? = null,
        val error: String? = null,
        val pending: Int = 0,
        /** One-off message, e.g. the menu was changed on another phone. */
        val notice: String? = null,
    ) {
        val line: String get() = if (!active) "Sinkron mati" else SyncLogic.statusLine(lastOk, error, pending, running)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val writer = Executors.newSingleThreadExecutor()
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    @Volatile private var ready = false
    private lateinit var outboxFile: File
    private var outbox = Outbox()
    private var debounce: Job? = null
    private var ticker: Job? = null
    private val tickHolders = HashSet<String>()
    private var failures = 0

    fun init(ctx: Context) {
        outboxFile = File(ctx.filesDir, "sync_outbox.json")
        outbox = if (outboxFile.exists()) Outbox.decode(runCatching { outboxFile.readText() }.getOrNull()) else Outbox()
        ready = true
        refreshState()
    }

    // --- configuration ---------------------------------------------------------------------

    /** Pairing code used as the shop's key: the cashier's own code, or the one typed on the owner phone. */
    private fun code(): String? = when (Prefs.role) {
        Prefs.Role.OFF, Prefs.Role.SENDER -> Prefs.senderCode
        Prefs.Role.OWNER -> Prefs.shopCode
        Prefs.Role.SPEAKER -> null
    }

    /** Whether this phone syncs at all with the current settings. */
    val active: Boolean
        get() = Prefs.relayServer != Relay.DEFAULT_SERVER && when (Prefs.role) {
            Prefs.Role.OFF, Prefs.Role.SENDER -> Prefs.syncEnabled
            Prefs.Role.OWNER -> Prefs.shopCode != null
            Prefs.Role.SPEAKER -> false
        }

    private val cashier: Boolean get() = Prefs.isCashier

    fun canEditMenu(): Boolean = !active || SyncLogic.canEditMenu(cashier, Prefs.menuVersion)

    fun clearNotice() { _state.value = _state.value.copy(notice = null) }

    @Synchronized
    private fun setOutbox(o: Outbox) {
        if (o == outbox) return
        outbox = o
        val text = o.encode()
        writer.execute {
            runCatching {
                val tmp = File(outboxFile.parentFile, outboxFile.name + ".tmp")
                tmp.writeText(text)
                tmp.renameTo(outboxFile)
            }.onFailure { Log.w(TAG, "outbox not saved", it) }
        }
    }

    @Synchronized private fun currentOutbox(): Outbox = outbox

    private fun pendingCount(): Int {
        val o = currentOutbox()
        return (if (o.full) PaymentLog.items.value.size + OrderStore.orders.value.size else o.size) + if (Prefs.menuDirty) 1 else 0
    }

    private fun refreshState(running: Boolean = _state.value.running, error: String? = _state.value.error) {
        val ok = Prefs.lastSyncOk.takeIf { it > 0 }
        _state.value = _state.value.copy(
            active = active, running = running, lastOk = ok, error = error,
            pending = if (cashier) pendingCount() else if (Prefs.menuDirty) 1 else 0,
        )
    }

    // --- hooks from the stores --------------------------------------------------------------

    fun onLocalPayment(p: Payment) {
        if (!ready || !cashier || !active) return
        synchronized(this) { setOutbox(outbox.addPayment(p.id)) }
        refreshState()
        request(3_000)
    }

    fun onLocalOrders(changed: List<Order>) {
        if (!ready || !cashier || !active) return
        synchronized(this) { setOutbox(outbox.addOrders(changed)) }
        refreshState()
        request(3_000)
    }

    fun onLocalMenuEdit() {
        if (!ready || !active) return
        Prefs.menuDirty = true
        refreshState()
        request(1_500)
    }

    /** Cashier switch "Sinkron ke database toko". Turning it on re-sends everything (nothing was queued while off). */
    fun setEnabled(on: Boolean) {
        Prefs.syncEnabled = on
        if (on) Prefs.syncIdentity = null
        onSettingsChanged()
    }

    /** Settings changed (role, server, code, switch): re-evaluate and sync soon. */
    fun onSettingsChanged() {
        if (!ready) return
        refreshState(error = null)
        request(500)
    }

    // --- triggers ---------------------------------------------------------------------------

    /** Runs a sync after [delayMs]; a newer request replaces one still waiting (debounce). */
    @Synchronized
    fun request(delayMs: Long = 0) {
        if (!ready) return
        debounce?.cancel()
        debounce = scope.launch {
            delay(delayMs)
            // Start the run as its own job so a later debounce cannot cancel it half-way.
            scope.launch { runOnce() }
        }
    }

    /** Periodic sync every minute while at least one holder (listener service, open app) is alive. */
    @Synchronized
    fun startTicker(holder: String) {
        tickHolders += holder
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                request(0)
                delay(TICK_MS)
            }
        }
    }

    @Synchronized
    fun stopTicker(holder: String) {
        tickHolders -= holder
        if (tickHolders.isEmpty()) { ticker?.cancel(); ticker = null }
    }

    // --- one run ----------------------------------------------------------------------------

    private class HttpError(msg: String) : IOException(msg)

    suspend fun runOnce() {
        if (!ready) return
        if (!mutex.tryLock()) {
            // A run is already going: run once more right after it (new data may have missed it).
            again = true
            return
        }
        again = false
        try {
            if (!active) { refreshState(running = false, error = null); return }
            val code = code() ?: return
            val base = SyncProtocol.baseUrl(Prefs.relayServer)
            val token = SyncProtocol.token(code)
            checkIdentity(base, token)
            refreshState(running = true)
            try {
                if (cashier) pushOutbox(base, token)
                syncMenu(base, token)
                if (Prefs.role == Prefs.Role.OWNER) pull(base, token)
                Prefs.lastSyncOk = System.currentTimeMillis()
                failures = 0
                refreshState(running = false, error = null)
            } catch (e: Exception) {
                Log.w(TAG, "sync failed", e)
                failures++
                refreshState(running = false, error = describe(e))
                request(SyncLogic.backoffMs(failures))
            }
        } finally {
            mutex.unlock()
            if (again && failures == 0) request(1_000)
        }
    }

    @Volatile private var again = false

    private fun describe(e: Exception): String = when (e) {
        is HttpError -> e.message ?: "server"
        is java.net.UnknownHostException -> "tidak ada internet / alamat server salah"
        is java.net.SocketTimeoutException -> "server tidak menjawab"
        is java.net.ConnectException -> "tidak bisa terhubung ke server"
        is javax.net.ssl.SSLException -> "koneksi aman gagal"
        is IOException -> "jaringan (${e.javaClass.simpleName})"
        else -> "data tidak terbaca (${e.javaClass.simpleName})"
    }

    private fun check(r: SyncHttp.Response, vararg ok: Int): SyncHttp.Response {
        if (r.code in 200..299 || r.code in ok) return r
        throw HttpError(
            when (r.code) {
                401 -> "ditolak server, kode pasangan tidak cocok"
                404, 502 -> "server sinkron belum terpasang di alamat ini (HTTP ${r.code})"
                413 -> "data terlalu besar"
                else -> "HTTP ${r.code}"
            },
        )
    }

    /** New server or code: start over (full upload, pull from the beginning, menu from scratch). */
    private fun checkIdentity(base: String, token: String) {
        val id = SyncProtocol.token("$base|$token").take(16)
        if (Prefs.syncIdentity == id) return
        Prefs.syncIdentity = id
        Prefs.syncCursor = 0
        Prefs.menuVersion = 0
        Prefs.lastSyncOk = 0
        if (cashier) synchronized(this) { setOutbox(Outbox(full = true)) }
    }

    private fun pushOutbox(base: String, token: String) {
        val device = "kasir-" + Prefs.deviceId
        if (currentOutbox().full) {
            // Everything, in chunks (the server ignores what it already has).
            val ps = PaymentLog.items.value.sortedBy { it.time }
            val os = OrderStore.orders.value.sortedBy { it.updated }
            val chunks = maxOf((ps.size + SyncLogic.BATCH - 1) / SyncLogic.BATCH, (os.size + SyncLogic.BATCH - 1) / SyncLogic.BATCH)
            for (i in 0 until chunks) {
                val p = ps.drop(i * SyncLogic.BATCH).take(SyncLogic.BATCH)
                val o = os.drop(i * SyncLogic.BATCH).take(SyncLogic.BATCH)
                check(SyncHttp.call("POST", "$base/push", token, SyncProtocol.encodePush(device, p, o)))
            }
            synchronized(this) {
                // Items queued before the full upload were included; keep only later changes.
                setOutbox(outbox.copy(full = false).afterPush(ps.map { it.id }, os.associate { it.id to it.updated }))
            }
            refreshState(running = true)
        }
        while (true) {
            val batch = SyncLogic.nextBatch(currentOutbox(), PaymentLog.items.value, OrderStore.orders.value)
            if (batch.isEmpty) break
            if (batch.payments.isNotEmpty() || batch.orders.isNotEmpty()) {
                check(SyncHttp.call("POST", "$base/push", token, SyncProtocol.encodePush(device, batch.payments, batch.orders)))
            }
            synchronized(this) { setOutbox(outbox.afterPush(batch.sentPaymentIds, batch.sentOrders)) }
            refreshState(running = true)
        }
    }

    private fun syncMenu(base: String, token: String) {
        val device = (if (cashier) "kasir-" else "owner-") + Prefs.deviceId
        val local = Prefs.menuVersion
        val r = check(SyncHttp.call("GET", "$base/menu?since_version=$local", token))
        val server = SyncProtocol.decodeMenuState(r.body)
        when (val step = SyncLogic.menuStep(local, Prefs.menuDirty, server.version, cashier)) {
            SyncLogic.MenuStep.None -> {}
            SyncLogic.MenuStep.Apply -> server.doc?.let(::applyMenu)
            is SyncLogic.MenuStep.Push -> putMenu(base, token, step.baseVersion, device, retryOnEmpty = true)
        }
    }

    private fun putMenu(base: String, token: String, baseVersion: Long, device: String, retryOnEmpty: Boolean) {
        val menu = MenuStore.menu.value
        val r = check(SyncHttp.call("PUT", "$base/menu", token, SyncProtocol.encodeMenuPut(baseVersion, menu, device)), 409)
        if (r.code != 409) {
            val v = MiniJson.parse(r.body).jsonObj().long("version")
            Prefs.menuVersion = v
            // Edited again while sending: keep the flag so the newer edit goes out next.
            if (MenuStore.menu.value == menu) Prefs.menuDirty = false
            return
        }
        val server = SyncProtocol.decodeMenuState(r.body)
        val doc = server.doc
        if (doc == null) {
            // Server has no menu yet (e.g. reset): the cashier seeds it; an owner phone waits.
            if (cashier && retryOnEmpty) putMenu(base, token, 0, device, retryOnEmpty = false)
            else { Prefs.menuDirty = false; Prefs.menuVersion = 0 }
            return
        }
        val hadEdits = Prefs.menuDirty
        applyMenu(doc)
        if (hadEdits) {
            _state.value = _state.value.copy(
                notice = "Menu sudah diubah di HP lain. Perubahan di HP ini dibatalkan; menu terbaru dari database toko dipakai.",
            )
        }
    }

    private fun applyMenu(doc: SyncProtocol.MenuDoc) {
        MenuStore.replaceFromServer(doc.menu)
        Prefs.menuVersion = doc.version
        Prefs.menuDirty = false
    }

    private fun pull(base: String, token: String) {
        var since = Prefs.syncCursor
        while (true) {
            val r = check(SyncHttp.call("GET", "$base/pull?since=$since&limit=$PULL_LIMIT", token))
            val page = SyncProtocol.decodePull(r.body)
            if (page.payments.isNotEmpty()) PaymentLog.mergeRemote(page.payments)
            if (page.orders.isNotEmpty()) OrderStore.mergeRemote(page.orders)
            if (page.skipped > 0) Log.w(TAG, "skipped ${page.skipped} unreadable orders")
            // The menu is handled by syncMenu (version-checked); pull's copy is only a hint.
            if (page.menu != null && !Prefs.menuDirty && page.menu.version > Prefs.menuVersion) applyMenu(page.menu)
            since = page.seq
            Prefs.syncCursor = since
            if (!page.more) break
        }
    }
}
