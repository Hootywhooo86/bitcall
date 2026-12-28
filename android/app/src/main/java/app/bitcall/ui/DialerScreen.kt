@file:OptIn(ExperimentalFoundationApi::class)

package app.bitcall.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.bitcall.assist.ChipSound
import app.bitcall.data.CallLogRepo
import app.bitcall.data.Contact
import app.bitcall.data.Phone
import app.bitcall.game.GameStore
import app.bitcall.game.levelFor
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bitcall.data.Settings
import kotlinx.coroutines.launch

val KEYS = listOf(
    "1" to "VM", "2" to "ABC", "3" to "DEF",
    "4" to "GHI", "5" to "JKL", "6" to "MNO",
    "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
    "*" to "PAUSE", "0" to "+", "#" to "WAIT",
)

@Composable
fun DialerScreen(
    digits: String, setDigits: (String) -> Unit, contacts: List<Contact>, onChanged: () -> Unit,
    missedNew: Int = 0, onOpenRecents: () -> Unit = {}, onOpenRoom: () -> Unit = {}, onPaste: () -> Unit = {},
    banner: (@Composable () -> Unit)? = null, topBar: @Composable () -> Unit = {},
) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    var speedDialFor by rememberSaveable { mutableStateOf<Int?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    // "Call Mom on speaker": Android's speech recogniser, then our plain-language parser.
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@rememberLauncherForActivityResult
        toast(context, VoiceDial.handle(context, said, contacts))
    }
    val startVoice = { runCatching { voice.launch(VoiceDial.intent()) }.onFailure { toast(context, "No voice typing on this phone.") }; Unit }

    // T9 smart search: typed digits match names (2=ABC...) or numbers.
    val matches = remember(digits, contacts) {
        if (digits.isEmpty()) emptyList()
        else contacts.filter { c -> c.numbers.any { Phone.t9Matches(digits, c.name, it) } }.take(5)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(p.bg)) {
        val fullHeight = maxHeight
        val short = fullHeight < 520.dp
        if (short) Row(Modifier.fillMaxSize()) {
            // Landscape phone: the world and the number on the left, keys on the right.
            Column(Modifier.weight(1f)) {
                World(Modifier.weight(1f), digits, matches, missedNew, onOpenRecents, onOpenRoom, banner, topBar)
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberDisplay(digits, setDigits, startVoice, onPaste) { adding = true }
                    CallKey(Modifier.fillMaxWidth().height(60.dp), digits, setDigits)
                }
            }
            val key = ((fullHeight - 24.dp) / 4 - 6.dp).coerceIn(44.dp, 96.dp)
            Column(Modifier.weight(1f).statusBarsPadding().verticalScroll(rememberScrollState()).padding(8.dp)) { Keys(key, digits, setDigits) { speedDialFor = it } }
        } else {
            // Keys are as big as the width allows, but always leave Bit a hill to stand on.
            val fromWidth = (minOf(maxWidth, 640.dp) - 28.dp) / 3 / 1.5f
            val fromHeight = (fullHeight - 210.dp - 76.dp - 92.dp - 18.dp) / 4
            val key = minOf(fromWidth, fromHeight).coerceIn(48.dp, 110.dp)
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                World(Modifier.weight(1f), digits, matches, missedNew, onOpenRecents, onOpenRoom, banner, topBar)
                Box(Modifier.fillMaxWidth().height(ART_PX * 3).background(p.surface2))
                Column(Modifier.widthIn(max = 640.dp).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    NumberDisplay(digits, setDigits, startVoice, onPaste) { adding = true }
                    Spacer(Modifier.height(8.dp))
                    Keys(key, digits, setDigits) { speedDialFor = it }
                    CallKey(Modifier.padding(top = 8.dp, bottom = 10.dp).fillMaxWidth(0.66f).height(74.dp), digits, setDigits)
                }
            }
        }
    }

    speedDialFor?.let { slot -> SpeedDialPicker(slot, digits, contacts, onDismiss = { speedDialFor = null }) }
    if (adding) AddContactDialog(initialNumber = digits, onDismiss = { adding = false }, onSaved = { adding = false; onChanged() })
}

