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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Big menu entry used by the Laporan and Pengaturan hubs. */
@Composable
fun HubTile(icon: String, title: String, subtitle: String, badge: String? = null, locked: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(icon, fontSize = 32.sp)
        Column(Modifier.weight(1f)) {
            Text(title + if (locked) "  🔒" else "", color = Palette.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Palette.Muted, fontSize = 13.sp, lineHeight = 17.sp)
        }
        badge?.let {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Palette.redBrush).padding(horizontal = 10.dp, vertical = 4.dp),
            ) { Text(it, color = Palette.Fg, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        }
        Text("›", color = Palette.Gold, fontSize = 26.sp)
    }
}

/**
 * "Laporan" on the cashier phone: today at a glance, then three separate places —
 * dashboard with charts (owner PIN), date-range recap to share, and the payment history.
 */
@Composable
fun ReportHub(onClose: () -> Unit, onOpen: (String) -> Unit, onOpenRecap: () -> Unit) {
    val payments by PaymentLog.items.collectAsState()
    val orders by OrderStore.orders.collectAsState()
    val today = remember(payments, orders) {
        val (a, b) = Dashboard.range(Dashboard.Period.TODAY)
        Dashboard.compute(payments, orders, a, b)
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopBar(title = "Laporan", action = "✕", onAction = onClose)
        OwnerModeBar()
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.cardBrush)
                .border(1.dp, Palette.Line, RoundedCornerShape(16.dp))
                .padding(16.dp),
        ) {
            Label("Hari ini")
            Text(
                formatRupiah(today.total),
                style = TextStyle(brush = Palette.goldBrush, fontSize = 38.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("${today.transactions} transaksi", color = Palette.Fg, fontSize = 14.sp)
                Text("QRIS ${formatRupiah(today.qris)}", color = Palette.Muted, fontSize = 13.sp)
                Text("Tunai ${formatRupiah(today.tunai)}", color = Palette.Muted, fontSize = 13.sp)
            }
        }
        HubTile("📈", "Dashboard & grafik", "Pendapatan, tren per hari, jam ramai, produk terlaris", locked = Prefs.isCashier) { onOpen("dashboard") }
        HubTile("📅", "Rekap tanggal", "Pilih rentang tanggal, ringkasan + detail transaksi, bagikan ke WhatsApp", onClick = onOpenRecap)
        HubTile("🧾", "Riwayat pembayaran", "Pembayaran GoPay yang masuk, nomor urut harian, ulangi suara") { onOpen("riwayat") }
        Spacer(Modifier.height(8.dp))
    }
}

/** Entries of the settings hub ("Pengaturan"); [SetupScreen] renders the chosen section. */
enum class SettingsSection(val icon: String, val title: String, val subtitle: String) {
    MENU("🍽️", "Menu & harga", "Tambah, ubah, hapus menu dan harga"),
    PREP("📱", "Persiapan HP", "Izin notifikasi, baterai, suara Indonesia"),
    ROLE("🔗", "Peran HP & koneksi", "Kasir / speaker / owner, server Pi, kode pasangan, sinkron"),
    SOUND("🔊", "Suara & bunyi", "Volume, bunyi pembuka, suara pembaca, tes suara"),
    PRINTER("🖨️", "Printer struk", "Printer Bluetooth, kertas, kepala & kaki struk"),
    KIOSK("🙋", "Mode pelanggan (kios)", "PIN kasir, batas waktu, QRIS toko"),
}

@Composable
fun SettingsHubList(
    sections: List<SettingsSection>,
    prepTodo: Int,
    onOpen: (SettingsSection) -> Unit,
) {
    sections.forEach { s ->
        val badge = when {
            s == SettingsSection.PREP && prepTodo > 0 -> "$prepTodo perlu"
            s == SettingsSection.PRINTER && PosPrefs.printerName == null -> "belum"
            else -> null
        }
        HubTile(s.icon, s.title, s.subtitle, badge = badge) { onOpen(s) }
    }
    Spacer(Modifier.width(1.dp))
}
