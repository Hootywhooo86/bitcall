package app.bitcall.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The dark outline colour of the art; also the ink around text that floats on the sky. */
private val INK = Color(0xFF0B0A1A)

/** Bright LCD green, for timers over the scene. */
internal val LCD_GREEN = Color(0xFF6BF07E)

/** Text with a one-font-pixel dark outline, so it reads on any sky from noon to midnight. */
@Composable
internal fun SkyText(text: String, size: Int, color: Color = Color.White, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val style = px(size, color).copy(shadow = null, textAlign = TextAlign.Center)
    val edge = Stroke(width = fontPixels(size) * 2f)
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(text, style = style.copy(color = INK, drawStyle = edge), maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {})
        Text(text, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------------------------
// Answering: swipe track + two big buttons
// ---------------------------------------------------------------------------------------------

/**
 * A pixel handset on a track: swipe up to answer, down to decline (half way, or a quick flick).
 * Tapping it only makes it hop and say SWIPE UP, so a pocket can't answer a call by accident.
 */
@Composable
fun SwipeToAnswer(onAnswer: () -> Unit, onDecline: () -> Unit, track: Dp = 200.dp) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val answer by rememberUpdatedState(onAnswer)
    val decline by rememberUpdatedState(onDecline)
    val reach = with(density) { ((track - 72.dp) / 2).toPx() }
    val flick = with(density) { 700.dp.toPx() }
    // Written straight from the finger, read only while placing and drawing.
    var offset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var back by remember { mutableStateOf<Job?>(null) }
    val step = rememberStep(10)
    var hintAt by remember { mutableIntStateOf(-1000) }
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(hintAt) { if (hintAt >= 0) { hint = true; delay(1600); hint = false } }
    val hanging by remember(reach) { derivedStateOf { offset > reach * 0.4f } }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (hint) "SWIPE UP!" else "SWIPE TO ANSWER", style = px(10, if (hint) p.text else p.good), textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 148.dp).padding(4.dp))
        Box(
            Modifier
                .width(112.dp)
                .height(track)
                .drawBehind {
                    val a = ap().toFloat()
                    val cx = size.width / 2
                    val cy = size.height / 2
                    val t = step.intValue
                    // Chevrons marching away from the handset, up in green and down in red.
                    val n = (size.height / 2 / (7 * a)).toInt()
                    for (i in 2..n) {
                        val lit = (t / 2) % 6 == i % 6
                        fun chevron(y: Float, dir: Int, c: Color) {
                            for (k in 0..4) for (sx in intArrayOf(-1, 1)) drawRect(c, Offset(cx + sx * k * a - a / 2, y + dir * k * a), Size(a, 2 * a))
                        }
                        chevron(cy - i * 7 * a, 1, if (lit) p.good else darken(p.good, 0.42f))
                        chevron(cy + i * 7 * a, -1, if (lit) p.bad else darken(p.bad, 0.42f))
                    }
                    // Sparks from the middle to wherever the handset is now.
                    val o = offset
                    val c = if (o < 0) p.good else p.bad
                    var y = 0f
                    var i = 0
                    while (y < abs(o)) {
                        drawRect(if ((i + t) % 3 == 0) Color.White else c, Offset(cx + ((i * 5) % 7 - 3) * 2 * a, cy + if (o < 0) -y else y), Size(a * (1 + i % 2), a * (1 + i % 2)))
                        y += 5 * a; i++
                    }
                }
                .pointerInput(Unit) { detectTapGestures { hintAt = step.intValue } }
                .pointerInput(reach) {
                    val speed = VelocityTracker()
                    fun settle() {
                        dragging = false
                        back = scope.launch { animate(offset, 0f, animationSpec = tween(140, easing = LinearEasing)) { v, _ -> offset = v } }
                    }
                    detectVerticalDragGestures(
                        onDragStart = { back?.cancel(); speed.resetTracking(); dragging = true },
                        onDragEnd = {
                            val v = speed.calculateVelocity().y
                            val o = offset
                            when {
                                o < -reach * 0.5f || (v < -flick && o < -reach * 0.12f) -> answer()
                                o > reach * 0.5f || (v > flick && o > reach * 0.12f) -> decline()
                            }
                            settle()
                        },
                        onDragCancel = { settle() },
                    ) { change, dy ->
                        change.consume()
                        speed.addPosition(change.uptimeMillis, change.position)
                        offset = (offset + dy).coerceIn(-reach, reach)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .offset {
                        // Idle: a small hop every two seconds. Just tapped: two big ones.
                        val t = step.intValue
                        val since = t - hintAt
                        val hop = when {
                            dragging || offset != 0f -> 0
                            since in 0..9 -> intArrayOf(8, 14, 14, 8, 0, 8, 14, 14, 8, 0)[since]
                            else -> intArrayOf(2, 4, 2).getOrElse(t % 20) { 0 }
                        }
                        IntOffset(0, offset.roundToInt() - hop * ART_PX.roundToPx())
                    }
                    .size(72.dp)
                    .semantics { contentDescription = "Call handset. Swipe up to pick up, down to refuse." }
                    .drawBehind {
                        val f = offset / reach
                        val k = (abs(f) * 3).roundToInt() / 3f
                        pixelKey(rampOf(lerp(p.surface2, if (f < 0) p.good else p.bad, k)), pressed = false)
                    },
                contentAlignment = Alignment.Center,
            ) { PixelIcon(if (hanging) "hangup" else "phone", Modifier.padding(bottom = ART_PX * LIP), size = 48.dp) }
        }
        Text("SWIPE TO DECLINE", style = px(10, p.bad), textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 148.dp).padding(4.dp))
    }
}

