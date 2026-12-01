package id.gopaysuara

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

/** Red for action and alerts, gold for money and status, on black. Matches mockup.html. */
object Palette {
    val Black = Color(0xFF0A0A0A)
    val Panel = Color(0xFF1A1514)
    val Fg = Color(0xFFF4EDE1)
    val Muted = Color(0xFFA39A8A)
    val Gold = Color(0xFFD6A840)
    val GoldLight = Color(0xFFF7E3A3)
    val GoldDark = Color(0xFF9C7322)
    val Red = Color(0xFFC8102E)
    val Line = Color(0x38D6A840)
    val goldBrush = Brush.linearGradient(listOf(GoldLight, Gold, GoldDark))
    val redBrush = Brush.linearGradient(listOf(Color(0xFFE3263F), Color(0xFFA50D24), Color(0xFF5E0613)))
    val backgroundBrush = Brush.verticalGradient(listOf(Color(0xFF2A0910), Black, Black))
    val cardBrush = Brush.verticalGradient(listOf(Color(0xFF1D1918), Color(0xFF141110)))
}

private val Serif = FontFamily.Serif
private val Tabular = "tnum"

@Composable
fun GopaySuaraApp(resumeTick: Int, requestNotificationPermission: () -> Unit) {
    val ctx = LocalContext.current
    var showSetup by rememberSaveable { mutableStateOf(!SetupChecks.essentialsDone(ctx)) }
    BackHandler(enabled = showSetup) { showSetup = false }
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.backgroundBrush)
            .systemBarsPadding(),
    ) {
        if (showSetup) {
            SetupScreen(resumeTick, requestNotificationPermission, onDone = { showSetup = false })
        } else {
            MainScreen(onOpenSetup = { showSetup = true })
        }
    }
}

@Composable
fun MainScreen(onOpenSetup: () -> Unit) {
    val payments by PaymentLog.items.collectAsState()
    val speaking by Announcer.speaking.collectAsState()
    val connected by PaymentListenerService.connected.collectAsState()
    val (total, count) = remember(payments) { PaymentLog.today(payments) }
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.forLanguageTag("id-ID")) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopBar(title = "GopaySuara", action = "⚙", onAction = onOpenSetup)
        StatusBox(connected)

        Column {
            Label("Hari ini")
            Text(
                formatRupiah(total),
                style = TextStyle(
                    brush = Palette.goldBrush, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    fontFeatureSettings = Tabular,
                ),
            )
            Text("$count transaksi", color = Palette.Muted, fontSize = 13.sp)
        }

        speaking?.let { SpeakingCard(it) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Tes suara", Modifier.weight(1f)) {
                Announcer.announce(Phrases.announcement(7_000, "Urban Chickroll", Prefs.sayMerchant), Prefs.repeatCount)
            }
            SecondaryButton("Ulangi terakhir", Modifier.weight(1f)) {
                payments.firstOrNull()?.let {
                    Announcer.announce(Phrases.announcement(it.amount, it.merchant, Prefs.sayMerchant))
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
                PaymentRow(p, timeFormat.format(Date(p.time)), fresh)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun PaymentRow(p: Payment, time: String, fresh: Boolean) {
    val bg = if (fresh) Brush.horizontalGradient(listOf(Color(0x47C8102E), Color.Transparent))
    else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
private fun StatusBox(connected: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0x29D6A840), Color(0x08D6A840))))
            .border(1.dp, Color(0x59D6A840), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(if (connected) Palette.Gold else Palette.Red),
        )
        Column {
            Text(
                if (connected) "Aktif, mendengarkan GoPay Merchant" else "Belum aktif",
                color = Palette.Fg, fontSize = 13.sp,
            )
            Text(
                if (connected) "Akses notifikasi: diizinkan" else "Buka ⚙ dan izinkan akses notifikasi",
                color = Palette.Muted, fontSize = 11.sp,
            )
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
            .border(1.dp, Color(0x80F7E3A3), RoundedCornerShape(14.dp))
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
        )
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
                .background(Brush.horizontalGradient(listOf(Color(0x99D6A840), Color.Transparent))),
        )
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, fontSize: TextUnit = 14.sp, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.redBrush)
            .border(1.dp, Color(0x73F7E3A3), RoundedCornerShape(10.dp))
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
