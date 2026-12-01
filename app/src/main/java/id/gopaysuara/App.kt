package id.gopaysuara

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class App : Application() {
    companion object {
        const val CHANNEL_STATUS = "status"
    }

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        PaymentLog.init(this)
        Announcer.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Status layanan", NotificationManager.IMPORTANCE_LOW),
        )
    }
}
