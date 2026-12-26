package app.bitcall.telecom

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import app.bitcall.assist.ChipSound
import app.bitcall.data.Settings
import java.util.concurrent.Executors

/**
 * How an incoming call sounds under the phone's Do Not Disturb. Phone DND mutes the ringtone
 * sound itself (and Android 15+ won't let apps switch the user's DND off), so ★ favorites ring
 * on the alarm sound, which DND lets through. Everyone else follows phone DND.
 */
object RingPlan {
    const val SILENT = 0
    const val RINGTONE = 1
    const val ALARM = 2

    fun decide(filter: Int, starred: Boolean, allowFavorites: Boolean): Int = when {
        filter == NotificationManager.INTERRUPTION_FILTER_ALL || filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> RINGTONE
        starred && allowFavorites -> ALARM
        filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY && starred -> RINGTONE
        else -> SILENT
    }

    /**
     * [decide], but using Android's own verdict on this very call when it gave one: [suppressed]
     * false means DND lets the caller through (ring normally), true means it doesn't, null means
     * Android didn't say. Favorites and a possible emergency call-back always use the alarm sound.
     */
    fun plan(filter: Int, starred: Boolean, allowFavorites: Boolean, suppressed: Boolean?, emergency: Boolean): Int {
        val off = filter == NotificationManager.INTERRUPTION_FILTER_ALL || filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        return when {
            off -> RINGTONE
            // Before Android's verdict: even for a caller DND lets through, the ringtone can be muted.
            emergency || (starred && allowFavorites) -> ALARM
            suppressed == false -> RINGTONE
            suppressed == true -> SILENT
            else -> decide(filter, starred, allowFavorites)
        }
    }

    /**
     * Android 11 doesn't mark calls, so read the DND rules: does "priority only" stop this caller?
     * [senders] is a NotificationManager.Policy.PRIORITY_SENDERS_ value.
     */
    fun policySuppresses(filter: Int, callsAllowed: Boolean, senders: Int, isContact: Boolean, starred: Boolean): Boolean? = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> !callsAllowed || when (senders) {
            NotificationManager.Policy.PRIORITY_SENDERS_ANY -> false
            NotificationManager.Policy.PRIORITY_SENDERS_CONTACTS -> !isContact
            NotificationManager.Policy.PRIORITY_SENDERS_STARRED -> !starred
            else -> true
        }
        NotificationManager.INTERRUPTION_FILTER_ALARMS, NotificationManager.INTERRUPTION_FILTER_NONE -> true
        else -> null
    }

    /**
     * Whether the phone's ringer switch silences this ring. A favorite ringing through DND ignores
     * it, because DND itself can flip the ringer to silent; outside DND your switch always wins.
     */
    fun ringerSilences(plan: Int, ringerMode: Int): Boolean =
        plan != ALARM && ringerMode != AudioManager.RINGER_MODE_NORMAL

    fun filterName(filter: Int) = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> "off"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "on (priority only)"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "on (alarms only)"
        NotificationManager.INTERRUPTION_FILTER_NONE -> "on (total silence)"
        else -> "unknown"
    }
}

/** Bitcall rings itself (IN_CALL_SERVICE_RINGING) so it can play the chiptune ringtone. Main thread only. */
object Ringer {
    /** What the DND rules need to know about the caller. */
    data class Caller(
        val starred: Boolean = false,
        val isContact: Boolean = false,
        val tune: Int? = null,
        /** Android's own answer for this call (Call.EXTRA_IS_SUPPRESSED_BY_DO_NOT_DISTURB), if it gave one. */
        val suppressed: Boolean? = null,
        val emergency: Boolean = false,
    )

    private var track: AudioTrack? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private val main = Handler(Looper.getMainLooper())
    /** Loading a ringtone reads files, so it happens here, not on the main thread. */
    private val loader = Executors.newSingleThreadExecutor()
    /** Goes up on every stop(), so a ringtone that finishes loading too late is thrown away. */
    private var turn = 0
    private const val SLOW_MS = 1200L

    fun start(context: Context, decision: CallPolicy.Decision, starred: Boolean, tune: Int? = null) {
        start(context, decision, Caller(starred = starred, isContact = starred, tune = tune))
    }

