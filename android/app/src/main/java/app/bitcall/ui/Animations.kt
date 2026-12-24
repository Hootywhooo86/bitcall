package app.bitcall.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.random.Random

// ---------------------------------------------------------------------------------------------
// Keypad number: dropping digits + backspace shatter
// ---------------------------------------------------------------------------------------------

/** The typed number; each digit drops into place like a falling block. */
@Composable
fun DroppingDigits(text: String, sizeSp: Int, color: Color, shatter: ShatterState) {
    Row(
        Modifier.drawWithContent { drawContent(); drawShatter(shatter, color) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        text.forEachIndexed { i, ch ->
            androidx.compose.runtime.key(i, ch) {
                val drop = remember { Animatable(-22f) }
                LaunchedEffect(Unit) { drop.animateTo(0f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium)) }
                // Read in the layout phase, so typing never recomposes the keypad.
                Text(ch.toString(), style = px(sizeSp, color), modifier = Modifier.offset { IntOffset(0, drop.value.dp.roundToPx()) })
            }
        }
    }
}

/** Pixel shards that fly off the end of the number and fall when a digit is deleted. */
class ShatterState {
    val progress = Animatable(1f)
    var seed = 0
    suspend fun fire() {
        seed++
        progress.snapTo(0f)
        progress.animateTo(1f, tween(650, easing = LinearEasing))
    }
}

fun DrawScope.drawShatter(state: ShatterState, color: Color) {
    val t = state.progress.value
    if (t >= 1f) return
    val p = ART_PX.toPx()
    val r = Random(state.seed)
    val x0 = size.width + p * 4
    val y0 = size.height / 2
    repeat(12) { i ->
        val vx = (r.nextFloat() * 2f - 0.3f) * p * 22
        val vy = -(r.nextFloat() * p * 26 + p * 6)
        val g = p * 90
        val x = x0 + vx * t
        val y = y0 + vy * t + g * t * t // gravity pulls the bits down
        val s = if (i % 4 == 0) 2 * p else p
        drawRect((if (i % 3 == 0) Color.White else color).copy(alpha = 1f - t), Offset(x, y), Size(s, s))
    }
}

// ---------------------------------------------------------------------------------------------
// Screen changes, refresh coin, stars, achievements, badges
// ---------------------------------------------------------------------------------------------

