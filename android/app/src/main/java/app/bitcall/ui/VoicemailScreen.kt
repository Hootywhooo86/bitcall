package app.bitcall.ui

import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bitcall.ai.BitAi
import app.bitcall.data.ContactsRepo
import app.bitcall.data.Phone
import app.bitcall.data.VoicemailEntry
import app.bitcall.data.VoicemailRepo
import app.bitcall.game.GameStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val READ_VOICEMAIL = "com.android.voicemail.permission.READ_VOICEMAIL"

/** Voicemails you've listened to in Bitcall. Android won't let us change the carrier's own "read" mark. */
private object Heard {
    private fun prefs(c: Context) = c.getSharedPreferences("voicemail", Context.MODE_PRIVATE)
    fun all(c: Context): Set<String> = prefs(c).getStringSet("played", emptySet()).orEmpty().toSet()
    /** True if this is the first time. */
    fun add(c: Context, id: Long): Boolean {
        val now = all(c)
        if (id.toString() in now) return false
        prefs(c).edit().putStringSet("played", now + id.toString()).apply()
        return true
    }
}

private class Loaded(val access: Boolean, val items: List<VoicemailEntry>, val heard: Set<String>, val names: Map<Long, String>)

@Composable
fun VoicemailScreen() {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var refresh by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf<Loaded?>(null) }
    OnResume { refresh++ }
    LaunchedEffect(refresh) {
        loaded = withContext(Dispatchers.IO) {
            val items = VoicemailRepo.all(app)
            Loaded(
                // Older Android never gives this permission to a phone app: being the phone app is all you can do.
                app.checkSelfPermission(READ_VOICEMAIL) == PackageManager.PERMISSION_GRANTED ||
                    app.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER),
                items, Heard.all(app),
                items.mapNotNull { v -> ContactsRepo.lookup(app, v.number)?.let { v.id to it.name } }.toMap(),
            )
        }
    }
    val askRole = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    fun becomeDialer() {
        runCatching { askRole.launch(context.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_DIALER)) }
            .onFailure { toast(context, "Set Bitcall as your phone app in Android settings.") }
    }
    val call = { Phone.call(context, "voicemail"); Unit }

    val l = loaded ?: return
    when {
        !l.access && l.items.isEmpty() -> Scrolls {
            EmptyState("BITCALL CAN'T SEE YOUR VOICEMAIL", "It needs to be your phone app first. You can still call in.", anim = "panic", action = "MAKE BITCALL MY PHONE APP") { becomeDialer() }
            CallIn(call)
        }
        l.items.isEmpty() -> Scrolls {
            EmptyState("NO VOICEMAIL HERE", "New messages show up here if your carrier sends them to your phone. If not, call in to listen.", anim = "sleep")
            CallIn(call)
        }
        else -> CoinRefresh(onRefresh = { refresh++ }) {
            LazyColumn(
                Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(l.items, key = { it.id }) { v ->
                    VoicemailCard(v, l.names[v.id], heard = v.read || v.id.toString() in l.heard) {
                        scope.launch {
                            if (withContext(Dispatchers.IO) { Heard.add(app, v.id) }) GameStore.event("voicemail_played:${v.id}")
                            loaded?.let { loaded = Loaded(it.access, it.items, it.heard + v.id.toString(), it.names) }
                        }
                    }
                }
                item { BigChip("📞 CALL MY VOICEMAIL", modifier = Modifier.fillMaxWidth()) { call() } }
            }
        }
    }
}

@Composable
private fun CallIn(onCall: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), horizontalArrangement = Arrangement.Center) {
        PixelButton(p.good, Modifier.heightIn(min = 64.dp), onClick = onCall) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PixelIcon("phone", ramp = "bone"); Text("CALL VOICEMAIL", style = px(12, onColor(p.good)))
            }
        }
    }
}

@Composable
private fun VoicemailCard(v: VoicemailEntry, name: String?, heard: Boolean, onHeard: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val app = context.applicationContext
    val brain by VoicemailBrain.state.collectAsState()
    val jobs by RecentJobs.states.collectAsState()
    val said = brain[v.id]
    LaunchedEffect(v.id) { VoicemailBrain.think(app, v) }
    val transcript = said?.transcript ?: v.transcript?.takeIf { it.isNotBlank() }

    Card(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PixelAvatar(name ?: v.number, null, 48.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name ?: if (v.number.isBlank()) "Private number" else Phone.pretty(v.number), style = px(13, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(DateUtils.getRelativeTimeSpanString(v.date).toString() + " · " + DateUtils.formatElapsedTime(v.durationSec), style = px(9, p.dim))
                }
                if (!heard) Text("NEW", style = px(10, onColor(p.accent)).copy(shadow = null), modifier = Modifier.drawBehind { pixelBlock(p.accent, 0f, 0f, size.width, size.height, ap().toFloat(), 1) }.padding(horizontal = 8.dp, vertical = 4.dp))
            }
            // Bit's one-line version first, then the words themselves.
            said?.summary?.takeIf { it != transcript }?.let {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { PixelIcon("brain"); Text(it, style = px(11, p.accent), modifier = Modifier.weight(1f)) }
            }
            if (transcript != null) LongText("vm${v.id}", transcript, 4, p.text) else JobLine(jobs["vm${v.id}"])
            RecordingPlayer(v.uri.toString(), "PLAY", Modifier.fillMaxWidth(), big = true, onStarted = { if (!heard) onHeard() })
            if (v.number.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("phone", "CALL BACK", p.surface2, Modifier.weight(1f)) { Phone.call(context, v.number) }
                ActionButton("chat", "TEXT", p.surface2, Modifier.weight(1f)) { textNumber(context, v.number) }
            }
        }
    }
}

/**
 * Transcripts and summaries: the carrier's text, else Whisper on the phone, then a one-line summary.
 * It runs in [RecentJobs], so scrolling a message away doesn't throw the work out, and each message is done once.
 */
private object VoicemailBrain {
    data class Said(val transcript: String?, val summary: String?)
    val state = MutableStateFlow<Map<Long, Said>>(emptyMap())
    private fun prefs(c: Context) = c.getSharedPreferences("vm_transcripts", Context.MODE_PRIVATE)

    fun think(app: Context, v: VoicemailEntry) {
        if (state.value[v.id]?.summary != null) return
        RecentJobs.run("vm${v.id}", "Bit is listening...") {
            var text = v.transcript?.takeIf { it.isNotBlank() } ?: withContext(Dispatchers.IO) { prefs(app).getString(v.id.toString(), null) }
            if (text == null) text = BitAi.transcribe(app, v.uri)?.also { t -> withContext(Dispatchers.IO) { prefs(app).edit().putString(v.id.toString(), t).apply() } }
            if (text != null) {
                state.update { it + (v.id to Said(text, null)) }
                val sum = BitAi.summarizeVoicemail(app, text)
                state.update { it + (v.id to Said(text, sum)) }
            }
            null
        }
    }
}
