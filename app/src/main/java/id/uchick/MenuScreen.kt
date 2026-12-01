package id.uchick

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Menu management: categories and items (name, price, category, active), add/edit/delete/reorder. */
@Composable
fun MenuScreen(onClose: () -> Unit) {
    val menu by MenuStore.menu.collectAsState()
    val sync by Sync.state.collectAsState()
    var editing by remember { mutableStateOf<MenuItem?>(null) }
    var editingCategory by remember { mutableStateOf<String?>(null) }
    // Owner phone: editable only once the shop's menu came from the database (else it would
    // overwrite the cashier's menu with this phone's placeholder menu).
    val canEdit = remember(sync) { Sync.canEditMenu() }

    if (!canEdit) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TopBar(title = "Atur menu", action = "✕", onAction = onClose)
            Text(
                "Menu toko belum diterima dari database. Pastikan HP kasir sudah sinkron, lalu tekan \"Sinkron sekarang\".",
                color = Palette.Fg, fontSize = 14.sp, lineHeight = 20.sp,
            )
            SyncCard()
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { TopBar(title = "Atur menu", action = "✕", onAction = onClose) }
        if (sync.active) item { SyncCard() }
        item {
            Text(
                "Ketuk item untuk ubah nama/harga. Matikan sakelar untuk menyembunyikan item yang habis. ▲▼ untuk mengurutkan.",
                color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("+ Item", Modifier.weight(1f)) {
                    editing = MenuItem("", "", 0, menu.categories.firstOrNull() ?: "Menu")
                }
                SecondaryButton("+ Kategori", Modifier.weight(1f)) { editingCategory = "" }
            }
        }
        menu.categories.forEachIndexed { ci, cat ->
            item(key = "cat-$cat") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(cat.uppercase(), color = Palette.Gold, fontSize = 13.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    MiniButton("▲", enabled = ci > 0) { MenuStore.moveCategory(cat, -1) }
                    Spacer(Modifier.padding(2.dp))
                    MiniButton("▼", enabled = ci < menu.categories.size - 1) { MenuStore.moveCategory(cat, 1) }
                    Spacer(Modifier.padding(2.dp))
                    MiniButton("✎") { editingCategory = cat }
                }
            }
            val list = menu.itemsIn(cat)
            if (list.isEmpty()) item(key = "empty-$cat") { Text("Belum ada item.", color = Palette.Muted, fontSize = 12.sp) }
            items(list, key = { it.id }) { item ->
                val i = list.indexOf(item)
                ItemRow(
                    item,
                    canUp = i > 0, canDown = i < list.size - 1,
                    onEdit = { editing = item },
                    onMove = { MenuStore.moveItem(item.id, it) },
                )
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    editing?.let { ItemDialog(it, menu.categories, onDismiss = { editing = null }) }
    editingCategory?.let { CategoryDialog(it, hasItems = menu.items.any { i -> i.category == it }, onDismiss = { editingCategory = null }) }
}

@Composable
private fun ItemRow(item: MenuItem, canUp: Boolean, canDown: Boolean, onEdit: () -> Unit, onMove: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onEdit)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(item.shownIcon, fontSize = 24.sp)
        Column(Modifier.weight(1f)) {
            Text(
                item.name, color = if (item.active) Palette.Fg else Palette.Muted, fontSize = 14.sp,
                textDecoration = if (item.active) null else TextDecoration.LineThrough,
            )
            Text(
                (if (item.hasPrice) formatRupiah(item.price) else "Atur harga") + if (item.active) "" else "  (nonaktif)",
                color = if (item.hasPrice) Palette.Gold else Palette.Flame, fontSize = 12.sp,
            )
        }
        MiniButton("▲", enabled = canUp) { onMove(-1) }
        MiniButton("▼", enabled = canDown) { onMove(1) }
        Switch(
            checked = item.active,
            onCheckedChange = { MenuStore.setActive(item.id, it) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Palette.GoldLight, checkedTrackColor = Palette.Red,
                uncheckedThumbColor = Palette.Muted, uncheckedTrackColor = Color(0xFF3A2410), uncheckedBorderColor = Palette.Line,
            ),
        )
    }
}

@Composable
private fun ItemDialog(item: MenuItem, categories: List<String>, onDismiss: () -> Unit) {
    val isNew = item.id.isEmpty()
    var name by remember { mutableStateOf(item.name) }
    var price by remember { mutableStateOf(if (item.price > 0) item.price.toString() else "") }
    var category by remember { mutableStateOf(item.category) }
    var icon by remember { mutableStateOf(item.icon) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    PosDialog(if (isNew) "Item baru" else "Ubah item", onDismiss) {
        PosField(name, { name = it; error = null }, "Nama item")
        PosField(price, { price = it; error = null }, "Harga (Rp)", number = true)
        Text("Kategori", color = Palette.Muted, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (categories + listOfNotNull(category.takeIf { it !in categories })).forEach { c ->
                PosChip(c, category == c) { category = c }
            }
        }
        Text("Ikon di layar kasir", color = Palette.Muted, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconChoice("Auto " + MenuIcons.guess(name, category), icon.isBlank()) { icon = "" }
            (MenuIcons.CHOICES + listOfNotNull(icon.takeIf { it.isNotBlank() && it !in MenuIcons.CHOICES })).forEach { e ->
                IconChoice(e, icon == e) { icon = e }
            }
        }
        error?.let { Text(it, color = Palette.Flame, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Batal", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton("Simpan", Modifier.weight(1f)) {
                val p = price.toLongOrNull()
                when {
                    name.isBlank() -> error = "Nama belum diisi."
                    p == null || p <= 0 -> error = "Harga belum diisi."
                    else -> {
                        MenuStore.upsertItem(
                            item.copy(id = item.id.ifEmpty { MenuStore.newId() }, name = name.trim(), price = p, category = category, icon = icon),
                        )
                        onDismiss()
                    }
                }
            }
        }
        if (!isNew) {
            SecondaryButton(if (confirmDelete) "Yakin hapus? Ketuk lagi" else "Hapus item", Modifier.fillMaxWidth()) {
                if (confirmDelete) { MenuStore.deleteItem(item.id); onDismiss() } else confirmDelete = true
            }
        }
    }
}

@Composable
private fun IconChoice(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Palette.Olive else Color.Transparent)
            .border(if (selected) 2.dp else 1.dp, if (selected) Palette.Gold else Palette.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = if (text.length <= 2) 24.sp else 14.sp, color = Palette.Fg) }
}

@Composable
private fun CategoryDialog(name: String, hasItems: Boolean, onDismiss: () -> Unit) {
    val isNew = name.isEmpty()
    var text by remember { mutableStateOf(name) }
    PosDialog(if (isNew) "Kategori baru" else "Ubah kategori", onDismiss) {
        PosField(text, { text = it }, "Nama kategori")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Batal", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton("Simpan", Modifier.weight(1f)) {
                if (text.isNotBlank()) {
                    if (isNew) MenuStore.addCategory(text) else MenuStore.renameCategory(name, text)
                }
                onDismiss()
            }
        }
        if (!isNew) {
            if (hasItems) {
                Text("Kategori bisa dihapus setelah semua itemnya dipindah atau dihapus.", color = Palette.Muted, fontSize = 12.sp)
            } else {
                SecondaryButton("Hapus kategori", Modifier.fillMaxWidth()) { MenuStore.deleteCategory(name); onDismiss() }
            }
        }
    }
}