/** The top half: Signal Hill with Bit on it, or matching people while you type. */
@Composable
private fun World(
    modifier: Modifier, digits: String, matches: List<Contact>, missed: Int, onOpenRecents: () -> Unit, onOpenRoom: () -> Unit,
    banner: (@Composable () -> Unit)?, topBar: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    Box(modifier.fillMaxWidth().clipToBounds()) {
        SceneBackdrop(Modifier.fillMaxSize(), alert = missed >= 5)
        if (digits.isEmpty()) {
            val night = timeOfDay() == TimeOfDay.NIGHT
            val mood = when { missed >= 5 -> "panic"; missed > 0 -> "wave"; night -> "sleep"; else -> "idle" }
            if (banner == null) Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (missed > 0) SpeechBubble(
                    if (missed == 1) "1 missed call!" else "$missed missed calls!",
                    Modifier.offset(x = 72.dp).clickable(role = Role.Button, onClick = onOpenRecents),
                )
                if (s.gameOn) DressedBit(mood, Modifier.clickable(role = Role.Button, onClickLabel = "Visit Bit", onClick = onOpenRoom).semantics { contentDescription = "Bit" }, size = 144.dp)
                else BitSprite(mood, size = 96.dp)
            }
            if (banner == null && s.gameOn) RoomSign(Modifier.align(Alignment.BottomEnd).padding(10.dp), onOpenRoom)
        }
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            topBar()
            if (digits.isEmpty()) {
                if (banner != null) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) { banner() }
            } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom), contentPadding = PaddingValues(8.dp)) {
                items(matches, key = { it.id }) { c ->
                    Row(
                        Modifier.fillMaxWidth().drawBehind { pixelPanel(p.surface, lighten(p.surface2, 0.25f), darken(p.bg, 0.8f)) }
                            .clickable(role = Role.Button) { Phone.call(context, c.primary) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PixelAvatar(c.name, c.photoUri, 48.dp, enemy = Phone.key(c.primary) in s.spamNumbers)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(c.name, style = px(12, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Phone.pretty(c.primary), style = px(9, p.dim))
                        }
                        PixelIcon("phone")
                    }
                }
            }
        }
    }
}

/** The way into Bit's Room: your level, and how many of today's quests are done. */
@Composable
private fun RoomSign(modifier: Modifier, onOpen: () -> Unit) {
    val p = LocalPalette.current
    val save by GameStore.state.collectAsStateWithLifecycle()
    val quests = save.day?.quests.orEmpty()
    PixelButton(p.surface2, modifier, onClick = onOpen) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoomIcon("house", label = "Bit's Room")
            Column {
                Text("LV ${levelFor(save.xp)}", style = px(11, p.text))
                if (quests.isNotEmpty()) Text("${quests.count { it.done }}/${quests.size} DONE", style = px(8, p.dim))
            }
        }
    }
}

