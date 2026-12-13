package app.bitcall.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bitcall.data.CallEntry
import app.bitcall.data.Contact
import app.bitcall.data.Phone
import app.bitcall.data.Settings

/**
 * Driving mode home: four huge favourite buttons, a big voice-dial button and "call back" for
 * the last caller. Everything is one big tap target; calls go on speaker unless you're on car
 * Bluetooth or headphones.
 */
@Composable
fun DrivingScreen(contacts: List<Contact>, calls: List<CallEntry>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@rememberLauncherForActivityResult
        android.widget.Toast.makeText(context, VoiceDial.handle(context, said, contacts), android.widget.Toast.LENGTH_SHORT).show()
    }
    val faves = contacts.filter { it.starred }.take(4)
    val last = calls.firstOrNull { !it.outgoing }
    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🚗 DRIVING MODE", style = px(14, p.accent, glow = p.accent), modifier = Modifier.weight(1f))
            PixelChip("EXIT", false) { Settings.update { it.copy(drivingMode = false) } }
        }
        faves.chunked(2).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { c ->
                    PixelButton(p.surface2, Modifier.weight(1f).fillMaxSize(), onClick = { Phone.call(context, c.primary) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PixelAvatar(c.name, c.photoUri, 72.dp)
                            Text(c.name, style = px(14, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (faves.isEmpty()) Text("Star contacts ☆ to put them here as big buttons.", style = px(10, p.dim), modifier = Modifier.weight(1f))
        PixelButton(p.accent, Modifier.fillMaxWidth().height(90.dp), onClick = { voice.launch(VoiceDial.intent()) }) {
            Text("🎤 SAY WHO TO CALL", style = px(16, onColor(p.accent)))
        }
        last?.let { e ->
            PixelButton(p.good, Modifier.fillMaxWidth().height(76.dp), onClick = { Phone.call(context, e.number) }) {
                Text("↩ CALL BACK ${(e.name ?: Phone.pretty(e.number)).uppercase()}", style = px(12, onColor(p.good)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
