package id.uchick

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Antrian: paid orders by status. Tap the button on a card to move it on:
 * Antri -> Diproses -> Siap (announced) -> Selesai (diambil). A separate tab lists QRIS orders
 * still waiting for their payment.
 */
@Composable
fun QueueScreen(onClose: () -> Unit, onOpenKasir: (() -> Unit)?, readOnly: Boolean = false, onAcceptCash: ((String) -> Unit)? = null) {
    val orders by OrderStore.orders.collectAsState()
    var tab by rememberSaveable { mutableStateOf(OrderStatus.ANTRI) }
    var detail by remember { mutableStateOf<String?>(null) }
    val today = remember(orders) { Recap.startOfDay(System.currentTimeMillis()) }
    val byStatus = remember(orders) {
        orders.filter {
            // Unfinished orders stay visible whatever their day; finished ones only for today.
            when (it.status) {
                OrderStatus.SELESAI -> (it.paidAt ?: 0) >= today
                OrderStatus.BATAL -> false
                else -> true
            }
        }.groupBy { it.status }
    }
    val tabs = listOf(OrderStatus.ANTRI, OrderStatus.DIPROSES, OrderStatus.SIAP, OrderStatus.SELESAI, OrderStatus.MENUNGGU_QRIS, OrderStatus.MENUNGGU_TUNAI)
    // Kitchen order: oldest first; finished: newest first.
    val shown = byStatus[tab].orEmpty().let { l ->
        if (tab == OrderStatus.SELESAI) l.sortedByDescending { it.updated } else l.sortedBy { it.paidAt ?: it.created }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TopBar(title = "Antrian", action = "✕", onAction = onClose)
        PosTodaySummary()
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEach { s ->
                val n = byStatus[s]?.size ?: 0
                PosChip(
                    when (s) {
                        OrderStatus.MENUNGGU_QRIS -> "QRIS belum lunas ($n)"
                        OrderStatus.MENUNGGU_TUNAI -> "Tunai belum bayar ($n)"
                        else -> "${s.label} ($n)"
                    },
                    tab == s,
                ) { tab = s }
            }
        }
        if (readOnly) {
            Text("Hanya lihat: antrian dari HP kasir (lewat database toko).", color = Palette.Muted, fontSize = 12.sp)
            SyncStatusLine()
        } else PrintStatusLine()
        if (shown.isEmpty()) {
            Text(
                when (tab) {
                    OrderStatus.ANTRI -> "Tidak ada pesanan yang antri."
                    OrderStatus.MENUNGGU_QRIS -> "Tidak ada QRIS yang menunggu."
                    OrderStatus.MENUNGGU_TUNAI -> "Tidak ada pesanan layar pelanggan yang menunggu bayar tunai."
                    OrderStatus.SELESAI -> "Belum ada pesanan selesai hari ini."
                    else -> "Kosong."
                },
                color = Palette.Muted, fontSize = 13.sp,
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.id }) { o -> QueueCard(o, readOnly, onOpen = { detail = o.id }, onAcceptCash = onAcceptCash) }
        }
        if (onOpenKasir != null) PrimaryButton("+ Pesanan baru (Kasir)", Modifier.fillMaxWidth(), fontSize = 16.sp, onClick = onOpenKasir)
        Spacer(Modifier.height(4.dp))
    }

    detail?.let { id ->
        val o = orders.firstOrNull { it.id == id }
        if (o != null) OrderDetailDialog(o, readOnly, onDismiss = { detail = null })
    }
}

private val timeFmt get() = SimpleDateFormat("HH:mm", Recap.ID)