/** The green LCD. Empty, it offers voice dial and paste; with a number, add contact and delete. Hold the number to copy or paste. */
@Composable
private fun NumberDisplay(digits: String, setDigits: (String) -> Unit, onVoice: () -> Unit, onPaste: () -> Unit, onAdd: () -> Unit) {
    val p = LocalPalette.current
    val shatter = remember { ShatterState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var menu by rememberSaveable { mutableStateOf(false) }
    val lit = if (p.dark) Color(0xFF6BEB6E) else Color(0xFFDBFF9E)
    val dim = Color(0xFF6BC9A8)
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).height(62.dp).drawBehind { pixelPanel(Color(0xFF0E2433), Color(0xFF4A4378), Color(0xFF0B0A1A), inset = true) }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (digits.isEmpty()) PixelIconButton("mic", "Voice dial", onClick = onVoice) else PixelIconButton("person_add", "Add contact", onClick = onAdd)
        Box(
            Modifier.weight(1f).fillMaxHeight().combinedClickable(
                interactionSource = null, indication = null, onLongClickLabel = "Copy or paste",
                onLongClick = { if (digits.isEmpty()) onPaste() else menu = true }, onClick = {},
            ),
            contentAlignment = Alignment.Center,
        ) {
            if (digits.isEmpty()) Text("WHO ARE WE CALLING?", style = px(10, dim).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
            else DroppingDigits(digits, when { digits.length > 16 -> 10; digits.length > 11 -> 14; else -> 20 }, lit, shatter)
        }
        if (digits.isEmpty()) BigChip("📋 PASTE", onClick = onPaste)
        else Box(
            // Tap deletes one digit, hold clears the lot.
            Modifier.size(52.dp).combinedClickable(role = Role.Button, onLongClickLabel = "Clear number", onLongClick = { setDigits("") }) {
                scope.launch { shatter.fire() }
                setDigits(digits.dropLast(1))
            },
            contentAlignment = Alignment.Center,
        ) { PixelIcon("backspace", label = "Delete") }
    }
    if (menu) PixelDialog("Number", { menu = false }, icon = "copy", confirm = null) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(digits, style = px(12, p.text))
            BigChip("📋 COPY NUMBER", modifier = Modifier.fillMaxWidth()) {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Phone number", digits))
                // Android 13 and up shows its own "copied" message.
                if (android.os.Build.VERSION.SDK_INT < 33) toast(context, "Number copied.")
                menu = false
            }
            BigChip("🔄 PASTE OVER IT", modifier = Modifier.fillMaxWidth()) { menu = false; onPaste() }
        }
    }
}

/** What's on the clipboard, or "" when there's nothing readable. Only call on a tap: Android tells you each time an app looks. */
internal fun clipboardText(context: Context): String = runCatching {
    val item = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
    (item?.text ?: item?.uri?.takeIf { it.scheme == "tel" }?.schemeSpecificPart)?.toString()
}.getOrNull().orEmpty()

