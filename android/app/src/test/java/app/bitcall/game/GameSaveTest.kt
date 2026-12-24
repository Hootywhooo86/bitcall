package app.bitcall.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GameSaveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val full = GameSave(
        importedAt = 5, xp = 1234, coins = 77, counters = Counters(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12),
        people = setOf("7805550001"), lastTalk = mapOf("7805550001" to 1_760_000_000_000), seenCalls = setOf("1760000000000:7805550001"), watermark = 99,
        paid = mapOf(20500 to mapOf("7805550001" to 15)), lastPaidAt = 1_760_000_000_001, notedMemos = setOf("m1"), lastRingCheck = 8,
        day = DayState(20500, listOf(Quest("catch_up", "4", "Zoë \"Z\"", 6, true), Quest("pat_bit")), true, false, setOf("pat", "pat:1"), Snapshot(1, 2, 3, 4, 5, "a|b|c")),
        week = WeekState(20497, setOf(20498, 20500), true), catchUpShown = mapOf(4L to 20500), achievements = mapOf("first_hello" to 7L),
        owned = setOf("head_cap"), outfit = mapOf(Slot.HEAD to "head_cap"), place = "FOREST", pending = listOf("level:7", "ach:first_hello"),
    )

    @Test fun roundTrip() {
        assertEquals(full, GameCodec.decode(GameCodec.encode(full)))
        assertEquals(GameSave(), GameCodec.decode(GameCodec.encode(GameSave())))
    }

    @Test fun missingAndUnknownFieldsAreFine() {
        assertEquals(GameSave(xp = 60), GameCodec.decode("""{"version":1,"xp":60}"""))
        val s = GameCodec.decode("""{"version":9,"xp":60,"pet":{"a":1},"outfit":{"TAIL":"x","HEAD":"head_cap"},"day":{"epochDay":3,"quests":[{"id":"from_the_future"},{"id":"pat_bit","zz":1}]}}""")
        assertEquals(mapOf(Slot.HEAD to "head_cap"), s.outfit)
        assertEquals(listOf(Quest("pat_bit")), s.day!!.quests)
    }

    @Test fun savesAndLoads() {
        val f = SaveFile(tmp.root)
        assertEquals(GameSave(), f.load())
        assertTrue(f.write(full)); assertEquals(full, SaveFile(tmp.root).load())
        assertTrue(f.write(full.copy(xp = 2000))); assertEquals(2000, f.load().xp)
    }

    @Test fun damagedSaveIsSetAside() {
        for ((n, bad) in listOf("{\"xp\":12", "", "[]", "{}").withIndex()) {
            val dir = tmp.newFolder("d$n")
            File(dir, "game.json").writeText(bad)
            assertEquals(GameSave(), SaveFile(dir).load())
            assertEquals(bad, File(dir, "game.corrupt.json").readText())
            assertFalse(File(dir, "game.json").exists())
            // A second accident keeps both.
            File(dir, "game.json").writeText("nope"); SaveFile(dir).load()
            assertEquals(bad, File(dir, "game.corrupt.json").readText()); assertEquals(2, dir.listFiles()!!.count { "corrupt" in it.name })
        }
    }
}
