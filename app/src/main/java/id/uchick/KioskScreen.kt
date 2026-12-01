package id.uchick

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Customer screen on/off, the cashier PIN that closes it, and Android screen pinning. */
object Kiosk {
    /** Wrong exit PINs: same protection as the owner PIN (5 tries, then 30 s blocked). */
    val exitThrottle = PinThrottle()

    val hasCashierPin: Boolean get() = Prefs.kioskPinHash != null

    fun setCashierPin(pin: String) {
        val salt = OwnerPin.newSalt()
        Prefs.setKioskPin(salt, OwnerPin.hash(pin, salt))
    }

    fun clearCashierPin() = Prefs.clearKioskPin()

    /**
     * Checks an exit PIN (slow hash: call off the main thread). [owner] = the 6-digit owner PIN
     * was typed, else the 4-digit cashier PIN. Counts failures in [exitThrottle].
     */
    fun verifyExit(pin: String, owner: Boolean): Boolean {
        if (exitThrottle.blockedForMs() > 0) return false
        val ok = if (owner) {
            val salt = Prefs.ownerPinSalt
            val hash = Prefs.ownerPinHash
            salt != null && hash != null && OwnerPin.matches(pin, salt, hash)
        } else {
            val salt = Prefs.kioskPinSalt
            val hash = Prefs.kioskPinHash
            salt != null && hash != null && OwnerPin.matches(pin, salt, hash)
        }
        return exitThrottle.attempt(ok)
    }

    /** Hand the phone to customers: owner mode closes, the customer cart starts empty. */
    fun enter() {
        Owner.session.lock()
        KioskCart.clear()
        Prefs.kioskMode = true
    }

    fun exit(activity: Activity?) {
        Prefs.kioskMode = false
        KioskCart.clear()
        activity?.let(::stopPinning)
    }

    private fun lockState(activity: Activity): Int =
        activity.getSystemService(ActivityManager::class.java)?.lockTaskModeState ?: ActivityManager.LOCK_TASK_MODE_NONE

    /** Android screen pinning (API 21+; state check API 23+). Android asks the user to confirm. */
    fun startPinning(activity: Activity) {
        if (!Prefs.kioskPinning) return
        try {
            if (lockState(activity) == ActivityManager.LOCK_TASK_MODE_NONE) activity.startLockTask()
        } catch (e: Exception) {
            Log.w("UChick", "screen pinning not started", e)
        }
    }

    fun stopPinning(activity: Activity) {
        try {
            if (lockState(activity) != ActivityManager.LOCK_TASK_MODE_NONE) activity.stopLockTask()
        } catch (e: Exception) {
            Log.w("UChick", "screen pinning not stopped", e)
        }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Customer screen: welcome -> menu -> checkout -> QRIS (dynamic QR, countdown) or cash at the
 * counter. No way out except a 2-second press on the shop name + cashier PIN. Back is swallowed.
 */
@Composable
fun KioskScreen(onExit: () -> Unit) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(Unit) { activity?.let(Kiosk::startPinning) }
    BackHandler(enabled = true) { /* customers cannot leave */ }

    val cfg = remember { KioskRules.config(Prefs.kioskIdleSeconds, Prefs.kioskQrMinutes) }
    val shopName = remember { PosPrefs.shopName.ifBlank { "Urban Chickroll" } }
    var stage by rememberSaveable { mutableStateOf(KioskStage.WELCOME) }
    var stageSince by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var orderId by rememberSaveable { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf<KioskTick>(KioskTick.None) }
    var exitPad by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    val lastTouch = remember { longArrayOf(System.currentTimeMillis()) }

    fun go(s: KioskStage, id: String? = orderId) {
        val now = System.currentTimeMillis()
        stage = s; stageSince = now; orderId = id; lastTouch[0] = now
    }
    fun reset() {
        KioskCart.clear()
        exitPad = false
        noteOpen = false
        go(KioskStage.WELCOME, null)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            // A note dialog is a separate window: its touches do not reach the tracker below.
            if (noteOpen) lastTouch[0] = now
            val status = orderId?.let { OrderStore.get(it)?.status }
            KioskRules.afterOrderStatus(stage, status)?.let { next -> if (next == KioskStage.WELCOME) reset() else go(next) }
            val t = KioskRules.tick(stage, now, lastTouch[0], stageSince, cfg)
            when (t) {
                KioskTick.Reset, KioskTick.Done -> reset()
                KioskTick.QrisExpired -> {
                    orderId?.let(Pos::cancelPending)
                    // Paid at the last second: the cancel did nothing, show the queue number.
                    if (orderId?.let { OrderStore.get(it)?.status?.isPaid } == true) go(KioskStage.PAID) else reset()
                }
                else -> {}
            }
            tick = t
            delay(250)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        lastTouch[0] = System.currentTimeMillis()
                    }
                }
            },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KioskHeader(shopName, onHold = { exitPad = true })
            when (stage) {
                KioskStage.WELCOME -> AnimatedWelcome(shopName) { go(KioskStage.MENU) }
                KioskStage.MENU -> KioskMenuView(
                    onCancel = { reset() },
                    onOrder = { go(KioskStage.CHECKOUT) },
                    onNoteOpen = { noteOpen = it },
                )
                KioskStage.CHECKOUT -> CheckoutView(
                    onBack = { go(KioskStage.MENU) },
                    onQris = { go(KioskStage.QRIS_WAIT, Pos.kioskQris().id) },
                    onCash = { go(KioskStage.CASH_WAIT, Pos.kioskCash().id) },
                )
                KioskStage.QRIS_WAIT -> QrisPayView(orderId, (tick as? KioskTick.Countdown)?.secondsLeft) {
                    orderId?.let(Pos::cancelPending)
                    if (orderId?.let { OrderStore.get(it)?.status?.isPaid } == true) go(KioskStage.PAID) else reset()
                }
                KioskStage.PAID -> PaidCustomerView(orderId, (tick as? KioskTick.Countdown)?.secondsLeft) { reset() }
                KioskStage.CASH_WAIT -> CashCustomerView(orderId, (tick as? KioskTick.Countdown)?.secondsLeft) { reset() }
            }
        }
        (tick as? KioskTick.AskStillHere)?.let { ask ->
            StillHereOverlay(ask.secondsLeft) { lastTouch[0] = System.currentTimeMillis(); tick = KioskTick.None }
        }
        if (exitPad) {
            KioskExitPad(
                onCancel = { exitPad = false },
                onSuccess = {
                    Kiosk.exit(activity)
                    onExit()
                },
            )
        }
    }
}

