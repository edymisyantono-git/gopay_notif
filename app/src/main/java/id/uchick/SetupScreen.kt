package id.uchick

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
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.saveable.rememberSaveable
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

    /** Without these the app cannot work reliably, so setup opens first until they are done. */
    fun essentialsDone(ctx: Context): Boolean = when (Prefs.role) {
        Prefs.Role.SPEAKER -> Prefs.speakerCode != null && batteryUnrestricted(ctx)
        Prefs.Role.OWNER -> Prefs.shopCode != null
        else -> notificationAccess(ctx) && batteryUnrestricted(ctx)
    }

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
fun SetupScreen(resumeTick: Int, requestNotificationPermission: () -> Unit, onDone: () -> Unit, onOpenMenu: () -> Unit = {}) {
    val ctx = LocalContext.current
    val tts by Announcer.status.collectAsState()
    // Re-read system state whenever the user comes back from a settings screen.
    val access = remember(resumeTick) { SetupChecks.notificationAccess(ctx) }
    val battery = remember(resumeTick) { SetupChecks.batteryUnrestricted(ctx) }
    val notify = remember(resumeTick) { SetupChecks.postNotifications(ctx) }
    val (volume, maxVolume) = remember(resumeTick) { SetupChecks.mediaVolume(ctx) }
    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

    var role by remember { mutableStateOf(Prefs.role) }
    // Without GoPay Merchant on this phone there is no notification to read.
    val listens = role == Prefs.Role.OFF || role == Prefs.Role.SENDER
    // First run (essentials missing): open straight on the preparation steps.
    var section by rememberSaveable {
        mutableStateOf(if (SetupChecks.essentialsDone(ctx)) null else SettingsSection.PREP.name)
    }
    androidx.activity.compose.BackHandler(enabled = section != null) { section = null }
    val current = section?.let { runCatching { SettingsSection.valueOf(it) }.getOrNull() }
    val prepTodo = listOf(
        listens && !access,
        !battery,
        !notify,
        tts == Announcer.Status.UNAVAILABLE,
    ).count { it }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (current == null) {
            TopBar(title = "Pengaturan", action = "✕", onAction = onDone)
            OwnerModeBar()
            val sections = SettingsSection.entries.filter {
                when (it) {
                    SettingsSection.PRINTER, SettingsSection.KIOSK -> listens
                    SettingsSection.MENU -> role != Prefs.Role.SPEAKER
                    else -> true
                }
            }
            SettingsHubList(sections, prepTodo) { s ->
                if (s == SettingsSection.MENU) onOpenMenu() else section = s.name
            }
            Spacer(Modifier.height(16.dp))
            return@Column
        }
        TopBar(title = current.icon + "  " + current.title, action = "‹", onAction = { section = null })

        if (current == SettingsSection.ROLE) {
        SectionLabel("Peran HP ini")
        RoleBlock(role) { role = it; Prefs.role = it; SpeakerService.sync(ctx); Sync.onSettingsChanged() }
        when (role) {
            Prefs.Role.SENDER -> SenderBlock()
            Prefs.Role.SPEAKER -> SpeakerBlock()
            Prefs.Role.OWNER -> OwnerPhoneBlock()
            Prefs.Role.OFF -> {}
        }
        // Shop database on the cashier phone (the owner phone has its own block above).
        if (role == Prefs.Role.OFF || role == Prefs.Role.SENDER) {
            Spacer(Modifier.height(4.dp))
            SectionLabel("Database toko")
            CashierSyncBlock(showServer = role == Prefs.Role.OFF)
        }
        }

        if (current == SettingsSection.PREP) {
        if (listens) Step(
            done = access,
            title = "Akses notifikasi",
            body = if (access) "Diizinkan untuk UChick."
            else "Nyalakan UChick di daftar akses notifikasi. Kalau tombolnya abu-abu, lakukan langkah berikutnya dulu.",
            action = "Buka akses notifikasi".takeUnless { access },
        ) { ctx.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

        if (Build.VERSION.SDK_INT >= 33 && listens) {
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

        if (listens) Step(
            done = null,
            title = "Baterai GoPay Merchant",
            body = "Matikan juga optimasi baterai untuk GoPay Merchant, supaya notifikasinya tidak terlambat.",
            action = "Buka daftar optimasi",
        ) { ctx.open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }

        Step(
            done = notify,
            title = "Izin notifikasi aplikasi",
            body = "Untuk ikon \"UChick aktif\" di status bar yang menjaga aplikasi tetap hidup.",
            action = "Izinkan".takeUnless { notify },
            onAction = requestNotificationPermission,
        )

        Step(
            done = when (tts) {
                Announcer.Status.READY, Announcer.Status.NO_INDONESIAN -> true
                Announcer.Status.STARTING -> null
                else -> false
            },
            title = "Suara bahasa Indonesia",
            body = when (tts) {
                Announcer.Status.READY -> "Tersedia di HP ini."
                Announcer.Status.STARTING -> "Memeriksa mesin suara..."
                Announcer.Status.NO_INDONESIAN ->
                    "Mesin suara HP ini tidak punya bahasa Indonesia. Aplikasi memakai suara rekaman bawaan. Opsional: pasang data suara Indonesia di Google Text-to-speech."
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
        }

        if (current == SettingsSection.SOUND) {
            SectionLabel("Suara")
            SettingsBlock(volume, maxVolume)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Tes suara", Modifier.weight(1f)) { Announcer.announcePayment(7_000, "Urban Chickroll") }
                SecondaryButton("Ulangi terakhir", Modifier.weight(1f)) {
                    PaymentLog.items.value.firstOrNull()?.let { Announcer.announcePayment(it.amount, it.merchant, times = 1) }
                }
            }
            Spacer(Modifier.height(4.dp))
            SectionLabel("Bunyi pembuka")
            ChimeBlock()
            Spacer(Modifier.height(4.dp))
            SectionLabel("Suara pembaca")
            VoiceBlock()
        }

        // POS printer; not on the speaker phone, which has no POS (see UChickApp).
        if (current == SettingsSection.PRINTER && listens) {
            SectionLabel("Printer struk", PosPrefs.printerName ?: "belum diatur")
            PrinterBlock(resumeTick)
        }

        // Customer screen (kiosk) and dynamic QRIS: only where orders are taken.
        if (current == SettingsSection.KIOSK && listens) {
            KioskSettingsBlock()
        }

        Spacer(Modifier.height(4.dp))
        PrimaryButton("‹  Kembali ke Pengaturan", Modifier.fillMaxWidth()) { section = null }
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
private fun RadioRow(selected: Boolean, title: String, sub: String, enabled: Boolean = true, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (selected) Palette.Gold else Palette.Line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(Palette.goldBrush))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Palette.Fg else Palette.Muted, fontSize = 14.sp)
            Text(sub, color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        trailing()
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
    ) { content() }
}

@Composable
private fun RoleBlock(role: Prefs.Role, onChange: (Prefs.Role) -> Unit) = Card {
    RadioRow(role == Prefs.Role.OFF, "HP kasir biasa", "GoPay Merchant di HP ini, suara keluar di HP ini.", onClick = { onChange(Prefs.Role.OFF) })
    RadioRow(
        role == Prefs.Role.SENDER, "HP GoPay + kirim ke speaker",
        "GoPay Merchant di HP ini. Pembayaran juga diteruskan ke HP speaker lewat internet.",
        onClick = { onChange(Prefs.Role.SENDER) },
    )
    RadioRow(
        role == Prefs.Role.SPEAKER, "HP speaker",
        "Tanpa GoPay Merchant (mis. Galaxy J2 Prime). Hanya membunyikan pembayaran dari HP GoPay.",
        onClick = { onChange(Prefs.Role.SPEAKER) },
    )
    RadioRow(
        role == Prefs.Role.OWNER, "HP owner/manager",
        "Di luar toko. Melihat pembayaran, penjualan kasir, rekap, dan mengatur menu lewat database toko.",
        onClick = { onChange(Prefs.Role.OWNER) },
    )
}

/** Cashier phone: switch, pairing code (shown for the OFF role), server, status. */
@Composable
private fun CashierSyncBlock(showServer: Boolean) {
    var enabled by remember { mutableStateOf(Prefs.syncEnabled) }
    var server by remember { mutableStateOf(Prefs.relayServer) }
    Card {
        SettingRow(
            "Sinkron ke database toko",
            "Kirim pembayaran & pesanan ke server Pi, ambil perubahan menu. HP owner melihat datanya.",
        ) {
            GoldSwitch(enabled) { enabled = it; Sync.setEnabled(it) }
        }
        if (showServer) {
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Kode pasangan toko (ketik di HP owner)", color = Palette.Muted, fontSize = 12.sp)
                Text(
                    Prefs.senderCode, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                    style = androidx.compose.ui.text.TextStyle(brush = Palette.goldBrush),
                )
            }
            ServerField(label = "Server database toko (Pi)", onChanged = { server = Prefs.relayServer; Sync.onSettingsChanged() })
        }
        if (enabled && server == Relay.DEFAULT_SERVER && Prefs.relayServer == Relay.DEFAULT_SERVER) {
            Text(
                "ntfy.sh tidak punya database toko. Isi alamat server Pi.",
                color = Palette.Amber, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        Column(Modifier.padding(12.dp)) { SyncCard() }
    }
}

/** Owner/manager phone: shop pairing code, server, status. */
@Composable
private fun OwnerPhoneBlock() {
    var input by remember { mutableStateOf(Prefs.shopCode.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(Prefs.shopCode) }
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Kode pasangan dari HP kasir (⚙ di HP kasir)", color = Palette.Muted, fontSize = 12.sp)
            androidx.compose.material3.OutlinedTextField(
                value = input,
                onValueChange = { input = it.uppercase(); error = null },
                singleLine = true,
                placeholder = { Text("XXXX-XXXX-XXXX-XXXX", color = Palette.Muted) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Fg, fontSize = 18.sp, letterSpacing = 1.sp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Palette.Gold, unfocusedBorderColor = Palette.Line, cursorColor = Palette.Gold,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = Palette.Red, fontSize = 12.sp) }
            if (Relay.normalize(input) != saved || saved == null) {
                PrimaryButton("Sambungkan", fontSize = 12.sp) {
                    val code = Relay.normalize(input)
                    if (code == null) error = "Kode harus 16 huruf/angka, contoh AB12-CD34-EF56-GH78."
                    else { input = code; saved = code; Prefs.shopCode = code; Sync.onSettingsChanged() }
                }
            }
            Text(
                "HP ini tidak membaca GoPay dan tidak bersuara untuk pembayaran. Data toko diambil dari server Pi tiap menit saat aplikasi dibuka.",
                color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp,
            )
        }
        ServerField(label = "Server database toko (Pi, sama dengan HP kasir)", onChanged = { Sync.onSettingsChanged() })
        Column(Modifier.padding(12.dp)) { SyncCard() }
    }
}

@Composable
private fun SenderBlock() {
    val status by Forwarder.status.collectAsState()
    var code by remember { mutableStateOf(Prefs.senderCode) }
    var speakLocal by remember { mutableStateOf(Prefs.speakLocal) }
    var confirmRenew by remember { mutableStateOf(false) }
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Kode pasangan", color = Palette.Muted, fontSize = 12.sp)
            Text(
                code, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                style = androidx.compose.ui.text.TextStyle(brush = Palette.goldBrush),
            )
            Text(
                "Ketik kode ini di HP speaker (pilih peran \"HP speaker\") dan HP owner. Rahasiakan: siapa pun yang tahu kode ini bisa ikut mendengar pembayaran. Kode baru = server database toko perlu diatur ulang.",
                color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Tes kirim", fontSize = 12.sp) { Forwarder.sendTest() }
                SecondaryButton(if (confirmRenew) "Yakin? Ketuk lagi" else "Kode baru") {
                    if (confirmRenew) { code = Prefs.renewSenderCode(); confirmRenew = false; Sync.onSettingsChanged() } else confirmRenew = true
                }
            }
            Text(status ?: "Belum ada pengiriman.", color = Palette.Fg, fontSize = 12.sp)
        }
        SettingRow("Bicara juga di HP ini", "Matikan kalau HP ini dibawa pemilik keluar toko") {
            GoldSwitch(speakLocal) { speakLocal = it; Prefs.speakLocal = it }
        }
        ServerField(onChanged = { Sync.onSettingsChanged() })
    }
}

