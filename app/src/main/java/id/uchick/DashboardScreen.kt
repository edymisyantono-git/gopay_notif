package id.uchick

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Two-series colours validated with the dataviz palette checker against the dark card surface
 * (#1C0D07): lightness band, chroma, CVD ΔE 8.3 (deutan), normal-vision ΔE 15.5, contrast ≥ 3:1.
 * Every chart also shows text labels/legend, so identity never relies on colour alone.
 */
private val QrisColor = Color(0xFFC47E12)
private val TunaiColor = Color(0xFFD1301F)
private val GridColor = Color(0x22FFF4E0)

/** Owner dashboard: revenue, trend per day, busy hours, Tunai vs QRIS and best sellers. */
@Composable
fun DashboardScreen(onClose: () -> Unit, onOpenRecap: () -> Unit) {
    val payments by PaymentLog.items.collectAsState()
    val orders by OrderStore.orders.collectAsState()
    var period by rememberSaveable { mutableStateOf(Dashboard.Period.LAST_7) }
    val data = remember(payments, orders, period) {
        val (a, b) = Dashboard.range(period)
        Dashboard.compute(payments, orders, a, b)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        TopBar(title = "Dashboard", action = "✕", onAction = onClose)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Dashboard.Period.entries.forEach { p -> Chip(p.label, p == period) { period = p } }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(Recap.rangeLabel(RecapResult(data.start, data.endExclusive, 0, 0, emptyList())), color = Palette.Muted, fontSize = 13.sp)
            HeroCard(data)
            SplitCard(data)
            if (data.days.size > 1) DailyCard(data)
            HoursCard(data)
            ProductsCard(data)
            PrimaryButton("Rekap lengkap & bagikan  ›", Modifier.fillMaxWidth().heightIn(min = 56.dp), fontSize = 16.sp, onClick = onOpenRecap)
            Text(
                "Pendapatan = QRIS (semua notifikasi GoPay, termasuk pesanan QRIS di kasir) + Tunai (pesanan kasir tunai). " +
                    "Produk terlaris dihitung dari pesanan kasir/kios.",
                color = Palette.Muted, fontSize = 11.sp, lineHeight = 15.sp,
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .then(if (selected) Modifier.background(Palette.redBrush) else Modifier.background(Palette.cardBrush))
            .border(1.dp, if (selected) Palette.GoldLight else Palette.Line, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) { Text(label, color = Palette.Fg, fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) }
}

@Composable
private fun Card(title: String, right: String? = null, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            right?.let { Text(it, color = Palette.Muted, fontSize = 12.sp) }
        }
        content()
    }
}

@Composable
private fun HeroCard(d: DashboardData) = Card("Pendapatan") {
    Text(
        formatRupiah(d.total),
        style = TextStyle(brush = Palette.goldBrush, fontSize = 38.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("${d.transactions} transaksi", color = Palette.Fg, fontSize = 14.sp)
        d.changePercent?.let { pct ->
            val up = pct >= 0
            Text(
                (if (up) "▲ " else "▼ ") + "${kotlin.math.abs(pct)}% dari periode sebelumnya",
                color = Palette.Fg, fontSize = 14.sp,
            )
        }
    }
    d.busiestHour?.let { h ->
        Text("Jam paling ramai: %02d.00–%02d.00".format(h, (h + 1) % 24), color = Palette.Muted, fontSize = 13.sp)
    }
}

/** Tunai vs QRIS as one segmented bar with direct labels (legend + values in text). */
@Composable
private fun SplitCard(d: DashboardData) = Card("Cara bayar") {
    val total = d.total
    if (total == 0L) {
        Text("Belum ada pendapatan di periode ini.", color = Palette.Muted, fontSize = 13.sp)
        return@Card
    }
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
        val gap = 2.dp.toPx()
        val qw = size.width * d.qris / total
        val r = CornerRadius(4.dp.toPx())
        if (d.qris > 0) drawRoundRect(QrisColor, size = Size((qw - if (d.tunai > 0) gap / 2 else 0f).coerceAtLeast(0f), size.height), cornerRadius = r)
        if (d.tunai > 0) drawRoundRect(
            TunaiColor, topLeft = Offset(qw + if (d.qris > 0) gap / 2 else 0f, 0f),
            size = Size((size.width - qw - if (d.qris > 0) gap / 2 else 0f).coerceAtLeast(0f), size.height), cornerRadius = r,
        )
    }
    LegendRow(QrisColor, "QRIS", d.qris, total)
    LegendRow(TunaiColor, "Tunai", d.tunai, total)
}

@Composable
private fun LegendRow(color: Color, label: String, value: Long, total: Long) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(label, color = Palette.Fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(formatRupiah(value), color = Palette.Fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text("${Math.round(value * 100.0 / total)}%", color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.width(40.dp))
    }
}

/** Revenue per day as stacked bars (QRIS bottom, Tunai top); tap a bar for its numbers. */
@Composable
private fun DailyCard(d: DashboardData) {
    var selected by remember(d) { mutableStateOf<Int?>(d.days.indexOfLast { it.total > 0 }.takeIf { it >= 0 }) }
    val dayFmt = remember { SimpleDateFormat("EEE, d MMM", Recap.ID) }
    val shortFmt = remember { SimpleDateFormat("d/M", Recap.ID) }
    Card("Pendapatan per hari", "ketuk batang") {
        val sel = selected?.let { d.days.getOrNull(it) }
        Text(
            sel?.let { "${dayFmt.format(Date(it.dayStart))}: ${formatRupiah(it.total)}  (QRIS ${formatRupiah(it.qris)} · Tunai ${formatRupiah(it.tunai)})" }
                ?: "Ketuk batang untuk melihat angkanya.",
            color = Palette.Fg, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        val max = Dashboard.niceMax(d.days.maxOf { it.total })
        BarChart(
            count = d.days.size,
            max = max,
            selected = selected,
            onSelect = { selected = it },
            segments = { i -> listOf(QrisColor to d.days[i].qris, TunaiColor to d.days[i].tunai) },
        )
        AxisLabels(
            labels = d.days.map { shortFmt.format(Date(it.dayStart)) },
            every = when { d.days.size <= 8 -> 1; d.days.size <= 16 -> 2; else -> 5 },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LegendDot(QrisColor, "QRIS"); LegendDot(TunaiColor, "Tunai")
        }
    }
}

/** Revenue per hour of day, single series (title names it, no legend needed). */
@Composable
private fun HoursCard(d: DashboardData) {
    var selected by remember(d) { mutableStateOf(d.busiestHour) }
    Card("Jam ramai", "pendapatan per jam") {
        val sel = selected
        Text(
            if (sel != null) "%02d.00–%02d.00: %s".format(sel, (sel + 1) % 24, formatRupiah(d.hours[sel])) else "Belum ada data.",
            color = Palette.Fg, fontSize = 13.sp,
        )
        // Show the shop's usual hours compactly: 06.00–23.59 unless sales happened outside.
        val first = minOf(6, d.hours.indexOfFirst { it > 0 }.takeIf { it >= 0 } ?: 6)
        val last = maxOf(23, d.hours.indexOfLast { it > 0 })
        val hrs = (first..last).toList()
        BarChart(
            count = hrs.size,
            max = Dashboard.niceMax(hrs.maxOf { d.hours[it] }),
            selected = sel?.let { hrs.indexOf(it) }?.takeIf { it >= 0 },
            onSelect = { selected = hrs[it] },
            segments = { i -> listOf(QrisColor to d.hours[hrs[i]]) },
        )
        AxisLabels(labels = hrs.map { "%02d".format(it) }, every = 3)
    }
}

/** Best sellers as horizontal bars with the quantity written at the end of each bar. */
@Composable
private fun ProductsCard(d: DashboardData) = Card("Produk terlaris", "jumlah terjual") {
    if (d.products.isEmpty()) {
        Text("Belum ada pesanan kasir/kios di periode ini.", color = Palette.Muted, fontSize = 13.sp)
        return@Card
    }
    val maxQty = d.products.maxOf { it.qty }.coerceAtLeast(1)
    d.products.forEach { p ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(p.name, color = Palette.Fg, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatRupiah(p.revenue), color = Palette.Muted, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.weight(1f).height(14.dp)) {
                    val w = size.width * p.qty / maxQty
                    drawRoundRect(GridColor, size = size, cornerRadius = CornerRadius(4.dp.toPx()))
                    drawRoundRect(QrisColor, size = Size(w, size.height), cornerRadius = CornerRadius(4.dp.toPx()))
                }
                Text("${p.qty}", color = Palette.Fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(36.dp))
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(label, color = Palette.Muted, fontSize = 12.sp)
    }
}

/**
 * Vertical bars from a shared baseline, stacked segments with a 2 dp surface gap, 4 dp rounded
 * top, three recessive grid lines with short labels, and a tap target the full column width.
 */
@Composable
private fun BarChart(
    count: Int,
    max: Long,
    selected: Int?,
    onSelect: (Int) -> Unit,
    segments: (Int) -> List<Pair<Color, Long>>,
) {
    Row(Modifier.fillMaxWidth().height(150.dp)) {
        // Y labels (0, half, max).
        Column(Modifier.width(44.dp).fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Text(Dashboard.shortRupiah(max), color = Palette.Muted, fontSize = 10.sp)
            Text(Dashboard.shortRupiah(max / 2), color = Palette.Muted, fontSize = 10.sp)
            Text("0", color = Palette.Muted, fontSize = 10.sp)
        }
        Canvas(
            Modifier
                .weight(1f)
                .fillMaxSize()
                .pointerInput(count) {
                    detectTapGestures { pos -> onSelect((pos.x / (size.width / count.toFloat())).toInt().coerceIn(0, count - 1)) }
                },
        ) {
            val top = 6.dp.toPx()
            val h = size.height - top
            listOf(0f, 0.5f, 1f).forEach { f ->
                val y = top + h * (1f - f)
                drawLine(GridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            val slot = size.width / count
            val barW = (slot * 0.62f).coerceAtMost(28.dp.toPx())
            val gap = 2.dp.toPx()
            for (i in 0 until count) {
                val x = slot * i + (slot - barW) / 2
                if (i == selected) {
                    drawRoundRect(Color(0x26FFF4E0), Offset(slot * i + 1, 0f), Size(slot - 2, size.height), CornerRadius(4.dp.toPx()))
                }
                var y = top + h
                val segs = segments(i).filter { it.second > 0 }
                segs.forEachIndexed { k, (color, v) ->
                    // Each segment spans [y - segH, y]; segments above the first leave a 2 dp gap at their bottom.
                    val segH = h * v / max
                    val bottomGap = if (k > 0) gap else 0f
                    val drawH = (segH - bottomGap).coerceAtLeast(1f)
                    drawBar(color, x, y - segH, barW, drawH, roundTop = k == segs.lastIndex)
                    y -= segH
                }
            }
        }
    }
}

private fun DrawScope.drawBar(color: Color, x: Float, yTop: Float, w: Float, h: Float, roundTop: Boolean) {
    val r = if (roundTop) minOf(4.dp.toPx(), h / 2, w / 2) else 0f
    val rect = RoundRect(
        left = x, top = yTop, right = x + w, bottom = yTop + h,
        topLeftCornerRadius = CornerRadius(r), topRightCornerRadius = CornerRadius(r),
        bottomLeftCornerRadius = CornerRadius.Zero, bottomRightCornerRadius = CornerRadius.Zero,
    )
    drawPath(Path().apply { addRoundRect(rect) }, color)
}

@Composable
private fun AxisLabels(labels: List<String>, every: Int) {
    Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.width(44.dp))
        Row(Modifier.weight(1f)) {
            labels.forEachIndexed { i, l ->
                Text(
                    if (i % every == 0) l else "",
                    color = Palette.Muted, fontSize = 10.sp, maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
