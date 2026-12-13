package app.bitcall

import android.provider.CallLog
import app.bitcall.ai.BitAi
import app.bitcall.ai.RuleParser
import app.bitcall.data.BitSettings
import app.bitcall.data.CallEntry
import app.bitcall.data.Contact
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import app.bitcall.telecom.HoldDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private val contacts = listOf(
        Contact(1, "Mom", listOf("5551234567"), true, null),
        Contact(2, "Grandma Rose", listOf("5559990000"), true, null),
        Contact(3, "Dr. Patel Dentist", listOf("5550001111"), false, null),
    )

    @Test fun t9MatchesNamesAndNumbers() {
        assertTrue(Phone.t9Matches("666", "Mom", "5551234567"))       // M-O-M
        assertTrue(Phone.t9Matches("7673", "Grandma Rose", "555"))     // R-O-S-E word start
        assertTrue(Phone.t9Matches("1234", "Nobody", "555-123-4567"))  // number digits
        assertFalse(Phone.t9Matches("999", "Mom", "5551234567"))
    }

    @Test fun keyNormalisesFormats() {
        assertEquals(Phone.key("+1 (555) 123-4567"), Phone.key("5551234567"))
    }

    @Test fun parsesPlainLanguageQuestions() {
        val q = RuleParser.parse("who called me last week?", contacts)
        assertEquals(14, q.sinceDays); assertEquals(7, q.untilDays)
        assertTrue(CallLog.Calls.INCOMING_TYPE in q.types)

        val missed = RuleParser.parse("missed calls from grandma today", contacts)
        assertEquals("Grandma", missed.name)
        assertEquals(1, missed.sinceDays)
        assertTrue(CallLog.Calls.MISSED_TYPE in missed.types)

        val call = RuleParser.parse("call mom's cell", contacts)
        assertTrue(call.call); assertEquals("Mom", call.name)
    }

    @Test fun spamScoreFlagsPatterns() {
        val n = "+18885550199"
        val history = List(4) { CallEntry(it.toLong(), n, null, CallLog.Calls.MISSED_TYPE, 0, 0) }
        assertTrue(BitAi.spamScore(n, false, history) >= 50)
        assertEquals(0, BitAi.spamScore(n, true, history))
        assertTrue(BitAi.spamScore("5551112222", false, emptyList()) < 70)
    }

    @Test fun dndWindowWrapsMidnight() {
        val s = BitSettings(dndEnabled = true, dndStart = 22 * 60, dndEnd = 7 * 60)
        assertTrue(Settings.inDndWindow(23 * 60, s))
        assertTrue(Settings.inDndWindow(3 * 60, s))
        assertFalse(Settings.inDndWindow(12 * 60, s))
    }

    @Test fun holdDetectorIgnoresHoldMusic() {
        assertFalse(HoldDetector.isHuman("your call is important to us please continue to hold"))
        assertTrue(HoldDetector.isHuman("hi thanks for holding my name is Sam"))
    }

    @Test fun nudgesFavoritesNotCalledRecently() {
        val old = System.currentTimeMillis() - 22L * 86_400_000
        val calls = listOf(CallEntry(1, "5559990000", "Grandma Rose", CallLog.Calls.OUTGOING_TYPE, old, 120))
        assertEquals(listOf("You haven't called Grandma in 3 weeks."), BitAi.nudges(contacts, calls))
    }
}

class AudioRouteTest {
    private fun r(key: String, kind: app.bitcall.telecom.RouteKind, name: String, watch: Boolean = false) =
        app.bitcall.telecom.AudioRoute(key, kind, name, watch)
    private val ear = r("ear", app.bitcall.telecom.RouteKind.EARPIECE, "Phone")
    private val spk = r("spk", app.bitcall.telecom.RouteKind.SPEAKER, "Speaker")
    private val buds = r("id-1", app.bitcall.telecom.RouteKind.BLUETOOTH, "Pixel Buds")
    private val watch = r("id-2", app.bitcall.telecom.RouteKind.BLUETOOTH, "Galaxy Watch7", watch = true)
    private val P = app.bitcall.telecom.AudioPolicy
    private fun move(known: Set<String>, routes: List<app.bitcall.telecom.AudioRoute>, cur: app.bitcall.telecom.AudioRoute?, picked: Boolean = false, never: Set<String> = emptySet()) =
        P.autoMove(known, routes, cur, picked, true, never)

