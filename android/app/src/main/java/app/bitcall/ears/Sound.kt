package app.bitcall.ears

import kotlin.math.sqrt

/** The sound that travels from the helper: 16 kHz, you and them side by side, in pieces of 100 ms. */
object EarFormat {
    const val RATE = 16_000
    const val CHUNK = RATE / 10
    /** Two sides, two bytes each. */
    const val CHUNK_BYTES = CHUNK * 4

    fun pack(you: ShortArray, them: ShortArray, out: ByteArray) {
        for (i in 0 until CHUNK) {
            val y = you[i].toInt(); val t = them[i].toInt()
            out[i * 4] = y.toByte(); out[i * 4 + 1] = (y shr 8).toByte()
            out[i * 4 + 2] = t.toByte(); out[i * 4 + 3] = (t shr 8).toByte()
        }
    }

    fun unpack(bytes: ByteArray, you: ShortArray, them: ShortArray) {
        fun at(i: Int) = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort()
        for (i in 0 until CHUNK) { you[i] = at(i * 4); them[i] = at(i * 4 + 2) }
    }

    /** Both sides in one track, 16-bit little-endian, for the speech recogniser. */
    fun mono(you: ShortArray, them: ShortArray, onlyThem: Boolean): ByteArray {
        val out = ByteArray(CHUNK * 2)
        for (i in 0 until CHUNK) {
            val v = (if (onlyThem) them[i].toInt() else you[i] + them[i]).coerceIn(-32768, 32767)
            out[i * 2] = v.toByte(); out[i * 2 + 1] = (v shr 8).toByte()
        }
        return out
    }

    fun loudness(pcm: ShortArray): Int {
        var sum = 0.0
        for (s in pcm) sum += s.toDouble() * s
        return sqrt(sum / pcm.size.coerceAtLeast(1)).toInt()
    }
}

/**
 * Lines the two sides of the call up. They arrive separately and never quite together; a side that
 * falls well behind, or never says anything, is filled with silence so it can't hold up the other.
 */
class SideMixer {
    private class Side { var buf = ShortArray(EarFormat.CHUNK * 16); var n = 0 }
    private val sides = arrayOf(Side(), Side())

    fun push(side: Int, pcm: ShortArray, n: Int) {
        val s = sides[side]
        if (s.n + n > s.buf.size) s.buf = s.buf.copyOf(maxOf(s.buf.size * 2, s.n + n))
        pcm.copyInto(s.buf, s.n, 0, n)
        s.n += n
    }

    /** Fills [you] and [them] with the next 100 ms; false when it isn't there yet. */
    fun poll(you: ShortArray, them: ShortArray): Boolean {
        val chunk = EarFormat.CHUNK
        val ready = sides.all { it.n >= chunk } || sides.any { it.n >= chunk * LATE }
        if (!ready) return false
        take(sides[0], you); take(sides[1], them)
        return true
    }

    private fun take(s: Side, out: ShortArray) {
        val n = minOf(s.n, out.size)
        s.buf.copyInto(out, 0, 0, n)
        out.fill(0, n, out.size)
        s.buf.copyInto(s.buf, 0, n, s.n)
        s.n -= n
    }

    private companion object { const val LATE = 4 }
}

/** Has somebody really been talking on this side? A click or a line hiss doesn't count. */
class VoiceMeter {
    var level = 0; private set
    private var loud = 0
    val heard get() = loud >= 5 // half a second of it

    fun add(pcm: ShortArray) {
        level = EarFormat.loudness(pcm)
        if (level >= 300) loud++
    }
}

/** Which side was talking since the last sentence was written down. */
class WhoSpoke {
    private var you = 0.0
    private var them = 0.0

    @Synchronized fun add(youLevel: Int, themLevel: Int) { you += youLevel.toDouble() * youLevel; them += themLevel.toDouble() * themLevel }

    /** "You: ", "Them: ", or "" when both talked; starts over for the next sentence. */
    @Synchronized fun take(): String {
        val label = when { you > them * 4 -> "You: "; them > you * 4 -> "Them: "; else -> "" }
        you = 0.0; them = 0.0
        return label
    }
}
