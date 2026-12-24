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
// Swipe to answer
// ---------------------------------------------------------------------------------------------

/**
 * A pixel handset on a track: drag it up to answer, down to decline. It leaves a spark trail,
 * tints green/red as it travels, and hops when idle to hint that it moves. Tapping the labels
 * also works.
 */
@Composable
fun SwipeToAnswer(onAnswer: () -> Unit, onDecline: () -> Unit) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val track = 230.dp
    val reach = with(density) { (track / 2 - 44.dp).toPx() }
    val offset = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    val trail = remember { mutableStateListOf<Float>() }
    val hint = rememberInfiniteTransition(label = "hint")
    val hop by hint.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "hop")
    val idleY = if (!dragging && hop < 0.12f) -with(density) { 10.dp.toPx() } else 0f
    val t = (offset.value / reach).coerceIn(-1f, 1f)
    val face = when {
        t < 0 -> lerp(p.surface2, p.good, -t)
        else -> lerp(p.surface2, p.bad, t)
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("▲ ANSWER", style = px(10, p.good), modifier = Modifier.clickable(onClick = onAnswer).padding(8.dp))
        Box(
            Modifier
                .width(110.dp)
                .height(track)
                .drawWithContent {
                    val px = ART_PX.toPx()
                    // Dashed pixel track down the middle.
                    var y = 0f
                    while (y < size.height) {
                        drawRect(p.surface2, Offset(size.width / 2 - px, y), Size(2 * px, 2 * px))
                        y += 5 * px
                    }
                    // Spark trail behind the handset.
                    trail.forEachIndexed { i, ty ->
                        val a = (i + 1f) / trail.size
                        val c = if (ty < 0) p.good else p.bad
                        val s = px * (1 + (i % 2))
                        drawRect(c.copy(alpha = a * 0.7f), Offset(size.width / 2 - s / 2 + ((i % 3) - 1) * px * 3, size.height / 2 + ty), Size(s, s))
                    }
                    drawContent()
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = {
                            dragging = false
                            val v = offset.value
                            when {
                                v < -reach * 0.8f -> onAnswer()
                                v > reach * 0.8f -> onDecline()
                            }
                            scope.launch {
                                offset.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
                                trail.clear()
                            }
                        },
                        onDragCancel = { dragging = false; scope.launch { offset.animateTo(0f); trail.clear() } },
                    ) { change, dy ->
                        change.consume()
                        scope.launch { offset.snapTo((offset.value + dy).coerceIn(-reach, reach)) }
                        trail.add(offset.value)
                        if (trail.size > 14) trail.removeAt(0)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .offset { IntOffset(0, (offset.value + idleY).roundToInt()) }
                    .size(84.dp),
            ) {
                PixelButton(face, Modifier.fillMaxSize(), onClick = {}) {
                    Icon(Icons.Filled.Call, null, tint = onColor(face), modifier = Modifier.size(38.dp).rotate(135f * t.coerceAtLeast(0f)))
                }
            }
        }
        Text("▼ DECLINE", style = px(10, p.bad), modifier = Modifier.clickable(onClick = onDecline).padding(8.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// READY… GO!  and the end-of-call card
// ---------------------------------------------------------------------------------------------

/** Full-screen "READY…" → "GO!" flash, played once when [trigger] flips to true. */
@Composable
fun BoxScope.ReadyGo(trigger: Boolean) {
    val p = LocalPalette.current
    var phase by remember { mutableIntStateOf(0) } // 0 hidden, 1 ready, 2 go
    val scale = remember { Animatable(1f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        if (!trigger) return@LaunchedEffect
        phase = 1; fade.snapTo(1f)
        delay(550)
        phase = 2; scale.snapTo(2.2f)
        scale.animateTo(1f, spring(dampingRatio = 0.4f))
        delay(250)
        fade.animateTo(0f, tween(350))
        phase = 0
    }
    if (phase == 0) return
    Text(
        if (phase == 1) "READY…" else "GO!",
        style = px(if (phase == 1) 18 else 30, if (phase == 1) p.text else p.good, glow = if (phase == 2) p.good else null),
        modifier = Modifier.align(Alignment.Center).scale(scale.value).alpha(fade.value),
    )
}

/**
 * Shown when a call ends: the caller's sprite waves goodbye over a "CALL OVER" card with the call
 * length and the XP it earned, counting up.
 */
@Composable
fun CallOverCard(name: String, photoUri: String?, enemy: Boolean, seconds: Long, incoming: Boolean, reason: String? = null) {
    val p = LocalPalette.current
    val xp = when {
        seconds <= 0 -> 0
        incoming -> 5 + (seconds / 60).toInt() * 2
        else -> 10 + (seconds / 60).toInt() * 2
    }
    val counted = remember { Animatable(0f) }
    LaunchedEffect(xp) { delay(300); counted.animateTo(xp.toFloat(), tween(900)) }
    val t = rememberInfiniteTransition(label = "wave")
    val wave by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(260), RepeatMode.Reverse), label = "w")
    val pop = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.5f)) }
    Card(Modifier.scale(pop.value)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
            Box(Modifier.rotate(if (wave > 0) 8f else -8f)) { PixelAvatar(name, photoUri, 96.dp, enemy) }
            Text("👋 BYE!", style = px(10, p.dim), modifier = Modifier.padding(top = 8.dp))
            Text(if (seconds > 0) "CALL OVER" else "NO ANSWER", style = px(18, p.text, glow = p.accent), modifier = Modifier.padding(top = 6.dp))
            if (seconds > 0) Text(android.text.format.DateUtils.formatElapsedTime(seconds), style = px(12, p.dim), modifier = Modifier.padding(top = 4.dp))
            // Why it failed, in Android's words: "Busy", "Number not in service", "No signal"…
            reason?.let { Text("⚠ $it", style = px(11, p.bad), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp)) }
            if (xp > 0) Text("+${counted.value.roundToInt()} XP", style = px(16, p.good, glow = p.good), modifier = Modifier.padding(top = 8.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Boss-fight warning for spam calls
// ---------------------------------------------------------------------------------------------

/** Red siren light sweeping across the screen, with flashing red edges. */
@Composable
fun SirenOverlay() {
    val p = LocalPalette.current
    val t = rememberInfiniteTransition(label = "siren")
    val sweep by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "s")
    Canvas(Modifier.fillMaxSize()) {
        val cell = ART_PX.toPx().toInt().coerceAtLeast(1)
        val w = size.width
        // A dithered red beam that travels left → right, then a second one right → left.
        val beamW = w * 0.35f
        val x1 = -beamW + (w + beamW) * sweep
        val x2 = w - (w + beamW) * sweep
        drawRect(ditherBrush(p.bad.copy(alpha = 0.55f), 4, cell), Offset(x1, 0f), Size(beamW, size.height))
        drawRect(ditherBrush(p.bad.copy(alpha = 0.35f), 2, cell), Offset(x2, 0f), Size(beamW, size.height))
        // Edges pulse twice per sweep.
        val edge = if ((sweep * 4).toInt() % 2 == 0) p.bad.copy(alpha = 0.7f) else Color.Transparent
        val e = ART_PX.toPx() * 3
        drawRect(edge, Offset.Zero, Size(w, e)); drawRect(edge, Offset(0f, size.height - e), Size(w, e))
        drawRect(edge, Offset.Zero, Size(e, size.height)); drawRect(edge, Offset(w - e, 0f), Size(e, size.height))
    }
}

/** Nervous jitter, in art pixels: for the invader while a spam call rings. */
@Composable
fun Modifier.shake(active: Boolean): Modifier {
    if (!active) return this
    val t = rememberInfiniteTransition(label = "shake")
    val f by t.animateFloat(0f, 4f, infiniteRepeatable(tween(240, easing = LinearEasing)), label = "f")
    val dx = when (f.toInt()) { 0 -> -1; 1 -> 1; 2 -> 0; else -> 1 }
    return this.offset(x = ART_PX * dx)
}

// ---------------------------------------------------------------------------------------------
// Hold for Me sprite
// ---------------------------------------------------------------------------------------------

/** A creature tapping its foot to the hold music; it jumps with a "!" when a person picks up. */
@Composable
fun HoldSprite(humanFound: Boolean, size: Dp = 56.dp) {
    val p = LocalPalette.current
    val t = rememberInfiniteTransition(label = "hold")
    val beat by t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (humanFound) 420 else 600, easing = LinearEasing)), label = "b")
    val up = beat < 0.5f
    val note by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "n")
    Box(Modifier.size(size + 28.dp, size + 24.dp), contentAlignment = Alignment.BottomCenter) {
        // Jumping when a human is found, a small tap-bob otherwise.
        val y = if (humanFound) (if (up) -18 else 0) else (if (up) -3 else 0)
        Box(Modifier.offset(y = y.dp)) { PixelAvatar("hold-for-me", null, size) }
        if (humanFound) {
            Text("!", style = px(16, p.accent, glow = p.accent), modifier = Modifier.align(Alignment.TopEnd).offset(y = (y - 4).dp))
        } else {
            Text("♪", style = px(10, p.accent), modifier = Modifier.align(Alignment.TopEnd).offset(x = (-4 * note).dp, y = (-14 * note).dp).alpha(1f - note))
        }
    }
}

/** Two-frame bob in art pixels. */
@Composable
fun idleBob(active: Boolean, periodMs: Int = 900): Float {
    if (!active) return 0f
    val t = rememberInfiniteTransition(label = "bob")
    val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Reverse), label = "v")
    return if (v > 0.5f) -2f else 0f
}
