package app.bitcall.data

import android.content.Context
import android.os.SystemClock
import android.telephony.TelephonyManager
import kotlin.math.abs

/**
 * Emergency numbers, and the hour after calling one. 911 often calls back from an ordinary,
 * unknown number: such a call must never be rejected, silenced or badged as spam.
 */
object Emergency {
    const val CALLBACK_WINDOW_MS = 60 * 60 * 1000L

    /** Known everywhere, for when the phone can't be asked. */
    private val COMMON = setOf("911", "112", "999", "000", "110", "119", "118", "108")

    @Volatile private var voicemailKeys = emptySet<String>()
    @Volatile private var voicemailCheckedAt = -1L

    private fun digits(number: String?) = number.orEmpty().filter { it.isDigit() }

    /** Is this an emergency number on this phone, with this SIM, in this country? */
    fun isNumber(context: Context, number: String?): Boolean {
        if (number.isNullOrBlank() || number == "voicemail") return false
        return runCatching { context.getSystemService(TelephonyManager::class.java).isEmergencyNumber(number) }
            .getOrElse { digits(number) in COMMON }
    }

    /** Numbers that can never be spam, whatever the patterns say. Needs no phone queries. */
    fun neverSpam(number: String?): Boolean {
        if (number == "voicemail" || digits(number) in COMMON) return true
        val k = Phone.key(number)
        return k.isNotEmpty() && k in voicemailKeys
    }

    /** Learn the voicemail number. Call off the main thread; remembered for an hour. */
    @Suppress("MissingPermission") // a missing permission just means "unknown"
    fun learnVoicemail(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (voicemailCheckedAt >= 0 && now - voicemailCheckedAt < 3_600_000L) return
        voicemailCheckedAt = now
        runCatching { context.getSystemService(TelephonyManager::class.java).voiceMailNumber }.getOrNull()
            ?.let(Phone::key)?.takeIf { it.isNotEmpty() }?.let { voicemailKeys = setOf(it) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("bitcall.emergency", Context.MODE_PRIVATE)

    /** Remember that an emergency call was just made (or just ended). */
    fun markCall(context: Context, now: Long = System.currentTimeMillis()) =
        prefs(context).edit().putLong("last", now).apply()

    fun calledRecently(context: Context, now: Long = System.currentTimeMillis()): Boolean =
        withinWindow(prefs(context).getLong("last", 0L), now)

    /** abs(): a clock set back a little must not end the window early. */
    fun withinWindow(last: Long, now: Long): Boolean = last > 0 && abs(now - last) < CALLBACK_WINDOW_MS
}