    @Test fun switchesToHeadphonesWhenTheyConnect() = assertEquals(buds, move(emptySet(), listOf(ear, spk, buds), spk))

    @Test fun neverAutoConnectsToAWatch() = assertEquals(null, move(emptySet(), listOf(ear, spk, watch), ear))

    @Test fun movesOffAWatchAndroidPicked() {
        assertEquals(buds, move(setOf(P.identity(buds), P.identity(watch)), listOf(ear, spk, buds, watch), watch))
        assertEquals(ear, move(setOf(P.identity(watch)), listOf(ear, spk, watch), watch))
    }

    @Test fun watchStaysIfUserPickedIt() = assertEquals(null, move(setOf(P.identity(watch)), listOf(ear, watch), watch, picked = true))

    @Test fun manualSwitchSticksEvenWhenIdsChange() {
        // Android re-issued the buds' id after the user chose Speaker: same name, so not "new".
        val budsNewId = r("id-99", app.bitcall.telecom.RouteKind.BLUETOOTH, "Pixel Buds")
        assertEquals(null, move(setOf(P.identity(buds)), listOf(ear, spk, budsNewId), spk, picked = true))
    }

    @Test fun respectsNeverAutoList() = assertEquals(null, move(emptySet(), listOf(ear, buds), ear, never = setOf("Pixel Buds")))

    @Test fun watchNamesAreRecognised() {
        listOf("Galaxy Watch7 (A1B2)", "Pixel Watch 3", "Fitbit Sense 2", "Garmin Venu 3").forEach { assertEquals(it, true, P.isWatchName(it)) }
        listOf("Pixel Buds Pro", "Galaxy Buds2", "AirPods Pro", "JBL Tune 510BT", "Car Kit").forEach { assertEquals(it, false, P.isWatchName(it)) }
    }
}

class RecentsExtrasTest {
    private val day = 86_400_000L
    private fun e(id: Long, number: String, type: Int, date: Long, dur: Long = 60, name: String? = null) =
        app.bitcall.data.CallEntry(id, number, name, type, date, dur)

    @Test fun groupsBackToBackCallsFromTheSameNumber() {
        val now = System.currentTimeMillis()
        val calls = listOf(
            e(1, "5551234567", 3, now), e(2, "+1 555 123 4567", 3, now - 1000), e(3, "5559990000", 2, now - 2000),
            e(4, "5551234567", 1, now - 3000),
        )
        val g = app.bitcall.ui.groupRepeats(calls)
        assertEquals(listOf(2, 1, 1), g.map { it.size })
    }

    @Test fun wrappedPicksTopCallersAndLongestCall() {
        val cal = java.util.Calendar.getInstance().apply { set(2026, 5, 1, 12, 0) } // a Monday
        val t = cal.timeInMillis
        val calls = listOf(
            e(1, "1", 2, t, 600, "Mom"), e(2, "1", 1, t + day * 7, 120, "Mom"), e(3, "2", 2, t, 3600, "Grandma"),
            e(4, "3", 3, t, 0, "Spam"),
        )
        val w = app.bitcall.data.WrappedStats.of(calls, 2026)
        assertEquals(4, w.calls)
        assertEquals("Mom" to 2, w.top.first())
        assertEquals("Grandma" to 3600L, w.longest)
        assertEquals("Monday", w.busiestDay)
        assertEquals(1, w.missed)
        assertTrue(w.shareText().contains("Top callers: Mom (2)"))
    }
}
