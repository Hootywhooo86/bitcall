package app.bitcall.telecom

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.telecom.Call
import android.telecom.VideoProfile
import app.bitcall.assist.ChipSound
import app.bitcall.assist.Transcriber
import app.bitcall.ears.Announcer
import app.bitcall.ears.CallEars
import app.bitcall.ears.EarFormat
import app.bitcall.ears.EarMode
import app.bitcall.ears.WhoSpoke
import app.bitcall.data.CallMemo
import app.bitcall.data.ContactLookup
import app.bitcall.data.ContactsRepo
import app.bitcall.data.Emergency
import app.bitcall.data.NotesStore
import app.bitcall.data.Settings
import app.bitcall.ai.BitAi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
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
    /** Some carriers and calls can't be put on hold. */
    val canHold: Boolean = true,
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
class CallSession(val number: String, name: String?, photoUri: String?, starred: Boolean, val start: Long) {
    // Filled in a moment after the call arrives, once the contact has been looked up.
    var name = name; internal set
    var photoUri = photoUri; internal set
    var starred = starred; internal set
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
    /** Who's calling and what the rules say; missing while the caller is still being looked up. */
    private val callers = HashMap<Call, CallPolicy.Caller>()
    private var transcriber: Transcriber? = null

    /**
     * The call the screen is about: the one you're talking on, else one being dialled, else one
     * ringing, else one on hold. A second call ringing in while you talk is [waiting] instead.
     */
    val primary: CallUi? get() = CallOrder.primary(_calls.value)
    val waiting: CallUi? get() = CallOrder.waiting(_calls.value)
    val held: CallUi? get() = CallOrder.held(_calls.value)

    /**
     * Voice dial said "on speaker": the next call dialled out goes on speaker when it connects.
     * Lapses after a minute, so a call that never started can't affect a later one.
     */
    var speakerOnConnect: Boolean
        get() = speakerAskedAt.let { it > 0 && SystemClock.elapsedRealtime() - it < 60_000 }
        set(on) { speakerAskedAt = if (on) SystemClock.elapsedRealtime() else 0L }
    @Volatile private var speakerAskedAt = 0L
    /** The outgoing call that wish belongs to. */
    private var speakerCall: Call? = null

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

    /** Telecom's callbacks, the ringer and the notifications all live on the main thread. */
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** How long a call may wait for the contact look-up before it rings anyway. */
    private const val LOOKUP_LIMIT_MS = 700L

    fun add(context: Context, call: Call) {
        app = context.applicationContext
        scope.launch { BitAi.releaseMain() } // keep the phone cool: only the small model during calls
        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        sessions[call] = CallSession(number, null, null, false, System.currentTimeMillis())
        call.registerCallback(callback)
        if (!isIncoming(call) && speakerOnConnect) { speakerCall = call; speakerOnConnect = false }

        val screened = if (isIncoming(call)) CallPolicy.remembered(call.details) else null
        if (screened != null) { known(call, screened); return } // screening just looked this caller up
        refresh()
        val lookup = scope.async(Dispatchers.IO) {
            runCatching { if (isIncoming(call)) CallPolicy.resolve(app, call.details) else outgoing(number) }
                .getOrDefault(CallPolicy.UNKNOWN_CALLER)
        }
        ui.launch {
            val quick = withTimeoutOrNull(LOOKUP_LIMIT_MS) { lookup.await() }
            if (quick == null) known(call, CallPolicy.UNKNOWN_CALLER, late = true)
            known(call, quick ?: lookup.await())
        }
    }

    /** Is [call] still here and connected (not on hold, not merged into another call)? */
    internal fun isActive(call: Call) = call in sessions && call.state == Call.STATE_ACTIVE && call.parent == null

    private fun isIncoming(call: Call) = call.details.callDirection == Call.Details.DIRECTION_INCOMING

