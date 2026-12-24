package app.bitcall.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bitcall.R
import app.bitcall.game.GameStore
import app.bitcall.game.Slot
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Bit's wardrobe, from res/raw/outfits.json (drawn by tools/art/outfits.py). Everything sits on a
 * 48x48 stage with the 32x32 Bit frame near the bottom, so hats and balloons have room. Clothes are
 * cut for each of his three body shapes; hats, faces and held things just move along.
 */
object Outfits {
    private class Piece(val x: Int, val y: Int, val rows: List<String>)
    private class Move(val pose: String, val head: Int, val face: Int, val dx: Int, val dy: Int)
    private class Wear(val slot: String, val front: Map<String, Piece>, val back: Map<String, Piece>)
    private class Book(val size: Int, val bitX: Int, val bitY: Int, val palette: Map<Char, Int>, val moves: Map<String, Move>, val items: Map<String, Wear>, val icons: Map<String, Piece>)

    private var book by mutableStateOf<Book?>(null) // state, so Bit gets dressed as soon as it's loaded
    private val cache = LruCache<String, ImageBitmap>(96)
    private val empty by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap() }

    /** Reads the sheet once. Call it off the main thread; until then Bit simply wears nothing. */
    fun init(context: Context) {
        if (book != null) return
        val j = JSONObject(context.resources.openRawResource(R.raw.outfits).bufferedReader().use { it.readText() })
        fun rows(o: JSONObject, k: String) = o.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } }
        fun <T> all(o: JSONObject, f: (JSONObject, String) -> T) = o.keys().asSequence().associateWith { f(o, it) }
        fun piece(o: JSONObject) = Piece(o.getInt("x"), o.getInt("y"), rows(o, "rows"))
        val pal = j.getJSONObject("palette")
        book = Book(
            j.getInt("size"), j.getInt("bitX"), j.getInt("bitY"),
            pal.keys().asSequence().associate { it[0] to android.graphics.Color.parseColor(pal.getString(it)) },
            all(j.getJSONObject("frames")) { o, k -> o.getJSONObject(k).run { Move(getString("pose"), getInt("head"), getInt("face"), getInt("dx"), getInt("dy")) } },
            all(j.getJSONObject("items")) { o, k ->
                val it = o.getJSONObject(k)
                val poses = all(it.getJSONObject("poses")) { p, n -> p.getJSONObject(n) }
                fun layer(name: String) = poses.filterValues { p -> p.has(name) }.mapValues { p -> piece(p.value.getJSONObject(name)) }
                Wear(it.getString("slot"), layer("front"), layer("back"))
            },
            all(j.getJSONObject("icons")) { o, k -> Piece(0, 0, rows(o, k)) },
        )
        cache.evictAll()
    }

    private fun IntArray.blit(b: Book, p: Piece, dx: Int, dy: Int, w: Int) {
        for ((y, row) in p.rows.withIndex()) for ((x, ch) in row.withIndex()) {
            if (ch == '.') continue
            val xx = p.x + x + dx
            val yy = p.y + y + dy
            if (xx in 0 until w && yy in 0 until size / w) this[yy * w + xx] = b.palette[ch] ?: 0
        }
    }

    /** One finished frame: Bit with everything he's wearing, one bitmap pixel per art pixel. */
    fun frame(name: String, outfit: Map<Slot, String>): ImageBitmap {
        val b = book ?: return bare(name)
        val key = name + Slot.entries.joinToString("") { ":" + outfit[it].orEmpty() }
        cache.get(key)?.let { return it }
        val n = b.size
        val move = b.moves[name] ?: Move("n", 0, 0, 0, 0)
        val px = IntArray(n * n)
        fun wear(slot: Slot, back: Boolean = false) {
            val w = b.items[outfit[slot]] ?: return
            val p = (if (back) w.back else w.front).let { it[move.pose] ?: it["n"] } ?: return
            when (slot) {
                Slot.HEAD -> px.blit(b, p, 0, move.head, n)
                Slot.FACE -> px.blit(b, p, 0, move.face, n)
                Slot.BODY -> px.blit(b, p, 0, 0, n)
                Slot.HELD -> px.blit(b, p, move.dx, move.dy, n)
            }
        }
        wear(Slot.BODY, back = true)
        val bit = Sprites.bitBitmap(name)
        if (bit.width == 32) for (y in 0 until 32) for (x in 0 until 32) bit.getPixel(x, y).let { if (it != 0) px[(y + b.bitY) * n + x + b.bitX] = it }
        wear(Slot.BODY); wear(Slot.FACE); wear(Slot.HEAD); wear(Slot.HELD)
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap().also { if (bit.width == 32) cache.put(key, it) }
    }

    private fun bare(name: String): ImageBitmap {
        val bit = Sprites.bitBitmap(name)
        val out = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(bit, 8f, 16f, null)
        return out.asImageBitmap()
    }

    /** Just the hat (or cape, or sword), cropped, for shop cards. */
    fun item(id: String): ImageBitmap {
        val b = book ?: return empty
        cache.get("item:$id")?.let { return it }
        val w = b.items[id] ?: return empty
        val layers = listOfNotNull(w.back["n"], w.front["n"])
        val x0 = layers.minOf { it.x }; val y0 = layers.minOf { it.y }
        val ww = layers.maxOf { it.x + it.rows[0].length } - x0
        val hh = layers.maxOf { it.y + it.rows.size } - y0
        val px = IntArray(ww * hh)
        layers.forEach { px.blit(b, it, -x0, -y0, ww) }
        return Bitmap.createBitmap(px, ww, hh, Bitmap.Config.ARGB_8888).asImageBitmap().also { cache.put("item:$id", it) }
    }

    /** Small room sprites: house, shirt, chest, chest_open, coin_0..coin_3. */
    fun icon(name: String): ImageBitmap {
        val b = book ?: return empty
        cache.get("icon:$name")?.let { return it }
        val p = b.icons[name] ?: return empty
        val px = IntArray(16 * 16)
        px.blit(b, p, 0, 0, 16)
        return Bitmap.createBitmap(px, 16, 16, Bitmap.Config.ARGB_8888).asImageBitmap().also { cache.put("icon:$name", it) }
    }

    val frameNames: Set<String> get() = book?.moves?.keys.orEmpty()
}

