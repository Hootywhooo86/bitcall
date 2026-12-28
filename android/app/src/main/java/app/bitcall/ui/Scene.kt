package app.bitcall.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/*
 * Signal Hill, the world Bit lives in: sky, sun or moon, mountains, a city, hills and a radio
 * tower. The still parts are painted once into a small bitmap (one pixel per art pixel) off the
 * main thread; only stars, clouds, windows and the beacon move, a few times a second, on their
 * own layer. It costs almost nothing and stops completely when it's off screen.
 */

enum class TimeOfDay { DAWN, DAY, DUSK, NIGHT }

fun timeOfDay(hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) = when (hour) {
    in 5..7 -> TimeOfDay.DAWN
    in 8..16 -> TimeOfDay.DAY
    in 17..19 -> TimeOfDay.DUSK
    else -> TimeOfDay.NIGHT
}

/** What stands on the horizon. Bit can move somewhere new once you've earned it. */
enum class Place { CITY, FOREST, SEASIDE, MOON_BASE }

class Sky(sky: List<Long>, far: Long, hill: List<Long>, city: Long, win: Long, ground: List<Long>, val stars: Float, sun: Long, val sunLow: Boolean) {
    private fun a(v: Long) = (0xFF000000 or v).toInt()
    val sky = sky.map(::a); val far = a(far); val hill = hill.map(::a); val city = a(city); val win = a(win)
    val ground = ground.map(::a); val sun = a(sun)
}

val SKIES = mapOf(
    TimeOfDay.DAWN to Sky(listOf(0x2B2A6B, 0x5A3E97, 0xA8519E, 0xEE7A8D, 0xFFB48A, 0xFFE3A8), 0x8A4F96, listOf(0x5B3A86, 0x7C4C9C), 0x47307A, 0xFFD147, listOf(0x1F5A5C, 0x2E8562, 0x6CCB6B), .25f, 0xFFF6B0, true),
    TimeOfDay.DAY to Sky(listOf(0x1E5FC4, 0x2F86E0, 0x4FAAF0, 0x7FCBF7, 0xB4E6FA, 0xE4F8F4), 0x7FB4E6, listOf(0x4A8FC9, 0x5FB0C4), 0x3C6FB4, 0xCFF1FF, listOf(0x1C7A5C, 0x33A860, 0x8FE36A), 0f, 0xFFF6B0, false),
    TimeOfDay.DUSK to Sky(listOf(0x1B1650, 0x3E2178, 0x7A2E8E, 0xC6408A, 0xF56F76, 0xFFB765), 0x6B2C80, listOf(0x43236F, 0x562A7C), 0x2A1A5A, 0xFFD147, listOf(0x152F4F, 0x1E5560, 0x3E9468), .45f, 0xFFD147, true),
    TimeOfDay.NIGHT to Sky(listOf(0x0B0A20, 0x120F33, 0x1A1748, 0x25205F, 0x332C78, 0x463C90), 0x2A2566, listOf(0x1C1A4C, 0x232058), 0x131136, 0xFFD147, listOf(0x0D1C36, 0x12324A, 0x1F5A5C), 1f, 0xF0ECFF, false),
)

/** A painted scene plus where its moving bits go. */
class Scene(val w: Int, val h: Int, val pixels: IntArray, val sky: Sky, val stars: List<IntArray>, val clouds: List<IntArray>, val windows: List<IntArray>, val beacons: List<IntArray>)

