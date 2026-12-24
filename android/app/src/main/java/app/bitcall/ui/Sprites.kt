package app.bitcall.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.bitcall.R
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/*
 * The hand-drawn art: 86 icons and Bit the mascot, stored as character grids in res/raw/sprites.json
 * (sources and generator in tools/art). Everything is baked to a bitmap at one pixel per art pixel
 * and drawn at a whole-number scale, so sprites are always perfectly crisp.
 */

/** One art pixel in device pixels: about 2dp, always a whole number. */
fun DrawScope.ap(): Int = Math.round(2.dp.toPx()).coerceAtLeast(1)

/** Five tones of one material: outline, shadow, mid, light, glint. Shadows lean blue, lights lean warm. */
class Ramp(val outline: Color, val shadow: Color, val mid: Color, val light: Color, val glint: Color) {
    fun argb() = intArrayOf(outline.toArgb(), shadow.toArgb(), mid.toArgb(), light.toArgb(), glint.toArgb())
}

private val rampCache = ConcurrentHashMap<Int, Ramp>()

/** A hue-shifted ramp from any colour, so user-picked key colours are shaded like real pixel art. */
fun rampOf(c: Color): Ramp = rampCache.getOrPut(c.toArgb()) {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    fun toward(h: Float, target: Float, by: Float): Float {
        val d = ((target - h + 540f) % 360f) - 180f
        return (h + d.coerceIn(-by, by) + 360f) % 360f
    }
    fun tone(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))))
    val (h, s, v) = hsv
    Ramp(
        outline = tone(toward(h, 250f, 25f), s * 1.1f, v * 0.28f),
        shadow = tone(toward(h, 250f, 18f), s * 1.1f, v * 0.62f),
        mid = c,
        light = tone(toward(h, 55f, 14f), s * 0.72f, v * 1.22f + 0.05f),
        glint = tone(toward(h, 55f, 20f), s * 0.3f, 1f),
    )
}

object Sprites {
    class Grid(val rows: List<String>, val primary: String, val secondary: String)

    private class Sheet(
        val ramps: Map<String, IntArray>, val fixed: Map<Char, Int>, val bitPalette: Map<Char, Int>,
        val icons: Map<String, Grid>, val bit: Map<String, Grid>, val anims: Map<String, List<Pair<String, Long>>>,
    )

    @Volatile private var sheet: Sheet? = null
    private val baked = ConcurrentHashMap<String, Bitmap>()
    private val images = ConcurrentHashMap<String, ImageBitmap>()

    /** Loads the sheet once; cheap to call again. Everything below no-ops to an empty sprite before it. */
    fun init(context: Context) {
        if (sheet != null) return
        synchronized(this) {
            if (sheet != null) return
            val j = JSONObject(context.resources.openRawResource(R.raw.sprites).bufferedReader().use { it.readText() })
            fun hex(s: String) = android.graphics.Color.parseColor(s)
            fun chars(o: JSONObject) = o.keys().asSequence().associate { it[0] to hex(o.getString(it)) }
            fun rows(a: org.json.JSONArray) = List(a.length()) { a.getString(it) }
            fun grids(o: JSONObject) = o.keys().asSequence().associateWith { k ->
                val v = o.get(k)
                if (v is JSONObject) Grid(rows(v.getJSONArray("rows")), v.optString("primary", "steel"), v.optString("secondary", "bone"))
                else Grid(rows(v as org.json.JSONArray), "violet", "green")
            }
            val r = j.getJSONObject("ramps")
            val an = j.getJSONObject("mascotAnimations")
            sheet = Sheet(
                ramps = r.keys().asSequence().associateWith { k -> r.getJSONArray(k).let { a -> IntArray(5) { i -> hex(a.getString(i)) } } },
                fixed = chars(j.getJSONObject("fixed")), bitPalette = chars(j.getJSONObject("mascotPalette")),
                icons = grids(j.getJSONObject("icons")), bit = grids(j.getJSONObject("mascot")),
                anims = an.keys().asSequence().associateWith { k ->
                    an.getJSONArray(k).let { a -> List(a.length()) { i -> a.getJSONArray(i).let { f -> f.getString(0) to f.getLong(1) } } }
                },
            )
        }
    }

