package app.bitcall.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * Bitcall's detailed pixel-art toolkit: one "art pixel" is about 2dp and always a whole number
 * of screen pixels (see [ap]). Surfaces are shaded with a five-tone ramp lit from the upper left;
 * dithering is for skies and transitions only, never behind text.
 */

val ART_PX = 2.dp

/** Rectangle with two-step pixel corners, like a hand-drawn sprite frame. */
fun pixelShape(step: Dp = ART_PX): Shape = PixelShape(step)

private class PixelShape(private val step: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val s = with(density) { Math.round(step.toPx()).coerceAtLeast(1).toFloat() }
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(2 * s, 0f); lineTo(w - 2 * s, 0f); lineTo(w - 2 * s, s); lineTo(w - s, s); lineTo(w - s, 2 * s); lineTo(w, 2 * s)
            lineTo(w, h - 2 * s); lineTo(w - s, h - 2 * s); lineTo(w - s, h - s); lineTo(w - 2 * s, h - s); lineTo(w - 2 * s, h)
            lineTo(2 * s, h); lineTo(2 * s, h - s); lineTo(s, h - s); lineTo(s, h - 2 * s); lineTo(0f, h - 2 * s)
            lineTo(0f, 2 * s); lineTo(s, 2 * s); lineTo(s, s); lineTo(2 * s, s); close()
        }
        return Outline.Generic(path)
    }
    override fun equals(other: Any?) = other is PixelShape && other.step == step
    override fun hashCode() = step.hashCode()
}

fun lighten(c: Color, f: Float = 0.35f) = lerp(c, Color.White, f)

// 4x4 Bayer matrix: the classic ordered-dither pattern.
private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

/** Normalised Bayer threshold (0..1) for cell (x, y). */
fun bayer(x: Int, y: Int): Float = (BAYER[(y and 3) * 4 + (x and 3)] + 0.5f) / 16f

private val patternCache = java.util.concurrent.ConcurrentHashMap<Triple<Int, Int, Int>, ShaderBrush>()
private val scanCache = java.util.concurrent.ConcurrentHashMap<Int, ShaderBrush>()

