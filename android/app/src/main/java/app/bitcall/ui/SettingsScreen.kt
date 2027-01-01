package app.bitcall.ui

import android.app.DownloadManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bitcall.ai.BitAi
import app.bitcall.ai.Cloud
import app.bitcall.ai.KeyVault
import app.bitcall.ai.ModelCatalog
import app.bitcall.ai.ModelManager
import app.bitcall.ai.ModelRole
import app.bitcall.ai.ModelSpec
import app.bitcall.ai.ModelStatus
import app.bitcall.assist.ChipSound
import app.bitcall.data.BitSettings
import app.bitcall.data.Blocklist
import app.bitcall.data.NotesStore
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import app.bitcall.game.GameStore
import app.bitcall.telecom.RecorderService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Every settings page. [icon] is a sprite name; pages are listed under [group] in this order. */
enum class Section(val title: String, val icon: String, val group: String) {
    SPAM("Caller ID & spam", "invader", "Calls"),
    SCREEN("Call Screen", "shield", "Calls"),
    BLOCKED("Blocked numbers", "block", "Calls"),
    HOLD("Hold for Me", "hourglass", "Calls"),
    RECORD("Call recording", "record", "Calls"),
    DND("Do Not Disturb", "moon", "Calls"),
    REPLIES("Quick replies", "chat", "Calls"),
    SPEED("Speed dial", "bolt", "Calls"),
    THEME("Theme & key colours", "palette", "Look & sound"),
    SOUNDS("Sounds & ringtone", "music", "Look & sound"),
    AUDIO("Call audio & headphones", "headphones", "Look & sound"),
    ACCESS("Large text & driving", "car", "Look & sound"),
    AI("On-device AI (beta)", "brain", "AI"),
    CLOUD("Cloud boost (optional)", "cloud", "AI"),
    EARS("Hear calls, no speaker (beta)", "earpiece", "AI"),
    NOTES("Call notes", "note", "AI"),
    CUE("Magic Cue", "sparkle", "AI"),
    PRIVACY("Privacy & data", "lock", "Privacy"),
    TOUR("How-to tour", "help", "Help"),
    VOICEMAIL("Voicemail setup", "voicemail", "Help"),
    ACCOUNTS("SIMs & calling accounts", "signal", "Help"),
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onChanged: () -> Unit, initial: Section? = null) {
    val p = LocalPalette.current
    var open by rememberSaveable { mutableStateOf(initial) }
    val mainScroll = rememberScrollState()
    // One step at a time: page, then the list, then out.
    fun back() { if (open != null) open = null else onBack() }
    BackHandler { back() }

    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val wide = maxWidth >= 600.dp
        val sec = open
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PixelIconButton("back", "Back") { back() }
                Text(if (sec == null || wide) "SETTINGS" else sec.title.uppercase(), style = px(14, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
            }
            when {
                wide -> Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(0.42f)) { SectionList(mainScroll, sec) { open = it } }
                    Box(Modifier.width(ART_PX).fillMaxHeight().background(p.surface2))
                    Box(Modifier.weight(0.58f).fillMaxHeight()) {
                        if (sec != null) SectionPage(sec, titled = true, onChanged, onBack)
                        else Scrolls { EmptyState("PICK ANYTHING", "Tap a line on the left to change it.", anim = "idle") }
                    }
                }
                sec != null -> SectionPage(sec, titled = false, onChanged, onBack)
                else -> SectionList(mainScroll, null) { open = it }
            }
        }
    }
}

@Composable
private fun SectionList(scroll: ScrollState, selected: Section?, onOpen: (Section) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?" }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 12.dp)) {
        Section.entries.groupBy { it.group }.entries.forEachIndexed { g, (group, sections) ->
            Text(group.uppercase(), style = px(9, p.accent), modifier = Modifier.padding(start = 4.dp, top = if (g == 0) 0.dp else 12.dp, bottom = 6.dp))
            Column(Modifier.fillMaxWidth().drawBehind { pixelPanel(p.surface, lighten(p.surface2, 0.22f), darken(p.bg, 0.8f)) }.padding(ART_PX * 2)) {
                sections.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().then(if (s == selected) Modifier.background(p.surface2) else Modifier).clickable(role = Role.Button) { onOpen(s) }
                            .heightIn(min = 52.dp).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PixelIcon(s.icon)
                        Text(s.title, style = px(11, p.text), modifier = Modifier.weight(1f))
                        PixelIcon("chevron", size = 16.dp)
                    }
                }
            }
        }
        Text("bitcall $version · 128bit family", style = px(8, p.dim), modifier = Modifier.padding(vertical = 20.dp))
    }
}

@Composable
private fun SectionPage(sec: Section, titled: Boolean, onChanged: () -> Unit, onExit: () -> Unit) = key(sec) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 24.dp)) {
        if (titled) Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PixelIcon(sec.icon); Text(sec.title.uppercase(), style = px(12, p.text))
        }
        Card(Modifier.fillMaxWidth()) { SectionBody(sec, onChanged, onExit) }
    }
}

/* --- building blocks --------------------------------------------------------------------- */

/** A setting: the whole row flips the switch. */
@Composable
private fun Toggle(label: String, sub: String?, on: Boolean, set: (BitSettings, Boolean) -> BitSettings) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { v -> Settings.update { set(it, v) } }.heightIn(min = 60.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = px(11, p.text))
            sub?.let { Text(it, style = px(9, p.dim)) }
        }
        PixelSwitch(on, null)
    }
}

