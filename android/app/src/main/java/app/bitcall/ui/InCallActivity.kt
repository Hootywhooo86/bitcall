package app.bitcall.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.telecom.Call
import android.telecom.DisconnectCause
import android.text.format.DateUtils
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import app.bitcall.assist.MagicCue
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import app.bitcall.telecom.AudioRoute
import app.bitcall.telecom.AudioUi
import app.bitcall.telecom.CallManager
import app.bitcall.telecom.CallOrder
import app.bitcall.telecom.CallSession
import app.bitcall.telecom.CallUi
import app.bitcall.telecom.HoldState
import app.bitcall.telecom.ProximityGuard
import app.bitcall.ears.CallEars
import app.bitcall.telecom.RecorderService
import app.bitcall.telecom.RouteKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class InCallActivity : ComponentActivity() {
    companion object { const val EXTRA_ANSWER = "answer" }

    private lateinit var proximity: ProximityGuard

    override fun onStart() { super.onStart(); proximity.active(true) }

    override fun onStop() {
        proximity.active(false)
        super.onStop()
        // Never leave a finished call's card behind to greet you next time the screen wakes.
        if (CallManager.primary == null && !isChangingConfigurations) finish()
    }

    override fun onDestroy() { proximity.release(); super.onDestroy() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        answerIfAsked(intent)
    }

    private fun answerIfAsked(intent: Intent) {
        val ringing = (CallManager.waiting ?: CallManager.primary)?.state == Call.STATE_RINGING
        if (ringing && intent.getBooleanExtra(EXTRA_ANSWER, false)) CallManager.answer()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        proximity = ProximityGuard(this)
        if (savedInstanceState == null) answerIfAsked(intent)
        // Opened with nothing to show (an old notification, a rotation after the call): leave. A call
        // that failed the moment it was placed still gets its card, with the reason.
        if (CallManager.primary == null && !justEnded(CallManager.lastEnded.value)) { finish(); return }
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        // White icons over the painted sky; the button bar takes its colours from the palette, not the phone's theme.
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(clear), SystemBarStyle.auto(clear, clear) { paletteOf(Settings.now.palette).dark })
        @Suppress("DEPRECATION") // edge to edge, this only means "tell me about the keyboard, don't pan"
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onBackPressedDispatcher.addCallback(this) { if (CallManager.primary != null) moveTaskToBack(true) else finish() }
        lifecycleScope.launch {
            lifecycle.withStarted {}
            // Runs outside the UI, so it also works while the screen is off. A new call cancels it.
            CallManager.calls.collectLatest { calls ->
                if (CallOrder.primary(calls) != null) return@collectLatest
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    delay(1800)
                    if (CallManager.lastEnded.value?.endReason != null) delay(2200)
                }
                closeIfDone()
            }
        }
        setContent { BitTheme { CallRoot() } }
    }

    private fun closeIfDone() { if (CallManager.primary == null) finish() }

    private fun justEnded(ui: CallUi?): Boolean {
        val placed = ui?.call?.details?.creationTimeMillis ?: return false
        return System.currentTimeMillis() - placed in 0..15_000
    }

    @Composable
    private fun CallRoot() {
        val calls by CallManager.calls.collectAsState()
        val ended by CallManager.lastEnded.collectAsState()
        val primary = CallOrder.primary(calls)
        // The call this screen was last about, kept for the end card. A plain holder: not state.
        val last = remember { arrayOfNulls<CallUi>(1) }
        if (primary != null) last[0] = primary
        val was = last[0]
        val shown = primary
            ?: (calls.firstOrNull { it.call === was?.call } ?: ended?.takeIf { was == null || it.call === was.call } ?: was)?.copy(state = Call.STATE_DISCONNECTED)
            ?: return
        Box(Modifier.fillMaxSize()) {
            InCallScreen(shown, calls, onEarMode = { proximity.want(it) }, onClose = ::closeIfDone)
            // Phones without proximity screen-off: a black screen that swallows touches.
            val near by proximity.near.collectAsState()
            if (near) Box(
                Modifier.fillMaxSize().background(Color.Black)
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
            )
        }
    }
}

private enum class Panel { NONE, KEYPAD, NOTES, CUE, REPLY, AUDIO, EARS }

private val DIALING = setOf(Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW, Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_PULLING_CALL)

/** How a call ended, in plain words. [declined] = the Decline button on this screen was used. */
internal fun callResult(ui: CallUi, declined: Boolean): CallResult {
    val cause = ui.call.details?.disconnectCause?.code
    return when {
        ui.connectTime > 0 -> CallResult("CALL OVER", ui.endReason, good = true)
        ui.incoming && (declined || cause == DisconnectCause.REJECTED || cause == DisconnectCause.LOCAL) -> CallResult("DECLINED")
        ui.incoming && cause == DisconnectCause.ANSWERED_ELSEWHERE -> CallResult("ANSWERED ELSEWHERE")
        ui.incoming -> CallResult("MISSED CALL")
        ui.endReason != null -> CallResult("CALL FAILED", ui.endReason)
        cause == DisconnectCause.LOCAL -> CallResult("CALL ENDED")
        else -> CallResult("NO ANSWER")
    }
}

private fun keyguardUp(context: Context) = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