/**
 * Bit in his current clothes. The stage is 48x48 art pixels, so 96dp here shows him at the same
 * scale as [BitSprite] at 64dp, with space above for hats.
 */
@Composable
fun DressedBit(anim: String, modifier: Modifier = Modifier, size: Dp = 96.dp, outfit: Map<Slot, String>? = null, animate: Boolean = true) {
    val save by GameStore.state.collectAsStateWithLifecycle()
    val wear = outfit ?: save.outfit
    val frame = remember(anim) { mutableStateOf(Sprites.frames(anim).firstOrNull()?.first ?: "bit_idle_0") }
    if (animate) LaunchedEffect(anim) {
        val loop = Sprites.frames(anim)
        val blink = Sprites.frames("blink")
        var n = 0
        while (loop.isNotEmpty()) {
            for ((f, ms) in loop) { frame.value = f; delay(ms) }
            if (anim == "idle" && ++n % 3 == 0) for ((f, ms) in blink) { frame.value = f; delay(ms) }
        }
    }
    Canvas(modifier.size(size)) { drawSprite(Outfits.frame(frame.value, wear)) }
}

/** An outfit item on its own; [locked] shows only its silhouette. */
@Composable
fun OutfitIcon(id: String, size: Dp, modifier: Modifier = Modifier, locked: Boolean = false) {
    val shade = LocalPalette.current.dim
    val filter = remember(shade, locked) { if (locked) ColorFilter.tint(shade) else null }
    Canvas(modifier.size(size)) { drawSprite(Outfits.item(id), filter) }
}

/** A 16x16 sprite from the room sheet (house, shirt, chest, chest_open, coin_0). 32dp is native size. */
@Composable
fun RoomIcon(name: String, modifier: Modifier = Modifier, size: Dp = 32.dp, tint: Color? = null, label: String? = null) {
    val filter = remember(tint) { tint?.let { ColorFilter.tint(it) } }
    Canvas(modifier.size(size).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)) { drawSprite(Outfits.icon(name), filter) }
}