@Composable
internal fun Info(text: String, icon: String? = null) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (icon != null) PixelIcon(icon)
        Text(text, style = px(9, p.dim), modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun Label(text: String) = Text(text, style = px(10, LocalPalette.current.accent), modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Chips(content: @Composable () -> Unit) =
    FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** One line with an icon and, on the right, a button that removes or undoes it. */
@Composable
private fun RemovableRow(icon: String, text: String, removeLabel: String, onRemove: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PixelIcon(icon)
        Text(text, style = px(10, p.text), modifier = Modifier.weight(1f))
        PixelIconButton("close", removeLabel, onClick = onRemove)
    }
}

/** Colour squares to pick from; [none] is the label of the "no colour of my own" choice. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SwatchGrid(selected: Long?, none: String?, onPick: (Long?) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (none != null) BigChip(none, selected == null) { onPick(null) }
        SWATCHES.forEachIndexed { i, sw ->
            PixelButton(Color(sw), Modifier.size(48.dp).semantics { contentDescription = "Colour ${i + 1}"; this.selected = selected == sw }, onClick = { onPick(sw) }) {
                if (selected == sw) PixelIcon("check", size = 16.dp, tint = onColor(Color(sw)))
            }
        }
    }
}

/* --- pages ------------------------------------------------------------------------------- */

@Composable
private fun SectionBody(section: Section, onChanged: () -> Unit, onExit: () -> Unit) {
    val s = LocalBitSettings.current
    val context = LocalContext.current
    when (section) {
        Section.SPAM -> {
            Info("Numbers you mark as spam, or that fail the carrier's check, get the invader badge.", "invader")
            Toggle("Block spam", "Hang up on numbers you marked before they ring", s.rejectSpam) { b, v -> b.copy(rejectSpam = v) }
            Label("MARKED AS SPAM (${s.spamNumbers.size})")
            if (s.spamNumbers.isEmpty()) Info("None yet. Tap a call in Recents, then MORE, then SPAM.")
            s.spamNumbers.forEach { k -> RemovableRow("invader", Phone.pretty(k), "Not spam") { toggleSpam(k) } }
        }
        Section.SCREEN -> {
            Info("Bitcall can check a call before your phone rings.", "shield")
            Toggle("Silence unknown callers", "People not in your contacts go to Recents and voicemail without ringing", s.silenceUnknown) { b, v -> b.copy(silenceUnknown = v) }
            Toggle("Block spam", "Hang up on numbers you marked as spam", s.rejectSpam) { b, v -> b.copy(rejectSpam = v) }
            Info("An assistant that answers and talks to the caller isn't possible yet. It would need calls to go through an outside service.")
        }
        Section.HOLD -> {
            Toggle("Hold for Me", "Adds a HOLD FOR ME button during calls", s.holdForMe) { b, v -> b.copy(holdForMe = v) }
            Info((if (s.earsMode.isEmpty()) "Experimental. It puts the call on speaker, mutes you and listens" else "Experimental. It mutes you and listens") + " for a person. When someone picks up you get a jingle and a buzz. It can miss, so keep the phone close and the volume up.", "hourglass")
        }
        Section.NOTES -> {
            Toggle("Live transcript", if (s.earsMode.isEmpty()) "Writes down calls as you talk. Works best on speaker" else "Writes down calls as you talk, after a spoken notice", s.liveTranscript) { b, v -> b.copy(liveTranscript = v) }
            Info("Tap NOTES during a call to write something down, or add a note later from Recents. " +
                if (s.earsMode.isEmpty()) "Transcripts listen through the speaker, so they won't be perfect. Hear calls, no speaker (beta) can fix that." else "The words are worked out on this phone.", "note")
        }
        Section.CUE -> {
            Toggle("Magic Cue", "Show helpful facts during calls", s.magicCue) { b, v -> b.copy(magicCue = v) }
            Info("Shows what your phone already knows about the caller: email, address, birthday, last calls, your notes and calendar plans. It all stays on the phone.", "sparkle")
        }
        Section.RECORD -> {
            Toggle("Record every call", "Starts as soon as a call connects", s.autoRecord) { b, v -> b.copy(autoRecord = v) }
            Toggle("Use speaker while recording", "Needed to hear the other person", s.recordOnSpeaker) { b, v -> b.copy(recordOnSpeaker = v) }
            Info("Every recording starts by saying \"${RecorderService.NOTICE}\" so everyone knows. This can't be turned off.", "info")
            Info("Recordings are saved in Recordings/Bitcall on your phone and play from Recents. " +
                if (s.earsMode.isEmpty()) "Android won't let apps record the call itself, so Bitcall records through the microphone." else "You passed the ear test, so both sides are recorded without the speaker, apart from the notice.", "record")
        }
        Section.THEME -> ThemeEditor()
        Section.AI -> AiSettings()
        Section.CLOUD -> CloudBoostPanel()
        Section.EARS -> EarsSettings()
        Section.TOUR -> {
            Info("Bit shows you around: keypad tricks, swipes, call buttons and the AI settings.", "help")
            Chips { BigChip("▶ REPLAY THE TOUR", true) { Settings.update { it.copy(tourSeen = false) }; onChanged(); onExit() } }
        }
        Section.ACCESS -> {
            Toggle("Large text", "Bigger letters everywhere in Bitcall", s.largeText) { b, v -> b.copy(largeText = v) }
            Toggle("Driving mode", "Giant favourite buttons and voice dial. Calls go to speaker unless you use headphones or car Bluetooth", s.drivingMode) { b, v -> b.copy(drivingMode = v) }
            Toggle("Call home from abroad", "Outside Canada and the US, adds +1 to 10-digit numbers so they connect", s.assistedDialing) { b, v -> b.copy(assistedDialing = v) }
        }
        Section.PRIVACY -> PrivacyPanel(onChanged)
        Section.AUDIO -> {
            Toggle("Switch to headphones", "When headphones connect during a call, the call moves to them", s.autoHeadphones) { b, v -> b.copy(autoHeadphones = v) }
            Info("Watches never get your calls on their own. If Android sends one there, Bitcall moves it back. You can still pick your watch from AUDIO during a call.", "watch")
            Label("NEVER SWITCH TO THESE (${s.neverAutoAudio.size})")
            if (s.neverAutoAudio.isEmpty()) Info("During a call, tap AUDIO and hold a device to add it here.")
            s.neverAutoAudio.sorted().forEach { name -> RemovableRow("headphones", name, "Allow $name again") { Settings.update { it.copy(neverAutoAudio = it.neverAutoAudio - name) } } }
        }
        Section.SOUNDS -> SoundsPanel()
        Section.DND -> DndPanel()
        Section.BLOCKED -> BlockedPanel(onChanged)
        Section.REPLIES -> {
            var version by rememberSaveable { mutableIntStateOf(0) }
            Info("Tap REPLY on an incoming call to send one of these as a text.", "chat")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                key(version) { s.quickReplies.indices.forEach { i -> key(i) { ReplyField(i) } } }
            }
            Chips { BigChip("🔄 START OVER") { Settings.update { it.copy(quickReplies = BitSettings.DEFAULT_REPLIES) }; version++ } }
        }
        Section.SPEED -> {
            Info("Hold 2 to 9 on the keypad to call. Hold an empty key to set it. Hold 1 for voicemail.", "bolt")
            val p = LocalPalette.current
            (2..9).forEach { d ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val c = p.key(d - 1, s)
                    Box(Modifier.size(40.dp).drawBehind { pixelBlock(c, 0f, 0f, size.width, size.height, ap().toFloat()) }, contentAlignment = Alignment.Center) { Text("$d", style = px(13, onColor(c))) }
                    Text(s.speedDial[d]?.let(Phone::pretty) ?: "Empty", style = px(11, if (s.speedDial[d] != null) p.text else p.dim), modifier = Modifier.weight(1f))
                    if (s.speedDial[d] != null) PixelIconButton("close", "Clear key $d") { Settings.update { it.copy(speedDial = it.speedDial - d) } }
                }
            }
        }
        Section.ACCOUNTS -> {
            Info("Android looks after your SIM cards and calling accounts.", "signal")
            Chips { BigChip("OPEN CALLING ACCOUNTS") { safeStart(context, Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS)) } }
        }
        Section.VOICEMAIL -> {
            Info("Your carrier runs your voicemail. Its number and greeting are set here.", "voicemail")
            Chips { BigChip("OPEN VOICEMAIL SETTINGS") { safeStart(context, Intent(TelephonyManager.ACTION_CONFIGURE_VOICEMAIL)) } }
        }
    }
}

