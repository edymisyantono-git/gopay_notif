package id.uchick

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun Sync.State.color() = when {
    !active -> Palette.Muted
    error != null -> Palette.Amber
    lastOk != null -> Palette.Leaf
    else -> Palette.Muted
}

/** One small line "Sinkron: Tersinkron 14:05 · 2 menunggu dikirim"; hidden while sync is off. */
@Composable
fun SyncStatusLine(modifier: Modifier = Modifier) {
    val s by Sync.state.collectAsState()
    if (!s.active) return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(s.color()))
        Text("Sinkron: ${s.line}", color = Palette.Muted, fontSize = 12.sp, maxLines = 2)
    }
}

/** Sync status with the "Sinkron sekarang" button and the latest notice (e.g. menu changed elsewhere). */
@Composable
fun SyncCard(showWhenOff: Boolean = true) {
    val s by Sync.state.collectAsState()
    if (!s.active && !showWhenOff) return
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.cardBrush)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(s.color()))
            Column(Modifier.weight(1f)) {
                Text("Database toko", color = Palette.Fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (s.active) s.line else "Sinkron mati (isi server Pi dan kode pasangan di pengaturan).",
                    color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp,
                )
            }
            if (s.active) {
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.redBrush)
                        .clickable(enabled = !s.running) { Sync.request(0) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(if (s.running) "Sinkron..." else "Sinkron sekarang", color = Palette.Fg, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
            }
        }
        s.notice?.let { n ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n, color = Palette.Sun, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
                Text("OK", color = Palette.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { Sync.clearNotice() }.padding(10.dp))
            }
        }
    }
}
