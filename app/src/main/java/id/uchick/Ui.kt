package id.uchick

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Autumn palette chosen by the shop: #8B0D0D #D71919 #F04A20 #F7931E #FFD43B #8FB326 #4E3F0C.
 * Reds/orange for action and alerts, yellow-orange for money, green for "connected/OK", on a
 * dark red-to-olive background so text stays readable. ("Gold" names kept for the accent role.)
 */
object Palette {
    val DeepRed = Color(0xFF8B0D0D)
    val Crimson = Color(0xFFD71919)
    val Flame = Color(0xFFF04A20)
    val Amber = Color(0xFFF7931E)
    val Sun = Color(0xFFFFD43B)
    val Leaf = Color(0xFF8FB326)
    val Olive = Color(0xFF4E3F0C)

    val Black = Color(0xFF140906)
    val Panel = Color(0xFF26110A)
    val Fg = Color(0xFFFFF4E0)
    val Muted = Color(0xFFCDB894)
    val Gold = Sun
    val GoldLight = Color(0xFFFFE57F)
    val GoldDark = Amber
    val Red = Crimson
    val Green = Leaf
    val Line = Color(0x40F7931E)
    val goldBrush = Brush.linearGradient(listOf(GoldLight, Sun, Amber))
    val redBrush = Brush.linearGradient(listOf(Flame, Crimson, DeepRed))
    val backgroundBrush = Brush.verticalGradient(
        0f to DeepRed, 0.28f to Color(0xFF2E0E07), 0.75f to Black, 1f to Color(0xFF221B07),
    )
    val cardBrush = Brush.verticalGradient(listOf(Color(0xFF2C150B), Color(0xFF1C0D07)))
}

private val Serif = FontFamily.Serif
private val Tabular = "tnum"