/** Typing stays local; the text is saved once you pause (or leave), and an empty box is never saved. */
@Composable
private fun ReplyField(i: Int) {
    var text by rememberSaveable { mutableStateOf(Settings.now.quickReplies.getOrElse(i) { "" }) }
    val latest by rememberUpdatedState(text)
    var typed by remember { mutableStateOf(false) }
    fun save() {
        val t = latest.trim()
        if (!typed || t.isEmpty() || i !in Settings.now.quickReplies.indices || Settings.now.quickReplies[i] == t) return
        Settings.update { it.copy(quickReplies = it.quickReplies.toMutableList().also { l -> l[i] = t }) }
    }
    LaunchedEffect(text) { delay(500); save(); typed = false }
    DisposableEffect(Unit) { onDispose { save() } }
    PixelTextField(text, { text = it; typed = true }, Modifier.fillMaxWidth(), label = "Reply ${i + 1}", singleLine = false, error = text.isBlank())
}

@Composable
private fun BlockedPanel(onChanged: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    var refresh by remember { mutableIntStateOf(0) }
    OnResume { refresh++ }
    val blocked by produceState<List<Pair<Long, String>>?>(null, refresh) { value = withContext(Dispatchers.IO) { Blocklist.all(app) } }
    var add by rememberSaveable { mutableStateOf("") }
    fun block() {
        val n = add.trim()
        if (n.none { it.isDigit() }) return
        var ok = false
        RecentJobs.io(context, then = { if (ok) add = ""; refresh++; onChanged() }) {
            ok = Blocklist.block(app, n)
            if (ok) "Blocked." else "Couldn't block. Bitcall must be your phone app."
        }
    }
    Info("Blocked numbers can't call or text you.", "block")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PixelTextField(
            add, { add = it }, Modifier.weight(1f), placeholder = "Phone number", onClear = { add = "" },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { block() }),
        )
        BigChip("BLOCK", color = if (add.isBlank()) null else LocalPalette.current.bad) { block() }
    }
    Label("BLOCKED (${blocked?.size ?: "..."})")
    if (blocked?.isEmpty() == true) Info("Nobody is blocked.")
    blocked?.forEach { (_, n) ->
        RemovableRow("block", Phone.pretty(n), "Unblock ${Phone.pretty(n)}") { RecentJobs.io(context, then = { refresh++; onChanged() }) { Blocklist.unblock(app, n); "Unblocked." } }
    }
}

