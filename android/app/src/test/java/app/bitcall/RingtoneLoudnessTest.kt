package app.bitcall

import app.bitcall.assist.ChipSound
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class RingtoneLoudnessTest {
    /** Ringtones once came out at about a third of full strength and were hard to hear. */
    @Test fun `every tune uses nearly the full volume`() {
        ChipSound.TUNES.forEachIndexed { i, (name, _) ->
            val notes = ChipSound.tunePcm(i).filter { it.toInt() != 0 }.map { it / 32767.0 }
            assertTrue("$name peak", notes.maxOf { abs(it) } > 0.9)
            val average = notes.average()
            assertTrue("$name strength", sqrt(notes.sumOf { (it - average) * (it - average) } / notes.size) > 0.55)
        }
    }
}
