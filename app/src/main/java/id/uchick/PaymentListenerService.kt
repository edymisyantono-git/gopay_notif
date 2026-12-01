package id.uchick

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class PaymentListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "UChick"

        /**
         * GoPay Merchant package name(s), confirmed from a real QRIS payment on 2026-12-01.
         * If empty, any app whose notification matches the payment title is accepted.
         */
        val GOPAY_PACKAGES: Set<String> = setOf("com.gojek.gopaymerchant")

        /** Messengers whose message text could quote a payment notification. */
        private val IGNORED = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger")

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected
    }

    override fun onListenerConnected() {
        _connected.value = true
        Announcer.init(this)
        goForeground()
        // Cashier: push to the shop database every minute while the listener lives.
        Sync.startTicker("listener")
    }

    override fun onListenerDisconnected() {
        _connected.value = false
        Sync.stopTicker("listener")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (Build.VERSION.SDK_INT >= 24) {
            NotificationListenerService.requestRebind(ComponentName(this, PaymentListenerService::class.java))
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg == packageName || pkg in IGNORED) return
        // Owner phone: payments come from the shop database; a GoPay Merchant app logged in here
        // too would otherwise add duplicates (different notification keys) and speak them.
        if (Prefs.role == Prefs.Role.OWNER) return
        if (GOPAY_PACKAGES.isNotEmpty() && pkg !in GOPAY_PACKAGES) return

        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        if (!PaymentParser.isPayment(title)) return
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()

        Log.i(TAG, "payment notification pkg=$pkg title=$title text=$text")
        val parsed = PaymentParser.parse(text)
        val payment = Payment(
            id = "${sbn.key}|${n.`when`}|$text",
            time = System.currentTimeMillis(),
            amount = parsed.amount,
            merchant = parsed.merchant,
            title = title,
            text = text,
            pkg = pkg,
        )
        if (!PaymentLog.add(payment)) return
        // POS: a QRIS order waiting for exactly this amount becomes paid (see PosLogic.matchQris).
        Pos.onGopayPayment(payment)
        Forwarder.forward(payment)
        if (Prefs.role != Prefs.Role.SENDER || Prefs.speakLocal) {
            Announcer.announcePayment(parsed.amount, parsed.merchant)
        }
    }

    /** Keeps the process at foreground priority so OEM battery savers are less likely to kill it. */
    private fun goForeground() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, App.CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_uchick)
            .setContentTitle("UChick aktif")
            .setContentText("Mendengarkan pembayaran GoPay Merchant")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            ServiceCompat.startForeground(this, 1, notification, type)
        } catch (e: Exception) {
            // Optional hardening only: the listener keeps working without it.
            Log.w(TAG, "startForeground failed", e)
        }
    }
}