@Composable
private fun QueueCard(o: Order, readOnly: Boolean, onOpen: () -> Unit, onAcceptCash: ((String) -> Unit)?) {
    val accent = when (o.status) {
        OrderStatus.ANTRI -> Palette.Amber
        OrderStatus.DIPROSES -> Palette.Flame
        OrderStatus.SIAP -> Palette.Leaf
        OrderStatus.MENUNGGU_QRIS, OrderStatus.MENUNGGU_TUNAI -> Palette.Sun
        else -> Palette.Muted
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.cardBrush)
            .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .width(72.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.35f), Color.Transparent)))
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    o.queue != null -> {
                        Text("NO.", color = Palette.Muted, fontSize = 10.sp)
                        Text(o.queue.toString(), color = Palette.Fg, fontSize = if (o.queue >= 100) 30.sp else 40.sp, fontWeight = FontWeight.Bold)
                    }
                    o.status == OrderStatus.MENUNGGU_TUNAI -> {
                        Text("TUNAI", color = Palette.Muted, fontSize = 10.sp)
                        Text(PosLogic.shortCode(o), color = Palette.Sun, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    else -> {
                        Text("QRIS", color = Palette.Muted, fontSize = 10.sp)
                        Text("?", color = Palette.Fg, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row {
                Text(
                    timeFmt.format(Date(o.paidAt ?: o.created)) + "  " + (if (o.dineIn) "Makan di sini" else "Bawa pulang"),
                    color = Palette.Gold, fontSize = 12.sp, modifier = Modifier.weight(1f),
                )
                Text(PosLogic.orderCode(o).takeLast(3), color = Palette.Muted, fontSize = 11.sp)
            }
            if (o.customer.isNotBlank()) Text(o.customer, color = Palette.Fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            o.lines.forEach { l ->
                Text("${l.qty} x ${l.name}", color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (l.note.isNotBlank()) Text("   * ${l.note}", color = Palette.Amber, fontSize = 12.sp)
            }
            if (o.note.isNotBlank()) Text("Catatan: ${o.note}", color = Palette.Amber, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            when {
                readOnly -> Text(
                    "${o.status.label} · ${formatRupiah(o.total)}",
                    color = if (o.status.isAwaitingPayment) Palette.Sun else Palette.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
                o.status == OrderStatus.MENUNGGU_TUNAI -> {
                    Text("${PosLogic.shortCode(o)} · bayar ${formatRupiah(o.total)} di kasir", color = Palette.Sun, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    var confirm by remember { mutableStateOf(false) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onAcceptCash != null) {
                            PrimaryButton("Terima tunai", Modifier.weight(1f), fontSize = 13.sp) { onAcceptCash(o.id) }
                        }
                        SecondaryButton(if (confirm) "Yakin? Ketuk lagi" else "Batalkan", Modifier.weight(1f)) {
                            if (confirm) Pos.cancelPending(o.id) else confirm = true
                        }
                    }
                }
                o.status == OrderStatus.MENUNGGU_QRIS -> {
                    Text("Menunggu ${formatRupiah(o.total)}", color = Palette.Sun, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    var confirm by remember { mutableStateOf(false) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(if (confirm) "Yakin? Ketuk lagi" else "Tandai lunas", Modifier.weight(1f), fontSize = 13.sp) {
                            if (confirm) Pos.markQrisPaid(o.id) else confirm = true
                        }
                        SecondaryButton("Batalkan", Modifier.weight(1f)) { Pos.cancelQris(o.id, restoreCart = false) }
                    }
                }
                else -> o.status.next?.let { next ->
                    PrimaryButton(
                        when (next) {
                            OrderStatus.DIPROSES -> "Proses  ›"
                            OrderStatus.SIAP -> "Siap  ›"
                            else -> "Sudah diambil  ✓"
                        },
                        Modifier.fillMaxWidth(), fontSize = 15.sp,
                    ) { Pos.setStatus(o.id, next) }
                }
            }
        }
    }
}

@Composable
private fun OrderDetailDialog(o: Order, readOnly: Boolean, onDismiss: () -> Unit) {
    var tab by remember { mutableStateOf(PosPrinter.Kind.KITCHEN) }
    val gate = rememberBluetoothGate()
    PosDialog("Order ${PosLogic.orderCode(o)} · ${o.status.label}", onDismiss) {
        if (o.status.isPaid) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PosChip("Struk dapur", tab == PosPrinter.Kind.KITCHEN, Modifier.weight(1f)) { tab = PosPrinter.Kind.KITCHEN }
                PosChip("Struk bayar", tab == PosPrinter.Kind.CUSTOMER, Modifier.weight(1f)) { tab = PosPrinter.Kind.CUSTOMER }
            }
        }
        ReceiptPreview(PosPrinter.lines(o, if (o.status.isPaid) tab else PosPrinter.Kind.CUSTOMER), PosPrefs.paperWidth)
        if (!readOnly) PrintStatusLine()
        if (o.status.isPaid && !readOnly) {
            PrimaryButton("Cetak ulang", Modifier.fillMaxWidth()) { gate { PosPrinter.print(o, tab) } }
            if (o.status == OrderStatus.SIAP && o.queue != null) {
                SecondaryButton("Panggil lagi (suara)", Modifier.fillMaxWidth()) { Pos.announceReady(o.queue) }
            }
            // Undo a mistaken tap.
            val prev = OrderStatus.entries.firstOrNull { it.next == o.status }
            if (prev != null) {
                SecondaryButton("Kembalikan ke ${prev.label}", Modifier.fillMaxWidth()) { Pos.setStatus(o.id, prev, announce = false); onDismiss() }
            }
        }
        SecondaryButton("Tutup", Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}