/** The first six tunes are free; the rest are sold in Bit's Room (or free if the game is off). [keep] is always offered. */
@Composable
internal fun unlockedTunes(keep: Int?): List<Int> {
    val save by GameStore.state.collectAsState()
    val game = LocalBitSettings.current.gameOn
    val sold = app.bitcall.game.SHOP.filter { it.type == app.bitcall.game.ItemType.TUNE }.associate { it.ref.toIntOrNull() to it.id }
    return ChipSound.TUNES.indices.filter { i -> !game || i == keep || sold[i].let { it == null || it in save.owned } }
}

/* --- sounds ------------------------------------------------------------------------------ */

@Composable
private fun SoundsPanel() {
    val s = LocalBitSettings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phoneTone by remember { mutableStateOf<android.media.Ringtone?>(null) }
    DisposableEffect(Unit) { onDispose { phoneTone?.stop() } }
    fun chip(i: Int) = scope.launch(Dispatchers.Default) { ChipSound.preview(context, i) }
    Toggle("Keypad sounds", "Every key plays its own chiptune note", s.keySounds) { b, v -> b.copy(keySounds = v) }
    Toggle("Chiptune ringtone", "Off means your phone's own ringtone", s.chipRingtone) { b, v -> b.copy(chipRingtone = v) }
    if (s.chipRingtone) {
        Label("RINGTONE")
        Chips {
            unlockedTunes(s.defaultTune).forEach { i -> val label = ChipSound.TUNES[i].first; BigChip("♪ $label", i == s.defaultTune) { Settings.update { it.copy(defaultTune = i) }; chip(i) } }
        }
    }
    Chips {
        BigChip("▶ PREVIEW", color = LocalPalette.current.good) {
            if (s.chipRingtone) chip(s.defaultTune)
            else scope.launch {
                phoneTone?.stop()
                val tone = withContext(Dispatchers.IO) {
                    runCatching { RingtoneManager.getRingtone(context, RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE))?.apply { play() } }.getOrNull()
                }
                phoneTone = tone
                if (tone == null) toast(context, "Your phone has no ringtone set.") else { delay(5000); tone.stop() }
            }
        }
    }
    Chips {
        BigChip("RING VOLUME") {
            // Same volume, but shows the phone's own ring slider.
            runCatching {
                context.getSystemService(android.media.AudioManager::class.java).adjustStreamVolume(
                    android.media.AudioManager.STREAM_RING, android.media.AudioManager.ADJUST_SAME, android.media.AudioManager.FLAG_SHOW_UI,
                )
            }
        }
    }
    Info("People can have their own tune: open them in People and pick one.", "person")
}

/* --- do not disturb ---------------------------------------------------------------------- */

@Composable
private fun DndPanel() {
    val s = LocalBitSettings.current
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    Toggle("Quiet hours", "Calls don't ring between these times", s.dndEnabled) { b, v -> b.copy(dndEnabled = v) }
    Chips {
        BigChip("FROM ${hhmm(s.dndStart)}", s.dndEnabled) { picking = "from" }
        BigChip("TO ${hhmm(s.dndEnd)}", s.dndEnabled) { picking = "to" }
    }
    Toggle("Let favourites through", "Their calls ring on the alarm sound, even during your phone's Do Not Disturb", s.dndAllowFavorites) { b, v -> b.copy(dndAllowFavorites = v) }
    if (s.dndAllowFavorites) DndAccessRow()
    Info("Silenced calls still show in Recents.")
    RingThroughCheck()
    when (picking) {
        "from" -> TimeDialog("Quiet from", s.dndStart, { picking = null }) { m -> Settings.update { it.copy(dndStart = m) }; picking = null }
        "to" -> TimeDialog("Quiet until", s.dndEnd, { picking = null }) { m -> Settings.update { it.copy(dndEnd = m) }; picking = null }
    }
}

/** Do Not Disturb access lets bitcall pause phone DND while a favourite rings, so the call screen shows too. */
@Composable
private fun DndAccessRow() {
    val context = LocalContext.current
    val nm = remember { context.getSystemService(NotificationManager::class.java) }
    var granted by remember { mutableStateOf(nm?.isNotificationPolicyAccessGranted == true) }
    OnResume { granted = nm?.isNotificationPolicyAccessGranted == true }
    if (granted) Info("Do Not Disturb access is on, so the call screen pops up too. Your Do Not Disturb stays on.", "check")
    else {
        Info("Give Bitcall Do Not Disturb access so the call screen pops up too. Your Do Not Disturb stays on.", "warning")
        Chips { BigChip("☾ ALLOW ACCESS") { safeStart(context, Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } }
    }
}

private fun hhmm(min: Int) = "%d:%02d %s".format(((min / 60) + 11) % 12 + 1, min % 60, if (min < 720) "AM" else "PM")

/** Pick a time with big arrows. Minutes move in fives. */
@Composable
private fun TimeDialog(title: String, start: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val p = LocalPalette.current
    var m by rememberSaveable { mutableIntStateOf(start) }
    fun step(by: Int) { m = Math.floorMod(m + by, 1440) }
    fun minute(by: Int) { val h = m / 60; m = h * 60 + Math.floorMod(Math.floorDiv(m % 60 + if (by > 0) 5 else -1, 5) * 5, 60) }
    PixelDialog(title, onDismiss, icon = "moon", confirm = "SET", onConfirm = { onPick(m) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            Stepper("%d".format(((m / 60) + 11) % 12 + 1), "hour") { step(it * 60) }
            Text(":", style = px(22, p.text))
            Stepper("%02d".format(m % 60), "minute") { minute(it) }
            BigChip(if (m < 720) "AM" else "PM", true) { step(720) }
        }
    }
}

@Composable
private fun Stepper(value: String, what: String, onStep: (Int) -> Unit) {
    val p = LocalPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PixelIconButton("arrow_up", "Later $what") { onStep(1) }
        Text(value, style = px(22, p.text))
        PixelIconButton("arrow_down", "Earlier $what") { onStep(-1) }
    }
}