@Composable
fun UChickApp(resumeTick: Int, requestNotificationPermission: () -> Unit) {
    val ctx = LocalContext.current
    // Customer screen (kiosk): persisted, so the app reopens in it after a restart.
    var kiosk by remember { mutableStateOf(Prefs.kioskMode && Prefs.isCashier) }
    var noPin by remember { mutableStateOf(false) }
    var showSetup by rememberSaveable { mutableStateOf(!kiosk && !SetupChecks.essentialsDone(ctx)) }
    var showRecap by rememberSaveable { mutableStateOf(false) }
    // Secondary screens as a tiny back stack over the home screen, e.g. "laporan/antrian"
    // (saved as one string). Home: Kasir on the cashier phone, dashboard on the owner phone,
    // the simple payment screen on the speaker phone.
    var posStack by rememberSaveable { mutableStateOf("") }
    val posTop = posStack.substringAfterLast('/')
    fun pushPos(s: String) { posStack = if (posStack.isEmpty()) s else "$posStack/$s" }
    fun popPos() { posStack = posStack.substringBeforeLast('/', "") }
    // Re-read the role whenever settings close (it may have changed there).
    val role = remember(showSetup) { Prefs.role }
    BackHandler(enabled = showSetup && !kiosk) { showSetup = false }
    BackHandler(enabled = showRecap && !showSetup && !kiosk) { showRecap = false }
    BackHandler(enabled = posStack.isNotEmpty() && !showSetup && !showRecap && !kiosk) { popPos() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.backgroundBrush)
            .systemBarsPadding(),
    ) {
        when {
            kiosk -> KioskScreen(onExit = { kiosk = false; posStack = "" })
            showSetup -> OwnerGate(title = "Pengaturan", onCancel = { showSetup = false }) {
                SetupScreen(
                    resumeTick, requestNotificationPermission,
                    onDone = { showSetup = false },
                    onOpenMenu = { showSetup = false; pushPos("menu") },
                )
            }
            showRecap -> RecapScreen(onClose = { showRecap = false })
            posTop == "antrian" && role != Prefs.Role.SPEAKER -> QueueScreen(
                onClose = ::popPos,
                // On the cashier phone Kasir is the home screen: go back to it.
                onOpenKasir = if (Prefs.isCashier) ({ posStack = "" }) else null,
                readOnly = role == Prefs.Role.OWNER,
                onAcceptCash = if (Prefs.isCashier) ({ id -> KasirRequests.acceptCash = id; posStack = "" }) else null,
            )
            posTop == "menu" -> OwnerGate(title = "Atur menu", onCancel = ::popPos) { MenuScreen(onClose = ::popPos) }
            // Owner dashboard: PIN on the shop phones, open on the owner's own phone.
            posTop == "dashboard" && role == Prefs.Role.OWNER ->
                DashboardScreen(onClose = ::popPos, onOpenRecap = { showRecap = true })
            posTop == "dashboard" -> OwnerGate(title = "Dashboard", onCancel = ::popPos) {
                DashboardScreen(onClose = ::popPos, onOpenRecap = { showRecap = true })
            }
            posTop == "laporan" -> ReportHub(onClose = ::popPos, onOpen = { pushPos(it) }, onOpenRecap = { showRecap = true })
            posTop == "riwayat" -> MainScreen(
                onOpenSetup = { showSetup = true },
                onOpenRecap = { showRecap = true },
                onOpenPos = { pushPos(it) },
                onClose = ::popPos,
            )
            role == Prefs.Role.OWNER -> OwnerHome(
                onOpenSetup = { showSetup = true },
                onOpenRecap = { showRecap = true },
                onOpen = { pushPos(it) },
            )
            role == Prefs.Role.SPEAKER -> MainScreen(
                onOpenSetup = { showSetup = true },
                onOpenRecap = { showRecap = true },
                onOpenPos = {},
            )
            else -> KasirScreen(
                onOpenReport = { pushPos("laporan") },
                onOpenQueue = { pushPos("antrian") },
                onOpenSetup = { showSetup = true },
                onOpenMenu = { pushPos("menu") },
                onEnterKiosk = {
                    if (KioskRules.canEnter(Kiosk.hasCashierPin, Owner.hasPin)) {
                        Kiosk.enter()
                        kiosk = true
                    } else noPin = true
                },
            )
        }
    }
    if (noPin) {
        PosDialog("Buat PIN dulu", onDismiss = { noPin = false }) {
            Text(
                "Mode pelanggan hanya bisa ditutup dengan PIN, supaya pelanggan tidak masuk ke kasir. " +
                    "Buat PIN owner dulu lewat ⚙. Setelah itu owner bisa mengatur PIN kasir 4 angka di ⚙ > Mode pelanggan.",
                color = Palette.Fg, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Nanti", Modifier.weight(1f)) { noPin = false }
                PrimaryButton("Buka ⚙", Modifier.weight(1f)) { noPin = false; showSetup = true }
            }
        }
    }
}

/**
 * Payments screen: today's GoPay total, latest payments, voice test. Home of the speaker phone;
 * on the cashier phone it is "Laporan", opened from Kasir ([onClose] goes back there).
 */