/** The pasted message had several numbers in it: which one? */
@Composable
internal fun NumberPicker(numbers: List<String>, contacts: List<Contact>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val p = LocalPalette.current
    PixelDialog("Which number?", onDismiss, icon = "keypad", confirm = null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            numbers.forEach { n ->
                val key = Phone.key(n.substringBefore(','))
                val name = remember(n, contacts) { contacts.firstOrNull { c -> c.numbers.any { Phone.key(it) == key } }?.name }
                PixelButton(p.surface2, Modifier.fillMaxWidth().heightIn(min = 60.dp), onClick = { onPick(n) }) {
                    Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(Phone.pretty(n), style = px(14, onColor(p.surface2)), maxLines = 1)
                        if (name != null) Text(name, style = px(10, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun Keys(keyHeight: Dp, digits: String, setDigits: (String) -> Unit, onSpeedDialEmpty: (Int) -> Unit) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    // What fits on a key: big digit and letters, smaller both (Fold), or just the digit (small and sideways).
    val big = keyHeight >= 82.dp
    val letters = keyHeight >= if (s.largeText) 70.dp else 60.dp
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        KEYS.chunked(3).forEachIndexed { row, keys ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                keys.forEachIndexed { col, (d, sub) ->
                    val index = row * 3 + col
                    val color = p.key(index, s)
                    val ink = onColor(color)
                    val digit = d.single()
                    PixelButton(
                        color, Modifier.weight(1f).height(keyHeight).semantics { contentDescription = if (sub.isBlank()) d else "$d $sub" }, sparks = true,
                        onLongClick = {
                            when {
                                digit == '1' -> Phone.call(context, "voicemail")
                                digit == '0' -> setDigits(digits + "+")
                                // Pause (,) waits 2 s then dials on; wait (;) asks before sending the rest.
                                digit == '*' -> setDigits(digits + ",")
                                digit == '#' -> setDigits(digits + ";")
                                else -> s.speedDial[digit - '0']?.let { Phone.call(context, it) } ?: onSpeedDialEmpty(digit - '0')
                            }
                        },
                        onClick = {
                            if (s.keySounds) ChipSound.keyBlip(index)
                            if (digits.length < 24) {
                                val next = digits + d
                                // Dialer codes: *#*#1234#*#* opens test menus; *#06# shows phone info.
                                if (DialerCodes.handle(context, next)) setDigits("") else setDigits(next)
                            }
                        },
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (d == "*") AsteriskSprite(ink, if (big) 28.dp else 21.dp)
                            else Text(d, style = px(if (big) 24 else 16, ink).let { it.copy(lineHeight = it.fontSize, shadow = null) })
                            if (letters) {
                                if (digit in '2'..'9' && s.speedDial[digit - '0'] != null) PixelIcon("bolt", size = 16.dp)
                                else Text(sub, style = px(if (big && (!s.largeText || keyHeight >= 96.dp)) 10 else 8, ink).let { it.copy(lineHeight = it.fontSize, shadow = null) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Big and green. With nothing typed it brings back the last number you dialled, like every good phone. */
@Composable
private fun CallKey(modifier: Modifier, digits: String, setDigits: (String) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    PixelButton(p.good, modifier, onClick = {
        if (digits.isNotEmpty()) Phone.call(context, digits)
        else scope.launch { CallLogRepo.recent(context, 50).firstOrNull { it.outgoing && it.number.isNotBlank() }?.let { setDigits(it.number) } }
    }) { PixelIcon("phone", size = 48.dp, ramp = "bone", label = "Call") }
}

@Composable
fun SpeedDialPicker(slot: Int, typed: String, contacts: List<Contact>, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    fun assign(n: String) { Settings.update { it.copy(speedDial = it.speedDial + (slot to n)) }; onDismiss() }
    PixelDialog("Speed dial $slot", onDismiss, icon = "bolt", confirm = null, scroll = false) {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            if (typed.isNotEmpty()) item {
                Text("Use $typed", style = px(12, p.accent), modifier = Modifier.fillMaxWidth().clickable { assign(typed) }.padding(vertical = 14.dp))
            }
            items(contacts.filter { it.numbers.isNotEmpty() }.sortedByDescending { it.starred }, key = { it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { assign(c.primary) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PixelAvatar(c.name, c.photoUri, 48.dp)
                    Text(c.name, style = px(12, p.text), modifier = Modifier.padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val ASTERISK = listOf("   #   ", "#  #  #", " # # # ", "  ###  ", " # # # ", "#  #  #", "   #   ")

@Composable
private fun AsteriskSprite(color: Color, size: Dp) {
    androidx.compose.foundation.Canvas(Modifier.padding(vertical = 4.dp).size(size)) {
        val cell = (this.size.width / 7f).toInt().toFloat()
        ASTERISK.forEachIndexed { y, row -> row.forEachIndexed { x, ch -> if (ch == '#') drawRect(color, Offset(x * cell, y * cell), Size(cell, cell)) } }
    }
}

object DialerCodes {
    private val SECRET = Regex("^\\*#\\*#(\\d+)#\\*#\\*$")

    fun handle(context: android.content.Context, digits: String): Boolean {
        SECRET.find(digits)?.let { m ->
            runCatching { context.getSystemService(android.telephony.TelephonyManager::class.java).sendDialerSpecialCode(m.groupValues[1]) }
            return true
        }
        if (digits == "*#06#") {
            // Only Android's own dialer may read the IMEI; its About page shows it.
            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return true
        }
        return false
    }
}

/** Voice dialing: "call Mom", "call grandma on speaker", "dial 780 555 1212". */
object VoiceDial {
    fun intent() = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Who do you want to call?")

    fun handle(context: android.content.Context, said: String, contacts: List<Contact>): String {
        val text = said.lowercase()
        val speaker = "speaker" in text
        val clean = text.replace(Regex("\\s*(on|with)?\\s*(the )?speaker( phone)?"), "").trim()
        val digits = clean.filter { it.isDigit() }
        val number = if (digits.length >= 3) digits else {
            val q = app.bitcall.ai.RuleParser.parse(if (clean.startsWith("call") || clean.startsWith("dial")) clean else "call $clean", contacts)
            q.name?.let { n -> contacts.firstOrNull { it.name.equals(n, true) } ?: contacts.firstOrNull { it.name.contains(n, true) } }?.primary
        } ?: return "Didn't catch a name: \"$said\""
        Phone.call(context, number, speaker)
        return "Calling…" + if (speaker) " on speaker" else ""
    }
}
