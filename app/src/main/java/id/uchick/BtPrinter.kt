package id.uchick

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** POS settings: printer and receipt texts (separate file from [Prefs]). */
object PosPrefs {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("pos", Context.MODE_PRIVATE)
    }

    /** MAC address of the chosen paired printer, or null when no printer is set. */
    var printerAddress: String?
        get() = sp.getString("printer_address", null)
        set(v) = sp.edit().putString("printer_address", v).apply()

    var printerName: String?
        get() = sp.getString("printer_name", null)
        set(v) = sp.edit().putString("printer_name", v).apply()

    /** Characters per line: 32 (58 mm) or 48 (80 mm). */
    var paperWidth: Int
        get() = sp.getInt("paper_width", Receipt.WIDTH_58)
        set(v) = sp.edit().putInt("paper_width", v).apply()

    var shopName: String
        get() = sp.getString("shop_name", null) ?: "Urban Chickroll"
        set(v) = sp.edit().putString("shop_name", v).apply()

    var shopAddress: String
        get() = sp.getString("shop_address", null) ?: ""
        set(v) = sp.edit().putString("shop_address", v).apply()

    var shopFooter: String
        get() = sp.getString("shop_footer", null) ?: "Selamat menikmati!"
        set(v) = sp.edit().putString("shop_footer", v).apply()

    /** Send the paper-cut command (only for printers with a cutter). */
    var cut: Boolean
        get() = sp.getBoolean("cut", false)
        set(v) = sp.edit().putBoolean("cut", v).apply()

    /** Print both receipts automatically when an order is paid. */
    var autoPrint: Boolean
        get() = sp.getBoolean("auto_print", true)
        set(v) = sp.edit().putBoolean("auto_print", v).apply()

    /** Say "Nomor antrian ..., pesanan siap." when an order is set to Siap. */
    var announceReady: Boolean
        get() = sp.getBoolean("announce_ready", true)
        set(v) = sp.edit().putBoolean("announce_ready", v).apply()

    val shop: ShopInfo get() = ShopInfo(shopName, shopAddress, shopFooter)
}

/** Classic Bluetooth (SPP) connection to an ESC/POS printer. Blocking: call off the main thread. */
object BtPrinter {
    val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private const val CONNECT_TIMEOUT_MS = 8_000L

    data class Device(val name: String, val address: String)

