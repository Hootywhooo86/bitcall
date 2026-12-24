package app.bitcall.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bitcall.game.GameStore
import app.bitcall.game.SHOP
import app.bitcall.game.trophy
import kotlinx.coroutines.delay
import kotlin.random.Random

private const val PARTY_STEPS = 23 // of 80 ms: about 1.8 s

/**
 * Shows waiting level-ups and trophies, one at a time: a panel drops in with confetti, leaves on a
 * tap or by itself. Several trophies at once share one panel. Only the panel takes touches, so it
 * never gets between you and a call. Put it last in a full-screen Box, not on the in-call screen.
 */
@Composable
fun BoxScope.GameCelebration() {
    val save by GameStore.state.collectAsStateWithLifecycle()
    val done = remember { HashSet<String>() } // shown here already, while the store catches up
    var now by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(save.pending, now) {
        done.retainAll(save.pending.toSet())
        if (now.isNotEmpty()) return@LaunchedEffect
        val waiting = save.pending.filter { it !in done }
        val known = waiting.filter { it.startsWith("level:") || trophy(it.removePrefix("ach:")) != null }
        (waiting - known.toSet()).forEach(GameStore::markShown)
        now = known.firstOrNull { it.startsWith("level:") }?.let(::listOf) ?: known
    }
    val current = now
    if (current.isEmpty()) return
    fun finish() { if (now === current) { done += current; GameStore.markShown(current); now = emptyList() } }

    val view = LocalView.current
    val step = remember(current) { mutableIntStateOf(0) }
    LaunchedEffect(current) {
        GameStore.sfx("levelUp")
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        repeat(PARTY_STEPS) { delay(80); step.intValue = it + 1 }
        finish()
    }
    Party(current, { step.intValue }, ::finish)
}

@Composable
internal fun BoxScope.Party(ids: List<String>, step: () -> Int, onSkip: () -> Unit) {
    val p = LocalPalette.current
    val seed = ids.hashCode()
    Canvas(Modifier.matchParentSize().graphicsLayer {}) {
        val t = step()
        val a = ap().toFloat()
        val r = Random(seed)
        val colors = p.keys
        repeat(70) { i ->
            val x0 = r.nextFloat() * size.width
            val speed = 5 + r.nextInt(7)
            val start = r.nextInt(-90, 0)
            val y = (start + t * speed) * a * 1.6f
            val sway = if ((t + i) / 3 % 2 == 0) 0f else 2 * a
            val c = colors[i % colors.size]
            // Paper turning over: wide, thin, wide.
            val flat = (t + i) % 4 < 2
            drawRect(c, Offset(Math.floor(((x0 + sway) / a).toDouble()).toFloat() * a, Math.floor((y / a).toDouble()).toFloat() * a), Size(if (flat) 4 * a else 2 * a, if (flat) 2 * a else 4 * a))
        }
    }
    Box(Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(12.dp)) {
        Column(
            Modifier.offset { val t = step(); androidx.compose.ui.unit.IntOffset(0, -(intArrayOf(220, 120, 40, 0, 12, 0).getOrElse(t) { 0 } * density).toInt()) }
                .widthIn(max = 440.dp).fillMaxWidth()
                .clickable(onClickLabel = "Close", onClick = onSkip)
                .drawBehind { pixelPanel(p.surface, Color(0xFFFFD147), darken(p.bg, 0.7f)) }
                .padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val gold = if (p.dark) Color(0xFFFFD147) else p.text
            val level = ids.first().substringAfter("level:", "").toIntOrNull()
            if (level != null) {
                Text("LEVEL $level!", style = px(26, gold, glow = if (p.dark) gold else null))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DressedBit("wave")
                    Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CoinTag(25)
                        SHOP.filter { it.level == level }.joinToString { it.name }.takeIf { it.isNotEmpty() }?.let { Text("New in the wardrobe: $it", style = px(10, p.text)) }
                    }
                }
            } else {
                val won = ids.mapNotNull { trophy(it.removePrefix("ach:")) }
                Text(if (won.size == 1) "TROPHY!" else "${won.size} NEW TROPHIES", style = px(20, gold, glow = if (p.dark) gold else null), textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { won.take(4).forEach { PixelIcon(it.icon, size = 64.dp) } }
                Text(if (won.size == 1) won[0].name else won.take(4).joinToString { it.name }, style = px(12, p.text), textAlign = TextAlign.Center)
                if (won.size == 1) Text(won[0].how, style = px(10, p.dim), textAlign = TextAlign.Center)
                CoinTag(won.sumOf { it.coins })
            }
        }
    }
}

/** "+25" with a coin. */
@Composable
internal fun CoinTag(coins: Int, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        RoomIcon("coin_0", size = 32.dp)
        Text("+$coins", style = px(11, LocalPalette.current.text))
    }
}
