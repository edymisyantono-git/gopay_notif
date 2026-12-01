package id.uchick

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** One product shown in the welcome showcase: category, its emoji and the lowest price. */
data class Showcase(val name: String, val icon: String, val fromPrice: Long)

/** Products for the welcome carousel, in menu order; generic categories (Minuman) last. Pure. */
fun showcaseOf(menu: Menu): List<Showcase> {
    val priced = menu.items.filter { it.active && it.hasPrice }
    return menu.categories.mapNotNull { cat ->
        val items = priced.filter { it.category == cat }
        if (items.isEmpty()) null
        else Showcase(cat, MenuIcons.guess(cat, cat), items.minOf { it.price })
    }.sortedBy { if (MenuNames.isGeneric(it.name)) 1 else 0 }
}

private val FLOATERS = listOf("🌯", "🍗", "🍟", "🌶️", "🌿", "🍖", "💧", "🌯", "🍟", "🌶️", "🍗", "🍖", "🌿", "🌯")

/**
 * Animated customer welcome screen: drifting sunset gradient, food emoji floating up, a rotating
 * product showcase, a shimmering shop name, a breathing "tap to order" button and the 3 steps.
 * The whole screen is one big tap target.
 */
@Composable
fun ColumnScope.AnimatedWelcome(shopName: String, onStart: () -> Unit) {
    val menu by MenuStore.menu.collectAsState()
    val showcase = remember(menu) { showcaseOf(menu) }
    val time by produceState(0f) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { value = (it - start) / 1000f }
    }
    val loop = rememberInfiniteTransition(label = "welcome")
    val drift by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "drift")
    val shimmer by loop.animateFloat(-1f, 2f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "shimmer")
    val breathe by loop.animateFloat(1f, 1.07f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "breathe")
    val ring by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "ring")

    BoxWithConstraints(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onStart),
    ) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()

        // 1. Sunset gradient slowly sliding diagonally, darkened at the bottom for readability.
        Canvas(Modifier.fillMaxSize()) {
            val shift = drift * size.width
            drawRect(
                Brush.linearGradient(
                    listOf(Palette.DeepRed, Palette.Crimson, Palette.Flame, Palette.Amber, Palette.Crimson, Palette.DeepRed),
                    start = Offset(-size.width + shift, 0f),
                    end = Offset(shift + size.width, size.height),
                ),
            )
            drawRect(Brush.verticalGradient(listOf(Color(0x33000000), Color(0x22000000), Color(0xCC140906))))
        }

        // 2. Food emoji floating upwards with a gentle sway and spin.
        val density = LocalDensity.current
        FLOATERS.forEachIndexed { i, emoji ->
            val speed = 0.045f + (i % 5) * 0.012f
            val p = ((time * speed + i * 0.137f) % 1f)
            val x = ((i * 0.071f + 0.03f) % 0.94f) * wPx + sin((time * 0.8f + i) * 1.3f) * with(density) { 14.dp.toPx() }
            val y = hPx * (1.08f - p * 1.25f)
            val fontSize = (22 + (i % 4) * 8).sp
            Text(
                emoji, fontSize = fontSize,
                modifier = Modifier
                    .offset { IntOffset(x.toInt(), y.toInt()) }
                    .graphicsLayer {
                        rotationZ = sin(time * 0.9f + i) * 18f
                        alpha = (0.18f + 0.22f * sin((p * PI).toFloat())).coerceIn(0f, 0.45f)
                    },
            )
        }

        // 3. Foreground content.
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Selamat datang di", color = Palette.Fg, fontSize = 22.sp, textAlign = TextAlign.Center)
                Text(
                    shopName, textAlign = TextAlign.Center,
                    style = TextStyle(
                        brush = Brush.linearGradient(
                            listOf(Palette.Amber, Palette.Sun, Color.White, Palette.Sun, Palette.Amber),
                            start = Offset(shimmer * 900f - 400f, 0f),
                            end = Offset(shimmer * 900f + 100f, 120f),
                        ),
                        fontSize = 44.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, lineHeight = 50.sp,
                    ),
                )
            }

            if (showcase.isNotEmpty()) ShowcaseCarousel(showcase)

            Box(contentAlignment = Alignment.Center) {
                // Glow ring expanding from the button.
                Box(
                    Modifier
                        .graphicsLayer {
                            scaleX = 1f + ring * 0.35f; scaleY = 1f + ring * 0.6f
                            alpha = (1f - ring) * 0.7f
                        }
                        .clip(RoundedCornerShape(50))
                        .border(3.dp, Palette.Sun, RoundedCornerShape(50))
                        .padding(horizontal = 40.dp, vertical = 24.dp),
                ) { Text("👆 Ketuk untuk pesan", color = Color.Transparent, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
                Box(
                    Modifier
                        .graphicsLayer { scaleX = breathe; scaleY = breathe }
                        .clip(RoundedCornerShape(50))
                        .background(Palette.redBrush)
                        .border(2.dp, Palette.GoldLight, RoundedCornerShape(50))
                        .padding(horizontal = 40.dp, vertical = 24.dp),
                ) { Text("👆 Ketuk untuk pesan", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
            }

            Steps()
        }
    }
}

@Composable
private fun ShowcaseCarousel(items: List<Showcase>) {
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(items) {
        while (true) {
            delay(2_800)
            index = (index + 1) % items.size
        }
    }
    val item = items[index % items.size]
    AnimatedContent(
        targetState = item,
        transitionSpec = {
            (slideInVertically(tween(450)) { it / 2 } + fadeIn(tween(450))) togetherWith
                (slideOutVertically(tween(350)) { -it / 2 } + fadeOut(tween(350)))
        },
        label = "showcase",
    ) { s ->
        val pop = remember(s) { Animatable(0.6f) }
        LaunchedEffect(s) { pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)) }
        val wobble = rememberInfiniteTransition(label = "wobble")
        val tilt by wobble.animateFloat(-6f, 6f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "tilt")
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .size(150.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.radialGradient(listOf(Color(0x55FFD43B), Color(0x00FFD43B)))),
                contentAlignment = Alignment.Center,
            ) {
                Text(s.icon, fontSize = 92.sp, modifier = Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = tilt })
            }
            Text(s.name, color = Palette.Fg, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(
                "mulai " + formatRupiah(s.fromPrice),
                style = TextStyle(brush = Palette.goldBrush, fontSize = 24.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

@Composable
private fun Steps() {
    val steps = listOf("1" to "Pilih menu", "2" to "Bayar QRIS / tunai", "3" to "Ambil pesanan")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        steps.forEachIndexed { i, (n, label) ->
            val a = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                delay(250L + i * 350L)
                a.animateTo(1f, tween(500))
            }
            Row(
                Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 40f }
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x66140906))
                    .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.size(26.dp).clip(RoundedCornerShape(50)).background(Palette.goldBrush),
                    contentAlignment = Alignment.Center,
                ) { Text(n, color = Palette.DeepRed, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                Text(label, color = Palette.Fg, fontSize = 13.sp, lineHeight = 16.sp)
            }
        }
    }
    Spacer(Modifier.height(2.dp))
}