/** Runs [then] now, or after the person has unlocked the phone. */
private fun afterUnlock(context: Context, then: () -> Unit) {
    val activity = context as? Activity
    if (activity == null || !keyguardUp(context)) { then(); return }
    context.getSystemService(KeyguardManager::class.java).requestDismissKeyguard(activity, object : KeyguardManager.KeyguardDismissCallback() {
        override fun onDismissSucceeded() = then()
        override fun onDismissError() = then() // e.g. it was already gone
    })
}

/** Private details stay off the lock screen; checked again each time the screen comes back. */
@Composable
private fun rememberLocked(): Boolean {
    val context = LocalContext.current
    var locked by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) { locked = keyguardUp(context); onPauseOrDispose {} }
    return locked
}

private class DeckButton(val label: String, val icon: String, val on: Color? = null, val enabled: Boolean = true, val action: () -> Unit)

@Composable
internal fun InCallScreen(ui: CallUi, calls: List<CallUi>, onEarMode: (Boolean) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    val audio by CallManager.audio.collectAsState()
    val recording by CallManager.recording.collectAsState()
    val hold by CallManager.hold.collectAsState()
    val waiting = CallOrder.waiting(calls)
    val held = CallOrder.held(calls)
    val ringing = ui.state == Call.STATE_RINGING
    val dialing = ui.state in DIALING
    val locked = rememberLocked()

    var picked by rememberSaveable { mutableStateOf(Panel.NONE) }
    var more by rememberSaveable { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf("") } // keypad digits survive closing the pad
    // Quick replies belong to a ringing call, everything else to a live one.
    val panel = if (ringing == (picked == Panel.REPLY)) picked else Panel.NONE
    fun toggle(x: Panel) { picked = if (panel == x) Panel.NONE else x }

    // Screen off at the ear: only on the earpiece, during an outgoing/active/held call, and not
    // while the keypad is open (you're looking at it to press digits).
    val offHook = ui.state in setOf(Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_ACTIVE, Call.STATE_HOLDING)
    val onEarpiece = audio.current?.let { it.kind == RouteKind.EARPIECE } ?: !audio.speaker
    val earMode = offHook && onEarpiece && panel != Panel.KEYPAD
    LaunchedEffect(earMode) { onEarMode(earMode) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) RecorderService.start(context) else toast(context, "Recording needs the microphone permission.")
    }

    var declined by remember { mutableStateOf<Call?>(null) }
    if (ui.state == Call.STATE_DISCONNECTED) {
        // The next call on this screen starts with a clean deck.
        SideEffect { app.bitcall.ears.EarTest.stop(); picked = Panel.NONE; more = false; typed = "" }
        val secs = remember { if (ui.connectTime > 0) (System.currentTimeMillis() - ui.connectTime) / 1000 else 0L }
        val game = LocalBitSettings.current.gameOn
        val xp = remember(ui.call) { if (game && !ui.enemy) app.bitcall.game.callXp(secs, ui.number) else null }
        CallOverScreen(nameOf(ui), ui.photoUri, ui.enemy, callResult(ui, declined === ui.call), secs, xp, onClose)
        return
    }
    BackHandler(enabled = panel != Panel.NONE || more) { if (panel != Panel.NONE) picked = Panel.NONE else more = false }

    // "GO!" the moment the other side picks up (or you answer).
    var lastState by remember { mutableStateOf(ui.state) }
    var go by remember { mutableStateOf(false) }
    LaunchedEffect(ui.state) {
        go = ui.state == Call.STATE_ACTIVE && lastState != Call.STATE_ACTIVE && lastState != Call.STATE_HOLDING
        lastState = ui.state
    }

    // One call ended while another goes on: say so briefly, without covering anything.
    val lastEnded by CallManager.lastEnded.collectAsState()
    val before = remember { CallManager.lastEnded.value }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(lastEnded) {
        val e = lastEnded
        notice = if (e == null || e === before || e.call === ui.call) null else callResult(e, declined === e.call).let { "${nameOf(e)}: ${it.reason ?: it.title.lowercase()}" }
        if (notice != null) { delay(2500); notice = null }
    }

    val session by CallManager.session.collectAsState()
    val transcript by (session?.transcript ?: CallManager.partial).collectAsState()
    val partial by CallManager.partial.collectAsState()
    val pickSim = ui.state == Call.STATE_SELECT_PHONE_ACCOUNT && ui.accounts.isNotEmpty()
    // Live transcript fills the middle automatically whenever it has text.
    val showTranscript = panel == Panel.NONE && !ringing && (transcript.isNotBlank() || partial.isNotBlank())
    val body = panel != Panel.NONE || showTranscript || pickSim

    val content: @Composable (tight: Boolean) -> Unit = { tight ->
        when {
            pickSim -> SimPicker(ui.accounts)
            panel == Panel.KEYPAD -> InCallKeypad(typed, tight, onBack = { picked = Panel.NONE }) { typed += it }
            panel == Panel.NOTES -> session?.let { key(it.id) { NotesPanel(it) } }
            panel == Panel.CUE -> CuePanel(ui.number, locked)
            panel == Panel.EARS -> EarTestPanel()
            panel == Panel.AUDIO -> AudioPanel(audio, s.neverAutoAudio) { picked = Panel.NONE }
            panel == Panel.REPLY -> ReplyPanel(ui) { text -> declined = ui.call; CallManager.declineWithText(text) }
            showTranscript -> Card(Modifier.fillMaxWidth()) {
                PanelTitle("note", "LIVE TRANSCRIPT")
                Text(transcript + if (partial.isNotBlank()) "\n$partial…" else "", style = px(10, p.text), modifier = Modifier.padding(top = 8.dp))
            }
        }
    }

    val twoCalls = held != null || ui.canMerge
    val addCall = DeckButton("ADD CALL", "plus", enabled = !dialing) {
        afterUnlock(context) { safeStart(context, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    val onHold = ui.state == Call.STATE_HOLDING
    // Shizuku is set up but this phone hasn't been tested yet (or the test is still on screen).
    val earsUntested = remember(more, s.earsMode, panel) { panel == Panel.EARS || (s.earsMode.isEmpty() && CallEars.state(context) == CallEars.State.READY) }
    val grid = if (!more) listOf(
        DeckButton(if (audio.muted) "MUTED" else "MUTE", if (audio.muted) "mute" else "mic", if (audio.muted) p.keys[2] else null) { CallManager.setMuted(!audio.muted) },
        DeckButton("KEYPAD", "keypad", p.accent.takeIf { panel == Panel.KEYPAD }) { toggle(Panel.KEYPAD) },
        // One button always opens the audio picker: phone, speaker, headphones, each Bluetooth device.
        DeckButton("AUDIO", audio.current?.let(::routeIcon) ?: "speaker", p.keys[5].takeIf { panel == Panel.AUDIO || audio.speaker || audio.onHeadset }) { toggle(Panel.AUDIO) },
        DeckButton(if (onHold) "RESUME" else "HOLD", if (onHold) "play" else "pause", p.keys[2].takeIf { onHold }, enabled = !dialing && ui.canHold) { CallManager.toggleHold() },
        when {
            ui.canMerge -> DeckButton("MERGE", "merge") { CallManager.merge() }
            held != null -> DeckButton("SWAP", "swap") { CallManager.swap() }
            else -> addCall
        },
        DeckButton("MORE", "more", if (recording) p.bad else if (hold != HoldState.OFF || panel == Panel.NOTES || panel == Panel.CUE) p.accent else null) { more = true },
    ) else buildList {
        add(DeckButton(if (recording) "STOP REC" else "RECORD", if (recording) "stop" else "record", p.keys[2].takeIf { recording }, enabled = !dialing) {
            when {
                recording -> RecorderService.stop(context)
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> RecorderService.start(context)
                else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        })
        add(DeckButton("NOTES", "note", p.accent.takeIf { panel == Panel.NOTES }) { toggle(Panel.NOTES) })
        if (s.holdForMe) add(DeckButton("HOLD FOR ME", "hourglass", p.keys[5].takeIf { hold != HoldState.OFF }, enabled = !dialing) {
            if (hold == HoldState.OFF) CallManager.startHoldForMe() else CallManager.stopHoldForMe()
        })
        if (s.magicCue) add(DeckButton("MAGIC CUE", "sparkle", p.accent.takeIf { panel == Panel.CUE }) { toggle(Panel.CUE) })
        if (twoCalls) add(addCall)
        else if (earsUntested) add(DeckButton("EAR TEST", "earpiece", p.accent.takeIf { panel == Panel.EARS }, enabled = !dialing) { toggle(Panel.EARS) })
        else add(DeckButton("TRANSCRIBE", "chat", enabled = !dialing) { CallManager.startTranscript(); toast(context, "Listening. Words show up here as people talk.") })
        add(DeckButton("BACK", "back") { more = false })
    }

    val gate = rememberAnswerGate(ui.call)
    val answer = { gate.run(true) { CallManager.answer() } }
    val decline = { gate.run(false) { declined = ui.call; CallManager.declineRinging() } }
    val strips: @Composable () -> Unit = {
        Strips(ui, held, hold, ringing, pinnedHuman = hold == HoldState.HUMAN) { declined = null; held?.let { CallManager.endCall(it) } }
    }
    // Things that need an answer now, so they're pinned right above the buttons.
    val urgent: (@Composable () -> Unit)? = if (waiting != null || hold == HoldState.HUMAN) ({
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hold == HoldState.HUMAN) HoldBanner(true)
            waiting?.let { w -> WaitingCard(w) { declined = w.call; CallManager.declineWaiting() } }
        }
    }) else null

    val pad = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val top = pad.calculateTopPadding()
        val bottom = pad.calculateBottomPadding().coerceAtLeast(12.dp)
        val left = pad.calculateStartPadding(dir)
        val right = pad.calculateEndPadding(dir)
        val full = maxHeight
        val width = maxWidth
        val usable = full - top - bottom
        val wide = maxWidth >= 600.dp
        // Room for the button grid to stay put? With a panel open it takes a taller screen.
        val roomy = usable >= (if (body) 620.dp else 520.dp) + if (s.largeText) 40.dp else 0.dp
        val cellHeight = if (s.largeText) 80.dp else if (usable < 660.dp) 68.dp else 76.dp
        val endHeight = if (usable < 420.dp) 64.dp else 76.dp

        @Composable fun RingControls(space: Dp) {
            val track = (space - if (s.largeText) 206.dp else 156.dp).coerceAtMost(200.dp)
            RingDeck(track.takeIf { it >= 156.dp && panel != Panel.REPLY }, panel == Panel.REPLY, { toggle(Panel.REPLY) }, answer, decline)
        }

        // The panel (or any stack of extras) in a scrolling region that gives way to the buttons.
        @Composable fun Scrolling(modifier: Modifier, inner: @Composable () -> Unit) = Column(
            modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { inner() }

        if (wide) Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CallScene(ui, audio, recording, locked, PaddingValues(start = left + 12.dp, end = 12.dp, top = top + 8.dp), full, strips)
                GoFlash(go)
                Notice(notice, Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
            val deck = (width * 0.46f).coerceIn(300.dp, 440.dp)
            Column(
                Modifier.width(deck + right).fillMaxHeight().deckFace(vertical = true).padding(start = 14.dp, end = 12.dp + right, top = top + 8.dp, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val space = usable - 8.dp
                if (ringing) {
                    if (body) Scrolling(Modifier.weight(1f)) { content(false) } else Spacer(Modifier.weight(1f))
                    RingControls(space)
                } else {
                    if (body) {
                        Scrolling(Modifier.weight(1f)) { if (!roomy) CloseRow(panel) { picked = Panel.NONE }; content(!roomy) }
                        urgent?.invoke()
                        if (roomy) DeckGrid(grid, cellHeight)
                    } else {
                        urgent?.invoke()
                        BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.BottomCenter) {
                            val cell = ((maxHeight - 8.dp) / 2).coerceIn(72.dp, 128.dp)
                            Column(Modifier.verticalScroll(rememberScrollState())) { DeckGrid(grid, cell) }
                        }
                    }
                    EndButton(endHeight)
                }
            }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            val scene = roomy && !body
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (scene) CallScene(ui, audio, recording, locked, PaddingValues(start = 14.dp, end = 14.dp, top = top + 8.dp), maxHeight, strips)
                else Scrolling(Modifier.padding(start = 14.dp, end = 14.dp, top = top)) {
                    CallerCard(ui, audio, recording, locked)
                    strips()
                    if (body && !roomy && !ringing) CloseRow(panel) { picked = Panel.NONE }
                    if (body) content(!roomy) else if (!ringing) DeckGrid(grid, cellHeight)
                }
                GoFlash(go)
                Notice(notice, Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
            Column(
                Modifier.fillMaxWidth().deckFace(vertical = false).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (ringing) RingControls(usable - if (roomy) 290.dp else 380.dp)
                else {
                    urgent?.invoke()
                    if (roomy && (urgent == null || usable >= 780.dp)) DeckGrid(grid, cellHeight)
                    EndButton(endHeight)
                }
            }
        }
    }
}

private fun nameOf(ui: CallUi) = ui.name ?: Phone.pretty(ui.number)

/** The dark console the buttons sit on, with a lit edge where it meets the scene. */
@Composable
private fun Modifier.deckFace(vertical: Boolean): Modifier {
    val p = LocalPalette.current
    return drawBehind {
        val a = ap().toFloat()
        drawRect(p.bg)
        val edge = if (vertical) Size(a, size.height) else Size(size.width, a)
        drawRect(lighten(p.surface2, 0.35f), Offset.Zero, edge)
        drawRect(p.surface2, if (vertical) Offset(a, 0f) else Offset(0f, a), edge)
    }
}

// --- who's on the line ------------------------------------------------------------------------

/**
 * The big picture: caller and timer in the sky, their portrait, Bit on the hill and the signal
 * between the towers. The portrait takes whatever room is left; if even that's gone, it scrolls.
 */
@Composable
private fun CallScene(ui: CallUi, audio: AudioUi, recording: Boolean, locked: Boolean, pad: PaddingValues, height: Dp, strips: @Composable () -> Unit) {
    val ringing = ui.state == Call.STATE_RINGING
    val danger = ringing && ui.enemy
    val link = when {
        ringing -> Link.RINGING
        ui.state in DIALING -> Link.DIALING
        ui.state == Call.STATE_HOLDING -> Link.HOLD
        audio.muted -> Link.MUTED
        else -> Link.TALKING
    }
    Box(Modifier.fillMaxWidth().height(height)) {
        SceneBackdrop(Modifier.fillMaxSize(), towers = 2, alert = ringing)
        if (danger) SpamSky()
        SignalLink(link, danger = danger)
        SubcomposeLayout(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { c ->
            val x = pad.calculateStartPadding(layoutDirection).roundToPx()
            val inner = Constraints(maxWidth = (c.maxWidth - x - pad.calculateEndPadding(layoutDirection).roundToPx()).coerceAtLeast(0))
            val gap = 10.dp.roundToPx()
            val headTop = pad.calculateTopPadding().roundToPx()
            val head = subcompose("head") { SceneHeader(ui, audio, recording, locked) }.map { it.measure(inner) }
            val foot = subcompose("strips") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { strips() } }.map { it.measure(inner) }
            val view = height.roundToPx()
            val headH = head.sumOf { it.height }
            val footH = foot.sumOf { it.height }
            val room = view - headTop - headH - footH - 2 * gap
            // Leave the towers clear when there's space, then just Bit, then nothing.
            val ground = when { room >= 270.dp.roundToPx() -> 148; room >= 170.dp.roundToPx() -> 92; else -> 0 }.dp.roundToPx()
            val side = minOf(room - ground, 192.dp.roundToPx(), inner.maxWidth / 2).let { if (it < 56.dp.roundToPx()) 0 else it / ap4() * ap4() }
            val face = if (side == 0) emptyList() else subcompose("face") {
                Box(Modifier.shake(danger)) { PixelAvatar(ui.name ?: ui.number, ui.photoUri, side.toDp(), ui.enemy) }
            }.map { it.measure(Constraints()) }
            val used = headTop + headH + footH + 2 * gap + side
            val total = maxOf(view, used)
            val bit = if (view - used < 84.dp.roundToPx()) emptyList() else subcompose("bit") {
                BitSprite(if (danger) "panic" else if (link == Link.HOLD) "sleep" else if (ringing) "wave" else "idle", size = 64.dp)
            }.map { it.measure(Constraints()) }
            val sky = ((view - used - ground) / 3).coerceIn(0, 40.dp.roundToPx()) // a little air above the name
            layout(c.maxWidth, total) {
                fun mid(w: Int) = x + (inner.maxWidth - w) / 2
                var y = headTop + sky
                head.forEach { it.place(mid(it.width), y); y += it.height }
                y += gap
                face.forEach { it.place(mid(it.width), y); y += it.height }
                y += gap
                foot.forEach { it.place(mid(it.width), y); y += it.height }
                bit.forEach { it.place((c.maxWidth - it.width) / 2, view - it.height - 16.dp.roundToPx()) }
            }
        }
    }
}

/** Four art pixels, so the portrait frame always lands on the grid. */
private fun androidx.compose.ui.unit.Density.ap4() = Math.round(2.dp.toPx()).coerceAtLeast(1) * 4

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneHeader(ui: CallUi, audio: AudioUi, recording: Boolean, locked: Boolean) {
    val ringing = ui.state == Call.STATE_RINGING
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val name = nameOf(ui)
        SkyText(name, if (name.length > 18) 18 else 26, maxLines = 2)
        CallStatus(ui, 18, sky = true)
        if (ui.name != null && ui.number.isNotBlank() && ui.state != Call.STATE_ACTIVE) SkyText(Phone.pretty(ui.number), 11, Color(0xFFDDD8F5))
        Tags(ui, audio, recording)
        if (ringing && !ui.enemy) CallerHint(ui.number, locked)
    }
}

/** The same facts in one row, for when a panel or a small screen needs the space. */
@Composable
private fun CallerCard(ui: CallUi, audio: AudioUi, recording: Boolean, locked: Boolean) {
    val p = LocalPalette.current
    Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PixelAvatar(ui.name ?: ui.number, ui.photoUri, 64.dp, ui.enemy)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(nameOf(ui), style = px(15, p.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
                CallStatus(ui, 13, sky = false)
                Tags(ui, audio, recording)
            }
        }
        if (ui.state == Call.STATE_RINGING && !ui.enemy) CallerHint(ui.number, locked)
    }
}

