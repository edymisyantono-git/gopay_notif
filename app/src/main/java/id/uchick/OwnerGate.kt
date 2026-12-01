package id.uchick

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shows [content] only in owner mode; otherwise a PIN keypad (or "create PIN" the first time).
 * Any touch inside [content] keeps owner mode alive; it locks itself after 5 idle minutes.
 */
@Composable
fun OwnerGate(title: String, onCancel: () -> Unit, content: @Composable () -> Unit) {
    val unlocked by Owner.session.unlocked.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            Owner.session.checkIdle()
            delay(15_000)
        }
    }
    if (unlocked) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            Owner.session.touch()
                        }
                    }
                },
        ) { content() }
    } else {
        PinScreen(title, onCancel)
    }
}

@Composable
private fun PinScreen(title: String, onCancel: () -> Unit) {
    val creating = remember { !Owner.hasPin }
    var first by remember { mutableStateOf<String?>(null) } // creating: PIN typed once
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var blockedMs by remember { mutableLongStateOf(Owner.session.blockedForMs()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(blockedMs > 0) {
        while (Owner.session.blockedForMs() > 0) {
            blockedMs = Owner.session.blockedForMs()
            delay(500)
        }
        blockedMs = 0
    }

    fun submit(full: String) {
        if (creating) {
            if (first == null) {
                val problem = OwnerPin.problem(full)
                if (problem != null) { message = problem; pin = ""; return }
                first = full; pin = ""; message = null
            } else if (first == full) {
                busy = true
                scope.launch {
                    withContext(Dispatchers.Default) { Owner.setPin(full) }
                    busy = false
                }
            } else {
                first = null; pin = ""; message = "PIN tidak sama. Ulangi dari awal."
            }
        } else {
            busy = true
            scope.launch {
                val ok = withContext(Dispatchers.Default) { Owner.tryPin(full) }
                busy = false
                if (!ok) {
                    pin = ""
                    blockedMs = Owner.session.blockedForMs()
                    message = if (blockedMs > 0) "Terlalu banyak salah. Tunggu sebentar." else "PIN salah."
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TopBar(title = title, action = "✕", onAction = onCancel)
        Spacer(Modifier.height(24.dp))
        Text("🔒 Khusus owner", color = Palette.Gold, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                creating && first == null -> "Buat PIN owner 6 angka.\nPIN ini mengunci menu & harga serta pengaturan."
                creating -> "Ketik ulang PIN yang sama."
                else -> "Masukkan PIN owner."
            },
            color = Palette.Muted, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(20.dp))
        PinDots(OwnerPin.LENGTH, pin.length)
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
        Spacer(Modifier.height(20.dp))
        PinKeys(enabled = !busy && blockedMs == 0L) { k ->
            message = null
            when (k) {
                "⌫" -> pin = pin.dropLast(1)
                else -> if (pin.length < OwnerPin.LENGTH) {
                    pin += k
                    if (pin.length == OwnerPin.LENGTH) submit(pin)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (!creating) {
            Text(
                "Lupa PIN? PIN hanya bisa direset dengan menghapus data aplikasi (riwayat ikut terhapus) " +
                    "atau oleh teknisi lewat kabel USB.",
                color = Palette.Muted, fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 15.sp,
            )
        }
    }
}

/** Filled / empty dots for a PIN of [length] with [filled] digits typed. */
@Composable
fun PinDots(length: Int, filled: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(length) { i ->
            Box(
                Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .then(
                        if (i < filled) Modifier.background(Palette.goldBrush)
                        else Modifier.border(1.5.dp, Palette.Line, CircleShape),
                    ),
            )
        }
    }
}

/** Numeric keypad (1-9, 0, ⌫) shared by the owner PIN and the customer-screen exit PIN. */
@Composable
fun PinKeys(enabled: Boolean, onKey: (String) -> Unit) {
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
    keys.chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(vertical = 7.dp)) {
            row.forEach { k -> Key(k, enabled && k.isNotEmpty()) { onKey(k) } }
        }
    }
}

@Composable
private fun Key(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(72.dp)
            .clip(CircleShape)
            .then(if (label.isEmpty()) Modifier else Modifier.background(Palette.cardBrush).border(1.dp, Palette.Line, CircleShape))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) Palette.Fg else Palette.Muted, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Small strip on the main screen while owner mode is open, with a button to lock now. */
@Composable
fun OwnerModeBar() {
    val unlocked by Owner.session.unlocked.collectAsState()
    if (!unlocked) return
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Olive)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🔓 Mode owner aktif", color = Palette.Fg, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            "Kunci",
            color = Palette.Sun, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable { Owner.session.lock() }.padding(4.dp),
        )
    }
}
