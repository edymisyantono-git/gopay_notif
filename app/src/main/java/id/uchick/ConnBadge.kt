package id.uchick

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Status colours (reserved for this badge) — always shown together with a text label. */
private fun dotColor(level: ConnLevel): Color = when (level) {
    ConnLevel.ONLINE -> Palette.Leaf
    ConnLevel.SERVER_DOWN -> Palette.Amber
    ConnLevel.OFFLINE -> Color(0xFFFF5A4E)
}

private data class ConnInfo(val level: ConnLevel, val pending: Int, val details: List<String>)

@Composable
private fun connInfo(): ConnInfo {
    val internet by NetStatus.internet.collectAsState()
    val sync by Sync.state.collectAsState()
    val fwdPending by Forwarder.pending.collectAsState()
    val fwdOk by Forwarder.lastOk.collectAsState()
    val speaker by SpeakerService.state.collectAsState()
    val role = Prefs.role
    val serverOk: Boolean? = when (role) {
        Prefs.Role.SPEAKER -> when (speaker) {
            SpeakerService.State.Connected -> true
            is SpeakerService.State.Retrying -> false
            else -> null
        }
        else -> {
            val syncOk = if (sync.active) sync.error == null else null
            val relayOk = if (role == Prefs.Role.SENDER) fwdOk else null
            when {
                syncOk == false || relayOk == false -> false
                syncOk == null && relayOk == null -> null
                else -> true
            }
        }
    }
    val pending = (if (sync.active) sync.pending else 0) + (if (role == Prefs.Role.SENDER) fwdPending else 0)
    val details = buildList {
        add("Internet HP: " + if (internet) "tersambung" else "TIDAK ada")
        if (sync.active) add("Database toko: ${sync.line}")
        if (role == Prefs.Role.SENDER) add("Speaker & WhatsApp: " + if (fwdPending > 0) "$fwdPending pembayaran menunggu dikirim" else if (fwdOk) "lancar" else "gagal kirim, mencoba lagi")
        if (role == Prefs.Role.SPEAKER) add("Speaker: " + when (val s = speaker) {
            SpeakerService.State.Connected -> "tersambung ke HP kasir"
            SpeakerService.State.Connecting -> "menyambung..."
            is SpeakerService.State.Retrying -> "terputus (${s.reason}), mencoba lagi"
            SpeakerService.State.Off -> "mati"
        })
        if (!internet) add("Kasir tetap bisa dipakai. Data tersimpan di HP dan otomatis terkirim begitu internet kembali (paling lama ±1 menit).")
        else if (serverOk == false) add("Internet ada tapi server Pi di rumah tidak menjawab (Pi mati/listrik/internet rumah). Data tetap aman di HP dan dikirim saat Pi kembali.")
    }
    return ConnInfo(ConnRules.level(internet, serverOk), pending, details)
}

/** Beat length per level: calm when online, urgent when offline. */
private fun beatMs(level: ConnLevel) = when (level) {
    ConnLevel.ONLINE -> 1_800
    ConnLevel.SERVER_DOWN -> 1_100
    ConnLevel.OFFLINE -> 700
}

/**
 * The status dot with a ring that grows and fades out from it on every beat, while the dot itself
 * breathes slightly. [size] is the dot; the ring needs about 2.4× that space.
 */
@Composable
private fun PulsingDot(level: ConnLevel, size: androidx.compose.ui.unit.Dp) {
    val color = dotColor(level)
    val beat = rememberInfiniteTransition(label = "conn")
    val spec = infiniteRepeatable<Float>(tween(beatMs(level), easing = LinearEasing), RepeatMode.Restart)
    val ring by beat.animateFloat(0f, 1f, spec, label = "ring")
    val breathe by beat.animateFloat(
        0.85f, 1.1f,
        infiniteRepeatable(tween(beatMs(level) / 2), RepeatMode.Reverse),
        label = "breathe",
    )
    Box(Modifier.size(size * 2.4f), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size)
                .graphicsLayer {
                    val s = 1f + ring * 1.4f
                    scaleX = s; scaleY = s
                    alpha = (1f - ring) * 0.6f
                }
                .clip(CircleShape)
                .background(color),
        )
        Box(
            Modifier
                .size(size)
                .graphicsLayer { scaleX = breathe; scaleY = breathe }
                .clip(CircleShape)
                .background(color),
        )
    }
}

/** Online/offline pill shown at the top of every screen; tap for details. */
@Composable
fun ConnectionBadge(modifier: Modifier = Modifier) {
    val info = connInfo()
    var open by remember { mutableStateOf(false) }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x55140906))
            .border(1.dp, Palette.Line, RoundedCornerShape(50))
            .clickable { open = true }
            .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PulsingDot(info.level, 10.dp)
        Text(ConnRules.text(info.level, info.pending), color = Palette.Fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
    if (open) {
        PosDialog("Status koneksi: ${info.level.label}", onDismiss = { open = false }) {
            info.details.forEach { Text(it, color = Palette.Fg, fontSize = 14.sp, lineHeight = 20.sp) }
            if (Sync.state.value.active) {
                SecondaryButton("Sinkron sekarang", Modifier.fillMaxWidth()) { Sync.request(0) }
            }
            PrimaryButton("Tutup", Modifier.fillMaxWidth()) { open = false }
        }
    }
}

/** Dot only (customer screen): small, no text, still tappable for staff. */
@Composable
fun ConnectionDot() {
    val info = connInfo()
    PulsingDot(info.level, 11.dp)
}