/** Timer, CALLING…, INCOMING CALL. On its own so a tick redraws one line of text, not the screen. */
@Composable
private fun CallStatus(ui: CallUi, size: Int, sky: Boolean) {
    val p = LocalPalette.current
    val color = if (sky) LCD_GREEN else p.good
    @Composable fun line(text: String, c: Color, m: Modifier = Modifier) {
        if (sky) SkyText(text, size, c, m) else Text(text, style = px(size, c), modifier = m)
    }
    when (ui.state) {
        Call.STATE_RINGING -> line("INCOMING CALL", if (ui.enemy) (if (sky) Color(0xFFFFB0A0) else p.bad) else color, Modifier.blink())
        in DIALING -> if (ui.state == Call.STATE_SELECT_PHONE_ACCOUNT) line("PICK A LINE", color) else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            line("CALLING", color); WaitingDots(color)
        }
        Call.STATE_HOLDING -> line("ON HOLD", if (sky) Color(0xFFFFD147) else p.text)
        Call.STATE_DISCONNECTING -> line("HANGING UP", if (sky) Color.White else p.dim)
        Call.STATE_ACTIVE -> if (ui.connectTime <= 0) line("CONNECTED", color) else {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(ui.connectTime) {
                while (true) { now = System.currentTimeMillis(); delay(1000 - Math.floorMod(now - ui.connectTime, 1000L)) }
            }
            line(DateUtils.formatElapsedTime((now - ui.connectTime).coerceAtLeast(0) / 1000), color)
        }
        else -> {}
    }
}