    fun has(icon: String) = sheet?.icons?.containsKey(icon) == true
    fun frames(anim: String) = sheet?.anims?.get(anim).orEmpty()
    fun ramp(name: String): IntArray = sheet?.ramps?.get(name) ?: IntArray(5)

    private fun bake(g: Grid, fixed: Map<Char, Int>, primary: IntArray, secondary: IntArray): Bitmap {
        val h = g.rows.size
        val w = g.rows[0].length
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val ch = g.rows[y][x]
            out[y * w + x] = when (ch) {
                '.' -> 0
                in '0'..'4' -> primary[ch - '0']
                in 'a'..'e' -> secondary[ch - 'a']
                else -> fixed[ch] ?: 0
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private val empty: Bitmap by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }

    /** A 16x16 icon, optionally in another ramp ("red", "bone"…). */
    fun iconBitmap(name: String, ramp: String? = null): Bitmap {
        val s = sheet ?: return empty
        val g = s.icons[name] ?: return empty
        return baked.getOrPut("i:$name:$ramp") { bake(g, s.fixed, s.ramps[ramp ?: g.primary] ?: ramp("steel"), s.ramps[g.secondary] ?: ramp("bone")) }
    }

    /** A 32x32 Bit frame. [body] and [phone] recolour him: that's how every contact gets their own cousin. */
    fun bitBitmap(frame: String, body: IntArray? = null, phone: IntArray? = null): Bitmap {
        val s = sheet ?: return empty
        val g = s.bit[frame] ?: return empty
        val key = "b:$frame:${body?.contentHashCode()}:${phone?.contentHashCode()}"
        return baked.getOrPut(key) { bake(g, s.bitPalette, body ?: ramp("violet"), phone ?: ramp("green")) }
    }

    fun icon(name: String, ramp: String? = null): ImageBitmap = images.getOrPut("i:$name:$ramp:${sheet != null}") { iconBitmap(name, ramp).asImageBitmap() }
    fun bit(frame: String, body: IntArray? = null, phone: IntArray? = null): ImageBitmap =
        images.getOrPut("b:$frame:${body?.contentHashCode()}:${phone?.contentHashCode()}:${sheet != null}") { bitBitmap(frame, body, phone).asImageBitmap() }

    /** The stable look of a contact's cousin: body and phone colours chosen from their name. */
    fun cousin(name: String, override: Color? = null): Pair<IntArray, IntArray> {
        val bodies = listOf("cyan", "pink", "green", "gold", "red", "violet", "steel")
        val phones = listOf("gold", "bone", "cyan", "pink", "green", "red", "violet")
        val h = Math.floorMod(name.hashCode() * 31 + name.length, 7 * 6)
        val b = h % 7
        val p = (0 until 7).filter { phones[it] != bodies[b] }[(h / 7) % 6]
        return (override?.let { rampOf(it).argb() } ?: ramp(bodies[b])) to ramp(phones[p])
    }
}

/** Draws [img] at the largest whole-number scale that fits, centred, with hard pixels. */
fun DrawScope.drawSprite(img: ImageBitmap, filter: ColorFilter? = null, dx: Int = 0, dy: Int = 0) {
    val k = minOf(size.width / img.width, size.height / img.height).let { if (it >= 1f) Math.floor(it + 0.02).toInt() else 1 }
    val w = img.width * k
    val h = img.height * k
    drawImage(
        img, dstOffset = IntOffset(((size.width - w) / 2).toInt() + dx * k, ((size.height - h) / 2).toInt() + dy * k),
        dstSize = IntSize(w, h), filterQuality = FilterQuality.None, colorFilter = filter,
    )
}

/**
 * A pixel icon by name (see tools/art/icons_src.txt). 32dp is native size. [label] is what
 * TalkBack reads; leave it null for decoration next to text.
 */
@Composable
fun PixelIcon(name: String, modifier: Modifier = Modifier, size: Dp = 32.dp, ramp: String? = null, tint: Color? = null, label: String? = null) {
    val img = Sprites.icon(name, ramp)
    val filter = remember(tint) { tint?.let { ColorFilter.tint(it) } }
    Canvas(modifier.size(size).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)) { drawSprite(img, filter) }
}