    /** Off the main thread. Remembers emergency calls, so the call-back an hour later gets through. */
    private fun outgoing(number: String): CallPolicy.Caller {
        val emergency = Emergency.isNumber(app, number)
        if (emergency) Emergency.markCall(app)
        return CallPolicy.Caller(ContactsRepo.find(app, number), CallPolicy.RING, emergency)
    }

    /** The caller has been looked up ([late]: not yet, but the phone must ring now). */
    private fun known(call: Call, caller: CallPolicy.Caller, late: Boolean = false) {
        val s = sessions[call] ?: return // already over
        val first = call !in callers
        callers[call] = caller
        caller.contact?.let { s.name = it.name; s.photoUri = it.photoUri; s.starred = it.starred }
        if (isIncoming(call)) trace(call, s, caller, first, late)
        refresh()
        updateRinging()
        showRingingScreen(call)
    }

    private fun trace(call: Call, s: CallSession, caller: CallPolicy.Caller, first: Boolean, late: Boolean) {
        if (first) CallTrace.begin(app, s.name ?: s.number.ifEmpty { "private number" })
        val contact = caller.contact
        CallTrace.note(when {
            late -> "looking the caller up is slow; ringing without waiting"
            caller.lookup is ContactLookup.Unavailable -> "contacts couldn't be read"
            contact == null -> "not in your contacts"
            contact.starred -> "contact \"${contact.name}\" is a ★ favorite"
            else -> "contact \"${contact.name}\" is NOT starred"
        })
        if (caller.emergency) CallTrace.note("may be an emergency call-back: never silenced")
        if (!first) return
        if (call.details.extras?.getBoolean(Call.EXTRA_SILENT_RINGING_REQUESTED) == true) CallTrace.note("Android asked for silent ringing (call screening)")
        if (call.state != Call.STATE_RINGING) CallTrace.note("call arrived in state ${call.state}; will ring when it starts ringing")
    }

    // --- ringing -------------------------------------------------------------------------------

    private val ringing = HashSet<Call>()
    /** Calls you muted, answered or are about to answer: they never ring again. */
    private val silenced = HashSet<Call>()
    /** What is sounding now and for whom; compared with what should be, so nothing restarts for no reason. */
    private data class Sound(val mode: RingMode, val call: Call?, val decision: CallPolicy.Decision?, val caller: Ringer.Caller?)
    private val quiet = Sound(RingMode.NONE, null, null, null)
    private var sound = quiet
    private var audible = false
    private var beeps: Job? = null

    private val BUSY = setOf(
        Call.STATE_ACTIVE, Call.STATE_HOLDING, Call.STATE_DIALING, Call.STATE_CONNECTING,
        Call.STATE_PULLING_CALL, Call.STATE_DISCONNECTING,
    )

    private fun ringerCaller(call: Call): Ringer.Caller {
        val s = sessions.getValue(call)
        val extras = call.details.extras
        val suppressed = if (Build.VERSION.SDK_INT >= 31 && extras?.containsKey(Call.EXTRA_IS_SUPPRESSED_BY_DO_NOT_DISTURB) == true)
            extras.getBoolean(Call.EXTRA_IS_SUPPRESSED_BY_DO_NOT_DISTURB) else null
        return Ringer.Caller(s.starred, callers[call]?.contact != null, s.name?.let { Settings.now.contactTunes[it] }, suppressed, callers[call]?.emergency == true)
    }

    private fun quietened(call: Call) = call in silenced || callers[call]?.decision?.let { it.silence || it.reject } == true