/** Small labels: spam warning, REC, muted, where the sound goes, why bitcall let it ring. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tags(ui: CallUi, audio: AudioUi, recording: Boolean) {
    val p = LocalPalette.current
    @Composable fun tag(icon: String, text: String, color: Color, m: Modifier = Modifier, big: Boolean = false) = Row(
        m.drawBehind { pixelBlock(darken(color, 0.4f), 0f, 0f, size.width, size.height, ap().toFloat(), 1) }.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) { PixelIcon(icon, size = if (big) 32.dp else 16.dp); Text(text, style = px(if (big) 13 else 9, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (ui.enemy) tag("invader", "LIKELY SPAM", p.bad, big = true)
        ui.policyNote?.let { tag("shield", it, Color(0xFF5F55A8)) }
        if (recording) tag("record", "REC", p.bad, Modifier.blink())
        if (audio.muted) tag("mute", "MUTED", Color(0xFF8A5A12))
        audio.current?.takeIf { it.kind != RouteKind.EARPIECE && ui.state != Call.STATE_RINGING }?.let { tag(routeIcon(it), it.name.uppercase(), Color(0xFF27A6DE)) }
    }
}

/** Why they might be calling, from your notes, calendar and call history. Never on the lock screen. */
@Composable
private fun CallerHint(number: String, locked: Boolean) {
    if (locked || !LocalBitSettings.current.magicCue) return
    val context = LocalContext.current
    val hint by produceState<String?>(null, number) {
        value = runCatching { MagicCue.cuesIfAllowed(context, number) }.getOrDefault(emptyList())
            .firstOrNull { !it.startsWith("No cues") && !it.startsWith("✉") }
    }
    hint?.let { SpeechBubble(splitIcon(it).second, Modifier.padding(top = 6.dp).widthIn(max = 320.dp)) }
}

