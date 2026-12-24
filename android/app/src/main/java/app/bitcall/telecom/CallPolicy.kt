package app.bitcall.telecom

import android.content.Context
import android.os.SystemClock
import android.telecom.Call
import android.telecom.Connection
import app.bitcall.ai.BitAi
import app.bitcall.data.BitSettings
import app.bitcall.data.CallLogRepo
import app.bitcall.data.Contact
import app.bitcall.data.ContactLookup
import app.bitcall.data.ContactsRepo
import app.bitcall.data.Emergency
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/** One place that decides how an incoming call is treated; shared by screening and ringing. */
object CallPolicy {
    data class Decision(val reject: Boolean, val silence: Boolean, val enemy: Boolean, val reason: String?)

    val RING = Decision(reject = false, silence = false, enemy = false, reason = null)

    /** Everything known about a caller: who they are and what to do with the call. */
    data class Caller(val lookup: ContactLookup, val decision: Decision, val emergency: Boolean = false) {
        val contact: Contact? get() = lookup.contactOrNull
    }

    /** Used when looking the caller up took too long or failed: ring like any normal call. */
    val UNKNOWN_CALLER = Caller(ContactLookup.Unavailable(noPermission = false), RING)

    /**
     * The rules themselves. Pure, so they're unit-tested. When contacts couldn't be read the caller
     * may well be a friend, so nothing that depends on "not in your contacts" is applied.
     */
    fun rule(
        s: BitSettings, lookup: ContactLookup, emergency: Boolean, neverSpam: Boolean, flagged: Boolean,
        score: Int, verificationFailed: Boolean, minuteOfDay: Int,
    ): Decision {
        if (emergency) return Decision(false, false, false, "May be an emergency call-back")
        val stranger = lookup is ContactLookup.NotFound && !neverSpam
        val starred = lookup.contactOrNull?.starred == true
        // "Let favorites through" can't be honoured when contacts failed to load, so ring to be safe.
        // Without the contacts permission there are no known favorites: quiet hours stay quiet.
        val maybeFavorite = starred || (lookup is ContactLookup.Unavailable && !lookup.noPermission)
        val quiet = Settings.inDndWindow(minuteOfDay, s) && !(s.dndAllowFavorites && maybeFavorite)
        val enemy = stranger && (flagged || verificationFailed || score >= 70)
        return when {
            s.rejectSpam && stranger && flagged -> Decision(true, false, true, "Blocked spam")
            quiet -> Decision(false, true, enemy, "Quiet hours")
            s.silenceUnknown && stranger -> Decision(false, true, enemy, "Unknown caller silenced")
            else -> Decision(false, false, enemy, when {
                verificationFailed && stranger -> "Number may be spoofed"
                score >= 70 && stranger -> "Spam score $score"
                else -> null
            })
        }
    }

    // The screening service looks a caller up moments before the same call reaches the in-call service.
    private const val REUSE_MS = 30_000L
    private class Remembered(val caller: Caller, val at: Long)
    private val recent = ConcurrentHashMap<String, Remembered>()

    private fun numberOf(details: Call.Details) = details.handle?.schemeSpecificPart.orEmpty()
    private fun failed(details: Call.Details) = details.callerNumberVerificationStatus == Connection.VERIFICATION_STATUS_FAILED
    private fun callback(details: Call.Details) =
        details.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE) ||
            details.hasProperty(Call.Details.PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL)
    private fun key(details: Call.Details) = "${numberOf(details)}|${failed(details)}|${callback(details)}"

    /** What screening just found out about this caller, if it ran. Instant. */
    fun remembered(details: Call.Details): Caller? =
        recent[key(details)]?.takeIf { SystemClock.elapsedRealtime() - it.at < REUSE_MS }?.caller

    /** Looks the caller up (contacts, call history) and applies the rules. Never touches the main thread. */
    suspend fun resolve(context: Context, details: Call.Details): Caller = remembered(details) ?: withContext(Dispatchers.IO) {
        val number = numberOf(details)
        val emergency = callback(details) || Emergency.isNumber(context, number) || Emergency.calledRecently(context)
        Emergency.learnVoicemail(context)
        val lookup = ContactsRepo.find(context, number)
        val stranger = lookup is ContactLookup.NotFound
        val failed = failed(details)
        val score = if (stranger && !emergency) BitAi.spamScore(number, false, CallLogRepo.recent(context, 300), failed) else 0
        val now = Calendar.getInstance()
        val decision = rule(
            Settings.now, lookup, emergency, Emergency.neverSpam(number), Phone.isSpam(number), score, failed,
            now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE),
        )
        Caller(lookup, decision, emergency).also { c ->
            val t = SystemClock.elapsedRealtime()
            recent.values.removeAll { t - it.at >= REUSE_MS }
            // A failed look-up is worth trying again.
            if (lookup !is ContactLookup.Unavailable) recent[key(details)] = Remembered(c, t)
        }
    }
}
