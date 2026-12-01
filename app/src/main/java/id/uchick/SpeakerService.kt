package id.uchick

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection

/**
 * Speaker side of the remote speaker: keeps a streaming connection to the paired ntfy topic
 * and speaks every payment the sender forwards. Foreground service + partial wake lock, so it
 * keeps listening with the screen off (the speaker phone is expected to sit on a charger).
 */
class SpeakerService : Service() {

    sealed class State {
        data object Off : State()
        data object Connecting : State()
        data object Connected : State()
        data class Retrying(val reason: String, val inSeconds: Int) : State()
    }

    companion object {
        private const val TAG = "UChick"
        private const val NOTIFICATION_ID = 2

        private val _state = MutableStateFlow<State>(State.Off)
        val state: StateFlow<State> = _state

        /** Starts listening if this phone is set up as a speaker with a code; stops it otherwise. */
        fun sync(ctx: Context) {
            val intent = Intent(ctx, SpeakerService::class.java)
            if (Prefs.role == Prefs.Role.SPEAKER && Prefs.speakerCode != null) {
                ContextCompat.startForegroundService(ctx, intent)
            } else {
                ctx.stopService(intent)
            }
        }

        /** Restart from scratch, e.g. after the code changed. */
        fun restart(ctx: Context) {
            ctx.stopService(Intent(ctx, SpeakerService::class.java))
            sync(ctx)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    @Volatile private var connection: HttpURLConnection? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        NtfyClient.init(this)
        Announcer.init(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UChick:speaker")
            .apply { setReferenceCounted(false); acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop?.isActive != true) loop = scope.launch { listen() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        connection?.disconnect() // unblocks the streaming read
        wakeLock?.release()
        _state.value = State.Off
        super.onDestroy()
    }

    private suspend fun listen() {
        var wait = 2
        while (scope.isActive) {
            val code = Prefs.speakerCode ?: break
            _state.value = State.Connecting
            try {
                NtfyClient.subscribe(
                    topic = Relay.topic(code),
                    // Resume after the last handled message; on first connect, catch up on 10 minutes.
                    since = Prefs.speakerSince ?: "10m",
                    onOpen = { connection = it },
                ) { e ->
                    when (e.event) {
                        "open" -> { _state.value = State.Connected; wait = 2 }
                        "message" -> {
                            e.message?.let { handle(code, it) }
                            Prefs.speakerSince = e.id
                        }
                    }
                }
                Log.i(TAG, "speaker stream closed")
            } catch (e: Exception) {
                if (!scope.isActive) break
                Log.w(TAG, "speaker stream failed", e)
                _state.value = State.Retrying(e.javaClass.simpleName, wait)
                delay(wait * 1000L)
                wait = (wait * 2).coerceAtMost(60)
            }
        }
    }

    private fun handle(code: String, text: String) {
        val m = Relay.decrypt(code, text) ?: run {
            Log.w(TAG, "ignored message that does not match the pairing code")
            return
        }
        when (m.kind) {
            Relay.Kind.TEST -> if (fresh(m)) Announcer.announceTest()
            Relay.Kind.PAYMENT -> {
                val p = Payment(
                    id = "remote|${m.id}", time = m.time, amount = m.amount, merchant = m.merchant,
                    title = m.title, text = "", pkg = "remote",
                )
                if (!PaymentLog.add(p) || !fresh(m)) return
                Announcer.announcePayment(m.amount, m.merchant)
            }
        }
    }

    /** Old payments (after a long outage) go into the log silently instead of a burst of speech. */
    private fun fresh(m: Relay.Message) = System.currentTimeMillis() - m.time < Relay.SPEAK_WITHIN_MS

    private fun goForeground() {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, App.CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_uchick)
            .setContentTitle("UChick speaker aktif")
            .setContentText("Menunggu pembayaran dari HP kasir")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }
}

/** Brings the speaker back after the phone restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            SpeakerService.sync(ctx)
        }
    }
}