// --- strips and banners -----------------------------------------------------------------------

/** Held call, digits waiting to be sent, Hold for Me: only what applies right now. */
@Composable
private fun Strips(ui: CallUi, held: CallUi?, hold: HoldState, ringing: Boolean, pinnedHuman: Boolean, onEndHeld: () -> Unit) {
    val p = LocalPalette.current
    val postDial by CallManager.postDialWait.collectAsState()
    postDial?.let { rest ->
        Card(Modifier.fillMaxWidth()) {
            Text("Send \"$rest\" now?", style = px(11, p.text))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WideButton("play", "SEND", p.good, Modifier.weight(1f)) { CallManager.sendPostDial(true) }
                WideButton("close", "SKIP", p.surface2, Modifier.weight(1f)) { CallManager.sendPostDial(false) }
            }
        }
    }
    if (hold != HoldState.OFF && !pinnedHuman) HoldBanner(false)
    held?.let { h ->
        Row(
            Modifier.fillMaxWidth().drawBehind { pixelPanel(p.surface2, lighten(p.surface2, 0.3f), darken(p.bg, 0.8f)) }.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PixelIcon("pause")
            Column(Modifier.weight(1f)) {
                Text("ON HOLD", style = px(8, p.dim))
                Text(nameOf(h), style = px(11, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // While another call rings, swapping would answer the wrong question.
            if (!ringing) PixelButton(p.accent, Modifier.heightIn(min = 48.dp), onClick = { CallManager.swap() }) {
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PixelIcon("swap"); Text("SWAP", style = px(9, onColor(p.accent)))
                }
            }
            PixelIconButton("hangup", "Hang up the held call", onClick = onEndHeld)
        }
    }
}

@Composable
private fun HoldBanner(human: Boolean) {
    val p = LocalPalette.current
    val c = if (human) p.good else p.surface2
    PixelButton(c, Modifier.fillMaxWidth(), onClick = { CallManager.stopHoldForMe() }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HoldSprite(human)
            Column(Modifier.weight(1f)) {
                Text(if (human) "SOMEONE'S ON THE LINE!" else "HOLD FOR ME", style = px(12, onColor(c)))
                Text(if (human) "Tap to unmute and talk." else "You're muted. Listening for a person. Tap to stop.", style = px(9, onColor(c)))
            }
        }
    }
}