/** Shop name in the corner; holding it for 2 seconds opens the cashier PIN pad. */
@Composable
private fun KioskHeader(shopName: String, onHold: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var held = true
                        withTimeoutOrNull(2_000) {
                            waitForUpOrCancellation()
                            held = false
                        }
                        if (held) onHold()
                    }
                }
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("🌯", fontSize = 22.sp)
            Text(
                shopName,
                style = TextStyle(brush = Palette.goldBrush, fontSize = 20.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.weight(1f))
        // Staff can see the connection at a glance; customers only see a small dot.
        ConnectionDot()
    }
}

@Composable
private fun ColumnScope.KioskMenuView(onCancel: () -> Unit, onOrder: () -> Unit, onNoteOpen: (Boolean) -> Unit) {
    val menu by MenuStore.menu.collectAsState()
    var noteFor by remember { mutableStateOf<Int?>(null) }
    val unpriced = KioskCart.unpriced
    MenuGrid(menu, KioskCart::qtyOf, { KioskCart.add(it) }, forCustomer = true, modifier = Modifier.weight(1f).fillMaxWidth())
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.cardBrush)
            .border(1.dp, if (KioskCart.lines.isEmpty()) Palette.Line else Palette.Gold, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (KioskCart.lines.isNotEmpty()) {
            Column(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                KioskCart.lines.forEachIndexed { i, l ->
                    CartLineRow(
                        l, onMinus = { KioskCart.change(i, -1) }, onPlus = { KioskCart.change(i, 1) },
                        onNote = { noteFor = i; onNoteOpen(true) }, big = true,
                    )
                }
            }
            if (unpriced.isNotEmpty()) UnpricedWarning(unpriced, forCustomer = true)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (KioskCart.lines.isEmpty()) "Ketuk menu untuk memilih" else "${KioskCart.count} item",
                    color = Palette.Muted, fontSize = 14.sp,
                )
                Text(
                    formatRupiah(KioskCart.total),
                    style = TextStyle(brush = Palette.goldBrush, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                )
            }
            SecondaryButton("Batal", Modifier.heightIn(min = 60.dp), onClick = onCancel)
            ActionButton(
                "Pesan  ›", KioskCart.lines.isNotEmpty() && unpriced.isEmpty(),
                Modifier.heightIn(min = 60.dp).padding(0.dp), onClick = onOrder,
            )
        }
    }
    Spacer(Modifier.height(2.dp))
    val i = noteFor
    val line = i?.let { KioskCart.lines.getOrNull(it) }
    if (i != null && line != null) {
        NoteDialog(
            line, quick = listOf("Tidak pedas", "Extra pedas", "Tanpa saus", "Saus dipisah"),
            onDismiss = { noteFor = null; onNoteOpen(false) },
        ) { KioskCart.setNote(i, it); noteFor = null; onNoteOpen(false) }
    }
}