/* --- theme ------------------------------------------------------------------------------- */

/** Palette picker + per-key colour editor: tap a key, then a colour. */
@Composable
private fun ThemeEditor() {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    var selectedKey by rememberSaveable { mutableStateOf<Int?>(null) }

    Label("PALETTE")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PALETTES.forEach { pal ->
            Row(
                Modifier.fillMaxWidth().selectable(pal.id == s.palette, role = Role.RadioButton) { Settings.update { it.copy(palette = pal.id) } }
                    .drawBehind { pixelPanel(pal.surface, if (pal.id == s.palette) p.accent else pal.surface2, darken(pal.bg, 0.8f)) }.heightIn(min = 56.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PixelIcon(if (pal.id == s.palette) "checkbox_on" else "checkbox_off")
                Text(pal.label, style = px(11, pal.text), modifier = Modifier.weight(1f))
                Canvas(Modifier.size(72.dp, 24.dp)) {
                    val w = size.width / 4
                    val h = size.height / 3
                    pal.keys.forEachIndexed { i, c -> drawRect(c, Offset((i % 4) * w, (i / 4) * h), Size(w, h)) }
                }
            }
        }
    }
    Toggle("Old TV lines", "Faint lines and stars on dark palettes", s.crt) { b, v -> b.copy(crt = v) }

    Toggle("Bit's game", "Quests, coins and trophies for the calls you make. Off hides all of it", s.gameOn) { b, v -> b.copy(gameOn = v) }

    Label("KEY COLOURS")
    Info("Tap a key, then pick its colour.")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KEYS.chunked(3).forEachIndexed { row, keys ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                keys.forEachIndexed { col, (d, _) ->
                    val i = row * 3 + col
                    val c = p.key(i, s)
                    PixelButton(c, Modifier.weight(1f).height(56.dp), onClick = { selectedKey = if (selectedKey == i) null else i }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (selectedKey == i) PixelIcon("chevron", size = 16.dp, tint = onColor(c))
                            Text(d, style = px(14, onColor(c)))
                        }
                    }
                }
            }
        }
    }
    selectedKey?.let { i ->
        Label("COLOUR FOR ${KEYS[i].first}")
        SwatchGrid(s.keyColors[i], none = "AUTO") { c -> Settings.update { it.copy(keyColors = if (c == null) it.keyColors - i else it.keyColors + (i to c)) } }
    }
    Chips {
        BigChip("🎲 SHUFFLE") {
            val shuffled = (p.keys + SWATCHES.take(8).map { Color(it) }).distinct().shuffled().take(12)
            Settings.update { it.copy(keyColors = shuffled.mapIndexed { idx, col -> idx to colorLong(col) }.toMap()) }
        }
        BigChip("↺ RESET", enabled = s.keyColors.isNotEmpty()) { Settings.update { it.copy(keyColors = emptyMap()) } }
    }
}

private fun colorLong(c: Color): Long =
    (((c.alpha * 255).toLong() shl 24) or ((c.red * 255).toLong() shl 16) or ((c.green * 255).toLong() shl 8) or (c.blue * 255).toLong())

/* --- on-device AI ------------------------------------------------------------------------ */

/** A model's state in words the page can show. */
private sealed interface Dl {
    data object Missing : Dl
    data object Ready : Dl
    data object WaitingWifi : Dl
    data object WaitingNetwork : Dl
    data class Running(val percent: Int) : Dl
    data class Failed(val reason: String) : Dl
}

/** Why each model's last download failed. ModelManager forgets a failed download, so it's kept here. */
private val downloadFailures = java.util.concurrent.ConcurrentHashMap<String, String>()

private fun failReason(code: Int) = when (code) {
    DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough free space on your phone."
    DownloadManager.ERROR_DEVICE_NOT_FOUND, DownloadManager.ERROR_FILE_ERROR, DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "Couldn't save the file on your phone."
    DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_CANNOT_RESUME -> "The connection dropped."
    404 -> "The model isn't at that address any more."
    in 400..599 -> "The download site said no (error $code)."
    else -> "The download stopped (error $code)."
}

