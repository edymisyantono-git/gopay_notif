package id.uchick

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date

/** Requests from other screens to the Kasir (e.g. "Terima tunai" tapped in Antrian). */
object KasirRequests {
    /** Order id waiting for cash that the Kasir should open in its cash screen. */
    var acceptCash by mutableStateOf<String?>(null)
}

/**
 * Kasir: take an order (menu grid + cart), pay (Tunai / QRIS), then see the receipts.
 * Stages: cart -> pay -> result (by order id). The cart itself lives in [Cart].
 * Also takes the cash for customer-screen orders ("Menunggu bayar tunai").
 */
@Composable
fun KasirScreen(
    onOpenReport: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenMenu: () -> Unit,
    onEnterKiosk: () -> Unit,
) {
    var paying by rememberSaveable { mutableStateOf(false) }
    var orderId by rememberSaveable { mutableStateOf<String?>(null) }
    val acceptId = KasirRequests.acceptCash
    BackHandler(enabled = paying || orderId != null || acceptId != null) {
        when {
            acceptId != null -> KasirRequests.acceptCash = null
            orderId != null -> orderId = null
            else -> paying = false
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val id = orderId
        when {
            acceptId != null -> AcceptCashView(
                acceptId,
                onBack = { KasirRequests.acceptCash = null },
                onPaid = { KasirRequests.acceptCash = null; orderId = it.id; paying = false },
            )
            id != null -> OrderResult(id, onNewOrder = { orderId = null; paying = false }, onOpenQueue = onOpenQueue)
            paying -> PayView(onBack = { paying = false }, onCreated = { orderId = it.id; paying = false })
            else -> CartView(onOpenReport, onOpenQueue, onOpenSetup, onOpenMenu, onEnterKiosk, onPay = { paying = true })
        }
    }
}

/** Big top-bar button of the cashier home (min. 56 dp). */
@Composable
private fun KasirBarButton(text: String, modifier: Modifier = Modifier, highlight: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (highlight) Modifier.background(Palette.redBrush) else Modifier.background(Palette.cardBrush))
            .border(1.dp, if (highlight) Color(0x73FFE57F) else Palette.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (highlight) Color.White else Palette.Fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Large category chip (52 dp high) for the menu grid. */
@Composable
fun BigChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .heightIn(min = 52.dp)
            .clip(shape)
            .then(if (selected) Modifier.background(Palette.redBrush) else Modifier.background(Palette.cardBrush))
            .border(1.5.dp, if (selected) Palette.GoldLight else Palette.Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) Color.White else Palette.Fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * The whole active menu on one scrolling page: a big header per category, then its items as
 * tiles, 3 per row on phones (4-5 on tablets). The chips on top jump to a category.
 * Shared by the Kasir and the customer screen ([forCustomer]: items without a price are shown
 * but cannot be ordered).
 */
@Composable
fun MenuGrid(menu: Menu, qtyOf: (String) -> Int, onAdd: (MenuItem) -> Unit, forCustomer: Boolean, modifier: Modifier = Modifier) {
    val sections = remember(menu) { menu.sections() }
    val state = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    // Index of each category header in the grid (header + its items per section).
    val headerIndex = remember(sections) {
        var i = 0
        sections.map { (c, items) -> (c to i).also { i += 1 + items.size } }
    }
    val current by remember(headerIndex) {
        derivedStateOf { headerIndex.lastOrNull { it.second <= state.firstVisibleItemIndex }?.first }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sections.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                headerIndex.forEach { (c, index) ->
                    BigChip(MenuIcons.category(c) + " " + c, current == c) { scope.launch { state.animateScrollToItem(index) } }
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = when {
                maxWidth < 600.dp -> 3
                maxWidth < 900.dp -> 4
                else -> 5
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = state,
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { (category, items) ->
                    item(key = "h:$category", span = { GridItemSpan(maxLineSpan) }) { CategoryHeader(category) }
                    items(items, key = { it.id }) { item ->
                        MenuTile(item, qtyOf(item.id), orderable = !forCustomer || item.hasPrice, forCustomer = forCustomer) { onAdd(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryHeader(category: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(MenuIcons.category(category), fontSize = 26.sp)
        Text(
            category,
            style = TextStyle(brush = Palette.goldBrush, fontSize = 24.sp, fontWeight = FontWeight.Bold),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ColumnScope.CartView(
    onOpenReport: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenMenu: () -> Unit,
    onEnterKiosk: () -> Unit,
    onPay: () -> Unit,
) {
    val menu by MenuStore.menu.collectAsState()
    val orders by OrderStore.orders.collectAsState()
    val listener by PaymentListenerService.connected.collectAsState()
    var noteFor by remember { mutableStateOf<Int?>(null) }
    var showCash by remember { mutableStateOf(false) }
    val waiting = remember(orders) {
        orders.count { it.status == OrderStatus.ANTRI || it.status == OrderStatus.DIPROSES || it.status == OrderStatus.SIAP }
    }
    val qris = remember(orders) { orders.count { it.status == OrderStatus.MENUNGGU_QRIS } }
    val cashWaiting = remember(orders) { orders.filter { it.status == OrderStatus.MENUNGGU_TUNAI }.sortedBy { it.created } }

    // Top bar: report (payments, totals, recap), queue (one tap, with counts), settings.
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KasirBarButton("📊 Laporan", Modifier.weight(1f), onClick = onOpenReport)
        KasirBarButton("Antrian $waiting" + if (qris > 0) " · QRIS $qris" else "", Modifier.weight(1.2f), highlight = waiting > 0 || qris > 0, onClick = onOpenQueue)
        KasirBarButton("⚙", Modifier.width(56.dp), onClick = onOpenSetup)
    }
    // Hand the phone to customers; customer orders waiting for their cash.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KasirBarButton("🙋 Mode pelanggan", Modifier.weight(1f), onClick = onEnterKiosk)
        KasirBarButton(
            "💵 Bayar tunai ${cashWaiting.size}", Modifier.weight(1f), highlight = cashWaiting.isNotEmpty(),
        ) { showCash = true }
    }
    OwnerModeBar()
    if (!listener) {
        Text(
            "⚠ Akses notifikasi belum aktif: pembayaran GoPay tidak terbaca. Buka ⚙.",
            color = Palette.Amber, fontSize = 13.sp, lineHeight = 17.sp,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ConnectionBadge()
        Box(Modifier.weight(1f)) { SyncStatusLine() }
    }
    if (menu.sections().isEmpty()) {
        Text("Belum ada menu aktif.", color = Palette.Muted, fontSize = 15.sp)
        SecondaryButton("Atur menu (owner)", Modifier.fillMaxWidth().heightIn(min = 56.dp), onClick = onOpenMenu)
    }
    MenuGrid(menu, Cart::qtyOf, { Cart.add(it) }, forCustomer = false, modifier = Modifier.weight(1f).fillMaxWidth())

    // Cart, total and Bayar: always visible at the bottom.
    val unpriced = Cart.unpriced
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.cardBrush)
            .border(1.dp, if (Cart.lines.isEmpty()) Palette.Line else Palette.Gold, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (Cart.lines.isNotEmpty()) {
            Column(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Cart.lines.forEachIndexed { i, l -> CartLineRow(l, onMinus = { Cart.change(i, -1) }, onPlus = { Cart.change(i, 1) }, onNote = { noteFor = i }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PosChip("Makan di sini", Cart.dineIn, Modifier.weight(1f).heightIn(min = 44.dp)) { Cart.dineIn = true }
                PosChip("Bawa pulang", !Cart.dineIn, Modifier.weight(1f).heightIn(min = 44.dp)) { Cart.dineIn = false }
            }
            if (unpriced.isNotEmpty()) UnpricedWarning(unpriced, forCustomer = false)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (Cart.lines.isEmpty()) "Ketuk menu untuk menambah" else "${Cart.count} item", color = Palette.Muted, fontSize = 13.sp)
                Text(
                    formatRupiah(Cart.total),
                    style = TextStyle(brush = Palette.goldBrush, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                )
            }
            if (Cart.lines.isNotEmpty()) {
                SecondaryButton("Kosongkan", Modifier.heightIn(min = 56.dp)) { Cart.clear() }
                Spacer(Modifier.padding(4.dp))
            }
            ActionButton("Bayar  ›", Cart.lines.isNotEmpty() && unpriced.isEmpty(), Modifier.heightIn(min = 56.dp).width(130.dp), onClick = onPay)
        }
    }
    Spacer(Modifier.height(2.dp))

    val editing = noteFor
    val line = editing?.let { Cart.lines.getOrNull(it) }
    if (editing != null && line != null) {
        NoteDialog(line, onDismiss = { noteFor = null }) { Cart.setNote(editing, it); noteFor = null }
    }
    if (showCash) {
        PendingCashDialog(
            cashWaiting,
            onAccept = { showCash = false; KasirRequests.acceptCash = it },
            onDismiss = { showCash = false },
        )
    }
}

/** "Hot Lava belum ada harga": checkout is blocked until the owner sets the price. */
@Composable
fun UnpricedWarning(lines: List<OrderLine>, forCustomer: Boolean) {
    Text(
        if (forCustomer) "Maaf, ${lines.joinToString { it.name }} belum bisa dipesan (harga belum diatur). Hapus dari pesanan atau tanya kasir."
        else "Belum ada harga: ${lines.joinToString { it.name }}. Owner atur harga dulu di Atur menu, atau hapus dari keranjang.",
        color = Palette.Flame, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
    )
}

/** Note for one cart line: free text plus a few quick choices. */
@Composable
fun NoteDialog(line: OrderLine, quick: List<String> = emptyList(), onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember(line.itemId) { mutableStateOf(line.note) }
    PosDialog("Catatan: ${line.name}", onDismiss = onDismiss) {
        if (quick.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                quick.forEach { q -> PosChip(q, text == q) { text = q } }
            }
        }
        PosField(text, { text = it }, "mis. tanpa saus, pedas level 2", singleLine = false)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Batal", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton("Simpan", Modifier.weight(1f)) { onSave(text) }
        }
    }
}

/**
 * Menu tile (3 per row on phones): emoji, name, price; tap = +1, quantity badge in the corner.
 * Price 0 shows "Atur harga" (cashier) or "Belum tersedia" (customer, not tappable).
 */
@Composable
fun MenuTile(item: MenuItem, qty: Int, orderable: Boolean = true, forCustomer: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (forCustomer) 124.dp else 112.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(if (qty > 0) Modifier.background(Palette.redBrush) else Modifier.background(Palette.cardBrush))
            .border(if (qty > 0) 2.dp else 1.dp, if (qty > 0) Palette.GoldLight else Palette.Line, RoundedCornerShape(14.dp))
            .clickable(enabled = orderable, onClick = onClick)
            .padding(8.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(item.shownIcon, fontSize = 26.sp, lineHeight = 30.sp)
            Text(
                item.name, color = if (orderable) Palette.Fg else Palette.Muted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp, modifier = Modifier.weight(1f),
            )
            Text(
                when {
                    item.hasPrice -> Receipt.number(item.price)
                    forCustomer -> "Belum tersedia"
                    else -> "Atur harga"
                },
                color = when {
                    !item.hasPrice -> Palette.Flame
                    qty > 0 -> Palette.GoldLight
                    else -> Palette.Gold
                },
                fontSize = if (item.hasPrice) 16.sp else 13.sp, fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1,
            )
        }
        if (qty > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .heightIn(min = 30.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Palette.Sun)
                    .border(2.dp, Palette.Black, RoundedCornerShape(50))
                    .padding(horizontal = 9.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) { Text("$qty", color = Palette.Black, fontSize = 18.sp, fontWeight = FontWeight.Black) }
        }
    }
}

@Composable
fun CartLineRow(l: OrderLine, onMinus: () -> Unit, onPlus: () -> Unit, onNote: () -> Unit, big: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f).clickable(onClick = onNote)) {
            Text(l.name, color = Palette.Fg, fontSize = if (big) 16.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (l.note.isBlank()) "+ catatan" else "* ${l.note}",
                color = if (l.note.isBlank()) Palette.Muted else Palette.Amber, fontSize = if (big) 13.sp else 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        CartStepButton("−", onMinus)
        Text("${l.qty}", color = Palette.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        CartStepButton("+", onPlus)
        Text(
            if (l.price > 0) Receipt.number(l.total) else "-", color = Palette.Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun CartStepButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Palette.Fg, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
}

/** Button that looks muted and ignores taps when disabled. */
@Composable
fun ActionButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (enabled) PrimaryButton(text, modifier, fontSize = 16.sp, onClick = onClick)
    else Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Palette.Muted, fontSize = 16.sp) }
}

/** Cash received: quick amounts, field, change, confirm. Shared by new orders and "Terima tunai". */
@Composable
private fun CashEntry(total: Long, onConfirm: (Long) -> Unit) {
    var cashText by rememberSaveable { mutableStateOf("") }
    val received = cashText.toLongOrNull()
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PosLogic.cashSuggestions(total).forEach { v ->
            PosChip(if (v == total) "Uang pas" else Receipt.number(v), received == v) { cashText = v.toString() }
        }
    }
    PosField(cashText, { cashText = it }, "Uang diterima (Rp)", number = true)
    val ok = PosLogic.canConfirmCash(total, received)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Kembalian", color = Palette.Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(
            if (received == null) "-" else if (ok) formatRupiah(received - total) else "Kurang ${formatRupiah(total - received)}",
            color = if (received != null && !ok) Palette.Flame else Palette.Gold,
            fontSize = 22.sp, fontWeight = FontWeight.Bold,
        )
    }
    ActionButton("Konfirmasi Tunai", ok, Modifier.fillMaxWidth()) {
        if (received != null) onConfirm(received)
    }
}

@Composable
private fun OrderLinesBox(lines: List<OrderLine>, total: Long) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Palette.Line, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        lines.forEach { l ->
            Row {
                Text("${l.qty} x ${l.name}", color = Palette.Fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(Receipt.number(l.total), color = Palette.Muted, fontSize = 13.sp)
            }
            if (l.note.isNotBlank()) Text("   * ${l.note}", color = Palette.Amber, fontSize = 12.sp)
        }
        Spacer(Modifier.height(4.dp))
        Label("Total")
        Text(
            formatRupiah(total),
            style = TextStyle(brush = Palette.goldBrush, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun PayView(onBack: () -> Unit, onCreated: (Order) -> Unit) {
    var method by rememberSaveable { mutableStateOf(PayMethod.TUNAI) }
    val total = Cart.total
    val listener by PaymentListenerService.connected.collectAsState()

    if (Cart.lines.isEmpty() || Cart.unpriced.isNotEmpty()) {
        // Nothing to pay (e.g. the cart was emptied elsewhere) or a price is missing.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TopBar(title = "Pembayaran", action = "✕", onAction = onBack)
        OrderLinesBox(Cart.lines, total)
        PosField(Cart.customer, { Cart.customer = it }, "Nama pelanggan (opsional)")
        PosField(Cart.note, { Cart.note = it }, "Catatan pesanan (opsional)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PosChip("Makan di sini", Cart.dineIn) { Cart.dineIn = true }
            PosChip("Bawa pulang", !Cart.dineIn) { Cart.dineIn = false }
        }

        SectionLabel("Metode bayar")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PosChip("Tunai", method == PayMethod.TUNAI, Modifier.weight(1f)) { method = PayMethod.TUNAI }
            PosChip("QRIS GoPay", method == PayMethod.QRIS, Modifier.weight(1f)) { method = PayMethod.QRIS }
        }

        if (method == PayMethod.TUNAI) {
            CashEntry(total) { received -> onCreated(Pos.payCash(received)) }
        } else {
            Text(
                "Layar berikutnya menampilkan QR dengan nominal ${formatRupiah(total)} sudah terisi; pelanggan cukup scan. " +
                    "Pesanan otomatis LUNAS saat notifikasi GoPay dengan nominal yang sama masuk (paling lama 30 menit).",
                color = Palette.Fg, fontSize = 13.sp, lineHeight = 19.sp,
            )
            if (!listener) {
                Text(
                    "Akses notifikasi belum aktif: pembayaran tidak bisa dicocokkan otomatis. Pakai \"Tandai lunas\" setelah cek GoPay Merchant.",
                    color = Palette.Amber, fontSize = 12.sp, lineHeight = 17.sp,
                )
            }
            ActionButton("Buat pesanan QRIS", true, Modifier.fillMaxWidth()) { onCreated(Pos.startQris()) }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** "Terima tunai" for a customer-screen order: cash, change, then paid with queue number. */
@Composable
private fun AcceptCashView(id: String, onBack: () -> Unit, onPaid: (Order) -> Unit) {
    val orders by OrderStore.orders.collectAsState()
    val o = orders.firstOrNull { it.id == id }
    if (o == null || o.status != OrderStatus.MENUNGGU_TUNAI) {
        // Already paid or cancelled (e.g. from Antrian): nothing to take.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TopBar(title = "Terima tunai ${PosLogic.shortCode(o)}", action = "✕", onAction = onBack)
        Text(
            "Pesanan dari layar pelanggan · " + (if (o.dineIn) "Makan di sini" else "Bawa pulang"),
            color = Palette.Muted, fontSize = 13.sp,
        )
        OrderLinesBox(o.lines, o.total)
        CashEntry(o.total) { received -> Pos.acceptPendingCash(o.id, received)?.let(onPaid) }
        Spacer(Modifier.height(12.dp))
    }
}

/** Customer-screen orders waiting for cash: take the money or cancel. */
@Composable
fun PendingCashDialog(orders: List<Order>, onAccept: (String) -> Unit, onDismiss: () -> Unit) {
    val timeFmt = remember { SimpleDateFormat("HH:mm", Recap.ID) }
    PosDialog("Menunggu bayar tunai (${orders.size})", onDismiss) {
        if (orders.isEmpty()) {
            Text(
                "Tidak ada. Pesanan \"Tunai di kasir\" dari layar pelanggan muncul di sini; pelanggan menyebutkan nomor pesanan (mis. P-07).",
                color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp,
            )
        }
        orders.forEach { o -> PendingCashCard(o, timeFmt.format(Date(o.created)), onAccept = { onAccept(o.id) }) }
        SecondaryButton("Tutup", Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}

@Composable
fun PendingCashCard(o: Order, time: String, onAccept: () -> Unit) {
    var confirmCancel by remember(o.id) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Sun.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(PosLogic.shortCode(o), color = Palette.Sun, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("$time · " + (if (o.dineIn) "Makan di sini" else "Bawa pulang"), color = Palette.Muted, fontSize = 12.sp)
        }
        o.lines.forEach { l ->
            Text("${l.qty} x ${l.name}", color = Palette.Fg, fontSize = 14.sp)
            if (l.note.isNotBlank()) Text("   * ${l.note}", color = Palette.Amber, fontSize = 12.sp)
        }
        Text(formatRupiah(o.total), color = Palette.Gold, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Terima tunai", Modifier.weight(1f), fontSize = 15.sp, onClick = onAccept)
            SecondaryButton(if (confirmCancel) "Yakin? Ketuk lagi" else "Batalkan", Modifier.weight(1f)) {
                if (confirmCancel) Pos.cancelPending(o.id) else confirmCancel = true
            }
        }
    }
}

@Composable
private fun OrderResult(id: String, onNewOrder: () -> Unit, onOpenQueue: () -> Unit) {
    val orders by OrderStore.orders.collectAsState()
    val o = orders.firstOrNull { it.id == id }
    if (o == null) {
        LaunchedEffect(Unit) { onNewOrder() }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TopBar(title = "Order ${PosLogic.orderCode(o)}", action = "✕", onAction = onNewOrder)
        when {
            o.status == OrderStatus.MENUNGGU_QRIS -> QrisWaiting(o, onLeave = onNewOrder)
            o.status == OrderStatus.MENUNGGU_TUNAI -> {
                Text("Menunggu bayar tunai (${PosLogic.shortCode(o)}).", color = Palette.Fg, fontSize = 16.sp)
                PrimaryButton("Terima tunai", Modifier.fillMaxWidth()) { KasirRequests.acceptCash = o.id }
                SecondaryButton("Pesanan baru", Modifier.fillMaxWidth(), onClick = onNewOrder)
            }
            o.status == OrderStatus.BATAL -> {
                Text("Pesanan dibatalkan.", color = Palette.Fg, fontSize = 16.sp)
                PrimaryButton("Pesanan baru", Modifier.fillMaxWidth(), onClick = onNewOrder)
            }
            else -> PaidView(o, onNewOrder, onOpenQueue)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QrisWaiting(o: Order, onLeave: () -> Unit) {
    var confirmPaid by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.redBrush).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("MENUNGGU PEMBAYARAN QRIS", color = Palette.GoldLight, fontSize = 12.sp, letterSpacing = 1.sp)
        Text(formatRupiah(o.total), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold)
        QrisQrCard(o.total, qrSize = 280.dp)
        Text(
            "Pelanggan scan QR ini dengan aplikasi bank/e-wallet apa saja; nominal sudah terisi.",
            color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center,
        )
    }
    Text(
        "Otomatis LUNAS saat notifikasi GoPay ${formatRupiah(o.total)} masuk. Kalau pembayaran sudah terlihat di GoPay Merchant tapi belum lunas di sini, tekan \"Tandai lunas\".",
        color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton("Tandai lunas", Modifier.weight(1f)) { confirmPaid = true }
        SecondaryButton("Batalkan", Modifier.weight(1f)) { Pos.cancelQris(o.id, restoreCart = true); onLeave() }
    }
    SecondaryButton("Tunggu di Antrian, buat pesanan lain", Modifier.fillMaxWidth(), onClick = onLeave)
    if (confirmPaid) {
        PosDialog("Tandai lunas?", onDismiss = { confirmPaid = false }) {
            Text(
                "Pastikan pembayaran ${formatRupiah(o.total)} sudah masuk di GoPay Merchant.",
                color = Palette.Fg, fontSize = 14.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Batal", Modifier.weight(1f)) { confirmPaid = false }
                PrimaryButton("Ya, lunas", Modifier.weight(1f)) { Pos.markQrisPaid(o.id); confirmPaid = false }
            }
        }
    }
}

@Composable
private fun PaidView(o: Order, onNewOrder: () -> Unit, onOpenQueue: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(PosPrinter.Kind.CUSTOMER) }
    val busy by PosPrinter.busy.collectAsState()
    val gate = rememberBluetoothGate()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.redBrush).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("LUNAS · ${o.method.label}", color = Palette.GoldLight, fontSize = 12.sp, letterSpacing = 1.sp)
            Text(formatRupiah(o.total), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            o.change?.let { Text("Kembalian ${formatRupiah(it)}", color = Palette.Sun, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("ANTRIAN", color = Palette.GoldLight, fontSize = 11.sp)
            Text("${o.queue ?: "-"}", color = Color.White, fontSize = 48.sp, fontWeight = FontWeight.Bold)
        }
    }
    PrintStatusLine()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PosChip("Struk pembayaran", tab == PosPrinter.Kind.CUSTOMER, Modifier.weight(1f)) { tab = PosPrinter.Kind.CUSTOMER }
        PosChip("Struk dapur", tab == PosPrinter.Kind.KITCHEN, Modifier.weight(1f)) { tab = PosPrinter.Kind.KITCHEN }
    }
    ReceiptPreview(PosPrinter.lines(o, tab), PosPrefs.paperWidth)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(if (busy) "Mencetak..." else "Cetak ulang struk ini", Modifier.weight(1f)) {
            if (!busy) gate { PosPrinter.print(o, tab) }
        }
        SecondaryButton("Cetak keduanya", Modifier.weight(1f)) {
            if (!busy) gate { PosPrinter.print(o, PosPrinter.Kind.CUSTOMER, PosPrinter.Kind.KITCHEN) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton("Antrian  ›", Modifier.weight(1f), onClick = onOpenQueue)
        PrimaryButton("Pesanan baru", Modifier.weight(1f), fontSize = 16.sp, onClick = onNewOrder)
    }
}
