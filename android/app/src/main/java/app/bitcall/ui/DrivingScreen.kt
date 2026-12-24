package app.bitcall.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.bitcall.data.CallEntry
import app.bitcall.data.Contact
import app.bitcall.data.Phone
import app.bitcall.data.Settings

/**
 * Driving mode home: up to four huge favourite buttons, a big voice-dial button and "call back"
 * for the last caller. Everything is one big tap target; calls go on speaker unless you're on car
 * Bluetooth or headphones.
 */
@Composable
fun DrivingScreen(contacts: List<Contact>, calls: List<CallEntry>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val exit = { Settings.update { it.copy(drivingMode = false) } }
    BackHandler(onBack = exit)
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@rememberLauncherForActivityResult
        toast(context, runCatching { VoiceDial.handle(context, said, contacts) }.getOrDefault("That call didn't work. Try again."))
    }
    fun call(number: String) { runCatching { Phone.call(context, number) }.onFailure { toast(context, "That call didn't work. Try again.") } }
    val faves = contacts.filter { it.starred && it.primary.isNotBlank() }.take(4)
    val last = calls.firstOrNull { !it.outgoing && it.number.isNotBlank() }

    @Composable fun Favorites(cell: Dp) {
        if (faves.isEmpty()) {
            EmptyState("NO FAVORITES YET", "Star people in your contacts and they show up here as giant buttons.", anim = "idle")
            return
        }
        faves.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { c ->
                    PixelButton(p.surface2, Modifier.weight(1f).height(cell), onClick = { call(c.primary) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
                            PixelAvatar(c.name, c.photoUri, (cell - 72.dp).coerceIn(56.dp, 112.dp), animate = false)
                            Text(c.name, style = px(15, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                if (row.size == 1 && faves.size > 1) Spacer(Modifier.weight(1f))
            }
        }
    }

    @Composable fun Big(icon: String, label: String, color: androidx.compose.ui.graphics.Color, height: Dp, onClick: () -> Unit) {
        PixelButton(color, Modifier.fillMaxWidth().heightIn(min = height), onClick = onClick) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PixelIcon(icon, size = 48.dp, ramp = if (icon == "phone") "bone" else null)
                Text(label, Modifier.weight(1f, fill = false), style = px(15, onColor(color)), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    @Composable fun Actions(height: Dp) {
        Big("mic", "SAY WHO TO CALL", p.accent, height) {
            runCatching { voice.launch(VoiceDial.intent()) }.onFailure { toast(context, "This phone has no voice typing app.") }
        }
        last?.let { e -> Big("phone", "CALL BACK ${(e.name ?: Phone.pretty(e.number)).uppercase()}", p.good, height) { call(e.number) } }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = Arrangement.spacedBy(12.dp)
        val rows = if (faves.size > 2) 2 else 1
        val height = maxHeight
        if (maxWidth >= 600.dp) Row(Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val cell = ((height - 28.dp - 12.dp * (rows - 1)) / rows).coerceIn(136.dp, 280.dp)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) { Favorites(cell) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                Header()
                Actions(80.dp)
                Big("close", "EXIT DRIVING", p.surface2, 72.dp) { exit() }
            }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = gap) {
            Header()
            val rest = height - 28.dp - 48.dp - 96.dp * (if (last != null) 2 else 1) - 72.dp - 12.dp * (rows + 3)
            Favorites((rest / rows).coerceIn(136.dp, 280.dp))
            Actions(96.dp)
            Big("close", "EXIT DRIVING", p.surface2, 72.dp) { exit() }
        }
    }
}

@Composable
private fun Header() {
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PixelIcon("car", size = 48.dp)
        Text("DRIVING MODE", style = px(16, LocalPalette.current.accent))
    }
}