@Composable
fun MainScreen(onOpenSetup: () -> Unit, onOpenRecap: () -> Unit, onOpenPos: (String) -> Unit, onClose: (() -> Unit)? = null) {
    val payments by PaymentLog.items.collectAsState()
    val speaking by Announcer.speaking.collectAsState()
    val connected by PaymentListenerService.connected.collectAsState()
    val (total, count) = remember(payments) { PaymentLog.today(payments) }
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.forLanguageTag("id-ID")) }
    val numbers = remember(payments) { dailyNumbers(payments) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // On the cashier phone this is "Riwayat pembayaran" (from Laporan); the speaker phone's home otherwise.
        val history = onClose != null
        if (history) TopBar(title = "Riwayat pembayaran", action = "✕", onAction = onClose!!)
        else TopBar(title = "Urban Chickroll", action = "⚙", onAction = onOpenSetup)
        OwnerModeBar()
        StatusBox(connected)
        if (!history) SyncStatusLine()

        Column {
            Label("Hari ini (GoPay)")
            Text(
                formatRupiah(total),
                style = TextStyle(
                    brush = Palette.goldBrush, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    fontFeatureSettings = Tabular,
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$count transaksi", color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (!history) SecondaryButton("Rekap  ›", onClick = onOpenRecap)
            }
        }

        speaking?.let { SpeakingCard(it) }

        if (!history) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Tes suara", Modifier.weight(1f)) {
                Announcer.announcePayment(7_000, "Urban Chickroll")
            }
            SecondaryButton("Ulangi terakhir", Modifier.weight(1f)) {
                payments.firstOrNull()?.let {
                    Announcer.announcePayment(it.amount, it.merchant, times = 1)
                }
            }
        }

        SectionLabel("Transaksi terakhir", "maks. ${PaymentLog.SHOWN}")
        if (payments.isEmpty()) {
            Text(
                "Belum ada pembayaran. Tekan \"Tes suara\" untuk mencoba, lalu lakukan pembayaran QRIS kecil.",
                color = Palette.Muted, fontSize = 13.sp, lineHeight = 19.sp,
            )
        }
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
        ) {
            items(payments.take(PaymentLog.SHOWN), key = { it.id }) { p ->
                val fresh = p === payments.first() && System.currentTimeMillis() - p.time < 120_000
                PaymentRow(p, numbers[p.id], timeFormat.format(Date(p.time)), fresh)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun PaymentRow(p: Payment, number: Int?, time: String, fresh: Boolean) {
    val bg = if (fresh) Brush.horizontalGradient(listOf(Color(0x47F04A20), Color.Transparent))
    else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Sequence number within the payment's day (#1 = first payment of that day).
        Text(
            number?.let { "#$it" } ?: "",
            color = Palette.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = Tabular),
            modifier = Modifier.width(40.dp),
        )
        Text(time, color = Palette.Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(46.dp))
        Column(Modifier.weight(1f)) {
            Text(p.merchant ?: p.text.ifBlank { "Pembayaran" }, color = Palette.Fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.title, color = Palette.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            p.amount?.let { formatRupiah(it).removePrefix("Rp ") } ?: "?",
            color = Palette.Gold, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = Tabular),
        )
    }
}

@Composable
private fun StatusBox(listenerConnected: Boolean) {
    val role = remember { Prefs.role }
    val speaker by SpeakerService.state.collectAsState()
    val forward by Forwarder.status.collectAsState()
    val (ok, title, sub) = when (role) {
        Prefs.Role.SPEAKER -> Triple(
            speaker == SpeakerService.State.Connected,
            when (speaker) {
                SpeakerService.State.Connected -> "Speaker aktif, tersambung ke HP GoPay"
                SpeakerService.State.Connecting -> "Speaker menyambung..."
                is SpeakerService.State.Retrying -> "Speaker terputus, mencoba lagi"
                SpeakerService.State.Off -> "Speaker belum aktif"
            },
            if (Prefs.speakerCode == null) "Buka ⚙ dan isi kode pasangan" else "Mode speaker (tanpa GoPay Merchant)",
        )
        else -> Triple(
            listenerConnected,
            if (listenerConnected) "Aktif, mendengarkan GoPay Merchant" else "Belum aktif",
            when {
                !listenerConnected -> "Buka ⚙ dan izinkan akses notifikasi"
                role == Prefs.Role.SENDER -> forward ?: "Meneruskan ke HP speaker"
                else -> "Akses notifikasi: diizinkan"
            },
        )
    }
    StatusBoxView(ok, title, sub)
}

