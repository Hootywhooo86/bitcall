package app.bitcall.telecom

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.telecom.Call
import android.telecom.Connection
import android.telecom.VideoProfile
import app.bitcall.assist.ChipSound
import app.bitcall.assist.Transcriber
import app.bitcall.data.CallMemo
import app.bitcall.data.ContactsRepo
import app.bitcall.data.NotesStore
import app.bitcall.data.Settings
import app.bitcall.ai.BitAi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow

data class CallUi(
    val call: Call,
    val number: String,
    val name: String?,
    val photoUri: String?,
    val starred: Boolean,
    val state: Int,
    val incoming: Boolean,
    val connectTime: Long,
    val enemy: Boolean,
    val policyNote: String?,
    /** Conference host: merged calls hang off it. */
    val isConference: Boolean = false,
    val canMerge: Boolean = false,
    val canSwap: Boolean = false,
    /** Dual SIM with no default: the lines Android wants us to choose between. */
    val accounts: List<android.telecom.PhoneAccountHandle> = emptyList(),
    /** Text Android gives for why the call ended ("Busy", "Number not in service"…), if unusual. */
    val endReason: String? = null,
)

enum class RouteKind { EARPIECE, SPEAKER, WIRED, BLUETOOTH, OTHER }

data class AudioRoute(val key: String, val kind: RouteKind, val name: String, val isWatch: Boolean = false) {
    val isHeadset get() = kind == RouteKind.WIRED || kind == RouteKind.BLUETOOTH
    val icon get() = when {
        isWatch -> "⌚"
        kind == RouteKind.EARPIECE -> "📱"
        kind == RouteKind.SPEAKER -> "🔊"
        kind == RouteKind.WIRED || kind == RouteKind.BLUETOOTH -> "🎧"
        else -> "📡"
    }
}

data class AudioUi(
    val muted: Boolean = false,
    val routes: List<AudioRoute> = emptyList(),
    val current: AudioRoute? = null,
) {
    val speaker get() = current?.kind == RouteKind.SPEAKER
    val onHeadset get() = current?.isHeadset == true
    val hasHeadset get() = routes.any { it.isHeadset && !it.isWatch }
}

enum class HoldState { OFF, LISTENING, HUMAN }

/** Per-call scratchpad: notes, transcript, recording. Saved to [NotesStore] when the call ends. */
class CallSession(val number: String, val name: String?, val photoUri: String?, val starred: Boolean, val start: Long) {
    val id = "$start-$number"
    val notes = MutableStateFlow("")
    val transcript = MutableStateFlow("")
    var recordingUri: String? = null
}

object CallManager {
    var service: BitcallInCallService? = null
    private lateinit var app: Context

    private val _calls = MutableStateFlow<List<CallUi>>(emptyList())
    val calls: StateFlow<List<CallUi>> = _calls
    val audio = MutableStateFlow(AudioUi())
    val recording = MutableStateFlow(false)
    val hold = MutableStateFlow(HoldState.OFF)
    val partial = MutableStateFlow("")
    val session = MutableStateFlow<CallSession?>(null)

    private val sessions = HashMap<Call, CallSession>()
    private val decisions = HashMap<Call, CallPolicy.Decision>()
    private var transcriber: Transcriber? = null

    /**
     * The call the screen is about: the one you're talking on, else one being dialled, else one
     * ringing, else one on hold. A second call ringing in while you talk is [waiting] instead.
     */
    val primary: CallUi? get() = CallOrder.primary(_calls.value)
    val waiting: CallUi? get() = CallOrder.waiting(_calls.value)
    val held: CallUi? get() = CallOrder.held(_calls.value)

    /** Voice dial said "on speaker": turn speaker on when the call connects. */
    @Volatile var speakerOnConnect = false

    /** The call that just ended, with Android's reason, for the "CALL OVER" card. */
    val lastEnded = MutableStateFlow<CallUi?>(null)

