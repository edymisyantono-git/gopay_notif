package id.uchick

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.util.Log

class App : Application() {
    companion object {
        const val CHANNEL_STATUS = "status"
    }

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        PaymentLog.init(this)
        Pos.init(this)
        Announcer.init(this)
        NtfyClient.init(this)
        NetStatus.init(this)
        Forwarder.init(this) // resumes sending payments that were waiting (e.g. after an outage)
        Sync.init(this)
        // Channels exist from Android 8; older phones (e.g. Galaxy J2 Prime, Android 6) don't need one.
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_STATUS, "Status layanan", NotificationManager.IMPORTANCE_LOW),
            )
        }
        try {
            SpeakerService.sync(this)
        } catch (e: Exception) {
            // Android 12+ forbids starting it from the background; MainActivity/BootReceiver retry.
            Log.w("UChick", "speaker service not started", e)
        }
    }
}