@Composable
private fun ColumnScope.CheckoutView(onBack: () -> Unit, onQris: () -> Unit, onCash: () -> Unit) {
    if (KioskCart.lines.isEmpty() || KioskCart.unpriced.isNotEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    var busy by remember { mutableStateOf(false) }
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Pesanan Anda", color = Palette.Gold, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Palette.Line, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KioskCart.lines.forEach { l ->
                Row {
                    Text("${l.qty} x ${l.name}", color = Palette.Fg, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Text(Receipt.number(l.total), color = Palette.Muted, fontSize = 17.sp)
                }
                if (l.note.isNotBlank()) Text("   * ${l.note}", color = Palette.Amber, fontSize = 14.sp)
            }
            Spacer(Modifier.height(4.dp))
            Label("Total")
            Text(
                formatRupiah(KioskCart.total),
                style = TextStyle(brush = Palette.goldBrush, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigChip("🍽 Makan di sini", KioskCart.dineIn) { KioskCart.dineIn = true }
            BigChip("🛍 Bawa pulang", !KioskCart.dineIn) { KioskCart.dineIn = false }
        }
        SectionLabel("Pilih cara bayar")
        PayChoice("📱 Bayar QRIS", "Scan dengan aplikasi bank/e-wallet apa saja", highlight = true) {
            if (!busy) { busy = true; onQris() }
        }
        PayChoice("💵 Tunai di kasir", "Bayar ke kasir, sebutkan nomor pesanan", highlight = false) {
            if (!busy) { busy = true; onCash() }
        }
        SecondaryButton("‹ Ubah pesanan", Modifier.fillMaxWidth().heightIn(min = 56.dp), onClick = onBack)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PayChoice(title: String, sub: String, highlight: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 88.dp)
            .clip(RoundedCornerShape(16.dp))
            .then(if (highlight) Modifier.background(Palette.redBrush) else Modifier.background(Palette.cardBrush))
            .border(2.dp, if (highlight) Palette.GoldLight else Palette.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(sub, color = if (highlight) Palette.GoldLight else Palette.Muted, fontSize = 15.sp)
    }
}

@Composable
private fun ColumnScope.QrisPayView(orderId: String?, secondsLeft: Int?, onCancel: () -> Unit) {
    val orders by OrderStore.orders.collectAsState()
    val o = orders.firstOrNull { it.id == orderId } ?: return
    var confirm by remember { mutableStateOf(false) }
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Bayar dengan QRIS", color = Palette.GoldLight, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            formatRupiah(o.total),
            style = TextStyle(brush = Palette.goldBrush, fontSize = 52.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        )
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            QrisQrCard(o.total, qrSize = min(maxWidth - 32.dp, 340.dp))
        }
        Text(
            "Scan dengan aplikasi bank/e-wallet apa saja.\nNominal sudah terisi, cukup konfirmasi.",
            color = Palette.Fg, fontSize = 18.sp, textAlign = TextAlign.Center, lineHeight = 24.sp,
        )
        Text(
            "Sisa waktu " + KioskRules.clock(secondsLeft ?: 0),
            color = if ((secondsLeft ?: 0) <= 60) Palette.Flame else Palette.Sun, fontSize = 22.sp, fontWeight = FontWeight.Bold,
        )
        Text(
            "Setelah membayar, tunggu sebentar: layar ini berubah sendiri dan nomor antrian muncul.",
            color = Palette.Muted, fontSize = 14.sp, textAlign = TextAlign.Center,
        )
        if (confirm) {
            Text("Batalkan pesanan ini?", color = Palette.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Tidak", Modifier.weight(1f).heightIn(min = 56.dp)) { confirm = false }
                PrimaryButton("Ya, batalkan", Modifier.weight(1f).heightIn(min = 56.dp), fontSize = 16.sp, onClick = onCancel)
            }
        } else {
            SecondaryButton("Batal", Modifier.fillMaxWidth().heightIn(min = 56.dp)) { confirm = true }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ColumnScope.PaidCustomerView(orderId: String?, secondsLeft: Int?, onDone: () -> Unit) {
    val orders by OrderStore.orders.collectAsState()
    val o = orders.firstOrNull { it.id == orderId }
    BigMessage(
        top = "✅ Pembayaran diterima",
        label = "Nomor antrian Anda:",
        big = o?.queue?.toString() ?: "-",
        lines = listOf(
            if (PosPrinter.configured) "Ambil struk Anda di printer." else "Tunjukkan layar ini ke kasir.",
            "Pesanan Anda akan dipanggil. Terima kasih!",
        ),
        secondsLeft = secondsLeft,
        onDone = onDone,
    )
}

@Composable
private fun ColumnScope.CashCustomerView(orderId: String?, secondsLeft: Int?, onDone: () -> Unit) {
    val orders by OrderStore.orders.collectAsState()
    val o = orders.firstOrNull { it.id == orderId }
    BigMessage(
        top = "💵 Silakan bayar ke kasir",
        label = "Sebutkan nomor pesanan:",
        big = o?.let { PosLogic.shortCode(it) } ?: "-",
        lines = listOf(
            "Total " + formatRupiah(o?.total ?: 0),
            "Nomor antrian diberikan setelah membayar.",
        ),
        secondsLeft = secondsLeft,
        onDone = onDone,
    )
}

@Composable
private fun ColumnScope.BigMessage(top: String, label: String, big: String, lines: List<String>, secondsLeft: Int?, onDone: () -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Spacer(Modifier.height(24.dp))
        Text(top, color = Palette.Fg, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(label, color = Palette.Muted, fontSize = 22.sp, textAlign = TextAlign.Center)
        Box(
            Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.redBrush)
                .border(2.dp, Palette.GoldLight, RoundedCornerShape(24.dp))
                .padding(horizontal = 40.dp, vertical = 8.dp),
        ) { Text(big, color = Color.White, fontSize = 110.sp, fontWeight = FontWeight.Black, lineHeight = 120.sp) }
        lines.forEach { Text(it, color = Palette.Fg, fontSize = 20.sp, textAlign = TextAlign.Center) }
        Spacer(Modifier.height(16.dp))
        PrimaryButton("Selesai", Modifier.fillMaxWidth().heightIn(min = 64.dp), fontSize = 22.sp, onClick = onDone)
        if (secondsLeft != null) Text("Kembali ke awal dalam $secondsLeft detik", color = Palette.Muted, fontSize = 14.sp)
    }
}

@Composable
private fun StillHereOverlay(secondsLeft: Int, onStay: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xE6140906))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onStay),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Palette.Panel)
                .border(2.dp, Palette.Gold, RoundedCornerShape(20.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Masih di sini?", color = Palette.Gold, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(
                "Pesanan akan dihapus dalam $secondsLeft detik.",
                color = Palette.Fg, fontSize = 18.sp, textAlign = TextAlign.Center,
            )
            PrimaryButton("Ya, lanjut pesan", Modifier.fillMaxWidth().heightIn(min = 60.dp), fontSize = 20.sp, onClick = onStay)
        }
    }
}