/** Every other art-pixel row slightly darker. */
fun scanlineBrush(cell: Int): ShaderBrush = scanCache.getOrPut(cell) {
    val b = android.graphics.Bitmap.createBitmap(1, cell * 2, android.graphics.Bitmap.Config.ARGB_8888)
    for (y in cell until cell * 2) b.setPixel(0, y, 0x1A000000)
    ShaderBrush(ImageShader(b.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/**
 * A tiling brush that covers [level] (0..16) of every 16 cells with [color], using the Bayer
 * pattern: one draw call paints a whole dithered band.
 */
fun ditherBrush(color: Color, level: Int, cellPx: Int): ShaderBrush {
    val key = Triple(color.toArgb(), level, cellPx)
    return patternCache.getOrPut(key) {
        val n = 4 * cellPx
        val b = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
        val argb = color.toArgb()
        for (y in 0 until n) for (x in 0 until n) {
            if (BAYER[(y / cellPx) * 4 + (x / cellPx)] < level) b.setPixel(x, y, argb)
        }
        ShaderBrush(ImageShader(b.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
    }
}

/** A filled block with two-step pixel corners, straight onto the art grid. */
fun DrawScope.pixelBlock(c: Color, x: Float, y: Float, w: Float, h: Float, a: Float, steps: Int = 2) {
    if (w <= 4 * a || h <= 4 * a) { drawRect(c, Offset(x, y), Size(w.coerceAtLeast(0f), h.coerceAtLeast(0f))); return }
    drawRect(c, Offset(x + steps * a, y), Size(w - 2 * steps * a, h))
    drawRect(c, Offset(x, y + steps * a), Size(w, h - 2 * steps * a))
    if (steps == 2) drawRect(c, Offset(x + a, y + a), Size(w - 2 * a, h - 2 * a))
}

/** Height of a button's lip in art pixels. */
const val LIP = 3

/** An arcade key: outline, lip, face, lit top-left edge and a glint. Pressed, the face drops onto the lip. */
fun DrawScope.pixelKey(ramp: Ramp, pressed: Boolean) {
    val a = ap().toFloat()
    val w = size.width
    val h = size.height
    val lip = LIP * a
    val y = if (pressed) 2 * a else 0f
    pixelBlock(ramp.outline, 0f, y, w, h - y, a)
    pixelBlock(ramp.shadow, a, y + a, w - 2 * a, h - y - 2 * a, a, 1)
    val fh = h - lip - 2 * a
    pixelBlock(ramp.mid, a, y + a, w - 2 * a, minOf(fh, h - y - 2 * a), a, 1)
    if (!pressed) {
        drawRect(ramp.light, Offset(2 * a, a), Size(w - 4 * a, a))
        drawRect(ramp.light, Offset(a, 2 * a), Size(a, fh - 2 * a))
        drawRect(ramp.glint, Offset(2 * a, 2 * a), Size(2 * a, a))
        drawRect(ramp.glint, Offset(2 * a, 3 * a), Size(a, a))
    } else drawRect(ramp.shadow, Offset(2 * a, y + a), Size(w - 4 * a, a))
}

/** A window frame: dark outer line, light inner line, flat fill (so text on it stays crisp). */
fun DrawScope.pixelPanel(fill: Color, line: Color, outer: Color, inset: Boolean = false) {
    val a = ap().toFloat()
    val w = size.width
    val h = size.height
    pixelBlock(outer, 0f, 0f, w, h, a, 1)
    pixelBlock(line, a, a, w - 2 * a, h - 2 * a, a, 1)
    drawRect(fill, Offset(2 * a, 2 * a), Size(w - 4 * a, h - 4 * a))
    val edge = if (inset) outer else lerp(fill, line, 0.45f)
    drawRect(edge, Offset(3 * a, if (inset) 2 * a else h - 3 * a), Size(w - 6 * a, a))
}

/** A soft light band that sweeps across, like a shiny cartridge label. */
@Composable
fun Modifier.shimmer(): Modifier {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-0.6f, 1.6f, infiniteRepeatable(tween(2400, delayMillis = 900, easing = LinearEasing)), label = "x")
    return drawWithContent {
        drawContent()
        val p = ART_PX.toPx()
        clipRect {
            val cx = size.width * x
            // A stepped diagonal band drawn as stacked art-pixel rows.
            var y = 0f
            while (y < size.height) {
                val off = (size.height - y) * 0.5f
                drawRect(Color.White.copy(alpha = 0.22f), Offset(cx + off, y), Size(p * 4, p))
                drawRect(Color.White.copy(alpha = 0.12f), Offset(cx + off + p * 5, y), Size(p * 2, p))
                y += p
            }
        }
    }
}

/** Pixel sparks that burst out of a key when it's pressed. Call [fire] on each press. */
class SparkState {
    val progress = Animatable(1f)
    var seed = 0
    suspend fun fire() {
        seed++
        progress.snapTo(0f)
        progress.animateTo(1f, tween(420, easing = LinearEasing))
    }
}

fun DrawScope.drawSparks(state: SparkState, color: Color) {
    val t = state.progress.value
    if (t >= 1f) return
    val p = ART_PX.toPx()
    val rnd = Random(state.seed)
    val cx = size.width / 2
    val cy = size.height / 2
    repeat(10) { i ->
        val a = (i / 10f) * 2 * PI.toFloat() + rnd.nextFloat() * 0.5f
        val dist = (size.minDimension * 0.35f + rnd.nextFloat() * size.minDimension * 0.4f) * t
        val s = if (i % 3 == 0) 2 * p else p
        val c = if (i % 2 == 0) color else Color.White
        drawRect(
            c.copy(alpha = 1f - t),
            Offset(cx + cos(a) * (size.width * 0.3f + dist) - s / 2, cy + sin(a) * (size.height * 0.3f + dist) - s / 2),
            Size(s, s),
        )
    }
}

/**
 * The quiet backdrop behind lists and settings: flat night, a dithered horizon and a few still
 * stars. Painted once on its own layer. The living version is [SceneBackdrop].
 */
@Composable
fun PixelBackdrop(palette: Palette, stars: Boolean) {
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        val cell = ap()
        val h = (size.height / cell).toInt()
        val w = (size.width / cell).toInt()
        listOf(2, 5, 8, 11, 14).forEachIndexed { i, level ->
            drawRect(ditherBrush(palette.surface, level, cell), Offset(0f, (h - 60 + i * 12f) * cell), Size(size.width, 12f * cell))
        }
        if (stars && palette.dark) {
            val r = Random(128)
            repeat(46) { i ->
                val x = r.nextInt(w.coerceAtLeast(1)) * cell.toFloat()
                val y = r.nextInt((h * 3 / 4).coerceAtLeast(1)) * cell.toFloat()
                val c = lerp(palette.bg, palette.dim, if (i % 4 == 0) 0.7f else 0.35f)
                drawRect(c, Offset(x, y), Size(cell.toFloat(), cell.toFloat()))
                if (i % 11 == 0) { drawRect(c, Offset(x - cell, y), Size(3f * cell, cell.toFloat())); drawRect(c, Offset(x, y - cell), Size(cell.toFloat(), 3f * cell)) }
            }
        }
    }
}