/** Address of the ntfy server; must be identical on the sender and the speaker. */
@Composable
private fun ServerField(label: String = "Server perantara (harus sama di kedua HP)", onChanged: () -> Unit) {
    var input by remember { mutableStateOf(Prefs.relayServer) }
    var saved by remember { mutableStateOf(Prefs.relayServer) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Palette.Muted, fontSize = 12.sp)
        androidx.compose.material3.OutlinedTextField(
            value = input,
            onValueChange = { input = it; error = null },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Fg, fontSize = 14.sp),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Palette.Gold, unfocusedBorderColor = Palette.Line, cursorColor = Palette.Gold,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let { Text(it, color = Palette.Red, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (input.trim().trimEnd('/') != saved) {
                PrimaryButton("Simpan server", fontSize = 12.sp) {
                    val s = Relay.normalizeServer(input)
                    if (s == null) error = "Alamat tidak valid, contoh: raspberrypi.tailxxxx.ts.net"
                    else { input = s; saved = s; Prefs.relayServer = s; onChanged() }
                }
            }
            if (saved != Relay.DEFAULT_SERVER) {
                SecondaryButton("Pakai ntfy.sh") {
                    input = Relay.DEFAULT_SERVER; saved = Relay.DEFAULT_SERVER; Prefs.relayServer = Relay.DEFAULT_SERVER; onChanged()
                }
            }
        }
    }
}

