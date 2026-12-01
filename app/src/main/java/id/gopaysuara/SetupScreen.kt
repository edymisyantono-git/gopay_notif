package id.gopaysuara

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object SetupChecks {
    fun notificationAccess(ctx: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    fun batteryUnrestricted(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    fun postNotifications(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Without these two the app cannot work reliably, so setup opens first until they are done. */
    fun essentialsDone(ctx: Context): Boolean = notificationAccess(ctx) && batteryUnrestricted(ctx)

    fun mediaVolume(ctx: Context): Pair<Int, Int> {
        val am = ctx.getSystemService(AudioManager::class.java)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) to am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }
}

private fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@SuppressLint("BatteryLife")
@Composable
fun SetupScreen(resumeTick: Int, requestNotificationPermission: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val tts by Announcer.status.collectAsState()
    // Re-read system state whenever the user comes back from a settings screen.
    val access = remember(resumeTick) { SetupChecks.notificationAccess(ctx) }
    val battery = remember(resumeTick) { SetupChecks.batteryUnrestricted(ctx) }
    val notify = remember(resumeTick) { SetupChecks.postNotifications(ctx) }
    val (volume, maxVolume) = remember(resumeTick) { SetupChecks.mediaVolume(ctx) }
    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TopBar(title = "Siapkan HP kasir", action = "✕", onAction = onDone)

        Step(
            done = access,
            title = "Akses notifikasi",
            body = if (access) "Diizinkan untuk GopaySuara."
            else "Nyalakan GopaySuara di daftar akses notifikasi. Kalau tombolnya abu-abu, lakukan langkah berikutnya dulu.",
            action = "Buka akses notifikasi".takeUnless { access },
        ) { ctx.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

        if (Build.VERSION.SDK_INT >= 33) {
            Step(
                done = if (access) true else null,
                title = "Izinkan setelan terbatas",
                body = "Android 13 ke atas, untuk APK di luar Play Store: Info aplikasi, menu titik tiga, \"Izinkan setelan terbatas\".",
                action = "Buka Info aplikasi".takeUnless { access },
            ) { ctx.open(appDetails) }
        }

        Step(
            done = battery,
            title = "Matikan optimasi baterai",
            body = "Agar aplikasi tidak dimatikan saat layar terkunci. Di Xiaomi/Oppo/Vivo aktifkan juga Autostart.",
            action = "Izinkan".takeUnless { battery },
        ) {
            ctx.open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        }

        Step(
            done = null,
            title = "Baterai GoPay Merchant",
            body = "Matikan juga optimasi baterai untuk GoPay Merchant, supaya notifikasinya tidak terlambat.",
            action = "Buka daftar optimasi",
        ) { ctx.open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }

        Step(
            done = notify,
            title = "Izin notifikasi aplikasi",
            body = "Untuk ikon \"GopaySuara aktif\" di status bar yang menjaga aplikasi tetap hidup.",
            action = "Izinkan".takeUnless { notify },
            onAction = requestNotificationPermission,
        )

        Step(
            done = when (tts) {
                Announcer.Status.READY -> true
                Announcer.Status.STARTING -> null
                else -> false
            },
            title = "Suara bahasa Indonesia",
            body = when (tts) {
                Announcer.Status.READY -> "Tersedia di HP ini."
                Announcer.Status.STARTING -> "Memeriksa mesin suara..."
                Announcer.Status.NO_INDONESIAN -> "Belum terpasang. Unduh data suara Indonesia di Google Text-to-speech."
                Announcer.Status.UNAVAILABLE -> "Mesin suara tidak ditemukan. Pasang \"Speech Services by Google\" dari Play Store."
            },
            action = "Pasang data suara".takeIf { tts == Announcer.Status.NO_INDONESIAN },
        ) { ctx.open(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }

        Step(
            done = null,
            title = "Mode Jangan Ganggu",
            body = "Jangan aktifkan Jangan Ganggu saat jam buka toko. Suara memakai volume media, bukan volume dering.",
            action = null,
        ) {}

        Spacer(Modifier.height(4.dp))
        SectionLabel("Suara")
        SettingsBlock(volume, maxVolume)

        Spacer(Modifier.height(4.dp))
        PrimaryButton("Selesai", Modifier.fillMaxWidth(), onClick = onDone)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SettingsBlock(volume: Int, maxVolume: Int) {
    val ctx = LocalContext.current
    var sayMerchant by remember { mutableStateOf(Prefs.sayMerchant) }
    var repeatTwice by remember { mutableStateOf(Prefs.repeatTwice) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
    ) {
        SettingRow("Volume media", if (volume == 0) "Volume 0, suara tidak akan terdengar" else "$volume dari $maxVolume") {
            SecondaryButton("Atur") {
                ctx.getSystemService(AudioManager::class.java)
                    .adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
            }
        }
        SettingRow("Sebut nama toko", "\"... di Urban Chickroll\"") {
            GoldSwitch(sayMerchant) { sayMerchant = it; Prefs.sayMerchant = it }
        }
        SettingRow("Ulangi 2 kali", "Untuk tempat yang ramai") {
            GoldSwitch(repeatTwice) { repeatTwice = it; Prefs.repeatTwice = it }
        }
    }
}

@Composable
private fun SettingRow(title: String, sub: String, trailing: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Fg, fontSize = 14.sp)
            Text(sub, color = Palette.Muted, fontSize = 12.sp)
        }
        trailing()
    }
}

@Composable
private fun GoldSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Palette.GoldLight,
            checkedTrackColor = Palette.Red,
            uncheckedThumbColor = Palette.Muted,
            uncheckedTrackColor = Color(0xFF2F2A24),
            uncheckedBorderColor = Palette.Line,
        ),
    )
}

/** [done]: true = finished, false = needs action, null = cannot be checked automatically. */
@Composable
private fun Step(done: Boolean?, title: String, body: String, action: String?, onAction: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val markModifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
        Box(
            if (done == true) markModifier.background(Palette.redBrush)
            else markModifier.border(1.dp, Palette.Gold, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                when (done) { true -> "✓"; false -> "!"; null -> "i" },
                color = if (done == true) Color.White else Palette.Gold,
                fontSize = 12.sp, fontWeight = FontWeight.Bold,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Palette.Fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(body, color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp)
            if (action != null) {
                Spacer(Modifier.height(6.dp))
                PrimaryButton(action, fontSize = 12.sp, onClick = onAction)
            }
        }
    }
}