@Composable
private fun StatusBoxView(connected: Boolean, title: String, sub: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0x29FFD43B), Color(0x08FFD43B))))
            .border(1.dp, Color(0x59FFD43B), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(if (connected) Palette.Green else Palette.Red),
        )
        Column {
            Text(title, color = Palette.Fg, fontSize = 13.sp)
            Text(sub, color = Palette.Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun SpeakingCard(text: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.redBrush)
            .border(1.dp, Color(0x80FFE57F), RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("PEMBAYARAN MASUK", color = Palette.GoldLight, fontSize = 11.sp, letterSpacing = 1.sp)
        Text(
            "\"$text\"", color = Color.White, fontSize = 20.sp, fontFamily = Serif,
            fontStyle = FontStyle.Italic, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp,
        )
    }
}

@Composable
fun TopBar(title: String, action: String?, onAction: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, modifier = Modifier.weight(1f),
            style = TextStyle(brush = Palette.goldBrush, fontSize = 24.sp, fontFamily = Serif, fontWeight = FontWeight.Bold),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        ConnectionBadge(Modifier.padding(horizontal = 8.dp))
        if (action != null) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
                    .clickable(onClick = onAction),
                contentAlignment = Alignment.Center,
            ) { Text(action, color = Palette.Fg, fontSize = 18.sp) }
        }
    }
}

@Composable
fun Label(text: String) {
    Text(text.uppercase(), color = Palette.Muted, fontSize = 11.sp, letterSpacing = 1.sp)
}

@Composable
fun SectionLabel(left: String, right: String? = null) {
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(left.uppercase(), color = Palette.Gold, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            if (right != null) Text(right, color = Palette.Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Brush.horizontalGradient(listOf(Color(0x99FFD43B), Color.Transparent))),
        )
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, fontSize: TextUnit = 14.sp, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.redBrush)
            .border(1.dp, Color(0x73FFE57F), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = fontSize, fontWeight = FontWeight.Medium) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Palette.Fg, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

/**
 * Home of the owner/manager phone: the shop's data pulled from the shop database (totals,
 * payments, POS sales), sync status, recap, read-only queue and menu editing (owner PIN).
 */
@Composable
fun OwnerHome(onOpenSetup: () -> Unit, onOpenRecap: () -> Unit, onOpen: (String) -> Unit) {
    val payments by PaymentLog.items.collectAsState()
    val (total, count) = remember(payments) { PaymentLog.today(payments) }
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.forLanguageTag("id-ID")) }
    val numbers = remember(payments) { dailyNumbers(payments) }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopBar(title = "Urban Chickroll", action = "⚙", onAction = onOpenSetup)
        OwnerModeBar()
        if (Prefs.shopCode == null || Prefs.relayServer == Relay.DEFAULT_SERVER) {
            StatusBoxView(false, "HP owner belum tersambung", "Buka ⚙: isi server Pi dan kode pasangan dari HP kasir")
        }
        SyncCard()
        PrimaryButton("📈  Dashboard: pendapatan & grafik  ›", Modifier.fillMaxWidth().heightIn(min = 60.dp), fontSize = 17.sp) {
            onOpen("dashboard")
        }
        Column {
            Label("Hari ini (GoPay)")
            Text(
                formatRupiah(total),
                style = TextStyle(brush = Palette.goldBrush, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = Tabular),
            )
            Text("$count transaksi", color = Palette.Muted, fontSize = 13.sp)
        }
        PosTodaySummary()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Rekap  ›", Modifier.weight(1f).heightIn(min = 56.dp), fontSize = 16.sp, onClick = onOpenRecap)
            SecondaryButton("Antrian", Modifier.weight(1f).heightIn(min = 56.dp)) { onOpen("antrian") }
            SecondaryButton("Atur menu", Modifier.weight(1f).heightIn(min = 56.dp)) { onOpen("menu") }
        }
        SectionLabel("Transaksi terakhir", "maks. ${PaymentLog.SHOWN}")
        if (payments.isEmpty()) {
            Text("Belum ada data dari HP kasir. Tekan \"Sinkron sekarang\".", color = Palette.Muted, fontSize = 13.sp)
        }
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
        ) {
            items(payments.take(PaymentLog.SHOWN), key = { it.id }) { p ->
                PaymentRow(p, numbers[p.id], timeFormat.format(Date(p.time)), fresh = false)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