/** A second call ringing in while you talk. */
@Composable
private fun WaitingCard(w: CallUi, onDecline: () -> Unit) {
    val p = LocalPalette.current
    val gate = rememberAnswerGate(w.call)
    Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PixelAvatar(w.name ?: w.number, w.photoUri, 56.dp, w.enemy)
            Column(Modifier.weight(1f)) {
                Text(if (w.enemy) "CALL WAITING: LIKELY SPAM" else "CALL WAITING", style = px(9, if (w.enemy) p.bad else p.accent), modifier = Modifier.blink())
                Text(nameOf(w), style = px(13, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PixelButton(p.bad, Modifier.size(64.dp, 56.dp), onClick = { gate.run(false, onDecline) }) { PixelIcon("hangup", ramp = "bone", label = "Decline waiting call") }
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WideButton("pause", "HOLD + ANSWER", p.good, Modifier.weight(1f)) { gate.run(true) { CallManager.answerWaiting(endCurrent = false) } }
            WideButton("phone", "END + ANSWER", p.surface2, Modifier.weight(1f)) { gate.run(true) { CallManager.answerWaiting(endCurrent = true) } }
        }
    }
}

@Composable
private fun WideButton(icon: String, label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    PixelButton(color, modifier.heightIn(min = 56.dp), onClick = onClick) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PixelIcon(icon); Text(label, style = px(10, onColor(color)), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Notice(text: String?, modifier: Modifier) {
    val p = LocalPalette.current
    if (text != null) Row(
        modifier.drawBehind { pixelPanel(p.surface, lighten(p.surface2, 0.3f), darken(p.bg, 0.8f)) }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { PixelIcon("hangup"); Text(text, style = px(10, p.text), maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

// --- the deck ---------------------------------------------------------------------------------

/** Three big buttons per row: icon on top, label below, lit up in colour while they're on. */
@Composable
private fun DeckGrid(buttons: List<DeckButton>, height: Dp) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        buttons.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { b ->
                    val face = b.on ?: p.surface2
                    PixelButton(face, Modifier.weight(1f).height(height).semantics { if (b.on != null) stateDescription = "On" }, enabled = b.enabled, onClick = b.action) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            PixelIcon(b.icon, size = if (height >= 104.dp) 48.dp else 32.dp, ramp = if (b.enabled) null else "steel")
                            Text(b.label, style = px(10, if (!b.enabled) p.dim else onColor(face)), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun EndButton(height: Dp) {
    val p = LocalPalette.current
    val view = androidx.compose.ui.platform.LocalView.current
    PixelButton(p.bad, Modifier.widthIn(max = 320.dp).fillMaxWidth(0.8f).height(height), onClick = {
        view.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT)
        CallManager.hangup()
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PixelIcon("hangup", size = 48.dp, ramp = "bone"); Text("END", style = px(18, onColor(p.bad)))
        }
    }
}

/** Ringing: swipe track with reply and silence beside it, then the two big buttons. */
@Composable
private fun RingDeck(track: Dp?, replying: Boolean, onReply: () -> Unit, onAnswer: () -> Unit, onDecline: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        @Composable fun side(icon: String, label: String, on: Boolean, m: Modifier, click: () -> Unit) {
            val c = if (on) p.accent else p.surface2
            PixelButton(c, m, onClick = click) {
                val inner: @Composable () -> Unit = { PixelIcon(icon); Text(label, style = px(10, onColor(c)), maxLines = 1) }
                if (track != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) { inner() }
                else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { inner() }
            }
        }
        val h = if (track != null) 80.dp else 56.dp
        side("chat", "REPLY", replying, Modifier.weight(1f).height(h), onReply)
        if (track != null) SwipeToAnswer(onAnswer, onDecline, track)
        side("bell_off", "SILENCE", false, Modifier.weight(1f).height(h)) { CallManager.silence(); toast(context, "Ringer off. The call is still coming in.") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        @Composable fun big(icon: String, label: String, c: Color, click: () -> Unit) = PixelButton(c, Modifier.weight(1f).height(76.dp), onClick = click) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelIcon(icon, size = 48.dp, ramp = "bone"); Text(label, style = px(14, onColor(c)), maxLines = 1)
            }
        }
        big("hangup", "DECLINE", p.bad, onDecline)
        big("phone", "ANSWER", p.good, onAnswer)
    }
}

// --- panels -----------------------------------------------------------------------------------

@Composable
internal fun PanelTitle(icon: String, text: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    PixelIcon(icon); Text(text, style = px(11, LocalPalette.current.accent))
}

/** On small screens the panel takes the buttons' place, so it brings its own way out. */
@Composable
private fun CloseRow(panel: Panel, onClose: () -> Unit) {
    if (panel != Panel.NONE && panel != Panel.KEYPAD) WideButton("back", "BACK TO BUTTONS", LocalPalette.current.surface2, Modifier.fillMaxWidth(), onClose)
}

@Composable
private fun InCallKeypad(typed: String, tight: Boolean, onBack: () -> Unit, onKey: (Char) -> Unit) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val press by rememberUpdatedState(onKey)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // In a tight space the way back shares the line with the number, so all four rows fit.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tight) PixelButton(p.surface2, Modifier.size(72.dp, 48.dp), onClick = onBack) { PixelIcon("back", label = "Back to buttons") }
            Box(
                Modifier.weight(1f).drawBehind { pixelPanel(Color(0xFF0E2430), p.surface2, darken(p.bg, 0.7f), inset = true) }.heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) { Text(typed.takeLast(18).ifEmpty { " " }, style = px(16, LCD_GREEN).copy(shadow = null), maxLines = 1) }
        }
        KEYS.chunked(3).forEachIndexed { row, keys ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                keys.forEachIndexed { col, (d, sub) ->
                    val color = p.key(row * 3 + col, s)
                    val ch = d.single()
                    val touched = remember { booleanArrayOf(false) }
                    // The tone lasts as long as the finger does. A screen reader's click has no finger: one short tone.
                    val hold = Modifier.pointerInput(ch) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            touched[0] = true
                            CallManager.playTone(ch)
                            press(ch)
                            try { do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed }) } finally {
                                CallManager.stopTone()
                                touched[0] = false
                            }
                        }
                    }
                    PixelButton(color, Modifier.weight(1f).height(if (tight) 48.dp else 60.dp).then(hold), onClick = { if (!touched[0]) { CallManager.dtmf(ch); press(ch) } }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d, style = px(17, onColor(color)))
                            if (sub.length > 2 && !tight) Text(sub, style = px(7, onColor(color)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotesPanel(session: CallSession) {
    val p = LocalPalette.current
    // The field owns its text, so fast typing never fights a round trip. Each edit also goes straight
    // to the call's session (memory only), which is what gets saved the instant the call ends.
    var text by rememberSaveable(session.id) { mutableStateOf(session.notes.value) }
    val transcript by session.transcript.collectAsState()
    val partial by CallManager.partial.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PixelTextField(text, { text = it; session.notes.value = it }, Modifier.fillMaxWidth(), placeholder = "Type here. It's saved with this call.", label = "Call notes", singleLine = false, minLines = 3)
        WideButton("note", if (remember { CallManager.canHearCalls() }) "TRANSCRIBE" else "TRANSCRIBE (SPEAKER)", p.surface2, Modifier.fillMaxWidth()) { CallManager.startTranscript() }
        if (transcript.isNotBlank() || partial.isNotBlank()) Card(Modifier.fillMaxWidth()) {
            Text("TRANSCRIPT (best effort)", style = px(9, p.accent))
            Text(transcript + if (partial.isNotBlank()) "\n$partial…" else "", style = px(10, p.text), modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun CuePanel(number: String, locked: Boolean) {
    val p = LocalPalette.current
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        PanelTitle("sparkle", "WHAT YOUR PHONE KNOWS")
        if (locked) {
            Text("Unlock your phone to see notes, birthdays and plans with this person.", style = px(10, p.text), modifier = Modifier.padding(vertical = 8.dp))
            // Resuming after the unlock re-checks the lock and fills this in.
            WideButton("lock", "UNLOCK", p.accent, Modifier.fillMaxWidth()) { afterUnlock(context) {} }
            return@Card
        }
        val cues by produceState<List<String>?>(null, number) {
            value = runCatching { MagicCue.cuesIfAllowed(context, number) }.getOrDefault(listOf("Couldn't look that up just now."))
        }
        (cues ?: listOf("Thinking…")).forEach { IconText(it, px(10, p.text), Modifier.padding(top = 8.dp)) }
    }
}

private fun routeIcon(r: AudioRoute) = when {
    r.isWatch -> "watch"
    r.kind == RouteKind.EARPIECE -> "earpiece"
    r.kind == RouteKind.SPEAKER -> "speaker"
    r.isHeadset -> "headphones"
    else -> "bluetooth"
}

@Composable
private fun AudioPanel(audio: AudioUi, never: Set<String>, onDone: () -> Unit) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("SEND CALL AUDIO TO", style = px(10, p.accent))
        if (audio.routes.isEmpty()) Text("Looking for speakers and headphones…", style = px(10, p.dim))
        audio.routes.forEach { r ->
            val on = r.key == audio.current?.key
            val c = if (on) p.keys[5] else p.surface2
            PixelButton(
                c, Modifier.fillMaxWidth().heightIn(min = 64.dp),
                // Long-press a Bluetooth device to stop (or allow) automatic connection.
                onLongClick = if (r.kind == RouteKind.BLUETOOTH && !r.isWatch) ({
                    Settings.update { it.copy(neverAutoAudio = if (r.name in it.neverAutoAudio) it.neverAutoAudio - r.name else it.neverAutoAudio + r.name) }
                }) else null,
                onClick = { CallManager.selectRoute(r); onDone() },
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PixelIcon(routeIcon(r))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = px(13, onColor(c)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (r.isHeadset && (r.isWatch || r.name in never)) Text(if (r.isWatch) "Watch: never connects by itself" else "Never connects by itself", style = px(8, onColor(c)))
                    }
                    if (on) PixelIcon("check", label = "In use")
                }
            }
        }
        if (audio.routes.any { it.kind == RouteKind.BLUETOOTH && !it.isWatch }) Text("Hold down on headphones to stop (or allow) them connecting by themselves.", style = px(8, p.dim))
    }
}

/** Decline with a text message: an AI suggestion when that's on, then your own quick replies. */
@Composable
private fun ReplyPanel(ui: CallUi, onSend: (String) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val s = LocalBitSettings.current
    val smart by produceState<String?>(null, ui.number) {
        value = withContext(Dispatchers.IO) { runCatching { app.bitcall.ai.BitAi.smartDecline(context, ui.name, null) }.getOrNull() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("DECLINE AND TEXT", style = px(10, p.accent))
        @Composable fun reply(icon: String, text: String, c: Color) = PixelButton(c, Modifier.fillMaxWidth().heightIn(min = 60.dp), onClick = { onSend(text) }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PixelIcon(icon); Text(text, style = px(11, onColor(c)))
            }
        }
        smart?.takeIf { it.isNotBlank() }?.let { reply("sparkle", it, p.accent) }
        s.quickReplies.forEach { reply("chat", it, p.surface2) }
    }
}

/** Dual SIM with no default line: pick which SIM/eSIM this call goes out on. */
@Composable
private fun SimPicker(accounts: List<android.telecom.PhoneAccountHandle>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var always by rememberSaveable { mutableStateOf(false) }
    val labels by produceState(accounts.indices.map { "SIM ${it + 1}" to "" }, accounts) {
        value = withContext(Dispatchers.IO) {
            val telecom = runCatching { context.getSystemService(android.telecom.TelecomManager::class.java) }.getOrNull()
            accounts.mapIndexed { i, h ->
                @Suppress("MissingPermission")
                val a = runCatching { telecom?.getPhoneAccount(h) }.getOrNull()
                (a?.label?.toString() ?: "SIM ${i + 1}") to a?.address?.schemeSpecificPart?.takeIf { it.isNotBlank() }?.let { Phone.pretty(it) }.orEmpty()
            }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        PanelTitle("signal", "CALL WITH WHICH LINE?")
        accounts.forEachIndexed { i, h ->
            val (name, number) = labels.getOrElse(i) { "SIM ${i + 1}" to "" }
            val c = p.keys[(i * 5 + 5) % p.keys.size]
            PixelButton(c, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 72.dp), onClick = { CallManager.chooseAccount(h, always) }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(name, style = px(14, onColor(c)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (number.isNotEmpty()) Text(number, style = px(10, onColor(c)))
                }
            }
        }
        PixelCheck("Always use this line", always, Modifier.padding(top = 8.dp)) { always = it }
    }
}