/** Runs one answer/decline per call with one buzz, however many ways it's asked for. */
class AnswerGate(private val view: android.view.View) {
    private var last = 0L
    fun run(accept: Boolean, action: () -> Unit) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - last < 1500) return // still ringing after that? let them try again
        last = now
        view.performHapticFeedback(if (accept) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
        action()
    }
}

@Composable
fun rememberAnswerGate(call: Any): AnswerGate {
    val view = LocalView.current
    return remember(call) { AnswerGate(view) }
}

// ---------------------------------------------------------------------------------------------
// The signal between the two towers
// ---------------------------------------------------------------------------------------------

enum class Link { RINGING, DIALING, TALKING, HOLD, MUTED }

/**
 * The wire strung between the two towers of a [SceneBackdrop] with towers = 2, and the packets
 * hopping along it. Lay it over a backdrop of the same size. Everything happens in the draw step.
 */
@Composable
fun SignalLink(mode: Link, modifier: Modifier = Modifier, danger: Boolean = false) {
    val moving = mode != Link.HOLD && mode != Link.MUTED
    val step = rememberStep(8, running = moving)
    Canvas(modifier.fillMaxSize().graphicsLayer {}) {
        val a = ap()
        val w = (size.width.toInt() + a - 1) / a
        val h = size.height.toInt() / a
        if (h <= 60 || w < 60) return@Canvas // too small: the backdrop has no towers
        val top = size.height.toInt() - h * a
        fun r(x: Int, y: Int, ww: Int, hh: Int, c: Color) = drawRect(c, Offset((x * a).toFloat(), (top + y * a).toFloat()), Size((ww * a).toFloat(), (hh * a).toFloat()))
        val x1 = (w * .145f).toInt()
        val x2 = (w * .875f).toInt()
        val y0 = h - 10 - minOf(58, h - 40) - 7
        val sag = minOf(22, (x2 - x1) / 7)
        val span = x2 - x1
        fun wireY(x: Int): Int { val t = (x - x1) / span.toFloat(); return y0 + (4 * sag * t * (1 - t)).roundToInt() }
        val wire = when (mode) { Link.MUTED -> Color(0xFF1C1A3C); Link.HOLD -> Color(0xFF6A5FA6); else -> Color(0xFFB9B2DC) }
        var from = x1 + 1
        while (from < x2) { // runs of equal height, so the whole wire is a few dozen rectangles
            val y = wireY(from)
            var to = from
            while (to < x2 && wireY(to) == y) to++
            r(from, y + 1, to - from, 1, INK.copy(alpha = 0.45f)) // a shade under it, so it shows on a noon sky
            r(from, y, to - from, 1, wire)
            from = to
        }
        if (!moving) return@Canvas
        val t = step.intValue
        fun packet(x: Int, body: Color) {
            val y = wireY(x)
            r(x - 3, y - 2, 6, 4, INK); r(x - 2, y - 1, 4, 2, body); r(x - 2, y - 1, 2, 1, Color.White)
        }
        val out = Color(0xFF5CF07A)
        val inn = Color(0xFF56C8F5)
        val gap = span / 3
        when (mode) {
            Link.DIALING -> for (k in 0 until 3) packet(x1 + Math.floorMod(t * 4 + k * gap, span), out)
            Link.TALKING -> {
                for (k in 0 until 2) packet(x1 + Math.floorMod(t * 3 + k * span / 2, span), out)
                for (k in 0 until 2) packet(x2 - Math.floorMod(t * 3 + gap / 2 + k * span / 2, span), inn)
            }
            else -> { // ringing: signal arcs pulse out of both masts in three steps
                val c = if (danger) Color(0xFFFF7A66) else Color(0xFFFFD147)
                val on = (t / 2) % 4
                for (mast in intArrayOf(x1, x2)) for (ring in 1..minOf(on, 3)) {
                    val rad = 4 + ring * 4
                    for (deg in -40..40 step 5) for (side in intArrayOf(-1, 1)) {
                        val q = Math.toRadians(deg.toDouble())
                        r(mast + side * (cos(q) * rad).roundToInt(), y0 + (sin(q) * rad).roundToInt(), 1, 1, c)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// GO!  and the end-of-call card
// ---------------------------------------------------------------------------------------------

/** "GO!" for under half a second when the other side picks up. Never blocks a touch. */
@Composable
fun BoxScope.GoFlash(trigger: Boolean) {
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) { if (trigger) { on = true; delay(400); on = false } }
    if (on) SkyText("GO!", 40, LCD_GREEN, Modifier.align(Alignment.Center))
}

/** What the end card says about how a call finished. */
data class CallResult(val title: String, val reason: String? = null, val good: Boolean = false)

/**
 * The end-of-call screen: Bit waves, and [xp] coins hop if the call earned any (null = say nothing).
 * A tap anywhere closes it.
 */
@Composable
fun CallOverScreen(name: String, photoUri: String?, enemy: Boolean, result: CallResult, seconds: Long, xp: Int?, onClose: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close", onClick = onClose)) {
        SceneBackdrop(Modifier.fillMaxSize(), towers = 2)
        SignalLink(Link.HOLD)
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val short = maxHeight < 440.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Card(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
                    val who: @Composable () -> Unit = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                            PixelAvatar(name, photoUri, if (short) 72.dp else 104.dp, enemy, animate = false)
                            DressedBit(if (result.good) "wave" else "idle", size = 96.dp)
                        }
                    }
                    val words: @Composable () -> Unit = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(result.title, style = px(20, if (result.reason != null) p.bad else p.text), textAlign = TextAlign.Center)
                            Text(name, style = px(13, p.text), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                            if (seconds > 0) Text(android.text.format.DateUtils.formatElapsedTime(seconds), style = px(16, p.dim))
                            // Why it failed, in Android's words: "Line busy", "Number not in service"…
                            result.reason?.let { IconText("⚠ $it", px(11, p.text), iconSize = 32.dp) }
                            if (xp != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                HoppingCoins(); Text("+$xp XP", style = px(18, p.good))
                            }
                        }
                    }
                    if (short) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { who(); words() }
                    else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) { who(); words() }
                }
                SkyText("TAP TO CLOSE", 10, modifier = Modifier.padding(top = 14.dp))
            }
        }
    }
}

