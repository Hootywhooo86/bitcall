package app.bitcall.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Arcade button: outline, coloured face lit from the upper left, and a lip it drops onto when
 * pressed (with a tick you can feel). [sparks] bursts pixel sparks on tap.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixelButton(
    color: Color,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    sparks: Boolean = false,
    shine: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val spark = remember { SparkState() }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val ramp = remember(color) { rampOf(color) }
    Box(
        modifier
            .then(if (sparks) Modifier.drawWithContent { drawContent(); drawSparks(spark, ramp.light) } else Modifier)
            .combinedClickable(
                interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onLongClick = onLongClick,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (sparks) scope.launch { spark.fire() }
                    onClick()
                },
            )
            .drawBehind { pixelKey(ramp, pressed) }
            .then(if (shine) Modifier.shimmer() else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.offset(y = if (pressed) ART_PX else 0.dp).padding(bottom = ART_PX * LIP)) { content() }
    }
}

fun darken(c: Color, f: Float = 0.55f) = Color(c.red * f, c.green * f, c.blue * f, c.alpha)

@Composable
fun PixelChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    PixelButton(if (selected) p.accent else p.surface2, onClick = onClick) {
        IconText(label, px(9, if (selected) onColor(p.accent) else p.text), Modifier.padding(horizontal = 12.dp, vertical = 10.dp), maxLines = 2)
    }
}

/** Red "SPAM?" tag with an invader. */
@Composable
fun EnemyBadge(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(
        modifier.clip(pixelShape(2.dp)).background(darken(p.bad, 0.6f)).padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PixelIcon("invader", size = 16.dp, ramp = "gold")
        Text(" SPAM?", style = px(8, Color.White))
    }
}

private val spriteCache = LruCache<String, ImageBitmap>(96)

/**
 * A face for everyone: their contact photo redrawn as pixel art, or, without a photo, a cousin of
 * Bit in their own colours. Suspected spam gets the invader.
 */
@Composable
fun PixelAvatar(name: String, photoUri: String?, size: Dp, enemy: Boolean = false, animate: Boolean = size >= 80.dp) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val cacheKey = "${photoUri}@${if (size >= 80.dp) 64 else 48}"
    var sprite by remember(cacheKey) { mutableStateOf(spriteCache.get(cacheKey)) }
    LaunchedEffect(cacheKey) {
        if (photoUri == null || sprite != null) return@LaunchedEffect
        sprite = withContext(Dispatchers.IO) {
            runCatching {
                val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(photoUri))) { d, _, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                (if (size >= 80.dp) pixelArt(src, 64, 24, 14f) else pixelArt(src)).asImageBitmap().also { spriteCache.put(cacheKey, it) }
            }.getOrNull()
        }
    }
    val override = LocalBitSettings.current.contactColors[name]?.let { Color(it) }
    val look = remember(name, override) { Sprites.cousin(name, override) }
    val fill = when { enemy -> darken(p.bad, 0.35f); else -> remember(look) { Color(look.first[0]) } }
    val s = sprite
    Box(Modifier.size(size).drawBehind { pixelPanel(fill, if (enemy) p.bad else lighten(p.surface2, 0.25f), darken(p.bg, 0.8f)) }.padding(ART_PX * 2), contentAlignment = Alignment.Center) {
        when {
            enemy -> PixelIcon("invader", size = size * 0.7f)
            s != null -> Image(s, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.None)
            else -> BitSprite("idle", size = size - ART_PX * 4, body = look.first, phone = look.second, animate = animate)
        }
    }
}

/**
 * Photo → pixel art the way an artist would do it: box-downsample to [n]x[n], push saturation
 * and contrast a little, pick a small palette from the photo itself (k-means), then map every
 * pixel to it with a light ordered dither. Far cleaner than a fixed posterise palette.
 */
internal fun pixelArt(src: Bitmap, n: Int = 48, colors: Int = 20, dither: Float = 16f): Bitmap {
    val side = minOf(src.width, src.height)
    val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    // Two-step downscale approximates a box filter (avoids aliasing from one big jump).
    val mid = Bitmap.createScaledBitmap(square, n * 4, n * 4, true)
    val small = Bitmap.createScaledBitmap(mid, n, n, true)
    val px = Array(n * n) { i ->
        val c = small.getPixel(i % n, i / n)
        val r = (c shr 16 and 255).toFloat(); val g = (c shr 8 and 255).toFloat(); val b = (c and 255).toFloat()
        val m = (r + g + b) / 3f
        fun f(v: Float) = ((m + (v - m) * 1.25f - 128f) * 1.1f + 128f).coerceIn(0f, 255f)
        floatArrayOf(f(r), f(g), f(b))
    }
    // k-means palette.
    val rnd = kotlin.random.Random(7)
    val cent = Array(colors) { px[rnd.nextInt(px.size)].copyOf() }
    fun nearest(c: FloatArray): Int {
        var best = 0; var bd = Float.MAX_VALUE
        for (i in cent.indices) {
            val dr = c[0] - cent[i][0]; val dg = c[1] - cent[i][1]; val db = c[2] - cent[i][2]
            val d = dr * dr + dg * dg + db * db
            if (d < bd) { bd = d; best = i }
        }
        return best
    }
    repeat(10) {
        val sum = Array(colors) { FloatArray(4) }
        for (c in px) { val s = sum[nearest(c)]; s[0] += c[0]; s[1] += c[1]; s[2] += c[2]; s[3] += 1f }
        for (i in cent.indices) if (sum[i][3] > 0) cent[i] = floatArrayOf(sum[i][0] / sum[i][3], sum[i][1] / sum[i][3], sum[i][2] / sum[i][3])
    }
    val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    for (y in 0 until n) for (x in 0 until n) {
        val c = px[y * n + x]
        val d = (bayer(x, y) - 0.5f) * dither
        val k = cent[nearest(floatArrayOf(c[0] + d, c[1] + d, c[2] + d))]
        out.setPixel(x, y, android.graphics.Color.rgb(k[0].toInt(), k[1].toInt(), k[2].toInt()))
    }
    return out
}

// --- generated creature sprites ------------------------------------------------------------

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Text(text.uppercase(), style = px(9, p.accent), modifier = modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp))
}

/** A window, RPG text-box style: dark outline, light inner line, flat fill. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Column(modifier.drawBehind { pixelPanel(p.surface, lighten(p.surface2, 0.22f), darken(p.bg, 0.8f)) }.padding(14.dp)) { content() }
}
