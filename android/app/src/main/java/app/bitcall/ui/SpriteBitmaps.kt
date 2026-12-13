package app.bitcall.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import app.bitcall.data.Contact
import app.bitcall.data.Settings

/**
 * Contact sprites as plain Bitmaps, for places outside Compose: the home-screen widget and
 * launcher shortcuts. Same look as [PixelAvatar]: dithered pixel-art photo, else the shaded creature.
 */
object SpriteBitmaps {
    fun forContact(context: android.content.Context, c: Contact, px: Int = 144): Bitmap {
        c.photoUri?.let { uri ->
            runCatching {
                val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))) { d, _, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                return Bitmap.createScaledBitmap(pixelArt(src), px, px, false)
            }
        }
        return creature(c.name, px)
    }

    fun creature(name: String, px: Int = 144): Bitmap {
        val palette = paletteOf(Settings.now.palette)
        val seed = name.hashCode()
        val base = Settings.now.contactColors[name]?.toInt() ?: palette.keys[Math.floorMod(seed, palette.keys.size)].toArgb()
        val g = creature(seed)
        val n = CS + 2
        val small = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        small.eraseColor(palette.surface.toArgb())
        fun on(x: Int, y: Int) = (g.getOrNull(y)?.getOrNull(x) ?: 0) != 0
        fun shade(c: Int, f: Float) = android.graphics.Color.rgb(
            ((c shr 16 and 255) * f).toInt().coerceIn(0, 255), ((c shr 8 and 255) * f).toInt().coerceIn(0, 255), ((c and 255) * f).toInt().coerceIn(0, 255),
        )
        for (y in -1..CS) for (x in -1..CS) {
            val v = g.getOrNull(y)?.getOrNull(x) ?: 0
            val col = when {
                v == EYE || v == PUPIL -> if (v == PUPIL) 0xFF101018.toInt() else 0xFFFFFFFF.toInt()
                v == BODY && !on(x, y - 1) -> shade(base, 1.35f)
                v == BODY && !on(x, y + 1) -> shade(base, 0.7f)
                v == BODY -> base
                on(x - 1, y) || on(x + 1, y) || on(x, y - 1) || on(x, y + 1) -> shade(base, 0.3f)
                else -> continue
            }
            small.setPixel(x + 1, y + 1, col)
        }
        return Bitmap.createScaledBitmap(small, px, px, false) // nearest-neighbour keeps it crisp
    }
}
