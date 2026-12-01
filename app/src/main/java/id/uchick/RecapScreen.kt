package id.uchick

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Recap of the payment log over a date range the user picks (presets or a calendar). */
@Composable
fun RecapScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val payments by PaymentLog.items.collectAsState()
    val initial = remember { Recap.presetRange(Recap.Preset.THIS_MONTH) }
    var firstDay by rememberSaveable { mutableLongStateOf(initial.first) }
    var lastDay by rememberSaveable { mutableLongStateOf(initial.second) }
    var preset by rememberSaveable { mutableStateOf<String?>(Recap.Preset.THIS_MONTH.name) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val orders by OrderStore.orders.collectAsState()
    val recap = remember(payments, orders, firstDay, lastDay) { Recap.compute(payments, firstDay, lastDay, orders = orders) }
    val pos = remember(orders, recap) { PosLogic.summary(orders, recap.start, recap.endExclusive) }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { TopBar(title = "Rekap", action = "✕", onAction = onClose) }

        item {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (p in Recap.Preset.entries) {
                    Chip(p.label, selected = preset == p.name) {
                        val (a, b) = Recap.presetRange(p)
                        firstDay = a; lastDay = b; preset = p.name
                    }
                }
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.cardBrush)
                    .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
                    .clickable { picking = true }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Label("Tanggal")
                    Text(Recap.rangeLabel(recap), color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
                Text("Ubah tanggal", color = Palette.Gold, fontSize = 13.sp)
            }
        }

        item {
            Column {
                Label("Total pendapatan")
                Text(
                    formatRupiah(recap.total),
                    style = TextStyle(
                        brush = Palette.goldBrush, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                )
                Text("${recap.count} transaksi", color = Palette.Fg, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                // Total = QRIS + Tunai, so the two boxes always add up to the number above.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stat("QRIS (GoPay) · ${recap.payments.size} trx", formatRupiah(recap.qris), Modifier.weight(1f))
                    Stat("Tunai (kasir) · ${recap.cashOrders.size} order", formatRupiah(recap.tunai), Modifier.weight(1f))
                }
            }
        }

        if (pos.count > 0) {
            item {
                Column {
                    SectionLabel("Pesanan kasir/kios", "${pos.count} order")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Dari pesanan kasir: Tunai ${formatRupiah(pos.tunai)} + QRIS ${formatRupiah(pos.qris)}. " +
                            "QRIS pesanan sudah termasuk di kotak QRIS (GoPay) di atas, jadi tidak dihitung dua kali. " +
                            "Selisih QRIS (GoPay) dan QRIS pesanan = pembayaran QRIS tanpa pesanan kasir.",
                        color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp,
                    )
                }
            }
        }

        item {
            PrimaryButton("Bagikan", Modifier.fillMaxWidth()) {
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Rekap UChick")
                    .putExtra(Intent.EXTRA_TEXT, Recap.shareText(recap))
                try {
                    ctx.startActivity(Intent.createChooser(send, "Bagikan rekap"))
                } catch (e: ActivityNotFoundException) {
                    // No app can receive text; nothing to do.
                }
            }
        }

        item { SectionLabel("Per hari", "${recap.days.size} hari") }
        if (recap.days.isEmpty()) {
            item {
                Text(
                    "Tidak ada pembayaran pada rentang tanggal ini.",
                    color = Palette.Muted, fontSize = 13.sp, lineHeight = 19.sp,
                )
            }
        }
        items(recap.days, key = { it.dayStart }) { d -> DayRow(d) }
        item { Spacer(Modifier.height(8.dp)) }
    }

    if (picking) {
        RangePickerDialog(
            first = firstDay,
            last = lastDay,
            onDismiss = { picking = false },
            onPick = { a, b ->
                firstDay = a; lastDay = b; preset = null; picking = false
            },
        )
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .clip(shape)
            .then(if (selected) Modifier.background(Palette.redBrush) else Modifier.background(Palette.cardBrush))
            .border(1.dp, if (selected) Color(0x73FFE57F) else Palette.Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) Color.White else Palette.Fg, fontSize = 13.sp)
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Label(label)
        Text(value, color = Palette.Fg, fontSize = 17.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun DayRow(d: DayTotal) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(Recap.dayLabel(d.dayStart), color = Palette.Fg, fontSize = 14.sp)
            Text("${d.count} transaksi", color = Palette.Muted, fontSize = 11.sp)
        }
        Text(
            formatRupiah(d.total).removePrefix("Rp "),
            color = Palette.Gold, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

/**
 * Material3 date range picker in a dialog, themed gold-on-black. Material3 falls back to a
 * java.util.Calendar based model below API 26, so this works on Android 6. The picker works in
 * UTC midnights; we convert to/from local midnights. Future dates cannot be selected.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePickerDialog(first: Long, last: Long, onDismiss: () -> Unit, onPick: (Long, Long) -> Unit) {
    val todayUtc = remember { Recap.toPickerMillis(Recap.startOfDay(System.currentTimeMillis())) }
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = Recap.toPickerMillis(first),
        initialSelectedEndDateMillis = Recap.toPickerMillis(last),
        initialDisplayMode = DisplayMode.Picker,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayUtc
        },
    )
    val colors = darkColorScheme(
        primary = Palette.Gold,
        onPrimary = Palette.Black,
        secondaryContainer = Color(0xFF4E3F0C),
        onSecondaryContainer = Palette.GoldLight,
        surface = Palette.Panel,
        onSurface = Palette.Fg,
        onSurfaceVariant = Palette.Muted,
        surfaceContainerHigh = Palette.Panel,
        outline = Palette.Gold,
        outlineVariant = Color(0x38FFD43B),
    )
    // Month and weekday names follow the configuration locale: force Indonesian.
    val config = Configuration(LocalConfiguration.current).apply { setLocale(Recap.ID) }
    CompositionLocalProvider(LocalConfiguration provides config) {
        MaterialTheme(colorScheme = colors) {
            DatePickerDialog(
                onDismissRequest = onDismiss,
                confirmButton = {
                    TextButton(
                        enabled = state.selectedStartDateMillis != null,
                        onClick = {
                            val s = state.selectedStartDateMillis ?: return@TextButton
                            val e = state.selectedEndDateMillis ?: s
                            onPick(Recap.fromPickerMillis(s), Recap.fromPickerMillis(e))
                        },
                    ) { Text("Pilih") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
            ) {
                DateRangePicker(
                    state = state,
                    modifier = Modifier.weight(1f),
                    title = {
                        Text(
                            "Pilih rentang tanggal", color = Palette.Muted, fontSize = 13.sp,
                            modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp),
                        )
                    },
                    headline = {
                        val s = state.selectedStartDateMillis
                        val e = state.selectedEndDateMillis
                        val text = when {
                            s == null -> "Tanggal mulai – selesai"
                            e == null -> Recap.dayLabel(Recap.fromPickerMillis(s)) + " – ?"
                            else -> Recap.rangeLabel(
                                Recap.compute(emptyList(), Recap.fromPickerMillis(s), Recap.fromPickerMillis(e)),
                            )
                        }
                        Text(
                            text, color = Palette.Fg, fontSize = 18.sp,
                            modifier = Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp),
                        )
                    },
                    showModeToggle = false,
                )
            }
        }
    }
}