/** Three spinning coins that hop one after another. Draw-only. */
@Composable
fun HoppingCoins(modifier: Modifier = Modifier) {
    val step = rememberStep(10)
    Canvas(modifier.size(76.dp, 36.dp)) {
        val a = ap().toFloat()
        val t = step.intValue
        for (i in 0 until 3) {
            val f = Math.floorMod(t - i * 2, 12)
            val lift = intArrayOf(2, 5, 6, 5, 2).getOrElse(f) { 0 }
            val half = intArrayOf(4, 3, 1, 3)[(t + i) % 4]
            val cx = (6 + i * 12) * a
            val y = size.height - (9 + lift) * a
            pixelBlock(Color(0xFF7A3E12), cx - (half + 1) * a, y - a, (2 * half + 2) * a, 10 * a, a, 1)
            drawRect(Color(0xFFF0A322), Offset(cx - half * a, y), Size(2 * half * a, 8 * a))
            drawRect(Color(0xFFFFE27A), Offset(cx - half * a, y), Size(a, 8 * a))
            if (half > 2) drawRect(Color(0xFFB5651D), Offset(cx - a / 2, y + 2 * a), Size(a, 4 * a))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Spam warning, nerves and the Hold for Me sprite
// ---------------------------------------------------------------------------------------------

/** The sky turns red: a dithered wash that thickens and thins in steps. */
@Composable
fun SpamSky() {
    val p = LocalPalette.current
    val step = rememberStep(4)
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        val cell = ap()
        val beat = intArrayOf(5, 6, 7, 8, 7, 6)[step.intValue % 6]
        drawRect(darken(p.bad, 0.5f).copy(alpha = 0.45f))
        drawRect(ditherBrush(darken(p.bad, 0.8f), beat, cell), Offset.Zero, Size(size.width, size.height * 0.62f))
        drawRect(ditherBrush(darken(p.bad, 0.8f), beat - 4, cell), Offset(0f, size.height * 0.62f), Size(size.width, size.height * 0.38f))
        val e = 3f * cell
        val edge = if (step.intValue % 4 < 2) p.bad else darken(p.bad, 0.5f)
        drawRect(edge, Offset.Zero, Size(e, size.height)); drawRect(edge, Offset(size.width - e, 0f), Size(e, size.height))
    }
}

/** Nervous jitter of one art pixel. Layout-only, so nothing recomposes. */
@Composable
fun Modifier.shake(active: Boolean): Modifier {
    if (!active) return this
    val step = rememberStep(12)
    return offset { IntOffset(intArrayOf(-1, 1, 0, 1)[step.intValue % 4] * ART_PX.roundToPx(), 0) }
}

/** Bit waiting on hold: he naps to the hold music, and jumps up and waves when a person answers. */
@Composable
fun HoldSprite(humanFound: Boolean, size: Dp = 64.dp) {
    val step = rememberStep(6)
    Box(Modifier.size(size + 24.dp, size + 12.dp), contentAlignment = Alignment.BottomStart) {
        BitSprite(if (humanFound) "wave" else "sleep", Modifier.offset { IntOffset(0, if (humanFound && step.intValue % 2 == 0) -4 * ART_PX.roundToPx() else 0) }, size = size)
        PixelIcon(if (humanFound) "party" else "music", Modifier.align(Alignment.TopEnd).offset { IntOffset(0, if (step.intValue % 4 < 2) 2 * ART_PX.roundToPx() else 0) }, size = 32.dp)
    }
}

/** Three dots that fill up one by one, as drawn pixels. */
@Composable
fun WaitingDots(color: Color, modifier: Modifier = Modifier) {
    val step = rememberStep(3)
    Canvas(modifier.size(28.dp, 12.dp)) {
        val a = ap().toFloat()
        for (i in 0 until step.intValue % 4) {
            val x = i * 5 * a + a
            drawRect(INK, Offset(x - a, a), Size(4 * a, 4 * a)); drawRect(color, Offset(x, 2 * a), Size(2 * a, 2 * a))
        }
    }
}

/** On, on, on, off: a hard arcade blink that only touches the layer. */
@Composable
fun Modifier.blink(active: Boolean = true): Modifier {
    if (!active) return this
    val step = rememberStep(4)
    return graphicsLayer { alpha = if (step.intValue % 4 == 3) 0.25f else 1f }
}
