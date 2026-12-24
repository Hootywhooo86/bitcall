package app.bitcall.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bitcall.assist.ChipSound
import kotlinx.coroutines.launch
import app.bitcall.data.Contact
import app.bitcall.data.Phone
import app.bitcall.data.Settings

val KEYS = listOf(
    "1" to "VM", "2" to "ABC", "3" to "DEF",
    "4" to "GHI", "5" to "JKL", "6" to "MNO",
    "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
    "*" to ",", "0" to "+", "#" to ";",
)

@Composable
fun DialerScreen(
    digits: String, setDigits: (String) -> Unit, contacts: List<Contact>, onChanged: () -> Unit,
    missedNew: Int = 0, onOpenRecents: () -> Unit = {},
) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    var speedDialFor by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    val shatter = remember { ShatterState() }
    // "Call Mom on speaker": Android's speech recogniser, then our plain-language parser.
    val voice = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@rememberLauncherForActivityResult
        val msg = VoiceDial.handle(context, said, contacts)
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // T9 smart search: typed digits match names (2=ABC...) or numbers.
    val matches = remember(digits, contacts) {
        if (digits.length < 1) emptyList()
        else contacts.filter { c -> c.numbers.any { Phone.t9Matches(digits, c.name, it) } }.take(4)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Empty keypad: Bit the mascot hangs out and reacts to your missed calls.
        if (digits.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            BitSprite(if (missedNew > 0) "wave" else "idle")
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Bottom) {
            items(matches, key = { it.id }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { Phone.call(context, c.primary) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PixelAvatar(c.name, c.photoUri, 48.dp, enemy = Phone.isSpam(c.primary))
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(c.name, style = px(13, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Phone.pretty(c.primary), style = px(10, p.dim), modifier = Modifier.padding(top = 6.dp))
                    }
                    if (c.starred) Text("★", style = px(16, p.accent))
                }
            }
        }

        // Number display: tap to clear, like the landing page.
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            if (digits.isEmpty()) IconButton(onClick = { voice.launch(VoiceDial.intent()) }) {
                Icon(Icons.Filled.Mic, "Voice dial", tint = p.accent)
            } else IconButton(onClick = { adding = true }) {
                Icon(Icons.Filled.PersonAdd, "Add contact", tint = p.dim)
            }
            // Digits drop in like falling blocks; deleting one shatters it into pixel bits.
            Box(Modifier.weight(1f).clickable { setDigits("") }, contentAlignment = Alignment.Center) {
                DroppingDigits(digits, if (digits.length > 12) 14 else 20, p.accent, shatter)
            }
            IconButton(onClick = {
                if (digits.isNotEmpty()) scope.launch { shatter.fire() }
                setDigits(digits.dropLast(1))
            }, enabled = digits.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Filled.Backspace, "Delete", tint = if (digits.isNotEmpty()) p.dim else p.bg)
            }
        }

        // Full width on a phone; capped on the unfolded Fold so keys stay a sensible size.
        Column(Modifier.fillMaxWidth().widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KEYS.chunked(3).forEachIndexed { row, keys ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    keys.forEachIndexed { col, (d, sub) ->
                        val index = row * 3 + col
                        val color = p.key(index, s)
                        val digit = d.single()
                        PixelButton(
                            color,
                            Modifier.weight(1f).aspectRatio(1.55f),
                            sparks = true,
                            onLongClick = {
                                when {
                                    digit == '1' -> Phone.call(context, "voicemail")
                                    digit == '0' -> setDigits(digits + "+")
                                    // Pause (,) waits 2 s then dials on; wait (;) asks before sending the rest.
                                    digit == '*' -> setDigits(digits + ",")
                                    digit == '#' -> setDigits(digits + ";")
                                    digit in '2'..'9' -> {
                                        val n = s.speedDial[digit - '0']
                                        if (n != null) Phone.call(context, n) else speedDialFor = digit - '0'
                                    }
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
                                // Pixelify's "*" is a tiny blob, so the star key gets a drawn 7x7 sprite.
                                if (d == "*") AsteriskSprite(onColor(color))
                                // Tight line height so the letters below always fit, even on the Fold or with large text.
                                else Text(d, style = px(26, onColor(color)).let { it.copy(lineHeight = it.fontSize) })
                                val speed = s.speedDial[digit - '0']
                                Text(
                                    if (speed != null && digit in '2'..'9') "⚡" else sub,
                                    style = px(9, onColor(color).copy(alpha = 0.7f)).let { it.copy(lineHeight = it.fontSize) }, modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        PixelButton(p.good, Modifier.padding(bottom = 12.dp).fillMaxWidth(0.5f).widthIn(max = 320.dp).height(80.dp), shine = true, onClick = {
            if (digits.isNotEmpty()) Phone.call(context, digits)
        }) {
            Icon(Icons.Filled.Call, "Call", tint = onColor(p.good), modifier = Modifier.size(36.dp))
        }
    }

    speedDialFor?.let { slot ->
        SpeedDialPicker(slot, digits, contacts, onDismiss = { speedDialFor = null })
    }
    if (adding) AddContactDialog(initialNumber = digits, onDismiss = { adding = false }, onSaved = { adding = false; onChanged() })
}

@Composable
fun SpeedDialPicker(slot: Int, typed: String, contacts: List<Contact>, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    fun assign(n: String) { Settings.update { it.copy(speedDial = it.speedDial + (slot to n)) }; onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        title = { Text("SPEED DIAL $slot", style = px(16, p.accent)) },
        text = {
            LazyColumn(Modifier.height(420.dp)) {
                if (typed.isNotEmpty()) item {
                    Text("⚡ Use $typed", style = px(12, p.text), modifier = Modifier.fillMaxWidth().clickable { assign(typed) }.padding(vertical = 12.dp))
                }
                items(contacts.sortedByDescending { it.starred }, key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { assign(c.primary) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        PixelAvatar(c.name, c.photoUri, 44.dp)
                        Text(c.name, style = px(12, p.text), modifier = Modifier.padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("CANCEL", style = px(11, p.dim)) } },
    )
}

private val ASTERISK = listOf("   #   ", "#  #  #", " # # # ", "  ###  ", " # # # ", "#  #  #", "   #   ")

@Composable
private fun AsteriskSprite(color: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.Canvas(Modifier.padding(vertical = 4.dp).size(28.dp)) {
        val cell = size.width / 7f
        ASTERISK.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch == '#') drawRect(color, androidx.compose.ui.geometry.Offset(x * cell, y * cell), androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f))
            }
        }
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
        app.bitcall.telecom.CallManager.speakerOnConnect = speaker
        Phone.call(context, number)
        return "Calling…" + if (speaker) " on speaker" else ""
    }
}
