package id.uchick

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf

class MainActivity : ComponentActivity() {
    /** Bumped on every resume so the setup checks re-read system settings the user just changed. */
    private val resumeTick = mutableIntStateOf(0)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { resumeTick.intValue++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            UChickApp(
                resumeTick = resumeTick.intValue,
                requestNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        SpeakerService.sync(this)
    }

    // Owner mode ends when the app was away for a while (closed / switched to another app).
    // Short trips (e.g. to Android settings during setup) keep it open.
    override fun onStart() {
        super.onStart()
        Owner.session.onForeground()
        // Shop database: sync on app open and every minute while it is on screen.
        Sync.startTicker("app")
    }

    override fun onStop() {
        super.onStop()
        Sync.stopTicker("app")
        Owner.session.onBackground()
        if (isFinishing) Owner.session.lock()
    }
}