/** Reads the system's download record for the detail [ModelManager.status] leaves out. Call off the main thread. */
private fun modelState(context: Context, spec: ModelSpec): Dl {
    val id = context.getSharedPreferences("ai_downloads", Context.MODE_PRIVATE).getLong(spec.id, -1)
    if (id >= 0) runCatching {
        context.getSystemService(DownloadManager::class.java)?.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) return@use
            fun num(col: String) = c.getLong(c.getColumnIndexOrThrow(col))
            val reason = num(DownloadManager.COLUMN_REASON).toInt()
            when (num(DownloadManager.COLUMN_STATUS).toInt()) {
                DownloadManager.STATUS_FAILED -> downloadFailures[spec.id] = failReason(reason)
                DownloadManager.STATUS_PAUSED -> when (reason) {
                    DownloadManager.PAUSED_QUEUED_FOR_WIFI -> return Dl.WaitingWifi
                    DownloadManager.PAUSED_WAITING_FOR_NETWORK, DownloadManager.PAUSED_WAITING_TO_RETRY -> return Dl.WaitingNetwork
                }
            }
        }
    }
    return when (val st = ModelManager.status(context, spec)) {
        ModelStatus.Ready -> { downloadFailures.remove(spec.id); Dl.Ready }
        ModelStatus.Missing -> downloadFailures[spec.id]?.let { Dl.Failed(it) } ?: Dl.Missing
        is ModelStatus.Downloading -> Dl.Running((st.fraction * 100).toInt().coerceIn(0, 100))
    }
}

/** Opt-in on-device AI: pick a mode, download models, everything stays on the phone. */
@Composable
private fun AiSettings() {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    val app = context.applicationContext
    val jobs by RecentJobs.states.collectAsState()

    Info("Small AI models that run on your phone, for voicemail summaries, tidy notes and smart search. Off until you turn it on.", "brain")
    Label("MODE")
    Chips {
        listOf("OFF" to "OFF", "FAST" to "SMALL", "FULL" to "FULL").forEach { (id, label) ->
            BigChip(label, s.aiMode == id) { Settings.update { it.copy(aiMode = id, aiAsked = true) } }
        }
    }
    Info(when (s.aiMode) {
        "OFF" -> "AI is off. Simple built-in rules do the smart jobs."
        "FAST" -> "Only the small model: decline texts and voicemail. Easy on the battery."
        else -> "The small model during calls, the big one afterwards for summaries, notes and questions."
    })
    val engine by produceState(true) { value = BitAi.isNativeReady() }
    if (!engine) Info("The AI engine isn't in this version of Bitcall.", "warning")
    if (s.aiMode == "OFF") return

    var kick by remember { mutableIntStateOf(0) }
    val states by produceState(emptyMap<String, Dl>(), kick) {
        while (true) {
            value = withContext(Dispatchers.IO) { ModelCatalog.all.associate { it.id to modelState(app, it) } }
            delay(1000)
        }
    }
    ModelRole.entries.forEach { role ->
        if (role == ModelRole.MAIN && s.aiMode != "FULL") return@forEach
        val chosen = when (role) { ModelRole.MAIN -> s.aiMainModel; ModelRole.FAST -> s.aiFastModel; ModelRole.SPEECH -> s.aiSpeechModel }
        Label(when (role) { ModelRole.MAIN -> "BIG MODEL (AFTER CALLS)"; ModelRole.FAST -> "SMALL MODEL (DURING CALLS)"; ModelRole.SPEECH -> "SPEECH (VOICEMAIL TO TEXT)" })
        ModelCatalog.all.filter { it.role == role }.forEach { m ->
            ModelRow(
                m, m.id == chosen, states[m.id],
                onChoose = {
                    Settings.update { when (role) { ModelRole.MAIN -> it.copy(aiMainModel = m.id); ModelRole.FAST -> it.copy(aiFastModel = m.id); ModelRole.SPEECH -> it.copy(aiSpeechModel = m.id) } }
                },
                onDownload = {
                    downloadFailures.remove(m.id)
                    RecentJobs.io(context, then = { kick++ }) { runCatching { ModelManager.download(app, m) }.fold({ null }, { "Couldn't start the download." }) }
                },
                onRemove = { downloadFailures.remove(m.id); RecentJobs.io(context, then = { kick++ }) { ModelManager.delete(app, m); null } },
            )
        }
    }
    var test by rememberSaveable { mutableStateOf<String?>(null) }
    val busy = jobs["selftest"]?.busy != null
    Label("TRY IT")
    Chips {
        BigChip("▶ TEST AI", enabled = !busy) {
            test = null
            RecentJobs.run("selftest", "Thinking... the first try takes a while.") { test = BitAi.selfTest(app); null }
        }
    }
    JobLine(jobs["selftest"])
    test?.let { IconText(it, px(9, p.text)) }
}

