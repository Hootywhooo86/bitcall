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

    /** The contact's Bit cousin on a plain tile. */
    fun creature(name: String, px: Int = 144): Bitmap {
        val (body, phone) = Sprites.cousin(name, Settings.now.contactColors[name]?.let { androidx.compose.ui.graphics.Color(it) })
        val face = Sprites.bitBitmap("bit_idle_0", body, phone)
        val out = Bitmap.createBitmap(36, 36, Bitmap.Config.ARGB_8888)
        out.eraseColor(paletteOf(Settings.now.palette).surface.toArgb())
        android.graphics.Canvas(out).drawBitmap(face, 2f, 0f, null)
        return Bitmap.createScaledBitmap(out, px, px, false) // nearest-neighbour keeps it crisp
    }
}
