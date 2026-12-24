package app.bitcall.game

import app.bitcall.data.CallEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BitTalkTest {
    private val now = 1_780_000_000_000

    @Test fun openMissedForgetsAnsweredDeclinedAndOldOnes() {
        fun c(n: String, type: Int, hoursAgo: Int, sec: Long = 0) = CallEntry(hoursAgo.toLong(), n, null, type, now - hoursAgo * 3_600_000L, sec)
        val calls = listOf(c("7805550001", 3, 2), c("7805550001", 3, 3), c("7805550002", 3, 5), c("7805550002", 2, 1, 90), c("7805550003", 5, 1), c("7805550004", 3, 30))
        assertEquals(1, BitTalk.openMissed(calls, now))
        assertEquals(0, BitTalk.openMissed(emptyList(), now))
    }

    @Test fun neverScolds() {
        val bad = listOf("sad", "lonely", "forgot", "streak", "lost", "haven't", "should have", "disappoint")
        val saves = listOf(GameSave(), GameSave(xp = 9000, coins = 900, day = DayState(1, QUESTS.keys.map { Quest(it, label = "Mom Smith") })), GameSave(day = DayState(1, listOf(Quest("star", done = true)))))
        for (s in saves) for (m in 0..3) for (h in 0..23) for (t in 0..12) {
            val line = BitTalk.line(s, m, h, t)
            assertTrue(line, line.isNotBlank() && bad.none { it in line.lowercase() })
        }
    }
}