/** Dithered dissolve over new content whenever [key] changes (tab switches). */
@Composable
fun PixelDissolve(key: Any, color: Color) {
    val level = remember { Animatable(0f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(key) {
        if (first) { first = false; return@LaunchedEffect }
        level.snapTo(16f)
        level.animateTo(0f, tween(320, easing = LinearEasing))
    }
    val l = level.value.roundToInt()
    if (l <= 0) return
    Canvas(Modifier.fillMaxSize()) {
        drawRect(ditherBrush(color, l, ART_PX.toPx().toInt().coerceAtLeast(2)), Offset.Zero, size)
    }
}

/** A spinning pixel coin, used as the pull-to-refresh indicator. */
@Composable
fun PixelCoin(spinning: Boolean, pull: Float, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "coin")
    val angle by t.animateFloat(0f, 6.283f, infiniteRepeatable(tween(700, easing = LinearEasing)), label = "a")
    val turn = if (spinning) angle else pull * 6.283f
    val gold = Color(0xFFFFC83D)
    Canvas(modifier.size(34.dp)) {
        val n = 12
        val cell = size.width / n
        val squash = abs(cos(turn)).coerceAtLeast(0.15f) // 3D spin: the coin narrows edge-on
        for (y in 0 until n) for (x in 0 until n) {
            val dx = (x - 5.5f) / 6f
            val dy = (y - 5.5f) / 6f
            val d = dx * dx + dy * dy
            if (d > 1f) continue
            val c = when {
                d > 0.72f -> darken(gold, 0.55f)                       // rim
                x in 5..6 && y in 3..8 -> darken(gold, 0.7f)           // embossed bar
                dx + dy < -0.6f -> lighten(gold, 0.5f)                 // shine
                else -> gold
            }
            val cx = size.width / 2 + (x * cell - size.width / 2 + cell / 2) * squash
            drawRect(c, Offset(cx - cell * squash / 2, y * cell), Size(cell * squash + 0.5f, cell + 0.5f))
        }
    }
}

/** A star that bursts into sparkles when switched on. */
@Composable
fun StarToggle(starred: Boolean, sizeSp: Int, onToggle: () -> Unit) {
    val scope = rememberCoroutineScope()
    val spark = remember { SparkState() }
    Box(
        Modifier
            .drawWithContent { drawContent(); drawSparks(spark, Color(0xFFFFD147)) }
            .clickable { if (!starred) scope.launch { spark.fire() }; onToggle() }
            .padding(8.dp),
    ) {
        PixelIcon(if (starred) "star" else "star_outline", size = if (sizeSp >= 20) 64.dp else 32.dp, label = if (starred) "Remove from favourites" else "Add to favourites")
    }
}

/** A trophy that drops in from the top with a chime, one at a time. Tap to dismiss. */
@Composable
fun BoxScope.AchievementToast(queue: List<String>, heading: String = "TROPHY UNLOCKED", onShown: (String) -> Unit) {
    val p = LocalPalette.current
    val current = queue.firstOrNull() ?: return
    val y = remember(current) { Animatable(-160f) }
    LaunchedEffect(current) {
        if (app.bitcall.data.Settings.now.keySounds) app.bitcall.assist.ChipSound.powerUp()
        y.animateTo(0f, spring(dampingRatio = 0.55f))
        delay(2600)
        y.animateTo(-160f, tween(220))
        onShown(current)
    }
    Box(Modifier.align(Alignment.TopCenter).padding(top = 12.dp, start = 16.dp, end = 16.dp).offset { IntOffset(0, y.value.dp.roundToPx()) }) {
        Card(Modifier.fillMaxWidth().clickable { onShown(current) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PixelIcon("trophy", size = 64.dp)
                Column {
                    Text(heading, style = px(8, p.accent))
                    Text(current, style = px(12, p.text))
                }
            }
        }
    }
}

/** Red count tile. It hops now and then until it's been looked at. */
@Composable
fun WobbleBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val p = LocalPalette.current
    val step = rememberStep(8)
    Box(
        modifier.offset { val t = step.intValue % 24; IntOffset(0, if (t == 0 || t == 2) -ART_PX.roundToPx() * 2 else 0) }
            .drawWithContent { pixelBlock(darken(p.bad, 0.35f), 0f, 0f, size.width, size.height, ap().toFloat(), 1); val a = ap().toFloat(); drawRect(darken(p.bad, 0.85f), Offset(a, a), Size(size.width - 2 * a, size.height - 2 * a)); drawContent() }
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) { Text(if (count > 9) "9+" else "$count", style = px(8, Color.White).copy(shadow = null)) }
}

/** A sprite arriving on a new screen: grows in three whole steps, like a sprite swap. */
@Composable
fun ZoomIn(content: @Composable () -> Unit) {
    var s by remember { mutableStateOf(0.34f) }
    LaunchedEffect(Unit) { delay(50); s = 0.67f; delay(60); s = 1f }
    Box(Modifier.scale(s)) { content() }
}

/** Pull-to-refresh with a spinning pixel coin instead of the stock spinner. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CoinRefresh(onRefresh: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            onRefresh()
            scope.launch { delay(800); refreshing = false }
        },
        state = state,
        indicator = {
            val pull = state.distanceFraction.coerceIn(0f, 1.5f)
            if (refreshing || pull > 0f) {
                PixelCoin(
                    spinning = refreshing, pull = pull,
                    modifier = Modifier.align(Alignment.TopCenter).offset(y = (if (refreshing) 18f else pull * 40f - 20f).dp),
                )
            }
        },
    ) { content() }
}
