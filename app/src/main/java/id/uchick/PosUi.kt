package id.uchick

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

@Composable
fun PosField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    number: Boolean = false,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(if (number) it.filter(Char::isDigit).take(10) else it) },
        singleLine = singleLine,
        label = { Text(label, color = Palette.Muted, fontSize = 12.sp) },
        textStyle = TextStyle(color = Palette.Fg, fontSize = 15.sp),
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Palette.Gold, unfocusedBorderColor = Palette.Line, cursorColor = Palette.Gold,
        ),
        modifier = modifier,
    )
}

@Composable
fun PosChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .then(if (selected) Modifier.background(Palette.redBrush) else Modifier.background(Palette.cardBrush))
            .border(1.dp, if (selected) Color(0x73FFE57F) else Palette.Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) Color.White else Palette.Fg, fontSize = 13.sp)
    }
}

/** Small square +/- style button. */
@Composable
fun MiniButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .width(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) Palette.Fg else Palette.Muted, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}

/** "Hari ini: 12 order, Tunai Rp.., QRIS Rp.." for the POS and queue screens. */
@Composable
fun PosTodaySummary() {
    val orders by OrderStore.orders.collectAsState()
    val s = remember(orders) { PosLogic.today(orders) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        SummaryCell("Order hari ini", s.count.toString())
        SummaryCell("Tunai", formatRupiah(s.tunai))
        SummaryCell("QRIS", formatRupiah(s.qris))
    }
}

@Composable
private fun SummaryCell(label: String, value: String) {
    Column {
        Text(label, color = Palette.Muted, fontSize = 10.sp)
        Text(value, color = Palette.Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}

/** Dark dialog card in the app's palette. */
@Composable
fun PosDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Line, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = Palette.Gold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

/** On-screen monospace preview of a receipt, looking like the paper (white, black text). */
@Composable
fun ReceiptPreview(lines: List<RLine>, width: Int) {
    val base = if (width > Receipt.WIDTH_58) 9 else 12
    Box(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFFFDFBF5))
                .padding(horizontal = 10.dp, vertical = 12.dp)
                .width(IntrinsicSize.Max),
        ) {
            // A full-width ruler line keeps the column exactly one paper line wide.
            Text(" ".repeat(width), fontFamily = FontFamily.Monospace, fontSize = base.sp, lineHeight = 2.sp)
            for (l in lines) {
                val wide = l.size == RSize.DOUBLE
                val tall = l.size != RSize.NORMAL
                Text(
                    l.text,
                    color = Color(0xFF111111),
                    fontFamily = FontFamily.Monospace,
                    fontSize = (if (wide) base * 2 else base).sp,
                    lineHeight = (if (tall) base * 2.4 else base * 1.3).sp,
                    fontWeight = if (l.bold) FontWeight.Bold else FontWeight.Normal,
                    textAlign = when (l.align) {
                        RAlign.LEFT -> TextAlign.Start
                        RAlign.CENTER -> TextAlign.Center
                        RAlign.RIGHT -> TextAlign.End
                    },
                    softWrap = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Last print result (or "printer not set"), coloured by success. */
@Composable
fun PrintStatusLine() {
    val status by PosPrinter.status.collectAsState()
    val s = status ?: return
    Text(
        s.message,
        color = if (s.ok) Palette.Leaf else Palette.Amber,
        fontSize = 13.sp, lineHeight = 18.sp,
    )
}

/**
 * Returns a runner that calls an action once Bluetooth may be used: on Android 12+ it asks for
 * BLUETOOTH_CONNECT first. [onResult] gets the answer to the permission dialog.
 */
@Composable
fun rememberBluetoothGate(onResult: (Boolean) -> Unit = {}): (() -> Unit) -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pending = remember { arrayOfNulls<() -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onResult(granted)
        if (granted) pending[0]?.invoke()
        pending[0] = null
    }
    return { action ->
        if (Build.VERSION.SDK_INT < 31 || BtPrinter.hasPermission(ctx)) action()
        else {
            pending[0] = action
            launcher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }
}