@Composable
private fun SpeakerBlock() {
    val ctx = LocalContext.current
    val state by SpeakerService.state.collectAsState()
    var input by remember { mutableStateOf(Prefs.speakerCode.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Kode pasangan dari HP GoPay", color = Palette.Muted, fontSize = 12.sp)
            androidx.compose.material3.OutlinedTextField(
                value = input,
                onValueChange = { input = it.uppercase(); error = null },
                singleLine = true,
                placeholder = { Text("XXXX-XXXX-XXXX-XXXX", color = Palette.Muted) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Fg, fontSize = 18.sp, letterSpacing = 1.sp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Palette.Gold, unfocusedBorderColor = Palette.Line, cursorColor = Palette.Gold,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = Palette.Red, fontSize = 12.sp) }
            PrimaryButton("Sambungkan", fontSize = 12.sp) {
                val code = Relay.normalize(input)
                if (code == null) {
                    error = "Kode harus 16 huruf/angka, contoh AB12-CD34-EF56-GH78."
                } else {
                    input = code
                    Prefs.speakerCode = code
                    SpeakerService.restart(ctx)
                }
            }
            Text(
                when (val s = state) {
                    SpeakerService.State.Off -> if (Prefs.speakerCode == null) "Belum tersambung." else "Mati. Buka lagi aplikasi ini."
                    SpeakerService.State.Connecting -> "Menyambung ke HP GoPay..."
                    SpeakerService.State.Connected -> "Tersambung. Menunggu pembayaran."
                    is SpeakerService.State.Retrying -> "Internet terputus (${s.reason}). Mencoba lagi dalam ${s.inSeconds} detik..."
                },
                color = if (state == SpeakerService.State.Connected) Palette.Gold else Palette.Fg, fontSize = 12.sp,
            )
            Text(
                "Pembayaran yang telat lebih dari 10 menit (misal saat internet mati lama) hanya masuk riwayat, tidak dibunyikan.",
                color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp,
            )
        }
        ServerField(onChanged = { SpeakerService.restart(ctx) })
    }
}

