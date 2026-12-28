package app.bitcall

import app.bitcall.ears.EarFormat
import app.bitcall.ears.EarFormat.CHUNK
import app.bitcall.ears.EarMode
import app.bitcall.ears.EarResult
import app.bitcall.ears.SideMixer
import app.bitcall.ears.VoiceMeter
import app.bitcall.ears.WhoSpoke
import app.bitcall.ears.bestEars
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EarsTest {
    private val you = ShortArray(CHUNK)
    private val them = ShortArray(CHUNK)
    private fun ramp(from: Int, n: Int) = ShortArray(n) { (from + it).toShort() }

    @Test fun soundSurvivesThePipe() {
        val a = ShortArray(CHUNK) { (it * 41 - 32768).toShort() }
        val b = ShortArray(CHUNK) { (32767 - it * 37).toShort() }
        val bytes = ByteArray(EarFormat.CHUNK_BYTES)
        EarFormat.pack(a, b, bytes)
        EarFormat.unpack(bytes, you, them)
        assertArrayEquals(a, you); assertArrayEquals(b, them)
    }

    @Test fun mixingNeverWrapsAround() {
        val loud = ShortArray(CHUNK) { 30_000 }
        val m = EarFormat.mono(loud, loud, onlyThem = false)
        assertEquals(32767, (m[0].toInt() and 0xFF) or (m[1].toInt() shl 8))
        val t = EarFormat.mono(loud, ShortArray(CHUNK) { -5 }, onlyThem = true)
        assertEquals(-5, (t[0].toInt() and 0xFF) or (t[1].toInt() shl 8))
    }

    @Test fun sidesAreLinedUpWhateverSizeTheyArriveIn() {
        val m = SideMixer()
        m.push(0, ramp(0, CHUNK + 100), CHUNK + 100)
        assertFalse(m.poll(you, them)) // theirs isn't there yet
        m.push(1, ramp(5000, 900), 900); m.push(1, ramp(5900, 700), 700)
        assertTrue(m.poll(you, them))
        assertArrayEquals(ramp(0, CHUNK), you); assertArrayEquals(ramp(5000, CHUNK), them)
        assertFalse(m.poll(you, them))
        m.push(0, ramp(CHUNK + 100, CHUNK), CHUNK); m.push(1, ramp(6600, CHUNK), CHUNK)
        assertTrue(m.poll(you, them))
        assertEquals(CHUNK, you[0].toInt())
    }

    @Test fun aSilentSideDoesNotHoldUpTheOther() {
        val m = SideMixer()
        repeat(4) { m.push(1, ramp(1, CHUNK), CHUNK) }
        assertTrue(m.poll(you, them))
        assertTrue(you.all { it.toInt() == 0 }); assertEquals(1, them[0].toInt())
        assertFalse(m.poll(you, them))
    }

    @Test fun meterWantsTalkingNotAClick() {
        val v = VoiceMeter()
        v.add(ShortArray(CHUNK) { 20_000 })
        repeat(100) { v.add(ShortArray(CHUNK) { 40 }) }
        assertFalse(v.heard)
        repeat(5) { v.add(ShortArray(CHUNK) { 900 }) }
        assertTrue(v.heard)
    }

    @Test fun labelsWhoeverWasTalking() {
        val w = WhoSpoke()
        repeat(5) { w.add(1500, 60) }; assertEquals("You: ", w.take())
        repeat(5) { w.add(80, 2000) }; assertEquals("Them: ", w.take())
        w.add(1000, 1100); assertEquals("", w.take())
    }

    @Test fun picksTheBestWayThatWorks() {
        val onlyThem = EarResult(EarMode.SPLIT, you = false, them = true)
        val both = EarResult(EarMode.MIC, you = true, them = true)
        assertEquals(both, bestEars(listOf(onlyThem, both)))
        assertEquals(onlyThem, bestEars(listOf(onlyThem, EarResult(EarMode.MIXED, false, false))))
        assertNull(bestEars(listOf(EarResult(EarMode.SPLIT, you = true, them = false))))
    }
}
