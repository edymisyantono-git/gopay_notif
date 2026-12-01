package id.uchick

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** QR quiet zone, in modules (the standard asks for 4). */
private const val QUIET = 4

/**
 * Draws [matrix] black on white with a 4-module quiet zone. Modules are whole pixels (no
 * anti-aliased seams), centred in the square.
 */
@Composable
fun QrCodeView(matrix: BitMatrix, modifier: Modifier = Modifier) {
    Canvas(modifier.aspectRatio(1f).background(Color.White)) {
        val n = matrix.size + 2 * QUIET
        val cell = kotlin.math.floor(size.minDimension / n).coerceAtLeast(1f)
        val origin = Offset((size.width - cell * n) / 2f, (size.height - cell * n) / 2f)
        val px = Size(cell, cell)
        for (y in 0 until matrix.size) for (x in 0 until matrix.size) {
            if (matrix[x, y]) {
                drawRect(Color.Black, topLeft = Offset(origin.x + (x + QUIET) * cell, origin.y + (y + QUIET) * cell), size = px)
            }
        }
    }
}

/** Dynamic QRIS for [amount] from the shop's static QRIS, or the reason it cannot be made. */
fun dynamicQris(amount: Long, static: String = Prefs.qrisStatic): Result<BitMatrix> = runCatching {
    QrCode.encode(Qris.toDynamic(static, amount))
}

/**
 * Big dynamic QRIS for [amount] (white card). Without a valid static QRIS in the settings it
 * tells to use the shop's sticker instead.
 */
@Composable
fun QrisQrCard(amount: Long, qrSize: Dp = 300.dp, showHint: Boolean = true) {
    val static = remember { Prefs.qrisStatic }
    val qr = remember(amount, static) { dynamicQris(amount, static) }
    val matrix = qr.getOrNull()
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (matrix != null) {
            QrCodeView(matrix, Modifier.size(qrSize))
            if (showHint) {
                Text(
                    "QRIS · nominal sudah terisi", color = Color(0xFF333333), fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else {
            Text(
                "QR otomatis belum bisa dibuat (${qr.exceptionOrNull()?.message ?: "QRIS belum diatur"}). " +
                    "Scan stiker QRIS toko dan ketik nominalnya.",
                color = Color(0xFF8B0D0D), fontSize = 14.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(8.dp),
            )
        }
    }
}