@Composable
private fun ChimeBlock() {
    var selected by remember { mutableStateOf(Prefs.chime) }
    var byAmount by remember { mutableStateOf(Prefs.chimeByAmount) }
    val rp = { v: Long -> formatRupiah(v) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
    ) {
        SettingRow(
            "Bunyi menurut nominal",
            "Di bawah ${rp(Chime.SMALL_BELOW)}: bel. Sampai ${rp(Chime.BIG_ABOVE)}: cekring. Di atasnya: gemerincing.",
        ) {
            GoldSwitch(byAmount) { byAmount = it; Prefs.chimeByAmount = it }
        }
        Chime.entries.forEach { chime ->
            val active = !byAmount
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = active) {
                        selected = chime
                        Prefs.chime = chime
                        Announcer.preview(chime)
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val isOn = chime == selected && active
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, if (isOn) Palette.Gold else Palette.Line, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isOn) Box(Modifier.size(9.dp).clip(CircleShape).background(Palette.goldBrush))
                }
                Column(Modifier.weight(1f)) {
                    Text(chime.label, color = if (active) Palette.Fg else Palette.Muted, fontSize = 14.sp)
                    Text(chime.hint, color = Palette.Muted, fontSize = 12.sp)
                }
                if (chime.resId != null) SecondaryButton("▶") { Announcer.preview(chime) }
            }
        }
        if (byAmount) {
            Text(
                "Pilihan di atas dipakai hanya bila nominal tidak terbaca.",
                color = Palette.Muted, fontSize = 12.sp,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

@Composable
private fun VoiceBlock() {
    val voices by Announcer.voices.collectAsState()
    val tts by Announcer.status.collectAsState()
    var selected by remember { mutableStateOf(Prefs.voice) }
    val recorded = Announcer.VoiceOption(Announcer.RECORDED, "Suara rekaman", needsInternet = false)
    val options = listOf<Announcer.VoiceOption?>(null, recorded) + voices
    val known = voices.map { it.name } + Announcer.RECORDED

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
    ) {
        options.forEach { v ->
            val name = v?.name
            val isOn = name == selected || (v == null && selected !in known)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        selected = name
                        Announcer.selectVoice(name)
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, if (isOn) Palette.Gold else Palette.Line, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isOn) Box(Modifier.size(9.dp).clip(CircleShape).background(Palette.goldBrush))
                }
                Column(Modifier.weight(1f)) {
                    Text(v?.label ?: "Bawaan HP", color = Palette.Fg, fontSize = 14.sp)
                    Text(
                        when {
                            v == null -> "Suara Indonesia default mesin TTS"
                            v === recorded -> "Rekaman bawaan aplikasi. Jalan di HP mana pun, tanpa sebut nama toko"
                            v.needsInternet -> "Bisa diam saat internet putus, sebaiknya tidak dipakai"
                            else -> v.name
                        },
                        color = Palette.Muted, fontSize = 12.sp,
                    )
                }
            }
        }
        Text(
            when {
                tts == Announcer.Status.NO_INDONESIAN ->
                    "HP ini tidak punya suara bahasa Indonesia, jadi otomatis memakai suara rekaman."
                voices.isEmpty() -> "Ketuk untuk mendengar contoh."
                else -> "Ketuk untuk mendengar contoh. Pilih yang tidak butuh internet."
            },
            color = Palette.Muted, fontSize = 12.sp,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/**
 * Owner settings of the customer screen: cashier PIN (4 digits, hashed), idle timeout, QRIS
 * countdown, Android screen pinning, and the shop's static QRIS the dynamic QR codes come from.
 */
@Composable
private fun KioskSettingsBlock() {
    var hasPin by remember { mutableStateOf(Kiosk.hasCashierPin) }
    var editPin by remember { mutableStateOf(false) }
    var idle by remember { mutableStateOf(Prefs.kioskIdleSeconds.toString()) }
    var qrMin by remember { mutableStateOf(Prefs.kioskQrMinutes.toString()) }
    var pinning by remember { mutableStateOf(Prefs.kioskPinning) }
    var qris by remember { mutableStateOf(Prefs.qrisStatic) }
    var saved by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf(false) }
    val problem = remember(qris) { Qris.problem(qris) }
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Tombol \"Mode pelanggan\" di Kasir menyerahkan HP ke pelanggan: pesan sendiri, bayar QRIS (QR dengan nominal) " +
                    "atau tunai di kasir. Untuk kembali ke Kasir: tekan lama 2 detik nama toko di pojok kiri atas, lalu PIN kasir.",
                color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp,
            )
            Text(
                if (hasPin) "PIN kasir: sudah diatur" else "PIN kasir: belum diatur (keluar mode pelanggan memakai PIN owner)",
                color = if (hasPin) Palette.Gold else Palette.Amber, fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(if (hasPin) "Ganti PIN kasir" else "Atur PIN kasir", fontSize = 12.sp) { editPin = true }
                if (hasPin) SecondaryButton("Hapus PIN kasir") { Kiosk.clearCashierPin(); hasPin = false }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PosField(
                    idle, { idle = it; it.toIntOrNull()?.let { v -> Prefs.kioskIdleSeconds = v } },
                    "Layar diam (detik)", Modifier.weight(1f), number = true,
                )
                PosField(
                    qrMin, { qrMin = it; it.toIntOrNull()?.let { v -> Prefs.kioskQrMinutes = v } },
                    "Batas bayar QR (menit)", Modifier.weight(1f), number = true,
                )
            }
            Text(
                "Dipakai: diam ${Prefs.kioskIdleSeconds} detik (${KioskRules.MIN_IDLE_S}-${KioskRules.MAX_IDLE_S}) lalu \"Masih di sini?\" 10 detik; " +
                    "QR berlaku ${Prefs.kioskQrMinutes} menit (${KioskRules.MIN_QR_MIN}-${KioskRules.MAX_QR_MIN}). Berlaku saat mode pelanggan dibuka lagi.",
                color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp,
            )
        }
        SettingRow("Sematkan layar (screen pinning)", "Android mengunci HP di aplikasi ini selama mode pelanggan. Android minta konfirmasi saat mulai.") {
            GoldSwitch(pinning) { pinning = it; Prefs.kioskPinning = it }
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Teks QRIS statis toko (isi QR di stiker QRIS)", color = Palette.Muted, fontSize = 12.sp)
            PosField(qris, { qris = it; saved = null }, "Teks QRIS (000201...)", singleLine = false)
            if (problem != null) {
                Text("✗ QRIS tidak valid: $problem", color = Palette.Flame, fontSize = 13.sp, lineHeight = 18.sp)
            } else {
                val info = remember(qris) { runCatching { Qris.info(qris) }.getOrNull() }
                Text(
                    "✓ QRIS valid" + (info?.merchant?.let { ": $it" } ?: "") + (info?.city?.let { ", $it" } ?: ""),
                    color = Palette.Leaf, fontSize = 13.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Qris.clean(qris) != Prefs.qrisStatic && problem == null) {
                    PrimaryButton("Simpan QRIS", fontSize = 12.sp) { Prefs.qrisStatic = qris; qris = Prefs.qrisStatic; saved = "Tersimpan." }
                }
                SecondaryButton("Pakai bawaan") { qris = Qris.SHOP_STATIC; Prefs.qrisStatic = Qris.SHOP_STATIC; saved = "QRIS bawaan toko dipakai." }
                if (problem == null) SecondaryButton(if (preview) "Tutup contoh" else "Contoh QR") { preview = !preview }
            }
            saved?.let { Text(it, color = Palette.Leaf, fontSize = 12.sp) }
            if (Qris.clean(qris) != Prefs.qrisStatic && problem != null) {
                Text("Belum disimpan: QR tetap memakai QRIS lama yang valid.", color = Palette.Muted, fontSize = 12.sp)
            }
            if (preview && problem == null) {
                Text("Contoh QR Rp1.000. Scan untuk mencoba; tidak perlu dibayar.", color = Palette.Muted, fontSize = 12.sp)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val m = remember(qris) { runCatching { QrCode.encode(Qris.toDynamic(qris, 1_000)) }.getOrNull() }
                    if (m != null) QrCodeView(m, Modifier.size(240.dp))
                }
            }
        }
    }
    if (editPin) {
        CashierPinDialog(onDismiss = { editPin = false }) { Kiosk.setCashierPin(it); hasPin = true; editPin = false }
    }
}

@Composable
private fun CashierPinDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    PosDialog("PIN kasir (4 angka)", onDismiss) {
        Text(
            "PIN ini untuk menutup mode pelanggan dan kembali ke Kasir. Berbeda dari PIN owner.",
            color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp,
        )
        PinTextField(first, { first = it; error = null }, "PIN baru")
        PinTextField(second, { second = it; error = null }, "Ulangi PIN")
        error?.let { Text(it, color = Palette.Flame, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Batal", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton("Simpan", Modifier.weight(1f)) {
                val p = CashierPin.problem(first)
                when {
                    p != null -> error = p
                    first != second -> error = "PIN tidak sama."
                    else -> onSave(first)
                }
            }
        }
    }
}

@Composable
private fun PinTextField(value: String, onChange: (String) -> Unit, label: String) {
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(CashierPin.LENGTH)) },
        singleLine = true,
        label = { Text(label, color = Palette.Muted, fontSize = 12.sp) },
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
        textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Fg, fontSize = 18.sp, letterSpacing = 4.sp),
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Palette.Gold, unfocusedBorderColor = Palette.Line, cursorColor = Palette.Gold,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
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
            uncheckedTrackColor = Color(0xFF3A2410),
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