@Composable
private fun ModelRow(m: ModelSpec, chosen: Boolean, state: Dl?, onChoose: () -> Unit, onDownload: () -> Unit, onRemove: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).drawBehind { pixelPanel(p.bg, if (chosen) p.accent else p.surface2, darken(p.bg, 0.6f)) }.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onChoose).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PixelIcon(if (chosen) "checkbox_on" else "checkbox_off")
            Column(Modifier.weight(1f)) {
                Text(m.label, style = px(10, if (chosen) p.accent else p.text))
                Text("${sizeOf(m.bytes)} · ${m.note}", style = px(9, p.dim))
            }
        }
        when (state) {
            null -> Text("Checking...", style = px(9, p.dim))
            Dl.Missing -> BigChip("⬇ DOWNLOAD ON WI-FI", onClick = onDownload)
            Dl.Ready -> StateLine("check", "Ready", "DELETE", onRemove)
            Dl.WaitingWifi -> StateLine("hourglass", "Waiting for Wi-Fi", "CANCEL", onRemove)
            Dl.WaitingNetwork -> StateLine("hourglass", "Waiting for a connection", "CANCEL", onRemove)
            is Dl.Running -> {
                StateLine("download", "${state.percent}%", "CANCEL", onRemove)
                Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                    val n = 20
                    val a = ap().toFloat()
                    val w = Math.floor(((size.width - a * (n - 1)) / n).toDouble()).toFloat()
                    repeat(n) { i -> drawRect(if (i * 5 < state.percent) p.good else p.surface2, Offset(i * (w + a), 0f), Size(w, size.height)) }
                }
            }
            is Dl.Failed -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { PixelIcon("warning"); Text(state.reason, style = px(9, p.text), modifier = Modifier.weight(1f)) }
                BigChip("🔄 TRY AGAIN", onClick = onDownload)
            }
        }
    }
}

@Composable
private fun StateLine(icon: String, text: String, action: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PixelIcon(icon)
        Text(text, style = px(10, LocalPalette.current.text), modifier = Modifier.weight(1f))
        BigChip(action, onClick = onAction)
    }
}

private fun sizeOf(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${bytes / 1_000_000} MB"

/* --- privacy ----------------------------------------------------------------------------- */

/** What Bitcall keeps on this phone, with export and wipe buttons. */
@Composable
private fun PrivacyPanel(onChanged: () -> Unit) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    val app = context.applicationContext
    val memos by NotesStore.memos.collectAsState()
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val modelBytes by produceState<Long?>(null, refresh) { value = withContext(Dispatchers.IO) { File(app.getExternalFilesDir(null), "models").listFiles()?.sumOf { it.length() } ?: 0L } }

    Info("Your notes, transcripts and recordings stay on this phone. Bitcall has no servers of its own.", "lock")
    Info(
        if (s.cloudOn) "Cloud boost is ON. Text for the jobs you ticked is sent to ${Cloud.provider().label} with your key. Audio is never sent."
        else "Cloud boost is off, so nothing you say or write is sent anywhere. If you turn it on, only text for the jobs you tick is sent.",
        "cloud",
    )
    Info("Call notes are never put in your online backup. They only move if you copy one phone straight to another.", "info")

    Label("ON THIS PHONE")
    Fact("note", "Call notes", "${memos.size}")
    Fact("record", "Recordings", "${memos.count { it.recordingUri != null }}")
    Fact("brain", "AI models", modelBytes?.let { if (it == 0L) "None" else sizeOf(it) } ?: "...")
    Fact("invader", "Spam numbers", "${s.spamNumbers.size}")
    Fact("bolt", "Speed dials", "${s.speedDial.size}")
    Chips {
        BigChip("📤 EXPORT CONTACTS") { exportContacts(context) }
        BigChip("🗑 DELETE NOTES", enabled = memos.isNotEmpty()) { confirm = "notes" }
        BigChip("🔄 RESET GAME") { confirm = "game" }
        BigChip("🗑 DELETE AI MODELS", enabled = (modelBytes ?: 0L) > 0) { confirm = "models" }
    }
    confirm?.let { what ->
        if (what == "game") PixelDialog("Start Bit's game over?", { confirm = null }, icon = "trash", confirm = "START OVER", danger = true, onConfirm = {
            confirm = null
            GameStore.reset()
            toast(context, "Back to level 1.")
        }) { Text("Your level, coins, trophies and wardrobe are removed for good.", style = px(10, p.text)) }
        val notes = what == "notes"
        if (what != "game")         PixelDialog(if (notes) "Delete all notes?" else "Delete AI models?", { confirm = null }, icon = "trash", confirm = "DELETE", danger = true, onConfirm = {
            confirm = null
            RecentJobs.io(context, then = { refresh++; onChanged() }) {
                if (notes) { NotesStore.clear(); "Notes deleted." }
                else { ModelCatalog.all.forEach { ModelManager.delete(app, it) }; File(app.getExternalFilesDir(null), "models").deleteRecursively(); "Models deleted." }
            }
        }) { Text(if (notes) "Notes and transcripts are removed for good. Recordings stay in your Recordings folder." else "You can download them again any time.", style = px(10, p.text)) }
    }
}

@Composable
private fun Fact(icon: String, label: String, value: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PixelIcon(icon)
        Text(label, style = px(10, p.text), modifier = Modifier.weight(1f))
        Text(value, style = px(11, p.accent))
    }
}

/** Every contact as one .vcf file, to save to Drive or send anywhere as a backup. */
private fun exportContacts(context: Context) {
    val app = context.applicationContext
    var keys = emptyList<String>()
    RecentJobs.io(context, then = {
        if (keys.isNotEmpty()) safeStart(
            context,
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/x-vcard")
                    .putExtra(Intent.EXTRA_STREAM, Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_MULTI_VCARD_URI, Uri.encode(keys.joinToString(":"))))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                "Back up ${keys.size} contacts",
            ),
        )
    }) {
        keys = app.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.LOOKUP_KEY), null, null, null)
            ?.use { c -> buildList { while (c.moveToNext()) c.getString(0)?.let(::add) } }.orEmpty()
        if (keys.isEmpty()) "No contacts to export." else null
    }
}

/* --- cloud boost ------------------------------------------------------------------------- */

