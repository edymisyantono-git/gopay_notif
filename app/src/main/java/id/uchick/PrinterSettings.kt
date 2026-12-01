package id.uchick

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * "Printer struk" section of the settings screen: pick a paired Bluetooth printer, paper width,
 * receipt texts, test print. Asks for the Bluetooth permission (Android 12+) when opened.
 */
@Composable
fun PrinterBlock(resumeTick: Int) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var denied by remember { mutableStateOf(false) }
    val gate = rememberBluetoothGate { granted -> denied = !granted; refresh++ }
    val permitted = remember(resumeTick, refresh) { BtPrinter.hasPermission(ctx) }
    val enabled = remember(resumeTick, refresh) { BtPrinter.isEnabled(ctx) }
    val devices = remember(resumeTick, refresh) { BtPrinter.bonded(ctx) }
    var address by remember { mutableStateOf(PosPrefs.printerAddress) }
    var width by remember { mutableIntStateOf(PosPrefs.paperWidth) }
    var cut by remember { mutableStateOf(PosPrefs.cut) }
    var autoPrint by remember { mutableStateOf(PosPrefs.autoPrint) }
    var announce by remember { mutableStateOf(PosPrefs.announceReady) }
    var name by remember { mutableStateOf(PosPrefs.shopName) }
    var addr by remember { mutableStateOf(PosPrefs.shopAddress) }
    var footer by remember { mutableStateOf(PosPrefs.shopFooter) }
    val busy by PosPrinter.busy.collectAsState()

    // Ask once when the section is shown, so the paired list can be read.
    LaunchedEffect(Unit) { if (!permitted) gate { refresh++ } }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Printer thermal Bluetooth 58 mm (ESC/POS). Pasangkan (pair) printer dulu di Pengaturan Bluetooth HP, lalu pilih di sini. Tanpa printer, struk tetap tampil di layar.",
            color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp,
        )
        when {
            !BtPrinter.isAvailable(ctx) -> Text("HP ini tidak punya Bluetooth.", color = Palette.Amber, fontSize = 13.sp)
            !permitted -> {
                Text(
                    if (denied) "Izin \"Perangkat sekitar\" ditolak. Izinkan di Info aplikasi > Izin." else "Butuh izin Bluetooth untuk melihat printer.",
                    color = Palette.Amber, fontSize = 13.sp,
                )
                PrimaryButton("Izinkan Bluetooth", fontSize = 12.sp) { gate { refresh++ } }
            }
            !enabled -> {
                Text("Bluetooth HP mati. Nyalakan dulu.", color = Palette.Amber, fontSize = 13.sp)
                SecondaryButton("Buka pengaturan Bluetooth") { openBluetoothSettings(ctx) }
            }
            else -> {
                if (devices.isEmpty()) Text("Belum ada perangkat yang dipasangkan.", color = Palette.Fg, fontSize = 13.sp)
                devices.forEach { d ->
                    DeviceRow(d.name, d.address, selected = d.address == address) {
                        address = d.address
                        PosPrefs.printerAddress = d.address
                        PosPrefs.printerName = d.name
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Pasangkan printer baru") { openBluetoothSettings(ctx) }
                    SecondaryButton("Muat ulang") { refresh++ }
                }
            }
        }
        if (address != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Printer: ${PosPrefs.printerName ?: address}", color = Palette.Gold, fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                SecondaryButton("Lepas") { address = null; PosPrefs.printerAddress = null; PosPrefs.printerName = null }
            }
        }

        Text("Lebar kertas", color = Palette.Muted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PosChip("58 mm (32 huruf)", width == Receipt.WIDTH_58, Modifier.weight(1f)) { width = Receipt.WIDTH_58; PosPrefs.paperWidth = width }
            PosChip("80 mm (48 huruf)", width == Receipt.WIDTH_80, Modifier.weight(1f)) { width = Receipt.WIDTH_80; PosPrefs.paperWidth = width }
        }
        PosField(name, { name = it; PosPrefs.shopName = it }, "Nama toko di struk")
        PosField(addr, { addr = it; PosPrefs.shopAddress = it }, "Alamat / no. HP (opsional)", singleLine = false)
        PosField(footer, { footer = it; PosPrefs.shopFooter = it }, "Catatan kaki struk (opsional)", singleLine = false)

        ToggleRow("Cetak otomatis saat lunas", "Struk pembayaran + struk dapur", autoPrint) { autoPrint = it; PosPrefs.autoPrint = it }
        ToggleRow("Printer punya pemotong kertas", "Matikan kalau kertas disobek manual", cut) { cut = it; PosPrefs.cut = it }
        ToggleRow("Umumkan pesanan siap", "\"Nomor antrian dua belas, pesanan siap.\"", announce) { announce = it; PosPrefs.announceReady = it }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(if (busy) "Mencetak..." else "Tes cetak", fontSize = 12.sp) { if (!busy) gate { PosPrinter.printTest() } }
            SecondaryButton("Tes suara antrian") { Pos.announceReady(12) }
        }
        PrintStatusLine()
        ReceiptPreview(Receipt.test(ShopInfo(name, addr, footer), width), width)
    }
}

private fun openBluetoothSettings(ctx: android.content.Context) {
    try {
        ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    } catch (e: ActivityNotFoundException) {
        ctx.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@Composable
private fun DeviceRow(name: String, address: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(18.dp).clip(CircleShape).border(1.5.dp, if (selected) Palette.Gold else Palette.Line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(Palette.goldBrush))
        }
        Column(Modifier.weight(1f)) {
            Text(name, color = Palette.Fg, fontSize = 14.sp)
            Text(address, color = Palette.Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Fg, fontSize = 14.sp)
            Text(sub, color = Palette.Muted, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Palette.GoldLight, checkedTrackColor = Palette.Red,
                uncheckedThumbColor = Palette.Muted, uncheckedTrackColor = Color(0xFF3A2410), uncheckedBorderColor = Palette.Line,
            ),
        )
    }
}
