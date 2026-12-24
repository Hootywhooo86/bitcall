package app.bitcall.game

import app.bitcall.data.BitSettings
import app.bitcall.data.CallEntry
import app.bitcall.data.CallMemo
import app.bitcall.data.Contact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class GameRulesTest {
    private val zone = ZoneId.of("America/Edmonton")
    private val IN = 1
    private val OUT = 2
    private val MISSED = 3
    private val mom = "7805550001"

    private fun at(d: Int, h: Int, m: Int = 0, month: Int = 6, z: ZoneId = zone) = LocalDateTime.of(2026, month, d, h, m).atZone(z).toInstant().toEpochMilli()
    private var ids = 0L
    private fun call(date: Long, sec: Long = 60, number: String = mom, type: Int = OUT) = CallEntry(++ids, number, null, type, date, sec)
    private fun input(now: Long, calls: List<CallEntry> = emptyList(), contacts: List<Contact> = emptyList(), events: Set<String> = emptySet(), settings: BitSettings = BitSettings(), z: ZoneId = zone) =
        GameInput(now, z, calls, contacts, settings = settings, events = events)
    private fun contact(id: Long, name: String, number: String, starred: Boolean = false) = Contact(id, name, listOf(number), starred, null)

    /** A new phone: imported on Monday 1 June 2026 at 8:00 with an empty log. */
    private fun fresh() = reduce(GameSave(), input(at(1, 8)))
    private fun withQuests(s: GameSave, vararg q: Quest) = s.copy(day = s.day!!.copy(quests = q.toList(), start = Snapshot(style = "PIXEL_NIGHT|CITY|,,,")))
    private fun once(s: GameSave, i: GameInput): GameSave { val a = reduce(s, i); assertEquals(a, reduce(a, i)); return a }

    @Test fun levelCurve() {
        assertEquals(listOf(0, 60, 360, 1260, 4560, 9860, 26460), listOf(1, 2, 5, 10, 20, 30, 50).map(::totalXpFor))
        for (l in 1..50) { assertEquals(l, levelFor(totalXpFor(l))); if (l > 1) assertEquals(l - 1, levelFor(totalXpFor(l) - 1)) }
        assertEquals(50, levelFor(Int.MAX_VALUE)); assertEquals(10 to 80, levelProgress(70))
    }

    @Test fun reducingTwiceChangesNothing() {
        val contacts = listOf(contact(1, "Mom", mom, true), contact(2, "Lee", "7805550002"))
        val calls = (1..20).flatMap { listOf(call(at(it, 10), 400), call(at(it, 11), 30, "780555100$it"), call(at(it, 12), 0, "7805550002", MISSED)) }
        var s = GameSave()
        for (d in 1..25) s = once(s, input(at(d, 13), calls.filter { it.date <= at(d, 13) }, contacts, setOf("recents_opened", "year_opened", "voicemail_played:$d", "ring_check_done")))
        assertTrue(s.xp > 0)
        assertEquals(40, s.counters.conversations)
    }

    @Test fun clearingTheLogNeverLowersAnything() {
        val calls = (1..10).map { call(at(it, 10), 1300) }
        val before = reduce(reduce(GameSave(), input(at(1, 8))), input(at(10, 12), calls))
        val after = reduce(before, input(at(10, 13)))
        assertEquals(before.xp, after.xp); assertEquals(before.counters, after.counters); assertEquals(before.achievements, after.achievements)
        assertEquals(before.coins, after.coins)
        // ...and restoring the rows doesn't pay again.
        assertEquals(before.xp, reduce(after, input(at(10, 14), calls)).xp)
    }

    @Test fun countsFarMoreThan300Calls() {
        val calls = (0 until 900).map { call(at(1, 9) + it * 60_000L, 25, "780555%04d".format(it % 7)) }
        val s = once(fresh(), input(at(2, 9), calls))
        assertEquals(900, s.counters.conversations)
        assertEquals(7, s.people.size)
    }

    @Test fun conversationRules() {
        assertTrue(isConversation(call(1, 20)))
        assertFalse(isConversation(call(1, 19)))
        assertFalse(isConversation(call(1, 90, type = MISSED)))
        assertFalse(isConversation(call(1, 90, number = "")))
        assertFalse(isConversation(call(1, 90, number = "911")))
        assertFalse(isConversation(call(1, 90), spam = setOf(mom)))
        assertFalse(isConversation(call(1, 90), ignored = setOf(mom)))
        assertTrue(isConversation(call(1, 90, type = IN)))
        assertEquals(listOf(0, 10, 10, 15, 15, 25, 25), listOf(19L, 20, 299, 300, 1199, 1200, 9999).map(::callTier))
    }

    @Test fun redialingPaysNothingAndOnlyImprovementIsPaid() {
        val s0 = withQuests(fresh())
        val unanswered = (0 until 40).map { call(at(1, 9, it), 0) }
        assertEquals(0, reduce(s0, input(at(1, 10), unanswered)).xp)
        val a = reduce(s0, input(at(1, 10), listOf(call(at(1, 9), 60)))); assertEquals(10, a.xp)
        val b = reduce(a, input(at(1, 11), listOf(call(at(1, 10), 60)))); assertEquals(10, b.xp)
        val c = reduce(b, input(at(1, 13), listOf(call(at(1, 12), 400)))); assertEquals(15, c.xp)
        val d = reduce(c, input(at(1, 15), listOf(call(at(1, 14), 5000)))); assertEquals(25, d.xp)
        assertEquals(4, d.counters.conversations)
    }

    @Test fun fivePeopleADay() {
        val s = reduce(withQuests(fresh()), input(at(1, 12), (1..8).map { call(at(1, 9, it), 60, "780555000$it") }))
        assertEquals(50, s.xp)
        assertEquals(8, s.people.size)
    }

    @Test fun cardRewardEqualsReducerReward() {
        var s = withQuests(fresh())
        var t = at(1, 9)
        for ((sec, who) in listOf(10L to mom, 25L to mom, 40L to mom, 310L to mom, 1300L to "7805550002", 60L to "911", 30L to "7805550003", 30L to "7805550004", 30L to "7805550005", 30L to "7805550006", 1300L to mom)) {
            val shown = previewCallXp(s, sec, who, t, zone)
            val next = reduce(s, input(t + 1000, listOf(call(t, sec, who))))
            assertEquals("$sec s with $who", shown ?: 0, next.xp - s.xp)
            s = next; t += 1_800_000
        }
    }

    @Test fun eveningCallsBelongToTheLocalDay() {
        val utc7 = ZoneId.of("America/Phoenix")
        val eve = at(1, 21, z = utc7)
        val s = reduce(withQuests(reduce(GameSave(), input(at(1, 8, z = utc7), z = utc7))), input(eve + 60_000, listOf(call(eve)), z = utc7))
        assertEquals(setOf(localDay(at(1, 12, z = utc7), utc7)), s.week!!.litDays)
        assertEquals(localDay(eve, utc7) + 1, localDay(eve, ZoneId.of("UTC")))
    }

    @Test fun daylightSavingDays() {
        // Clocks go forward on 8 March 2026 and back on 1 November.
        for ((d, m) in listOf(8 to 3, 1 to 11)) {
            val day = localDay(at(d, 12, month = m), zone)
            assertEquals(day, localDay(at(d, 0, 5, m), zone)); assertEquals(day, localDay(at(d, 23, 55, m), zone))
        }
        assertEquals(localDay(at(1, 12), zone), weekStart(localDay(at(7, 12), zone)))
        assertEquals(localDay(at(8, 12), zone), weekStart(localDay(at(8, 12), zone)))
    }

    @Test fun travelDoesNotPayTwice() {
        // Just after midnight in Tokyo it's still the day before in Edmonton.
        val tokyo = ZoneId.of("Asia/Tokyo")
        val home = withQuests(reduce(GameSave(), input(at(2, 0, 10, z = tokyo), z = tokyo)))
        val a = reduce(home, input(at(2, 1, z = tokyo), listOf(call(at(2, 0, 30, z = tokyo))), z = tokyo))
        val later = at(2, 2, z = tokyo)
        assertTrue(localDay(later, zone) < localDay(later, tokyo))
        val b = once(a, input(later + 60_000, listOf(call(later)), z = zone))
        assertEquals(a.xp, b.xp)
        assertEquals(a.day!!.epochDay, b.day!!.epochDay)
        assertEquals(a.day!!.quests, b.day!!.quests)
    }

    @Test fun emptyLogThenRealLogGivesNoFanfare() {
        val calls = (1..60).map { call(at(1, 7) - it * 7_200_000L, 700, "780555%04d".format(it)) }
        val first = reduce(GameSave(), input(at(1, 8)))
        val s = once(first, input(at(1, 8, 1), calls))
        assertEquals(emptyList<String>(), s.pending)
        assertEquals(0, s.coins)
        assertTrue(levelFor(s.xp) > 1)
        assertTrue("chatterbox" in s.achievements)
        assertEquals(60, s.counters.conversations)
    }

    @Test fun importIsQuietAndKeepsTheOldLevel() {
        val calls = (1..100).map { call(at(1, 7) - it * 86_400_000L, 700) }
        val i = GameInput(at(1, 8), zone, calls, legacyLevel = 14)
        val s = once(GameSave(), i)
        assertEquals(14, levelFor(s.xp)); assertEquals(0, s.coins); assertTrue(s.pending.isEmpty())
        assertTrue("first_hello" in s.achievements && "level_10" in s.achievements)
        assertEquals(20, levelFor(reduce(GameSave(), i.copy(legacyLevel = 40)).xp))
        assertEquals(34, s.seenCalls.size)
    }

    @Test fun firstHelloCelebratesForANewUser() {
        val s = reduce(withQuests(fresh()), input(at(1, 10), listOf(call(at(1, 9)))))
        assertEquals(listOf("ach:first_hello"), s.pending)
        assertEquals(25, s.coins)
        assertTrue(shown(s, "ach:first_hello").pending.isEmpty())
        // Seen or not, it never comes back.
        assertTrue(once(shown(s, "ach:first_hello"), input(at(1, 11))).pending.isEmpty())
    }

    @Test fun levelUpPaysAndIsQueuedOnce() {
        val s = reduce(withQuests(fresh()).copy(xp = 55), input(at(1, 10), listOf(call(at(1, 9)))))
        assertTrue("level:2" in s.pending); assertEquals(50, s.coins) // 25 level + 25 First Hello
        val t = reduce(s.copy(xp = 135), input(at(1, 12), listOf(call(at(1, 11), 60, "7805550002"))))
        assertEquals(listOf("level:3"), t.pending.filter { it.startsWith("level:") })
    }

    @Test fun clockRollback() {
        val calls = listOf(call(at(3, 9)))
        val s = reduce(fresh(), input(at(3, 10), calls))
        val back = once(s, input(at(2, 10), calls))
        assertEquals(s.day, back.day); assertEquals(s.xp, back.xp); assertEquals(s.coins, back.coins)
        // A clock years ahead must not freeze the game once it's set right.
        val future = LocalDateTime.of(2031, 1, 1, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val far = reduce(s, input(future, calls + call(future - 60_000)))
        val home = once(far, input(at(4, 10), calls))
        assertEquals(far.xp, home.xp)
        assertEquals(localDay(at(4, 10), zone), home.day!!.epochDay)
        val next = reduce(home, input(at(5, 10), calls + call(at(5, 9), 60, "7805550009")))
        assertEquals(localDay(at(5, 10), zone), next.day!!.epochDay)
        assertTrue(next.xp > home.xp)
    }

    @Test fun questsPayOnceAndAllThreeGiveABonus() {
        val s0 = withQuests(fresh(), Quest("pat_bit"), Quest("look_back"), Quest("restyle"))
        val a = once(s0, input(at(1, 9), events = setOf("year_opened")))
        assertEquals(15, a.xp); assertEquals(10, a.coins); assertEquals(1, a.counters.litDays)
        assertEquals(a.xp, reduce(a, input(at(1, 10), events = setOf("year_opened"))).xp)
        val b = reduce(pat(a), input(at(1, 11)))
        assertEquals(30, b.xp); assertFalse(b.day!!.bonusPaid)
        val c = once(equip(buy(b, "head_cap"), "place_city"), input(at(1, 12)))
        assertEquals(55, c.xp) // 45 + 10 bonus
        assertTrue(c.day!!.bonusPaid); assertEquals(1, c.counters.perfectDays); assertTrue("perfect_day" in c.achievements)
        val d = once(equip(c, "head_cap"), input(at(1, 13)))
        assertEquals(c.xp, d.xp); assertEquals(3, d.counters.questsDone)
    }

    @Test fun catchUpCountsEitherDirection() {
        val m = contact(1, "Mom", mom, true)
        val old = call(at(1, 9) - 20 * 86_400_000L, 300)
        val s = reduce(GameSave(), input(at(1, 10), listOf(old), listOf(m)))
        val q = s.day!!.quests.first { it.id == "catch_up" }
        assertEquals("Mom", q.label)
        val short = reduce(s, input(at(1, 11), listOf(old, call(at(1, 10, 30), 30, type = IN)), listOf(m)))
        assertEquals(0, short.counters.catchUps)
        val done = once(s, input(at(1, 11), listOf(old, call(at(1, 10, 30), 70, type = IN)), listOf(m)))
        assertEquals(1, done.counters.catchUps); assertTrue("long_time" in done.achievements)
        // Not suggested again within a week, nor right after talking.
        assertTrue(reduce(s, input(at(2, 10), listOf(old), listOf(m))).day!!.quests.none { it.id == "catch_up" })
        assertTrue(reduce(GameSave(), input(at(1, 22), listOf(old), listOf(m))).day!!.quests.none { it.id == "catch_up" })
    }

    @Test fun returnCallNeedsALaterAnswer() {
        val m = contact(1, "Mom", mom)
        val earlier = call(at(1, 7), 60)
        val missed = call(at(1, 8), 0, type = MISSED)
        val s = reduce(GameSave(), input(at(1, 9), listOf(earlier, missed), listOf(m)))
        assertTrue(s.day!!.quests.any { it.id == "return_call" && !it.done })
        assertEquals(1, reduce(s, input(at(1, 10), listOf(earlier, missed, call(at(1, 9, 30), 25)), listOf(m))).counters.callsReturned)
        assertEquals(1, reduce(s, input(at(1, 10), listOf(earlier, missed), listOf(m), setOf("text:$mom"))).counters.callsReturned)
        assertEquals(0, reduce(s, input(at(1, 10), listOf(earlier, missed), listOf(m), setOf("text:7805559999"))).counters.callsReturned)
        // Declined calls aren't missed calls.
        assertTrue(eligibleQuests(GameSave(), input(at(1, 9), listOf(call(at(1, 8), 0, type = 5)), listOf(m))).none { it.id == "return_call" || it.id == "clear_missed" })
    }

    @Test fun anEveningCallStillFinishesYesterdaysQuest() {
        val m = contact(1, "Mom", mom, true)
        val old = call(at(1, 9) - 20 * 86_400_000L, 300)
        val s = reduce(GameSave(), input(at(1, 10), listOf(old), listOf(m)))
        val next = once(s, input(at(2, 9), listOf(old, call(at(1, 21), 600)), listOf(m)))
        assertEquals(1, next.counters.catchUps)
        assertEquals(localDay(at(2, 9), zone), next.day!!.epochDay)
        // A call made today doesn't finish yesterday's.
        assertEquals(0, reduce(s, input(at(2, 9), listOf(old, call(at(2, 8), 600)), listOf(m))).counters.catchUps)
    }

    @Test fun threeQuestsEveryDayAtMostOneSocialAndOneSetup() {
        val people = (1..12).map { contact(it.toLong(), "P$it", "780555%04d".format(it), it < 4) }
        for (d in 1..28) for (contacts in listOf(emptyList(), people)) {
            val i = input(at(d, 10), listOf(call(at(d, 9), 0, "7805550007", MISSED), call(at(d, 8), 90, "7805559999"), call(at(d, 7), 90, "7805559999")), contacts)
            val q = pickQuests(eligibleQuests(GameSave(), i), d * 31L)
            assertEquals(3, q.size); assertEquals(3, q.map { it.id }.toSet().size)
            val kinds = q.map { QUESTS.getValue(it.id).kind }
            assertTrue(kinds.count { it == QuestKind.SOCIAL } <= 1 && kinds.count { it == QuestKind.SETUP } <= 1 && QuestKind.EASY in kinds)
            assertEquals(q, pickQuests(eligibleQuests(GameSave(), i), d * 31L))
        }
    }

    @Test fun oneSwapADay() {
        val i = input(at(1, 9), contacts = listOf(contact(1, "Mom", mom, true)))
        val s = reduce(GameSave(), i)
        val a = reroll(s, 1, i)
        assertTrue(a.day!!.rerolled); assertTrue(a.day!!.quests[1].id != s.day!!.quests[1].id)
        assertEquals(3, a.day!!.quests.map { it.id }.toSet().size)
        assertEquals(a, reroll(a, 0, i)); assertEquals(a, once(a, i))
        assertFalse(reduce(a, input(at(2, 9))).day!!.rerolled)
    }

    @Test fun threeLitDaysOpenTheChestOnceAWeek() {
        var s = withQuests(fresh())
        for (d in 1..7) s = withQuests(reduce(withQuests(s), input(at(d, 12), listOf(call(at(d, 9))))))
        assertEquals(1, s.counters.weekChests); assertEquals(7, s.counters.litDays); assertEquals(7 * 10 + 20, s.xp)
        s = reduce(s, input(at(8, 12), listOf(call(at(8, 9)))))
        assertEquals(1, s.week!!.litDays.size); assertFalse(s.week!!.chestPaid)
    }

    @Test fun shop() {
        val poor = fresh().copy(xp = totalXpFor(20), coins = 39)
        assertEquals(poor, buy(poor, "head_party"))
        assertEquals(fresh(), buy(fresh().copy(coins = 0), "head_wizard"))
        val rich = poor.copy(coins = 1000)
        val a = buy(rich, "head_party")
        assertEquals(960, a.coins); assertEquals("head_party", a.outfit[Slot.HEAD]); assertEquals(40, a.counters.coinsSpent)
        assertEquals(a, buy(a, "head_party"))
        assertNull(equip(a, "head_party").outfit[Slot.HEAD])
        assertEquals(a, equip(a, "head_crown")) // not owned
        assertEquals("FOREST", buy(rich, "place_forest").place)
        assertEquals("CITY", equip(buy(rich, "place_forest"), "place_city").place)
        assertTrue("tune_boss" in buy(rich, "tune_boss").owned)
        assertEquals(buy(rich, "nope"), rich)
        val full = listOf("face_glasses", "body_scarf", "held_flower").fold(a, ::buy)
        assertTrue("dressed_up" in reduce(full, input(at(1, 9))).achievements)
    }

    @Test fun patsCountFiveADay() {
        var s = fresh()
        repeat(12) { s = pat(s) }
        assertEquals(5, s.counters.pats)
        s = reduce(s, input(at(2, 9)))
        assertEquals(6, pat(s).counters.pats)
    }

    @Test fun ownNotesOnly() {
        fun m(notes: String, transcript: String = "") = CallMemo("1", mom, null, at(1, 9), notes, transcript)
        assertTrue(hasOwnNotes(m("Bring cake")))
        assertFalse(hasOwnNotes(m("✨ SUMMARY\nThey talked"))); assertFalse(hasOwnNotes(m("hello there", "hello there"))); assertFalse(hasOwnNotes(m("")))
        val s = fresh()
        val i = input(at(1, 10)).copy(memos = listOf(m("Bring cake")))
        assertEquals(1, once(s, i).notedMemos.size)
        assertEquals(1, reduce(reduce(s, i), i.copy(memos = listOf(m("Bring two cakes")))).notedMemos.size)
    }

    @Test fun resetStartsOverWithoutReimporting() {
        val calls = (1..30).map { call(at(1, 7) - it * 3_600_000L, 700) }
        val s = once(freshStart(at(1, 8)), input(at(1, 9), calls))
        assertEquals(0, s.xp); assertEquals(0, s.counters.conversations); assertEquals(1, levelFor(s.xp))
        assertTrue("ach:first_hello" in reduce(s, input(at(1, 12), calls + call(at(1, 11)))).pending)
    }

    @Test fun trophiesAndShopAreWellFormed() {
        assertEquals(24, TROPHIES.map { it.id }.toSet().size)
        assertEquals(1100, TROPHIES.sumOf { it.coins })
        assertEquals(SHOP.size, SHOP.map { it.id }.toSet().size)
        assertEquals(listOf("6", "7", "8", "9"), SHOP.filter { it.type == ItemType.TUNE }.map { it.ref })
        TROPHIES.forEach { assertEquals(0, it.progress(GameSave()).coerceAtMost(0)); assertNotNull(trophy(it.id)) }
    }
}