/**
 * Cloud boost: your own free Groq/OpenRouter key for bigger-model answers on the text jobs you
 * pick. Includes a step-by-step "get a free key" guide.
 */
@Composable
private fun CloudBoostPanel() {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val provider = Cloud.provider()
    val jobs by RecentJobs.states.collectAsState()
    // Not saveable on purpose: a half-pasted key shouldn't be written to disk with the screen state.
    var keyText by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val saved by produceState<String?>(null, refresh) { value = KeyVault.loadMasked(app) }
    var models by remember(provider) { mutableStateOf<List<String>?>(null) }
    var loading by remember(provider) { mutableStateOf(false) }
    var test by rememberSaveable { mutableStateOf<String?>(null) }

    Toggle("Cloud boost", "Use a bigger online model for the jobs you tick below", s.cloudOn) { b, v -> b.copy(cloudOn = v) }
    if (s.cloudOn && saved == null) Info("Add your key below and it starts working.", "key")
    Info("Audio never leaves your phone. Only the text for the jobs you tick is sent, with your own key. With no connection, Bitcall uses the AI on your phone instead.", "cloud")

    Label("PROVIDER")
    Chips {
        Cloud.Provider.entries.forEach { pr ->
            BigChip(pr.label, pr == provider) { if (pr != provider) Settings.update { it.copy(cloudProvider = pr.id, cloudModel = "") } }
        }
    }

    Label("GET A FREE ${provider.label.uppercase()} KEY")
    val steps = when (provider) {
        Cloud.Provider.GROQ -> listOf(
            "Tap OPEN KEYS PAGE.",
            "Sign in with Google. It's free, no card needed.",
            "Tap \"Create API Key\", name it Bitcall and copy it. It starts with gsk_.",
            "Come back, tap PASTE, then SAVE KEY.",
        )
        Cloud.Provider.OPENROUTER -> listOf(
            "Tap OPEN KEYS PAGE.",
            "Sign in with Google. Free models need no card.",
            "Tap \"Create Key\", name it Bitcall and copy it. It starts with sk-or-.",
            "Come back, tap PASTE, then SAVE KEY.",
        )
    }
    steps.forEachIndexed { i, step ->
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${i + 1}", style = px(11, p.accent)); Text(step, style = px(10, p.text), modifier = Modifier.weight(1f))
        }
    }
    Info(if (provider == Cloud.Provider.GROQ) "Free: very fast, roughly 1,000 requests a day." else "Free models: about 50 requests a day.")
    Chips { BigChip("🌐 OPEN KEYS PAGE", true) { safeStart(context, Intent(Intent.ACTION_VIEW, Uri.parse(provider.keyPage))) } }

    Label("YOUR KEY")
    saved?.let { k -> RemovableRow("check", "Saved: $k", "Remove key") { RecentJobs.io(context, then = { refresh++ }) { KeyVault.set(app, null); "Key removed." } } }
    PixelTextField(
        keyText, { keyText = it }, Modifier.fillMaxWidth(), icon = "key", placeholder = if (saved == null) "Paste your key here" else "Paste a new key", onClear = { keyText = "" },
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    )
    Chips {
        BigChip("📋 PASTE") {
            val text = clipboardText(context).trim()
            if (text.isEmpty()) toast(context, "Nothing copied yet.") else keyText = text
        }
        BigChip("💾 SAVE KEY", keyText.isNotBlank(), enabled = keyText.isNotBlank()) {
            val k = keyText
            RecentJobs.io(context, then = { refresh++ }) {
                KeyVault.set(app, k)
                if (KeyVault.get(app) == null) "Couldn't save the key."
                else { withContext(Dispatchers.Main) { keyText = ""; Settings.update { it.copy(cloudOn = true) } }; "Key saved." }
            }
        }
    }
    Info("Your key is locked with your phone's own security and only ever sent to ${provider.label}.", "lock")

    Label("MODEL")
    Text(s.cloudModel.ifBlank { provider.defaultModel + " (normal)" }, style = px(10, p.text))
    Chips {
        BigChip(if (loading) "⏳ LOADING" else "🔄 PICK MODEL", enabled = !loading) {
            loading = true
            scope.launch { try { models = Cloud.models(app, provider) } finally { loading = false } }
        }
    }
    models?.let { list ->
        if (list.isEmpty()) Info(if (provider == Cloud.Provider.GROQ && saved == null) "Save your key first, then pick a model." else "Couldn't load the list. Check your connection.", "warning")
        Chips { list.take(30).forEach { id -> BigChip(id, id == s.cloudModel) { Settings.update { it.copy(cloudModel = id) }; models = null } } }
    }

    Label("USE THE CLOUD FOR")
    Cloud.Job.entries.forEach { job ->
        Toggle(job.label, job.detail, job.id in s.cloudJobs) { b, v -> b.copy(cloudJobs = if (v) b.cloudJobs + job.id else b.cloudJobs - job.id) }
    }

    Label("TRY IT")
    Chips {
        BigChip("▶ TEST CLOUD", enabled = jobs["cloudtest"]?.busy == null) {
            test = null
            RecentJobs.run("cloudtest", "Asking ${provider.label}...") { test = BitAi.cloudTest(app); null }
        }
    }
    JobLine(jobs["cloudtest"])
    test?.let { IconText(it.replace('✗', '✕'), px(9, p.text)) }
    if (test == null) Cloud.lastError?.let { Info("Last problem: $it", "warning") }
}
