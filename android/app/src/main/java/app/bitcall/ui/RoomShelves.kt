package app.bitcall.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.bitcall.data.CallEntry
import app.bitcall.data.Contact
import app.bitcall.data.Wrapped
import app.bitcall.data.WrappedStats
import app.bitcall.game.GameInput
import app.bitcall.game.GameSave
import app.bitcall.game.TROPHIES
import app.bitcall.game.Trophy
import app.bitcall.game.trophy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.ZoneId
import java.util.Calendar
import java.util.Date

// --- trophies -------------------------------------------------------------------------------------

/** Every trophy there is. The ones still to come are silhouettes with how to get them. */
@Composable
internal fun TrophyPage(save: GameSave, contacts: List<Contact>) {
    val p = LocalPalette.current
    val settings = LocalBitSettings.current
    val input = remember(contacts, settings) { GameInput(0, ZoneId.systemDefault(), emptyList(), contacts, settings = settings) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    trophy(open.orEmpty())?.let { t -> TrophyDialog(t, save, input) { open = null } }
    LazyVerticalGrid(
        GridCells.Adaptive(104.dp), Modifier.fillMaxSize().padding(horizontal = 8.dp), contentPadding = PaddingValues(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("${save.achievements.keys.count { trophy(it) != null }} of ${TROPHIES.size} on the shelf", style = px(12, p.text), modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        }
        items(TROPHIES, key = { it.id }) { t -> TrophyTile(t, save, input) { open = t.id } }
    }
}

@Composable
private fun TrophyTile(t: Trophy, save: GameSave, input: GameInput, onOpen: () -> Unit) {
    val p = LocalPalette.current
    val won = t.id in save.achievements
    val have = t.progress(save, input)
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(72.dp).drawBehind {
                val a = ap().toFloat()
                drawRect(if (won) p.surface2 else p.surface)
                // The plank it stands on.
                drawRect(Color(0xFF8C4726), Offset(0f, size.height - 5 * a), Size(size.width, 5 * a))
                drawRect(Color(0xFFEDB06E), Offset(0f, size.height - 5 * a), Size(size.width, a))
                drawRect(Color(0xFF2A1220), Offset(0f, size.height - a), Size(size.width, a))
            }.padding(bottom = 10.dp), contentAlignment = Alignment.BottomCenter,
        ) { PixelIcon(t.icon, size = 48.dp, tint = if (won) null else lighten(p.surface2, 0.18f)) }
        Text(t.name, style = px(10, if (won) p.text else p.dim), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        if (!won) Text("$have/${t.goal}", style = px(10, p.gold), textAlign = TextAlign.Center)
    }
}

@Composable
private fun TrophyDialog(t: Trophy, save: GameSave, input: GameInput, onClose: () -> Unit) {
    val p = LocalPalette.current
    val at = save.achievements[t.id]
    PixelDialog(t.name, onClose, icon = t.icon, confirm = "NICE", cancel = null) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PixelIcon(t.icon, size = 96.dp, tint = if (at != null) null else p.dim)
            Text(t.how, style = px(12, p.text), textAlign = TextAlign.Center)
            if (at != null) Text("Earned ${DateFormat.getDateInstance(DateFormat.LONG).format(Date(at))}", style = px(10, p.good), textAlign = TextAlign.Center)
            else {
                val have = t.progress(save, input)
                Blocks(have.toFloat() / t.goal)
                Text("$have of ${t.goal} so far", style = px(10, p.dim))
                CoinTag(t.coins)
            }
        }
    }
}

@Composable
private fun Blocks(part: Float) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().height(20.dp)) {
        val a = ap().toFloat()
        pixelBlock(Color(0xFF0B0A1A), 0f, 0f, size.width, size.height, a, 1)
        val w = Math.floor(((size.width - 4 * a) / 12 / a).toDouble()).toFloat() * a
        for (i in 0 until 12) drawRect(if (i < part * 12) p.good else p.surface2, Offset(2 * a + i * w, 2 * a), Size(w - a, size.height - 4 * a))
    }
}

// --- the year -------------------------------------------------------------------------------------

/** Plain text to share. Names only when asked for. */
internal fun yearText(w: Wrapped, names: Boolean): String = buildString {
    append("My ${w.year} in Bitcall\n${w.calls} calls, ${w.minutes} minutes talking\n")
    if (names && w.top.isNotEmpty()) append("Most calls: ${w.top.joinToString { it.first }}\n")
    w.longest?.let { append("Longest call: ${it.second / 60} min${if (names) " with ${it.first}" else ""}\n") }
    w.busiestDay?.let { append("Busiest day: $it\n") }
    append("#Bitcall")
}

@Composable
internal fun YearPage(calls: List<CallEntry>, contacts: List<Contact>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var names by rememberSaveable { mutableStateOf(false) }
    val year = remember { Calendar.getInstance().get(Calendar.YEAR) }
    val data by produceState<Pair<Wrapped, String?>?>(null, calls) {
        value = withContext(Dispatchers.Default) {
            val jan = Calendar.getInstance().apply { clear(); set(year, Calendar.JANUARY, 8) }.timeInMillis
            val first = calls.minOfOrNull { it.date }
            WrappedStats.of(calls, year) to first?.takeIf { it > jan }?.let { DateFormat.getDateInstance(DateFormat.LONG).format(Date(it)) }
        }
    }
    val (w, since) = data ?: return
    if (w.calls == 0) { EmptyState("Your $year starts with hello.", "Have a chat and it shows up here.", Modifier.verticalScroll(rememberScrollState())); return }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("YOUR $year", style = px(20, p.gold))
                        if (since != null) Text("Since $since", style = px(10, p.dim))
                    }
                    DressedBit("wave")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Big("${w.calls}", if (w.calls == 1) "CALL" else "CALLS", "phone", Modifier.weight(1f))
                Big("${w.minutes}", "MINUTES", "hourglass", Modifier.weight(1f))
            }
            if (w.top.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                Text("YOUR PEOPLE", style = px(12, p.text))
                w.top.forEachIndexed { i, (name, n) ->
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PixelIcon("medal", ramp = listOf("gold", "steel", "red")[i])
                        PixelAvatar(name, contacts.firstOrNull { it.name == name }?.photoUri, 56.dp)
                        Column(Modifier.weight(1f)) { Text(name, style = px(12, p.text)); Text(if (n == 1) "1 call" else "$n calls", style = px(10, p.dim)) }
                    }
                }
            }
            w.longest?.let { (who, sec) -> Fact("dragon", "LONGEST CALL", "${sec / 60} min with $who") }
            w.busiestDay?.let { Fact("calendar", "BUSIEST DAY", it) }
            Card(Modifier.fillMaxWidth()) {
                PixelCheck("Include names when I share", names) { names = it }
                PixelButton(p.accent, Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 56.dp), onClick = {
                    safeStart(context, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, yearText(w, names)), "Share your year"))
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { PixelIcon("share"); Text("SHARE", style = px(12, onColor(p.accent))) }
                }
            }
        }
    }
}

@Composable
private fun Big(number: String, label: String, icon: String, modifier: Modifier) {
    val p = LocalPalette.current
    Card(modifier) {
        PixelIcon(icon, size = 48.dp)
        Text(number, style = px(26, p.text))
        Text(label, style = px(10, p.dim))
    }
}

@Composable
private fun Fact(icon: String, label: String, value: String) {
    val p = LocalPalette.current
    Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PixelIcon(icon, size = 48.dp)
            Column { Text(label, style = px(10, p.dim)); Text(value, style = px(13, p.text)) }
        }
    }
}