/** Paints [w]x[h] art pixels. Pure: same arguments, same picture. */
fun paintScene(w: Int, h: Int, tod: TimeOfDay, place: Place = Place.CITY, seed: Int = 3, towers: Int = 1): Scene {
    val s = SKIES.getValue(if (place == Place.MOON_BASE) TimeOfDay.NIGHT else tod)
    val night = tod == TimeOfDay.NIGHT || place == Place.MOON_BASE
    val buf = IntArray(w * h)
    fun r(x: Int, y: Int, ww: Int, hh: Int, c: Int) {
        for (yy in maxOf(0, y) until minOf(h, y + hh)) for (xx in maxOf(0, x) until minOf(w, x + ww)) buf[yy * w + xx] = c
    }
    val hor = (h - 26).coerceAtLeast(h / 2)
    val n = s.sky.size
    val bh = hor.toFloat() / n
    // Flat bands, dithered only in a 6-pixel seam between neighbours.
    for (y in 0 until h) {
        val i = (y / bh).toInt().coerceAtMost(n - 1)
        r(0, y, w, 1, s.sky[i])
        val rem = (i + 1) * bh - y
        if (i < n - 1 && rem <= 6) {
            val level = intArrayOf(14, 11, 8, 6, 4, 2)[rem.toInt().coerceIn(0, 5)] / 16f
            for (x in 0 until w) if (bayer(x, y) < level) buf[y * w + x] = s.sky[i + 1]
        }
    }
    val rnd = Random(128)
    val stars = List((70 * s.stars * w / 206f).toInt()) { k ->
        intArrayOf(rnd.nextInt(w), (rnd.nextFloat().pow(1.4f) * hor * .8f).toInt(), k)
    }
    // Sun or moon.
    val cx = (w * .73f).toInt()
    val cy = (hor * if (s.sunLow) .86f else .28f).toInt()
    val rad = minOf(13, h / 8)
    for (yy in -rad..rad) for (xx in -rad..rad) if (xx * xx + yy * yy <= rad * rad + 4) {
        var c = s.sun
        if (night) {
            val crater = (xx to yy) in setOf(-4 to -3, -3 to -3, -4 to -2, 3 to 4, 4 to 4, 3 to 5, 4 to 5, 5 to -4, -2 to 6)
            if ((xx + 4) * (xx + 4) + (yy + 3) * (yy + 3) > rad * rad - 10 || crater) c = 0xFFB9B2DC.toInt()
        }
        if (tod == TimeOfDay.DUSK && place != Place.MOON_BASE && yy > 1 && yy % 4 == 0) continue
        r(cx + xx, cy + yy, 1, 1, c)
    }
    // Mountains with lit caps.
    fun ridge(x: Int, amp: Int, per: Float): Int {
        var v = 0f
        for ((k, ap) in listOf(1f to 1f, .5f to .43f, .22f to .19f).withIndex()) {
            val ph = (seed * 37.7f * (k + 1)) % per
            val t = ((x + ph) / (per * ap.second)) % 1f
            v += ap.first * (1 - abs(2 * t - 1))
        }
        return Math.round(amp * v / 1.72f)
    }
    fun soft(x: Int, sd: Int, amp: Int, per: Float) =
        Math.round(amp * (.5f + .32f * sin((x + sd) * 2 * PI.toFloat() / per) + .18f * sin((x * 2.3f + sd * 3) * 2 * PI.toFloat() / per)))
    val moonDust = place == Place.MOON_BASE
    val mAmp = minOf(30, hor / 3)
    for (x in 0 until w) {
        val m = ridge(x, mAmp, 96f)
        r(x, hor - m, 1, m + 26, if (moonDust) 0xFF4A4378.toInt() else s.far)
        if (m > mAmp * .7f) r(x, hor - m, 1, minOf(4, m - (mAmp * .66f).toInt()) + (x and 1), if (night) 0xFF5F55A8.toInt() else s.sky.last())
    }
    val windows = ArrayList<IntArray>()
    val beacons = ArrayList<IntArray>()
    val red = 0xFFFF7A66.toInt()
    when (place) {
        Place.CITY -> {
            val b = Random(9)
            var x = 0
            while (x < w) {
                val bw = intArrayOf(7, 9, 11, 13)[b.nextInt(4)]
                val inMiddle = x in (w * .58f).toInt()..(w * .82f).toInt()
                val tall = if (inMiddle) b.nextInt(6, 14) else b.nextInt(8, 30.coerceAtMost(hor / 2).coerceAtLeast(9))
                r(x, hor - tall + 10, bw, tall + 16, s.city)
                if (tall > 22) { r(x + bw / 2, hor - tall + 5, 1, 5, s.city); beacons += intArrayOf(x + bw / 2, hor - tall + 4) }
                for (yy in hor - tall + 12 until hor + 8 step 3) for (xx in x + 2 until x + bw - 1 step 2) {
                    val lit = b.nextFloat() < if (night || tod == TimeOfDay.DUSK) .5f else .22f
                    if (lit) r(xx, yy, 1, 1, s.win)
                    if (b.nextInt(7) == 0) windows += intArrayOf(xx, yy, if (lit) 1 else 0)
                }
                x += bw + b.nextInt(3)
            }
        }
        Place.FOREST -> {
            val b = Random(21)
            var x = -4
            while (x < w) {
                val th = b.nextInt(14, 26)
                for (k in 0 until th) { val half = 1 + (k % 6) * 3 / 4 + k / 7; r(x + 6 - half, hor - th + 10 + k, half * 2 + 1, 1, if (k % 6 < 2) s.hill[1] else s.city) }
                r(x + 5, hor + 10, 3, 6, s.city)
                x += b.nextInt(7, 12)
            }
        }
        Place.SEASIDE -> {
            r(0, hor + 2, w, 24, s.sky[2]); r(0, hor + 2, w, 1, s.sky.last())
            val b = Random(5)
            repeat(w / 6) { r(b.nextInt(w), hor + 4 + b.nextInt(14), b.nextInt(3, 9), 1, s.sky[4]) }
            val lx = (w * .84f).toInt() // lighthouse, clear of the radio tower
            for (k in 0 until 26) r(lx + k / 12, hor - 22 + k, 8 - k / 12, 1, if ((k / 5) % 2 == 0) 0xFFFBF6FF.toInt() else 0xFFE0384F.toInt())
            r(lx - 1, hor - 24, 10, 2, s.city); r(lx + 1, hor - 28, 6, 4, s.win); r(lx, hor - 30, 8, 2, 0xFFE0384F.toInt())
            beacons += intArrayOf(lx + 3, hor - 27)
        }
        Place.MOON_BASE -> {
            for ((dx, rr) in listOf((w * .3f).toInt() to 13, (w * .42f).toInt() to 8, (w * .9f).toInt() to 11)) {
                for (yy in -rr..0) for (xx in -rr..rr) if (xx * xx + yy * yy <= rr * rr) r(dx + xx, hor + 3 + yy, 1, 1, if (xx + yy < -rr / 2) 0xFFB9B2DC.toInt() else if (xx > rr / 2) 0xFF4A4378.toInt() else 0xFF8179B0.toInt())
                r(dx - rr / 2, hor - 2, 3, 2, 0xFF6BE6EE.toInt()); r(dx, hor - 2, 3, 2, 0xFF6BE6EE.toInt())
                beacons += intArrayOf(dx, hor + 3 - rr - 2)
            }
        }
    }
    // Hill, then the grass (or moon dust) Bit stands on.
    if (place != Place.SEASIDE) for (x in 0 until w) {
        val y = hor + (if (moonDust) 18 else 16) - soft(x, 20, 16, 150f)
        r(x, y, 1, h, if (moonDust) 0xFF2F285C.toInt() else s.hill[0]); r(x, y, 1, 1, if (moonDust) 0xFF6A5FA6.toInt() else s.hill[1])
    }
    val g = if (moonDust) listOf(0xFF4A4378.toInt(), 0xFF6A5FA6.toInt(), 0xFFB9B2DC.toInt()) else if (place == Place.SEASIDE) listOf(0xFFA84A1E.toInt(), 0xFFF09A22.toInt(), 0xFFFFD147.toInt()) else s.ground
    for (x in 0 until w) {
        val y = h - soft(x, 75, 8, 206f) - 8
        r(x, y, 1, h, g[0]); r(x, y, 1, 1, g[2]); r(x, y + 1, 1, 2 + x * 7 % 3, g[1])
        if (x * 13 % 17 == 0 && !moonDust) { r(x, y - 2, 1, 2, g[2]); r(x + 1, y - 1, 1, 1, g[1]) }
    }
    // Radio towers.
    fun tower(tx: Int, base: Int) {
        val th = minOf(58, h - 40)
        for (i in 0 until th) {
            val hw = 2 + i / 6
            val y = base - th + i
            r(tx - hw, y, 1, 1, 0xFF8179B0.toInt()); r(tx + hw, y, 1, 1, 0xFF4A4378.toInt())
            val k = i % 10
            if (i > 4) r(tx - hw + 2 * hw * k / 10, y, 1, 1, 0xFF4A4378.toInt())
            if (k == 0) r(tx - hw, y, 2 * hw, 1, 0xFF8179B0.toInt())
        }
        r(tx, base - th - 6, 1, 7, 0xFF8179B0.toInt()); r(tx - 1, base - th - 8, 3, 3, 0xFF94194C.toInt())
        beacons += intArrayOf(tx, base - th - 7, 1)
    }
    if (towers >= 1 && h > 60) tower((w * .145f).toInt(), h - 10)
    if (towers >= 2 && h > 60) tower((w * .875f).toInt(), h - 10)
    val clouds = if (moonDust) emptyList() else listOf(intArrayOf((w * .09f).toInt(), (hor * .30f).toInt(), 44), intArrayOf(w / 2, (hor * .52f).toInt(), 58), intArrayOf(-12, (hor * .70f).toInt(), 50))
    return Scene(w, h, buf, s, stars, clouds, windows, beacons)
}