    /** Makes the ringtone or the call-waiting beep match the calls there are now. */
    private fun updateRinging() {
        val calls = sessions.keys.filter { it.state == Call.STATE_RINGING && it in callers }
        val call = calls.firstOrNull { !quietened(it) } ?: calls.firstOrNull()
        val mode = RingMode.of(call != null, call != null && quietened(call), sessions.keys.any { it !== call && it.state in BUSY })
        val next = if (call == null) quiet else Sound(mode, call, callers[call]?.decision, ringerCaller(call))
        if (next == sound) return
        val before = sound
        sound = next
        beeps?.cancel()
        beeps = null
        Ringer.stop()
        audible = false
        when {
            call == null -> {}
            // Lets the ring-through check explain a call that a rule kept quiet.
            mode == RingMode.NONE -> if (call !in silenced && before.decision != next.decision) Ringer.start(app, next.decision!!, next.caller!!)
            mode == RingMode.RING -> {
                audible = Ringer.start(app, next.decision!!, next.caller!!)
                if (next.caller.starred && Settings.now.dndAllowFavorites) {
                    val nm = app.getSystemService(android.app.NotificationManager::class.java)
                    CallTrace.note(
                        "call screen: shows over DND=${nm.getNotificationChannel(CallNotifications.CH_FAVORITE)?.canBypassDnd() == true} · " +
                            "DND access=${nm.isNotificationPolicyAccessGranted}",
                    )
                }
            }
            // Call waiting: you're already on a call, so a soft double beep instead of the ringtone.
            Ringer.planFor(app, next.caller!!) != RingPlan.SILENT -> {
                audible = true
                beeps = scope.launch { while (isActive) { ChipSound.waitingBeep(); delay(3500) } }
            }
        }
    }

    /** Normally the notification opens the call screen. If Android won't let it, open the screen ourselves. */
    private fun showRingingScreen(call: Call) {
        if (call.state != Call.STATE_RINGING || sound.call !== call || !audible) return
        val shown = _calls.value.firstOrNull { it.call === call } ?: return
        if (CallNotifications.cannotOpenCallScreen(app, shown)) service?.openCallScreen()
    }

