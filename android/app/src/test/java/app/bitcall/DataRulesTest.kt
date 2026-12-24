package app.bitcall

import android.provider.CallLog
import app.bitcall.ai.BitAi
import app.bitcall.ai.RuleParser
import app.bitcall.data.BitSettings
import app.bitcall.data.CallEntry
import app.bitcall.data.CallMemo
import app.bitcall.data.Contact
import app.bitcall.data.NotesStore
import app.bitcall.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataRulesTest {
    private fun e(id: Long, number: String, type: Int, dur: Long = 0) = CallEntry(id, number, null, type, id, dur)

    @Test fun decliningIsNotMissing() {
        assertTrue(e(1, "1", CallLog.Calls.MISSED_TYPE).missed)
        val d = e(1, "1", CallLog.Calls.REJECTED_TYPE)
        assertFalse(d.missed); assertTrue(d.declined)
        assertEquals(setOf(CallLog.Calls.MISSED_TYPE), RuleParser.parse("missed calls", emptyList()).types)
        assertEquals(setOf(CallLog.Calls.REJECTED_TYPE), RuleParser.parse("calls I declined", emptyList()).types)
    }

    @Test fun bulkSpamScoresMatchTheOneByOneScores() {
        val calls = List(4) { e(it.toLong(), "+18885550199", CallLog.Calls.MISSED_TYPE) } +
            e(5, "888-555-0199", CallLog.Calls.MISSED_TYPE) + e(6, "5551234567", CallLog.Calls.MISSED_TYPE) + e(7, "", CallLog.Calls.MISSED_TYPE)
        val contacts = listOf(Contact(1, "Mom", listOf("+1 555 123 4567"), false, null))
        val bulk = BitAi.spamScores(calls, contacts)
        assertEquals(calls.map { it.number }.toSet(), bulk.keys)
        assertEquals(0, bulk["5551234567"])
        listOf("+18885550199", "888-555-0199", "").forEach { assertEquals(it, BitAi.spamScore(it, false, calls), bulk[it]) }
    }

    @Test fun onlyChangedSettingsAreWritten() {
        val a = BitSettings()
        assertEquals(emptySet<String>(), Settings.changedKeys(a, a.copy()))
        assertEquals(setOf("crt", "defaultTune"), Settings.changedKeys(a, a.copy(crt = false, defaultTune = 3)))
    }

    /** A new setting that's forgotten in the save list would silently reset on every restart. */
    @Test fun everySettingIsSaved() {
        val fields = BitSettings::class.java.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) || it.isSynthetic }.map { it.name }.toSet()
        assertEquals(fields, Settings.savedKeys)
    }

    private fun memo(id: String, number: String, start: Long, notes: String = "x") = CallMemo(id, number, null, start, notes)

    @Test fun notesMadeWhileLoadingSurvive() {
        val merged = NotesStore.mergeLoaded(listOf(memo("a", "1", 1, "old"), memo("b", "2", 2)), listOf(memo("a", "1", 1, "new"), memo("c", "3", 3)))
        assertEquals(listOf("b", "a", "c"), merged.map { it.id })
        assertEquals("new", merged.first { it.id == "a" }.notes)
    }

    @Test fun privateCallersShareNoNotes() {
        assertTrue(NotesStore.forNumber("").isEmpty())
        assertTrue(NotesStore.forNumber(null).isEmpty())
        val memos = listOf(memo("a", "", 1_000_000), memo("b", "5551234567", 1_000_000))
        assertEquals("a", NotesStore.matchIn(memos, "", 1_010_000)?.id) // only the very same call
        assertNull(NotesStore.matchIn(memos, "", 9_000_000))
        assertEquals("b", NotesStore.matchIn(memos, "+1 555 123 4567", 1_010_000)?.id)
    }
}