    /** Rings if this call should be heard. Returns false when the call stays quiet. */
    fun start(context: Context, decision: CallPolicy.Decision, caller: Caller): Boolean {
        stop()
        if (decision.silence || decision.reject) {
            CallTrace.note("not ringing: ${decision.reason ?: "silenced by bitcall"}")
            return false
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val plan = planFor(context, caller)
        CallTrace.note(
            "phone DND ${RingPlan.filterName(filter(context))} · Android blocks this caller=${caller.suppressed ?: "not said"} · " +
                "favorite=${caller.starred} · let favorites through=${Settings.now.dndAllowFavorites}",
        )
        if (plan == RingPlan.SILENT) {
            CallTrace.note("not ringing: phone DND and not a ring-through favorite")
            return false
        }
        val usage = if (plan == RingPlan.ALARM) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION_RINGTONE
        val ringer = audio.ringerMode
        val stream = if (plan == RingPlan.ALARM) AudioManager.STREAM_ALARM else AudioManager.STREAM_RING
        CallTrace.note(
            "ring on ${if (plan == RingPlan.ALARM) "ALARM sound" else "ringtone sound"} · ringer mode ${ringerName(ringer)} · " +
                "volume ${audio.getStreamVolume(stream)}/${audio.getStreamMaxVolume(stream)}" +
                (if (audio.isStreamMute(stream)) " · MUTED by the phone" else "") + " · Android ${android.os.Build.VERSION.RELEASE}",
        )
        play(context, usage, vibrate = plan == RingPlan.ALARM || ringer != AudioManager.RINGER_MODE_SILENT,
            sound = !RingPlan.ringerSilences(plan, ringer), tune = caller.tune)
        return true
    }

    private fun filter(context: Context) = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter

    /** RingPlan for [caller] right now; also used to keep the call-waiting beep quiet under DND. */
    fun planFor(context: Context, caller: Caller): Int {
        val nm = context.getSystemService(NotificationManager::class.java)
        val filter = nm.currentInterruptionFilter
        val suppressed = caller.suppressed ?: runCatching {
            // Needs Do Not Disturb access; without it Bitcall's own simpler rule decides.
            if (!nm.isNotificationPolicyAccessGranted) null else nm.notificationPolicy.let {
                RingPlan.policySuppresses(
                    filter, it.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_CALLS != 0,
                    it.priorityCallSenders, caller.isContact, caller.starred,
                )
            }
        }.getOrNull()
        return RingPlan.plan(filter, caller.starred, Settings.now.dndAllowFavorites, suppressed, caller.emergency)
    }

    /** Settings → Ring-through check: rings like a ★ favorite would right now, for a few seconds. */
    fun test(context: Context, seconds: Int = 5): String {
        stop()
        val plan = planFor(context, Caller(starred = true, isContact = true)) // the same rule a real call uses
        if (plan == RingPlan.SILENT) return "Silent: \"Let ★ favorites through\" is off."
        val usage = if (plan == RingPlan.ALARM) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION_RINGTONE
        val audio = context.getSystemService(AudioManager::class.java)
        val result = play(context, usage, vibrate = plan == RingPlan.ALARM || audio.ringerMode != AudioManager.RINGER_MODE_SILENT,
            sound = !RingPlan.ringerSilences(plan, audio.ringerMode), tune = null)
        val mine = turn
        main.postDelayed({ if (turn == mine) stop() }, seconds * 1000L)
        return result
    }

    private fun play(context: Context, usage: Int, vibrate: Boolean, sound: Boolean, tune: Int?): String {
        val app = context.applicationContext
        val attrs = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        if (vibrate) {
            vibrator = app.getSystemService(Vibrator::class.java)?.also {
                runCatching { it.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 1000), 0), attrs) }
            }
        }
        if (!sound) {
            val mode = ringerName(app.getSystemService(AudioManager::class.java).ringerMode)
            CallTrace.note("${if (vibrate) "vibrate only" else "no sound"}: phone ringer is set to $mode")
            return "${if (vibrate) "Vibrate only" else "Silent"}: your phone's ringer switch is on $mode."
        }
        val mine = turn
        val phoneTone = !Settings.now.chipRingtone && tune == null
        loader.execute {
            // Your phone's own ringtone, played on the chosen sound (alarm through DND).
            val r = if (!phoneTone) null else runCatching {
                RingtoneManager.getRingtone(app, RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE))
                    ?.apply { audioAttributes = attrs; isLooping = true }
            }.getOrNull()
            val t = if (r != null) null else chip(usage, tune)
            main.post {
                if (turn != mine || track != null) { t?.release(); return@post } // answered, silenced or too late
                if (r != null) {
                    ringtone = r
                    runCatching { r.play() }
                    if (r.isPlaying) { CallTrace.note("playing your phone's ringtone"); return@post }
                    CallTrace.note("phone ringtone couldn't play, using the chiptune instead")
                    ringtone = null
                }
                startTrack(t ?: chip(usage, tune))
            }
        }
        // Never let a ringtone file that won't load leave a call vibrating in silence.
        main.postDelayed({
            if (turn == mine && ringtone == null && track == null) {
                CallTrace.note("the ringtone is slow to load, using the chiptune instead")
                Thread {
                    val t = chip(usage, tune)
                    main.post { if (turn != mine || ringtone != null || track != null) t?.release() else startTrack(t) }
                }.start()
            }
        }, SLOW_MS)
        return if (phoneTone) "Playing your phone's ringtone." else "Playing the chiptune ringtone."
    }

    private fun chip(usage: Int, tune: Int?): AudioTrack? =
        runCatching { ChipSound.ringtoneTrack(usage, tune ?: Settings.now.defaultTune) }.getOrNull()

    private fun startTrack(t: AudioTrack?) {
        track = t
        val ok = t != null && runCatching { t.play() }.isSuccess
        CallTrace.note(if (ok) "playing the chiptune ringtone" else "no sound could play")
    }

    private fun ringerName(m: Int) = when (m) {
        AudioManager.RINGER_MODE_NORMAL -> "sound"
        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
        else -> "silent"
    }

    fun stop() {
        turn++
        track?.runCatching { stop() }
        track?.release()
        track = null
        ringtone?.runCatching { stop() }
        ringtone = null
        vibrator?.cancel()
        vibrator = null
    }
}