    private fun uiOf(c: Call): CallUi {
        val s = sessions[c]!!
        val d = callers[c]?.decision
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
            canHold = c.state == Call.STATE_HOLDING || c.details.can(Call.Details.CAPABILITY_HOLD),
            accounts = accounts, endReason = reason,
        )
    }

    fun remove(call: Call) {
        if (call in sessions) lastEnded.value = uiOf(call).copy(state = Call.STATE_DISCONNECTED)
        call.unregisterCallback(callback)
        if (callers[call]?.emergency == true && !isIncoming(call)) Emergency.markCall(app) // the hour starts when you hang up
        sessions.remove(call)?.let(::finish)
        callers.remove(call)
        ringing.remove(call)
        silenced.remove(call)
        wasActive.remove(call)
        if (speakerCall === call) speakerCall = null
        ended(call)
        refresh()
        updateRinging()
        if (sessions.isEmpty()) quietDown()
    }

    /** No calls left: everything that belongs to a call stops. */
    private fun quietDown() {
        knownDevices = emptySet()
        manualPick = null
        speakerCall = null
        cancelPendingAnswer()
        beeps?.cancel()
        beeps = null
        sound = quiet
        Ringer.stop()
        stopAssist()
        RecorderService.callsChanged()
        CallNotifications.cancel(app)
    }

    /** Telecom disconnected from [from]: no more news about these calls will come, so forget them all. */
    fun reset(from: BitcallInCallService) {
        if (service !== from) return // a newer connection already took over
        service = null
        if (!::app.isInitialized) return
        sessions.keys.toList().forEach { it.unregisterCallback(callback) }
        val open = sessions.values.toList()
        sessions.clear()
        callers.clear()
        ringing.clear()
        silenced.clear()
        wasActive.clear()
        open.forEach(::finish)
        refresh()
        quietDown()
        audio.value = AudioUi()
    }

    /** Calls that have been connected at least once: coming back from hold isn't "connecting". */
    private val wasActive = HashSet<Call>()

    private fun onChanged(call: Call) {
        if (call !in sessions) return
        if (call.state == Call.STATE_RINGING) ringing.add(call)
        else if (ringing.remove(call)) {
            CallTrace.note(when (call.state) {
                Call.STATE_ACTIVE -> "answered"
                Call.STATE_DISCONNECTED -> "ended before it was answered"
                else -> "stopped ringing (state ${call.state})"
            })
        }
        refresh() // also stops a recording whose call just ended or went on hold
        updateRinging()
        if (call.state == Call.STATE_DISCONNECTED) ended(call)
        if (call.state == Call.STATE_ACTIVE && wasActive.add(call)) {
            if ((Settings.now.drivingMode || speakerCall === call) && !audio.value.onHeadset) setSpeaker(true)
            if (speakerCall === call) speakerCall = null
            if (Settings.now.autoRecord && !recording.value) RecorderService.start(app)
            if (Settings.now.liveTranscript) { if (canHearCalls()) listenIn(save = true) else ensureTranscriber() }
        }
    }

    private fun refresh() {
        sessions.keys.forEach { if (it.state == Call.STATE_RINGING) ringing.add(it) }
        // Calls inside a conference are shown through their host, not as separate calls.
        _calls.value = sessions.keys.filter { it.parent == null }.map(::uiOf)
        val p = primary
        if (p?.state != Call.STATE_DIALING && p?.state != Call.STATE_ACTIVE) postDialWait.value = null
        session.value = p?.let { sessions[it.call] }
        RecorderService.callsChanged()
        checkListening()
        // The ringing call has its own notification, so it can be answered while another call goes on.
        // It waits the moment it takes to know who's calling: that decides whether it may pass DND.
        val incoming = ringingCall
        CallNotifications.sync(app, p?.takeIf { it.state != Call.STATE_RINGING }, incoming?.takeIf { it.call in callers })
    }

    /** The call that's ringing: a second caller while you're on a call, or the only one. */
    private val ringingCall: CallUi? get() = (waiting ?: primary)?.takeIf { it.state == Call.STATE_RINGING }

    private fun memoOf(s: CallSession) = CallMemo(s.id, s.number, s.name, s.start, s.notes.value, s.transcript.value, s.recordingUri)

    private fun finish(s: CallSession) {
        NotesStore.upsert(memoOf(s))
        // After-call summary: the on-device AI turns a transcript into a few bullet points.
        val transcript = s.transcript.value
        if (transcript.length > 80 && (Settings.now.aiMode != "OFF" || Settings.now.cloudOn)) scope.launch {
            val summary = BitAi.tidyNote(app, transcript)
            NotesStore.edit(s.id) { m -> m.copy(notes = (m.notes + "\n✨ SUMMARY\n" + summary).trim()) }
        }
    }

    // --- controls ---------------------------------------------------------------------------

    /** Answers the ringing call. If you're on another one, Android puts that on hold by itself. */
    fun answer() { ringingCall?.call?.let(::pickUp) }

    private fun pickUp(call: Call) {
        hush(call)
        call.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    /** Ends the call you're on (or turns down the only one ringing). */
    fun hangup() { primary?.call?.let { if (it.state == Call.STATE_RINGING) turnDown(it, null) else it.disconnect() } }

    /** Turns down the call that's ringing; never touches the call you're on. */
    fun declineRinging() { ringingCall?.call?.let { turnDown(it, null) } }
    fun declineWithText(text: String) { ringingCall?.call?.let { turnDown(it, text) } }

    private fun turnDown(call: Call, text: String?) {
        hush(call)
        if (call === pendingAnswer) cancelPendingAnswer()
        call.reject(text != null, text)
    }

    /** [call] makes no more sound. */
    private fun hush(call: Call) {
        silenced.add(call)
        updateRinging()
    }

    // --- call waiting, hold, swap, conference ------------------------------------------------

    /** "End + answer": the call to answer once [endingCall] is really gone. */
    private var pendingAnswer: Call? = null
    private var endingCall: Call? = null
    private var pendingTimeout: Job? = null

    /** Answer the call ringing in; the current call goes on hold (or ends, with [endCurrent]). */
    fun answerWaiting(endCurrent: Boolean) {
        val w = waiting?.call ?: return
        val current = primary?.call
        if (!endCurrent || current == null) { pickUp(w); return }
        hush(w)
        pendingAnswer = w
        endingCall = current
        current.disconnect()
        // Some networks are slow to confirm the hang-up; don't keep the second caller waiting.
        pendingTimeout?.cancel()
        pendingTimeout = ui.launch { delay(3_000); answerPending() }
    }

    private fun ended(call: Call) {
        if (call === pendingAnswer) cancelPendingAnswer()
        if (call === endingCall) answerPending()
    }

    private fun answerPending() {
        val w = pendingAnswer
        cancelPendingAnswer()
        if (w != null && w.state == Call.STATE_RINGING) w.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    private fun cancelPendingAnswer() {
        pendingAnswer = null
        endingCall = null
        pendingTimeout?.cancel()
        pendingTimeout = null
    }

    fun declineWaiting() { waiting?.call?.let { turnDown(it, null) } }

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
    /** Mute the ringtone or the call-waiting beep of whatever is ringing now. */
    fun silence() {
        sessions.keys.filterTo(silenced) { it.state == Call.STATE_RINGING }
        updateRinging()
        Ringer.stop()
    }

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

    // --- keypad tones --------------------------------------------------------------------------

    private class Tone(val ch: Char, val released: CompletableDeferred<Unit> = CompletableDeferred())
    /** Phone menus miss tones that are shorter than this. */
    private const val MIN_TONE_MS = 150L
    private val tones = Channel<Tone>(Channel.UNLIMITED)
    private var heldTone: Tone? = null
    private var toneWorker: Job? = null

    /** A key went down: its tone sounds until [stopTone], and always for at least 150 ms. */
    fun playTone(ch: Char) {
        stopTone()
        heldTone = Tone(ch).also { tones.trySend(it) }
        // One worker plays them in order, so fast typing neither cuts tones short nor loses digits.
        if (toneWorker == null) toneWorker = ui.launch {
            for (t in tones) {
                val call = primary?.call ?: continue
                call.playDtmfTone(t.ch)
                delay(MIN_TONE_MS)
                withTimeoutOrNull(10_000) { t.released.await() }
                call.stopDtmfTone()
                delay(60)
            }
        }
    }

    /** The key came back up. */
    fun stopTone() { heldTone?.released?.complete(Unit); heldTone = null }

    /** One short tone. */
    fun dtmf(ch: Char) { playTone(ch); stopTone() }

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

    /** A recording of [s] was saved; the call may be over by now, or still going. */
    fun onRecordingSaved(uri: String, s: CallSession) {
        s.recordingUri = uri
        if (!NotesStore.edit(s.id) { it.copy(recordingUri = uri) }) NotesStore.upsert(memoOf(s))
    }

    // --- Hold for Me + live transcript (speaker + mic workaround) ----------------------------

    fun startHoldForMe() {
        // Whoever picks up later never heard the transcript notice, so a running transcript ends here.
        if (ears != null || earsJob?.isActive == true) stopAssist()
        hold.value = HoldState.LISTENING
        setMuted(true)
        // No notice here (you're muted), so what it hears is only checked for a person, never kept.
        if (canHearCalls()) listenIn(save = false) else { speakerForListening(); ensureTranscriber() }
    }

    fun stopHoldForMe() {
        hold.value = HoldState.OFF
        setMuted(false)
        if (!Settings.now.liveTranscript || (ears != null && !keepWords)) stopAssist()
    }

    fun startTranscript() {
        if (canHearCalls()) listenIn(save = true) else { speakerForListening(); ensureTranscriber() }
    }

    // --- hearing the call itself, without the speaker (Shizuku) ---------------------------------

    /** The ear test passed and live words are possible, so the speaker isn't needed. */
    fun canHearCalls() = CallEars.usable(app) && Transcriber.callAvailable(app)

    private var ears: CallEars.Listener? = null
    private var earsJob: Job? = null
    /** What's heard goes into the transcript; only after the notice was spoken. */
    private var keepWords = false
    /** The call that's being listened to, and how many people were in it when they were told. */
    private var earsCall: Call? = null
    private var earsParties = 0

    private fun listenIn(save: Boolean) {
        if (save && ears != null && !keepWords) stopAssist() // Hold for Me was listening; now it's for keeps
        if (transcriber != null || earsJob?.isActive == true) return
        val call = primary?.call?.takeIf { isActive(it) } ?: return
        val mode = CallEars.tested ?: return
        earsCall = call
        earsParties = call.children.size
        earsJob = ui.launch {
            if (save) {
                Announcer.say(app, TRANSCRIPT_NOTICE, viaSpeaker = true)?.let { cantListen("Not writing down this call: $it"); return@launch }
            }
            if (!sameCall(call)) return@launch
            keepWords = save
            val who = WhoSpoke()
            val t = Transcriber(app, fromCall = true, onProblem = { tell(it); stopAssist() }) { text, final ->
                val line = if (final && save && mode != EarMode.MIXED) who.take() + text else text
                heard(text, line, final, keep = save)
            }
            val listener = object : CallEars.Listener {
                override fun onSound(you: ShortArray, them: ShortArray) {
                    who.add(EarFormat.loudness(you), EarFormat.loudness(them))
                    // Mixed sound is already both of you in one; hold music only needs their side.
                    t.feed(EarFormat.mono(you, them, onlyThem = !save || mode == EarMode.MIXED))
                }
                override fun onLost() { ui.launch { if (ears != null) { tell("Shizuku stopped, so Bitcall can't hear the call any more."); stopAssist() } } }
            }
            val problem = CallEars.listen(app, listener)
            if (problem != null) { cantListen("Couldn't listen to the call: $problem"); return@launch }
            // Stopped while the helper was starting.
            if (!isActive || !sameCall(call)) { CallEars.unlisten(listener); return@launch }
            ears = listener
            transcriber = t
            t.start()
        }
    }

    private fun cantListen(why: String) {
        tell(why)
        earsCall = null
        if (hold.value == HoldState.LISTENING) { hold.value = HoldState.OFF; setMuted(false) }
    }

    private fun sameCall(call: Call) = isActive(call) && call.children.size <= earsParties

    /** Stops when that call ends, goes on hold or gets merged: whoever is next hasn't heard the notice. */
    private fun checkListening() {
        val call = earsCall ?: return
        if (sameCall(call)) return
        if (ears != null && keepWords && (call.state == Call.STATE_HOLDING || call.parent != null)) tell("Transcript paused. Tap TRANSCRIBE to go on.")
        stopAssist()
    }

    private fun tell(text: String) { ui.launch { android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show() } }

    private const val TRANSCRIPT_NOTICE = "This call is being transcribed."

    private fun heard(text: String, line: String, final: Boolean, keep: Boolean) {
        partial.value = if (final || !keep) "" else text
        if (final && keep) session.value?.transcript?.let { it.value = (it.value + "\n" + line).trim() }
        if (hold.value == HoldState.LISTENING && HoldDetector.isHuman(text)) humanDetected()
    }

    private fun ensureTranscriber() {
        if (transcriber != null) return
        transcriber = Transcriber(app) { text, final -> heard(text, text, final, keep = true) }.also { it.start() }
    }

    private fun stopAssist() {
        earsJob?.cancel()
        earsJob = null
        ears?.let { l -> scope.launch { CallEars.unlisten(l) } }
        ears = null
        earsCall = null
        keepWords = false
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