    /** Android 12+ needs the runtime BLUETOOTH_CONNECT permission; older versions get it at install. */
    fun hasPermission(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun adapter(ctx: Context) =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isAvailable(ctx: Context) = adapter(ctx) != null

    @SuppressLint("MissingPermission")
    fun isEnabled(ctx: Context): Boolean = try {
        adapter(ctx)?.isEnabled == true
    } catch (e: SecurityException) {
        false
    }

    /** Printers already paired in the phone's Bluetooth settings. */
    @SuppressLint("MissingPermission")
    fun bonded(ctx: Context): List<Device> {
        if (!hasPermission(ctx)) return emptyList()
        return try {
            adapter(ctx)?.bondedDevices.orEmpty()
                .map { Device(it.name ?: it.address, it.address) }
                .sortedBy { it.name.lowercase() }
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    /** Sends [data] to the printer at [address]. Throws [IOException] with an Indonesian message. */
    @SuppressLint("MissingPermission")
    fun send(ctx: Context, address: String, data: ByteArray) {
        if (!hasPermission(ctx)) throw IOException("Izin Bluetooth belum diberikan")
        val adapter = adapter(ctx) ?: throw IOException("HP ini tidak punya Bluetooth")
        if (!adapter.isEnabled) throw IOException("Bluetooth HP mati, nyalakan dulu")
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            throw IOException("Alamat printer tidak valid")
        }
        if (Build.VERSION.SDK_INT < 31) {
            // Discovery slows down connecting; on Android 12+ cancelling needs BLUETOOTH_SCAN.
            try { adapter.cancelDiscovery() } catch (e: Exception) { /* ignore */ }
        }
        val attempts: List<() -> BluetoothSocket> = listOf(
            { device.createRfcommSocketToServiceRecord(SPP) },
            { device.createInsecureRfcommSocketToServiceRecord(SPP) },
            {
                // Many cheap printers only answer on RFCOMM channel 1.
                device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                    .invoke(device, 1) as BluetoothSocket
            },
        )
        var last: Exception? = null
        for (make in attempts) {
            val socket = try { make() } catch (e: Exception) { last = e; continue }
            try {
                connectWithTimeout(socket)
                socket.outputStream.use { out ->
                    // Small chunks: some printers drop data from big single writes.
                    var i = 0
                    while (i < data.size) {
                        val n = minOf(512, data.size - i)
                        out.write(data, i, n)
                        out.flush()
                        i += n
                    }
                    // Let the printer receive everything before the link closes.
                    Thread.sleep(400L + data.size / 20)
                }
                return
            } catch (e: Exception) {
                Log.w("UChick", "print attempt failed", e)
                last = e
            } finally {
                try { socket.close() } catch (e: IOException) { /* ignore */ }
            }
        }
        throw IOException("Printer tidak tersambung. Pastikan printer menyala dan dekat HP.", last)
    }

    private fun connectWithTimeout(socket: BluetoothSocket) {
        val watchdog = Thread {
            try {
                Thread.sleep(CONNECT_TIMEOUT_MS)
                if (!socket.isConnected) socket.close()
            } catch (e: InterruptedException) { /* connected in time */ } catch (e: IOException) { /* ignore */ }
        }
        watchdog.isDaemon = true
        watchdog.start()
        try {
            socket.connect()
        } finally {
            watchdog.interrupt()
        }
    }
}

/** Runs print jobs one at a time in the background and reports the last result for the UI. */
object PosPrinter {
    enum class Kind { CUSTOMER, KITCHEN }

    data class Status(val ok: Boolean, val message: String, val time: Long = System.currentTimeMillis())

    private val worker = Executors.newSingleThreadExecutor()
    private var appContext: Context? = null

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
    }

    val configured: Boolean get() = PosPrefs.printerAddress != null

    fun lines(o: Order, kind: Kind): List<RLine> = when (kind) {
        Kind.CUSTOMER -> Receipt.customer(o, PosPrefs.shop, PosPrefs.paperWidth)
        Kind.KITCHEN -> Receipt.kitchen(o, PosPrefs.paperWidth)
    }

    /** Called when an order becomes paid: prints both receipts if a printer is set. */
    fun onPaid(o: Order) {
        if (PosPrefs.autoPrint && configured) print(o, Kind.CUSTOMER, Kind.KITCHEN)
        else if (!configured) _status.value = Status(false, "Printer belum diatur. Struk hanya tampil di layar.")
    }

    fun print(o: Order, vararg kinds: Kind) {
        val label = kinds.joinToString(" + ") { if (it == Kind.CUSTOMER) "struk pembayaran" else "struk dapur" }
        submit(label) { kinds.map { EscPos.build(lines(o, it), PosPrefs.cut) } }
    }

    fun printTest() = submit("tes cetak") { listOf(EscPos.build(Receipt.test(PosPrefs.shop, PosPrefs.paperWidth), PosPrefs.cut)) }

    private fun submit(label: String, build: () -> List<ByteArray>) {
        val ctx = appContext ?: return
        val address = PosPrefs.printerAddress
        if (address == null) {
            _status.value = Status(false, "Printer belum diatur. Buka ⚙ > Printer struk.")
            return
        }
        _busy.value = true
        _status.value = Status(true, "Mencetak $label...")
        worker.execute {
            _status.value = try {
                // Each receipt is one connection so the paper can be torn between them.
                build().forEach { BtPrinter.send(ctx, address, it) }
                Status(true, "Tercetak: $label")
            } catch (e: Exception) {
                Log.w("UChick", "print failed", e)
                Status(false, "Gagal cetak $label: ${e.message ?: "kesalahan printer"}. Pesanan tetap tersimpan.")
            } finally {
                _busy.value = false
            }
        }
    }
}