/**
 * Cashier PIN pad (4 digits) that closes the customer screen; the owner PIN (6 digits) works too
 * and is the only option while no cashier PIN is set. Closes itself after 30 s untouched.
 */
@Composable
private fun KioskExitPad(onCancel: () -> Unit, onSuccess: () -> Unit) {
    val hasCashier = Kiosk.hasCashierPin
    var ownerMode by remember { mutableStateOf(!hasCashier) }
    val length = if (ownerMode) OwnerPin.LENGTH else CashierPin.LENGTH
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var blockedMs by remember { mutableLongStateOf(Kiosk.exitThrottle.blockedForMs()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(pin, ownerMode) {
        delay(30_000)
        onCancel()
    }
    LaunchedEffect(blockedMs > 0) {
        while (Kiosk.exitThrottle.blockedForMs() > 0) {
            blockedMs = Kiosk.exitThrottle.blockedForMs()
            delay(500)
        }
        blockedMs = 0
    }

    fun submit(full: String) {
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.Default) { Kiosk.verifyExit(full, owner = ownerMode) }
            busy = false
            if (ok) onSuccess() else {
                pin = ""
                blockedMs = Kiosk.exitThrottle.blockedForMs()
                message = if (blockedMs > 0) "Terlalu banyak salah. Tunggu sebentar." else "PIN salah."
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopBar(title = "Keluar mode pelanggan", action = "✕", onAction = onCancel)
            Spacer(Modifier.height(20.dp))
            Text("🔒 Khusus kasir", color = Palette.Gold, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                if (ownerMode) "Masukkan PIN owner (6 angka)." else "Masukkan PIN kasir (4 angka).",
                color = Palette.Muted, fontSize = 14.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            PinDots(length, pin.length)
            Spacer(Modifier.height(12.dp))
            Text(
                when {
                    blockedMs > 0 -> "Terlalu banyak salah. Coba lagi dalam ${(blockedMs + 999) / 1000} detik."
                    busy -> "Memeriksa..."
                    else -> message ?: " "
                },
                color = if (message != null || blockedMs > 0) Palette.Flame else Palette.Muted,
                fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            PinKeys(enabled = !busy && blockedMs == 0L) { k ->
                message = null
                when (k) {
                    "⌫" -> pin = pin.dropLast(1)
                    else -> if (pin.length < length) {
                        pin += k
                        if (pin.length == length) submit(pin)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (hasCashier && Owner.hasPin) {
                Text(
                    if (ownerMode) "Pakai PIN kasir" else "Lupa PIN kasir? Pakai PIN owner",
                    color = Palette.Sun, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { ownerMode = !ownerMode; pin = ""; message = null }.padding(8.dp),
                )
            }
        }
    }
}
