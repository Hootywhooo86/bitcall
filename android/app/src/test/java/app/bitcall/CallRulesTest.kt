package app.bitcall

import android.app.NotificationManager.INTERRUPTION_FILTER_ALL
import android.app.NotificationManager.INTERRUPTION_FILTER_NONE
import android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY
import android.app.NotificationManager.Policy.PRIORITY_SENDERS_ANY
import android.app.NotificationManager.Policy.PRIORITY_SENDERS_CONTACTS
import android.app.NotificationManager.Policy.PRIORITY_SENDERS_STARRED
import android.media.AudioManager
import app.bitcall.assist.ChipSound
import app.bitcall.assist.Sfx
import app.bitcall.data.BitSettings
import app.bitcall.data.Contact
import app.bitcall.data.ContactLookup
import app.bitcall.data.Emergency
import app.bitcall.telecom.CallPolicy
import app.bitcall.telecom.RingMode
import app.bitcall.telecom.RingPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRulesTest {
    private val strict = BitSettings(rejectSpam = true, silenceUnknown = true)
    private val night = BitSettings(dndEnabled = true, dndStart = 22 * 60, dndEnd = 7 * 60)
    private fun found(starred: Boolean) = ContactLookup.Found(Contact(1, "Mom", listOf("5551234567"), starred, null))
    private val broken = ContactLookup.Unavailable(noPermission = false)

    private fun rule(
        s: BitSettings, who: ContactLookup, emergency: Boolean = false, neverSpam: Boolean = false,
        flagged: Boolean = false, score: Int = 0, failed: Boolean = false, minute: Int = 12 * 60,
    ) = CallPolicy.rule(s, who, emergency, neverSpam, flagged, score, failed, minute)

    @Test fun strangersAreScreened() {
        assertTrue(rule(strict, ContactLookup.NotFound, flagged = true).reject)
        assertTrue(rule(strict, ContactLookup.NotFound).silence)
        assertTrue(rule(BitSettings(), ContactLookup.NotFound, score = 80).enemy)
    }

    @Test fun contactsNeverCountAsStrangers() {
        val d = rule(strict, found(false), flagged = true, score = 90, failed = true)
        assertFalse(d.reject || d.silence || d.enemy)
    }

    // A slow or broken contacts app must not turn friends into strangers.
    @Test fun unreadableContactsNeverSilenceOrReject() {
        val d = rule(strict, broken, flagged = true, score = 90)
        assertFalse(d.reject || d.silence || d.enemy)
        assertFalse(rule(night, broken, minute = 23 * 60).silence) // could be a favorite
    }

    @Test fun quietHoursStillWorkWithoutTheContactsPermission() {
        assertTrue(rule(night, ContactLookup.Unavailable(noPermission = true), minute = 23 * 60).silence)
        assertTrue(rule(night, found(false), minute = 23 * 60).silence)
        assertFalse(rule(night, found(true), minute = 23 * 60).silence)
    }

    @Test fun anEmergencyCallBackAlwaysRings() {
        val d = rule(strict.copy(dndEnabled = true, dndStart = 0, dndEnd = 1439), ContactLookup.NotFound, emergency = true, flagged = true, score = 100, failed = true)
        assertFalse(d.reject || d.silence || d.enemy)
    }

    @Test fun voicemailIsNeverSpam() {
        assertFalse(rule(strict, ContactLookup.NotFound, neverSpam = true, score = 90).let { it.reject || it.enemy })
        assertTrue(Emergency.neverSpam("voicemail"))
        assertTrue(Emergency.neverSpam("911"))
        assertFalse(Emergency.neverSpam("5551239110"))
        assertFalse(Emergency.neverSpam(""))
    }

    @Test fun emergencyWindowLastsAnHour() {
        val t = 1_000_000_000L
        assertFalse(Emergency.withinWindow(0, t))
        assertTrue(Emergency.withinWindow(t, t + 59 * 60_000))
        assertFalse(Emergency.withinWindow(t, t + 60 * 60_000))
        assertTrue(Emergency.withinWindow(t, t - 60_000)) // clock set back
    }

    @Test fun waitingCallerRingsOnceTheOtherCallIsGone() {
        assertEquals(RingMode.BEEP, RingMode.of(ringing = true, silenced = false, busy = true))
        assertEquals(RingMode.RING, RingMode.of(ringing = true, silenced = false, busy = false))
        assertEquals(RingMode.NONE, RingMode.of(ringing = true, silenced = true, busy = false))
        assertEquals(RingMode.NONE, RingMode.of(ringing = true, silenced = true, busy = true))
        assertEquals(RingMode.NONE, RingMode.of(ringing = false, silenced = false, busy = true))
    }

    @Test fun androidsOwnDndVerdictWins() {
        val p = INTERRUPTION_FILTER_PRIORITY
        assertEquals(RingPlan.RINGTONE, RingPlan.plan(p, starred = false, allowFavorites = true, suppressed = false, emergency = false))
        assertEquals(RingPlan.SILENT, RingPlan.plan(p, starred = false, allowFavorites = true, suppressed = true, emergency = false))
        assertEquals(RingPlan.ALARM, RingPlan.plan(p, starred = true, allowFavorites = true, suppressed = true, emergency = false))
        assertEquals(RingPlan.SILENT, RingPlan.plan(p, starred = true, allowFavorites = false, suppressed = true, emergency = false))
        // Android saying "this caller may ring" is no reason to use the ringtone: DND can still mute it.
        assertEquals(RingPlan.ALARM, RingPlan.plan(p, starred = true, allowFavorites = true, suppressed = false, emergency = false))
        assertEquals(RingPlan.ALARM, RingPlan.plan(p, starred = true, allowFavorites = true, suppressed = null, emergency = false))
        assertEquals(RingPlan.ALARM, RingPlan.plan(p, starred = false, allowFavorites = true, suppressed = false, emergency = true))
        assertEquals(RingPlan.RINGTONE, RingPlan.plan(INTERRUPTION_FILTER_ALL, starred = true, allowFavorites = true, suppressed = false, emergency = false))
        assertEquals(RingPlan.ALARM, RingPlan.plan(INTERRUPTION_FILTER_NONE, starred = false, allowFavorites = false, suppressed = true, emergency = true))
        assertEquals(RingPlan.RINGTONE, RingPlan.plan(INTERRUPTION_FILTER_ALL, starred = false, allowFavorites = false, suppressed = null, emergency = false))
        assertEquals(RingPlan.SILENT, RingPlan.plan(p, starred = false, allowFavorites = true, suppressed = null, emergency = false))
    }

    @Test fun readsTheDndRulesOnAndroid11() {
        fun s(calls: Boolean, who: Int, contact: Boolean, star: Boolean) = RingPlan.policySuppresses(INTERRUPTION_FILTER_PRIORITY, calls, who, contact, star)
        assertEquals(true, s(false, PRIORITY_SENDERS_ANY, true, true))
        assertEquals(false, s(true, PRIORITY_SENDERS_ANY, false, false))
        assertEquals(false, s(true, PRIORITY_SENDERS_CONTACTS, true, false))
        assertEquals(true, s(true, PRIORITY_SENDERS_CONTACTS, false, false))
        assertEquals(true, s(true, PRIORITY_SENDERS_STARRED, true, false))
        assertNull(RingPlan.policySuppresses(INTERRUPTION_FILTER_ALL, true, PRIORITY_SENDERS_ANY, true, true))
        assertEquals(true, RingPlan.policySuppresses(INTERRUPTION_FILTER_NONE, true, PRIORITY_SENDERS_ANY, true, true))
    }

    @Test fun gameSoundsKnowWhenToKeepQuiet() {
        assertTrue(Sfx.allowed(true, AudioManager.RINGER_MODE_NORMAL, false))
        assertFalse(Sfx.allowed(false, AudioManager.RINGER_MODE_NORMAL, false))
        assertFalse(Sfx.allowed(true, AudioManager.RINGER_MODE_VIBRATE, false))
        assertFalse(Sfx.allowed(true, AudioManager.RINGER_MODE_NORMAL, true))
    }

    // Contacts remember their tune by position.
    @Test fun oldTunesKeepTheirPlace() {
        assertEquals(
            listOf("Classic", "Coin Rush", "Dungeon", "Boss Theme", "Victory", "Lullaby", "Starlight", "Sewer Run", "Victory Lap", "Final Boss"),
            ChipSound.TUNES.map { it.first },
        )
    }
}