    /** Digits after a ";" wait in the dialled number, waiting for you to tap "Send". */
    val postDialWait = MutableStateFlow<String?>(null)

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = onChanged(call)
        override fun onDetailsChanged(call: Call, details: Call.Details) = refresh()
        override fun onPostDialWait(call: Call, remainingPostDialSequence: String) {
            postDialWait.value = remainingPostDialSequence
        }
        override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) = refresh()
        override fun onChildrenChanged(call: Call, children: MutableList<Call>) = refresh()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun add(context: Context, call: Call) {
        app = context.applicationContext
        scope.launch { BitAi.releaseMain() } // keep the phone cool: only the small model during calls
        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        val verificationFailed = call.details.callerNumberVerificationStatus == Connection.VERIFICATION_STATUS_FAILED
        val incoming = call.details.callDirection == Call.Details.DIRECTION_INCOMING
        val contact = ContactsRepo.lookup(app, number)
        if (incoming) {
            CallTrace.begin(app, contact?.name ?: number.ifEmpty { "private number" })
            CallTrace.note(when {
                contact == null -> "not in your contacts"
                contact.starred -> "contact \"${contact.name}\" is a ★ favorite"
                else -> "contact \"${contact.name}\" is NOT starred"
            })
            val ex = call.details.extras
            if (ex?.getBoolean(Call.EXTRA_SILENT_RINGING_REQUESTED) == true) CallTrace.note("Android asked for silent ringing (call screening)")
            if (android.os.Build.VERSION.SDK_INT >= 31 && ex?.getBoolean(Call.EXTRA_IS_SUPPRESSED_BY_DO_NOT_DISTURB) == true) {
                CallTrace.note("Android's own DND would block this call; bitcall decides instead")
            }
        }
        decisions[call] = if (incoming) CallPolicy.decide(app, number, verificationFailed)
        else CallPolicy.Decision(false, false, false, null)
        sessions[call] = CallSession(number, contact?.name, contact?.photoUri, contact?.starred == true, System.currentTimeMillis())
        call.registerCallback(callback)
        refresh()
        if (call.state == Call.STATE_RINGING) startRinging(call)
        else if (incoming) CallTrace.note("call arrived in state ${call.state}; will ring when it starts ringing")
    }

    private val ringing = HashSet<Call>()

    private fun startRinging(call: Call) {
        if (!ringing.add(call)) return
        // Call waiting: you're already on a call, so a soft double beep instead of the ringtone.
        if (sessions.keys.any { it !== call && it.state in setOf(Call.STATE_ACTIVE, Call.STATE_HOLDING, Call.STATE_DIALING) }) {
            scope.launch {
                while (call.state == Call.STATE_RINGING) {
                    ChipSound.waitingBeep()
                    kotlinx.coroutines.delay(3500)
                }
            }
            return
        }
        Ringer.start(app, decisions[call] ?: return, sessions[call]?.starred == true, sessions[call]?.name?.let { Settings.now.contactTunes[it] })
        if (sessions[call]?.starred == true && Settings.now.dndAllowFavorites) {
            val nm = app.getSystemService(android.app.NotificationManager::class.java)
            CallTrace.note(
                "call screen: shows over DND=${nm.getNotificationChannel(CallNotifications.CH_FAVORITE)?.canBypassDnd() == true} · " +
                    "DND access=${nm.isNotificationPolicyAccessGranted}",
            )
        }
    }

    private fun uiOf(c: Call): CallUi {
        val s = sessions[c]!!
        val d = decisions[c]
        val conference = c.details.hasProperty(Call.Details.PROPERTY_CONFERENCE)
        val others = sessions.keys.filter { it != c && it.parent == null && it.state != Call.STATE_DISCONNECTED }
        @Suppress("DEPRECATION")
        val accounts = c.details.intentExtras?.getParcelableArrayList<android.telecom.PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS).orEmpty()
        val cause = c.details.disconnectCause
        val reason = when (cause?.code) {
            null, android.telecom.DisconnectCause.LOCAL, android.telecom.DisconnectCause.REMOTE,
            android.telecom.DisconnectCause.UNKNOWN, android.telecom.DisconnectCause.MISSED,
            android.telecom.DisconnectCause.REJECTED, android.telecom.DisconnectCause.CANCELED -> null
            android.telecom.DisconnectCause.BUSY -> cause.label?.toString()?.ifBlank { null } ?: "Line busy"
            else -> (cause.description ?: cause.label)?.toString()?.ifBlank { null } ?: "Call failed"
        }
        return CallUi(
            call = c, number = if (conference) "" else s.number,
            name = if (conference) "Conference (${c.children.size})" else s.name,
            photoUri = s.photoUri, starred = s.starred,
            state = c.state, incoming = c.details.callDirection == Call.Details.DIRECTION_INCOMING,
            connectTime = c.details.connectTimeMillis, enemy = d?.enemy == true, policyNote = d?.reason,
            isConference = conference,
            canMerge = others.isNotEmpty() && (c.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) || c.conferenceableCalls.isNotEmpty()),
            canSwap = others.any { it.state == Call.STATE_HOLDING } || c.details.can(Call.Details.CAPABILITY_SWAP_CONFERENCE),
            accounts = accounts, endReason = reason,
        )
    }

    fun remove(call: Call) {
        sessions[call]?.let { lastEnded.value = uiOf(call).copy(state = Call.STATE_DISCONNECTED) }
        call.unregisterCallback(callback)
        sessions.remove(call)?.let(::finish)
        decisions.remove(call)
        ringing.remove(call)
        refresh()
        if (primary == null) {
            knownDevices = emptySet()
            manualPick = null
            Ringer.stop()
            stopAssist()
            if (recording.value) RecorderService.stop(app)
            CallNotifications.cancel(app)
        }
    }

    private fun onChanged(call: Call) {
        if (call.state == Call.STATE_RINGING) startRinging(call)
        else if (call in ringing) {
            ringing.remove(call)
            Ringer.stop()
            CallTrace.note(when (call.state) {
                Call.STATE_ACTIVE -> "answered"
                Call.STATE_DISCONNECTED -> "ended before it was answered"
                else -> "stopped ringing (state ${call.state})"
            })
        }
        if (call.state == Call.STATE_ACTIVE) {
            if ((Settings.now.drivingMode || speakerOnConnect) && !audio.value.onHeadset) setSpeaker(true)
            speakerOnConnect = false
            if (Settings.now.autoRecord && !recording.value) RecorderService.start(app)
            if (Settings.now.liveTranscript) ensureTranscriber()
        }
        refresh()
    }

    private fun refresh() {
        // Calls inside a conference are shown through their host, not as separate calls.
        _calls.value = sessions.keys.filter { it.parent == null }.map(::uiOf)
        if (primary?.state != Call.STATE_DIALING && primary?.state != Call.STATE_ACTIVE) postDialWait.value = null
        session.value = primary?.let { sessions[it.call] }
        // A second call ringing in takes the notification so you can answer it from anywhere.
        (waiting ?: primary)?.let { CallNotifications.show(app, it) }
    }

    private fun finish(s: CallSession) {
        NotesStore.upsert(CallMemo(s.id, s.number, s.name, s.start, s.notes.value, s.transcript.value, s.recordingUri))
        // After-call summary: the on-device AI turns a transcript into a few bullet points.
        val transcript = s.transcript.value
        if (transcript.length > 80 && (Settings.now.aiMode != "OFF" || Settings.now.cloudOn)) scope.launch {
            val summary = BitAi.tidyNote(app, transcript)
            NotesStore.memos.value.firstOrNull { it.id == s.id }?.let { m ->
                NotesStore.upsert(m.copy(notes = (m.notes + "\n✨ SUMMARY\n" + summary).trim()))
            }
        }
    }

    /** The session a recording belongs to; the file can finish saving after its call has ended. */
    var recordingSession: CallSession? = null

    // --- controls ---------------------------------------------------------------------------

    fun answer() { (waiting ?: primary)?.call?.answer(VideoProfile.STATE_AUDIO_ONLY); Ringer.stop() }
    fun hangup() { primary?.call?.let { if (it.state == Call.STATE_RINGING) it.reject(false, null) else it.disconnect() } }
    fun declineWithText(text: String) { (waiting ?: primary)?.call?.reject(true, text); Ringer.stop() }

    // --- call waiting, hold, swap, conference ------------------------------------------------

    /** Answer the call ringing in; the current call goes on hold (or ends, with [endCurrent]). */
    fun answerWaiting(endCurrent: Boolean) {
        val w = waiting ?: return
        if (endCurrent) primary?.call?.disconnect() else primary?.call?.hold()
        w.call.answer(VideoProfile.STATE_AUDIO_ONLY)
        Ringer.stop()
    }
    fun declineWaiting() { waiting?.call?.reject(false, null); Ringer.stop() }

    /** Switch to the held call (the active one goes on hold). */
    fun swap() {
        val p = primary ?: return
        if (p.isConference && p.call.details.can(Call.Details.CAPABILITY_SWAP_CONFERENCE)) { p.call.swapConference(); return }
        held?.call?.unhold()
    }

    /** Merge the calls into a conference. */
    fun merge() {
        val p = primary?.call ?: return
        if (p.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) p.mergeConference()
        else p.conferenceableCalls.firstOrNull()?.let { p.conference(it) }
    }

    fun endCall(ui: CallUi) = ui.call.disconnect()

    /** Dual SIM: dial out on [account]; [remember] makes it the default line. */
    fun chooseAccount(account: android.telecom.PhoneAccountHandle, remember: Boolean) {
        primary?.call?.phoneAccountSelected(account, remember)
    }

    /** Send the digits after a ";" (an extension, a PIN…). */
    fun sendPostDial(send: Boolean) {
        primary?.call?.postDialContinue(send)
        postDialWait.value = null
    }
    fun silence() = Ringer.stop()

    fun setMuted(muted: Boolean) { service?.setMuted(muted) }

    /** The user picked this route: it sticks until they pick another or new headphones connect. */
    fun selectRoute(route: AudioRoute) {
        manualPick = AudioPolicy.identity(route)
        service?.selectRoute(route)
    }

    /** Speaker on/off. "Off" prefers headphones (never a watch) when connected, otherwise the earpiece. */
    fun setSpeaker(on: Boolean) {
        val routes = audio.value.routes
        val target = if (on) routes.firstOrNull { it.kind == RouteKind.SPEAKER }
        else routes.lastOrNull { it.isHeadset && !it.isWatch } ?: routes.firstOrNull { it.kind == RouteKind.EARPIECE }
        target?.let(::selectRoute)
    }

    /**
     * Features that listen through the mic (recording, Hold for Me, transcripts) put the call on
     * speaker, but never pull audio away from headphones the user is wearing.
     */
    fun speakerForListening() { if (!audio.value.onHeadset) setSpeaker(true) }
    fun toggleHold() {
        val c = primary?.call ?: return
        if (c.state == Call.STATE_HOLDING) c.unhold() else c.hold()
    }
    fun dtmf(ch: Char) { primary?.call?.run { playDtmfTone(ch); stopDtmfTone() } }

    fun onMuted(muted: Boolean) { audio.value = audio.value.copy(muted = muted) }

    // Headsets seen during this call (by kind + name), and the route the user last picked by hand.
    private var knownDevices = emptySet<String>()
    private var manualPick: String? = null

    fun onRoutes(routes: List<AudioRoute>, current: AudioRoute?) {
        val s = Settings.now
        val move = AudioPolicy.autoMove(
            knownDevices, routes, current,
            userPickedCurrent = current != null && AudioPolicy.identity(current) == manualPick,
            autoHeadphones = s.autoHeadphones, neverAuto = s.neverAutoAudio,
        )
        knownDevices = routes.filter { it.isHeadset }.map(AudioPolicy::identity).toSet()
        audio.value = audio.value.copy(routes = routes, current = current)
        if (move != null && primary != null) service?.selectRoute(move)
    }

    fun onRecordingSaved(uri: String) {
        recording.value = false
        recordingSession?.let { it.recordingUri = uri; finish(it) }
        recordingSession = null
    }

    // --- Hold for Me + live transcript (speaker + mic workaround) ----------------------------

    fun startHoldForMe() {
        speakerForListening()
        setMuted(true)
        hold.value = HoldState.LISTENING
        ensureTranscriber()
    }

    fun stopHoldForMe() {
        hold.value = HoldState.OFF
        setMuted(false)
        if (!Settings.now.liveTranscript) stopAssist()
    }

    fun startTranscript() { speakerForListening(); ensureTranscriber() }

    private fun ensureTranscriber() {
        if (transcriber != null) return
        transcriber = Transcriber(app) { text, final ->
            partial.value = if (final) "" else text
            if (final) session.value?.transcript?.let { it.value = (it.value + "\n" + text).trim() }
            if (hold.value == HoldState.LISTENING && HoldDetector.isHuman(text)) humanDetected()
        }.also { it.start() }
    }

    private fun stopAssist() {
        transcriber?.stop()
        transcriber = null
        partial.value = ""
        if (hold.value != HoldState.OFF) hold.value = HoldState.OFF
    }

    private fun humanDetected() {
        hold.value = HoldState.HUMAN
        ChipSound.powerUp()
        app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300, 150, 600), -1))
        CallNotifications.humanOnLine(app)
    }
}

object HoldDetector {
    private val holdPhrases = listOf(
        "your call is important", "continue to hold", "stay on the line", "all of our", "representative",
        "wait time", "in the queue", "press", "please hold", "next available", "calls may be recorded",
    )
    private val humanPhrases = listOf(
        "hello", "hi there", "are you there", "thanks for holding", "thank you for holding", "thanks for waiting",
        "thank you for waiting", "my name is", "speaking", "how can i help", "how may i help", "who am i speaking",
    )

    fun isHuman(text: String): Boolean {
        val t = text.lowercase()
        if (holdPhrases.any { it in t }) return false
        return humanPhrases.any { it in t }
    }
}