/** Bit. [anim] is idle, sleep, wave or panic; idle blinks now and then. 64dp is native size. */
@Composable
fun BitSprite(anim: String, modifier: Modifier = Modifier, size: Dp = 64.dp, body: IntArray? = null, phone: IntArray? = null, animate: Boolean = true) {
    var frame by remember(anim) { mutableStateOf(Sprites.frames(anim).firstOrNull()?.first ?: "bit_idle_0") }
    if (animate) LaunchedEffect(anim) {
        val loop = Sprites.frames(anim)
        val blink = Sprites.frames("blink")
        var n = 0
        while (loop.isNotEmpty()) {
            for ((f, ms) in loop) { frame = f; delay(ms) }
            if (anim == "idle" && ++n % 3 == 0) for ((f, ms) in blink) { frame = f; delay(ms) }
        }
    }
    Canvas(modifier.size(size)) { drawSprite(Sprites.bit(frame, body, phone)) }
}

/** Old text labels start with an emoji; this maps each to its hand-drawn icon. */
private val EMOJI = mapOf(
    "📞" to "phone", "💬" to "chat", "🗑" to "trash", "⏰" to "bell", "🔎" to "search", "👤" to "person", "👾" to "invader", "✓" to "check",
    "✕" to "close", "⊘" to "block", "📅" to "calendar", "✨" to "sparkle", "🎁" to "gift", "📤" to "share", "🔀" to "merge", "🔁" to "swap",
    "🎙" to "mic", "🎤" to "mic", "🔇" to "mute", "🔊" to "speaker", "🎧" to "headphones", "📱" to "earpiece", "⌚" to "watch", "📡" to "bluetooth",
    "⏸" to "pause", "▶" to "play", "■" to "stop", "●" to "record", "🗒" to "note", "📝" to "note", "➕" to "plus", "⌨" to "keypad", "⏳" to "hourglass",
    "🧠" to "brain", "☁" to "cloud", "🔑" to "key", "🌐" to "globe", "💾" to "save", "📋" to "copy", "🔄" to "refresh", "🎲" to "dice", "⚠" to "warning",
    "🛡" to "shield", "🎨" to "palette", "🚗" to "car", "🔒" to "lock", "♪" to "music", "🎵" to "music", "☾" to "moon", "⚡" to "bolt", "☏" to "signal",
    "◎" to "voicemail", "❓" to "help", "📶" to "signal", "🔕" to "bell_off", "💡" to "bulb", "🏆" to "trophy", "🔥" to "flame", "⬇" to "download",
    "↺" to "refresh", "↩" to "phone", "✎" to "edit", "✉" to "mail", "📍" to "pin", "🎂" to "cake", "🏢" to "building", "★" to "star", "☆" to "star_outline",
    "💌" to "heart", "🐉" to "dragon", "🕹" to "gamepad", "🎉" to "party", "👋" to "wave", "🥇" to "medal", "↗" to "call_out", "↙" to "call_in", "ⓘ" to "info",
    "🕘" to "recents", "👥" to "people", "◀" to "back", "📵" to "call_missed", "⏱" to "hourglass", "☑" to "checkbox_on", "☐" to "checkbox_off",
)

/** ("phone", "CALL") for "📞 CALL"; (null, text) when there's no leading symbol we have art for. */
fun splitIcon(text: String): Pair<String?, String> {
    val t = text.trimStart()
    val e = EMOJI.keys.firstOrNull { t.startsWith(it) } ?: return null to text
    return EMOJI[e] to t.removePrefix(e).removePrefix("\uFE0F").trimStart()
}

/** Text whose leading emoji is drawn as the matching pixel icon instead. */
@Composable
fun IconText(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, iconSize: Dp = 0.dp) {
    val (icon, rest) = remember(text) { splitIcon(text) }
    if (icon == null) { Text(text, style = style, modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis); return }
    val one = with(LocalDensity.current) { (Math.round(1.dp.toPx() * 16) / density).dp }
    val dim = if (iconSize > 0.dp) iconSize else if (style.fontSize.value >= 22f) one * 2 else maxOf(one, 18.dp)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        PixelIcon(icon, size = dim)
        if (rest.isNotEmpty()) Text(rest, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}