private val sceneCache = LruCache<String, Pair<Scene, ImageBitmap>>(4)

/** Steps [fps] times a second while the app is visible. Read it only inside a draw block. */
@Composable
fun rememberStep(fps: Int, running: Boolean = true): androidx.compose.runtime.IntState {
    val step = remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(running, fps) {
        if (running) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { delay(1000L / fps); step.intValue++ } }
    }
    return step
}

/** Where Bit lives now: picked in Bit's wardrobe. */
@Composable
private fun chosenPlace(): Place = LocalBitSettings.current.scenePlace.let { id -> Place.entries.firstOrNull { it.name == id } ?: Place.CITY }

/** The living backdrop. Fills its parent; the ground is at the bottom edge. */
@Composable
fun SceneBackdrop(modifier: Modifier = Modifier, place: Place = chosenPlace(), towers: Int = 1, seed: Int = 3, alert: Boolean = false, time: TimeOfDay? = null) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val ap = with(density) { Math.round(2.dp.toPx()).coerceAtLeast(1) }
        val w = (constraints.maxWidth + ap - 1) / ap
        val h = constraints.maxHeight / ap
        if (w < 8 || h < 24) return@BoxWithConstraints
        var tod by remember { mutableStateOf(time ?: timeOfDay()) }
        LaunchedEffect(time) { while (true) { tod = time ?: timeOfDay(); delay(60_000) } }
        val key = "$w:$h:$tod:$place:$towers:$seed"
        fun paint(): Pair<Scene, ImageBitmap> {
            val s = paintScene(w, h, tod, place, seed, towers)
            return (s to Bitmap.createBitmap(s.pixels, s.w, s.h, Bitmap.Config.ARGB_8888).asImageBitmap()).also { sceneCache.put(key, it) }
        }
        val preview = LocalInspectionMode.current // still pictures can't wait for a background thread
        // Already painted this session? Show it on the very first frame, with no flash of plain sky.
        var painted by remember { mutableStateOf(sceneCache.get(key) ?: if (preview) paint() else null) }
        LaunchedEffect(key) { painted = sceneCache.get(key) ?: withContext(Dispatchers.Default) { paint() } }
        val scene = painted
        val fallback = Color(SKIES.getValue(tod).sky[2])
        Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
            if (scene == null) { drawRect(fallback); return@Canvas }
            val top = size.height.toInt() - scene.first.h * ap
            drawRect(Color(scene.first.sky.sky[0]))
            drawImage(scene.second, dstOffset = IntOffset(0, top), dstSize = IntSize(scene.first.w * ap, scene.first.h * ap), filterQuality = FilterQuality.None)
        }
        // On battery saver the sky moves once a second instead of four times.
        val context = androidx.compose.ui.platform.LocalContext.current
        val saver = remember(tod) { context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true }
        val step = rememberStep(if (saver) 1 else 4)
        if (scene != null) Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
            val t = step.intValue
            val s = scene.first
            val top = size.height.toInt() - s.h * ap
            fun r(x: Int, y: Int, ww: Int, hh: Int, c: Int) = drawRect(Color(c), Offset((x * ap).toFloat(), (top + y * ap).toFloat()), Size((ww * ap).toFloat(), (hh * ap).toFloat()))
            val bright = 0xFFF0ECFF.toInt()
            for ((x, y, k) in s.stars) {
                val on = (t / 2 + k * 5) % 9
                r(x, y, 1, 1, if (k % 3 == 0 && on != 0) bright else s.sky.sky[4])
                if (k % 11 == 0 && on < 5) { r(x - 1, y, 3, 1, s.sky.sky[4]); r(x, y - 1, 1, 3, s.sky.sky[4]); r(x, y, 1, 1, bright) }
            }
            val shoot = t % 60 // a shooting star every 15 s at night
            if (s.sky.stars > .4f && shoot < 6) {
                val sx = Random(t / 60).nextInt(s.w / 4, s.w * 3 / 4)
                for (i in 0 until 5) r(sx + shoot * 7 - i * 2, 8 + shoot * 3 - i, 2, 1, if (i < 2) bright else s.sky.sky[4])
            }
            for ((x0, y, cw) in s.clouds) {
                val x = Math.floorMod(x0 + t / 6 + 60, s.w + 60) - 60
                val i = (y * s.sky.sky.size / (s.h - 26).coerceAtLeast(1)).coerceIn(0, s.sky.sky.lastIndex)
                val hi = s.sky.sky[minOf(s.sky.sky.lastIndex, i + 2)]
                val lo = s.sky.sky[minOf(s.sky.sky.lastIndex, i + 1)]
                r(x + 14, y, cw / 3, 2, hi); r(x + 8, y + 2, (cw * .62f).toInt(), 2, hi); r(x + 3, y + 4, cw - 8, 2, lo); r(x, y + 6, cw, 2, lo)
            }
            if (s.windows.isNotEmpty()) for (k in 0 until 6) { // a few windows go on and off
                val v = s.windows[Math.floorMod((t / 8 + k * 7) * 31, s.windows.size)]
                r(v[0], v[1], 1, 1, if (v[2] == 1) s.sky.city else s.sky.win)
            }
            val beat = if (alert) t % 2 == 0 else t % 8 < 4
            for (b in s.beacons) if (b.size > 2) {
                if (beat) { r(b[0] - 1, b[1] - 1, 3, 3, 0xFFFF7A66.toInt()); r(b[0] - 3, b[1], 1, 1, 0xFFE0384F.toInt()); r(b[0] + 3, b[1], 1, 1, 0xFFE0384F.toInt()); r(b[0], b[1] - 3, 1, 1, 0xFFE0384F.toInt()) }
            } else if (beat) r(b[0], b[1], 1, 1, 0xFFFF7A66.toInt())
        }
    }
}
