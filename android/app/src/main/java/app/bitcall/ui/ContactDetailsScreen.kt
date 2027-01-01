package app.bitcall.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.bitcall.assist.ChipSound
import app.bitcall.data.CallEntry
import app.bitcall.data.CallMemo
import app.bitcall.data.ContactInfo
import app.bitcall.data.ContactsRepo
import app.bitcall.data.NotesStore
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything about one contact: numbers, details, history with them, and quick actions. */
@Composable
fun ContactDetailsScreen(contactId: Long, calls: List<CallEntry>, onBack: () -> Unit, onChanged: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var info by remember(contactId) { mutableStateOf<ContactInfo?>(null) }
    var missing by remember(contactId) { mutableStateOf(false) }
    var speedDialFor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) } // "delete" or "block"
    val memos by NotesStore.memos.collectAsState()
    val back by rememberUpdatedState(onBack)
    OnResume { refresh++ } // they may have been edited in the Contacts app
    LaunchedEffect(contactId, refresh) {
        val app = context.applicationContext
        val found = withContext(Dispatchers.IO) { ContactsRepo.info(app, contactId) }
        // Gone while you were looking at them (deleted or merged elsewhere): step back to the list.
        if (found == null && info != null) { toast(app, "That contact isn't there any more."); back() }
        info = found
        missing = found == null
    }
    BackHandler(onBack = onBack)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val c = info
        Column(Modifier.fillMaxSize()) {
            if (c == null) {
                DetailsBar(null, onBack) {}
                if (missing) Scrolls { EmptyState("CAN'T FIND THEM", "This contact was deleted or moved.", anim = "panic", action = "GO BACK", onAction = onBack) }
                return@Column
            }
            val onStar: () -> Unit = {
                val app = context.applicationContext
                RecentJobs.io(context, then = { refresh++; onChanged() }) { ContactsRepo.setStarred(app, c.id, !c.starred); null }
            }
            val keys = remember(c) { c.phones.map { Phone.key(it.second) }.filter { it.isNotEmpty() }.toSet() }
            val history = remember(calls, keys) { calls.filter { Phone.key(it.number) in keys }.take(10) }
            val mine = remember(memos, keys) { memos.filter { Phone.key(it.number) in keys }.sortedByDescending { it.start } }
            val enemy = LocalBitSettings.current.spamNumbers.any { it in keys }
            val listState = rememberLazyListState()
            val sections: LazyListScope.() -> Unit = {
                item { Phones(c) { speedDialFor = it } }
                if (c.emails.isNotEmpty() || c.addresses.isNotEmpty() || c.birthday != null || c.notes != null) item { Extras(c) }
                if (mine.isNotEmpty()) item { Memos(mine, c.name) }
                if (history.isNotEmpty()) item { History(history) }
                item { Style(c.name) }
                item { Manage(c, enemy, keys, onBlock = { confirm = "block" }, onDelete = { confirm = "delete" }) }
            }
            if (wide) {
                DetailsBar(c, onBack, onStar)
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) { Header(c, enemy) }
                    LazyColumn(Modifier.weight(0.58f).fillMaxHeight(), state = listState, contentPadding = PaddingValues(start = 4.dp, end = 12.dp, bottom = 24.dp)) { sections() }
                }
            } else {
                DetailsBar(c, onBack, onStar)
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp)) {
                    item { Header(c, enemy) }
                    sections()
                }
            }
        }
    }

    val c = info ?: return
    when (confirm) {
        "delete" -> PixelDialog("Delete ${c.name}?", { confirm = null }, icon = "trash", confirm = "DELETE", danger = true, onConfirm = {
            confirm = null
            val app = context.applicationContext
            var gone = false
            RecentJobs.io(context, then = { onChanged(); if (gone) back() }) {
                gone = app.contentResolver.delete(c.lookupUri, null, null) > 0
                if (gone) "Deleted ${c.name}." else "Couldn't delete them."
            }
        }) { Text("This removes them from your phone and your Google account.", style = px(10, p.text)) }
        "block" -> PixelDialog("Block ${c.name}?", { confirm = null }, icon = "block", confirm = "BLOCK", danger = true, onConfirm = {
            confirm = null
            blockNumbers(context, c.phones.map { it.second }, onChanged)
        }) { Text("They can't call or text you any more. You can undo this in Settings.", style = px(10, p.text)) }
    }
    speedDialFor?.let { number -> SpeedDialDialog(number) { speedDialFor = null } }
}

@Composable
private fun DetailsBar(c: ContactInfo?, onBack: () -> Unit, onStar: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PixelIconButton("back", "Back", onClick = onBack)
        Spacer(Modifier.weight(1f))
        if (c != null) StarToggle(c.starred, 18, onStar)
    }
}

/** Their portrait standing on the hill, and the big buttons under it. */
@Composable
private fun Header(c: ContactInfo, enemy: Boolean) {
    val p = LocalPalette.current
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(184.dp).drawBehind { pixelPanel(p.surface, lighten(p.surface2, 0.3f), darken(p.bg, 0.8f)) }.padding(ART_PX * 2), contentAlignment = Alignment.BottomCenter) {
            SceneBackdrop(Modifier.fillMaxSize().clipToBounds(), towers = 1, seed = Math.floorMod(c.name.hashCode(), 50))
            Box(Modifier.padding(bottom = 10.dp)) { PixelAvatar(c.name, c.photoUri, 144.dp, enemy) }
        }
        Text(c.name, style = px(20, p.text), textAlign = TextAlign.Center)
        c.company?.let { Text(it, style = px(10, p.dim), textAlign = TextAlign.Center) }
        if (enemy) EnemyBadge()
        val n = c.phones.firstOrNull()?.second
        if (n == null && c.emails.isEmpty()) Text("No phone number saved.", style = px(10, p.dim))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (n != null) {
                ActionButton("phone", "CALL", p.good, Modifier.weight(1f)) { Phone.call(context, n) }
                ActionButton("chat", "TEXT", p.surface2, Modifier.weight(1f)) { textNumber(context, n) }
            }
            c.emails.firstOrNull()?.let { e -> ActionButton("mail", "EMAIL", p.surface2, Modifier.weight(1f)) { email(context, e) } }
        }
    }
}

private fun email(context: android.content.Context, address: String) = safeStart(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null)))

@Composable
private fun Phones(c: ContactInfo, onSpeedDial: (String) -> Unit) {
    if (c.phones.isEmpty()) return
    val p = LocalPalette.current
    val context = LocalContext.current
    SectionTitle("Phone")
    Card(Modifier.fillMaxWidth()) {
        c.phones.forEach { (label, n) ->
            Row(Modifier.fillMaxWidth().clickable { Phone.call(context, n) }.heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Phone.pretty(n), style = px(13, p.text))
                    Text(label.uppercase(), style = px(8, p.dim))
                }
                PixelIconButton("chat", "Text $label") { textNumber(context, n) }
                PixelIconButton("bolt", "Speed dial for $label") { onSpeedDial(n) }
            }
        }
    }
}

@Composable
private fun Extras(c: ContactInfo) {
    val context = LocalContext.current
    SectionTitle("Details")
    Card(Modifier.fillMaxWidth()) {
        c.emails.forEach { e -> DetailLine("mail", e) { email(context, e) } }
        c.addresses.forEach { a -> DetailLine("pin", a) { safeStart(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a)))) } }
        c.birthday?.let { DetailLine("cake", it, null) }
        c.notes?.let { DetailLine("note", it, null) }
    }
}

@Composable
private fun DetailLine(icon: String, text: String, onClick: (() -> Unit)?) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PixelIcon(icon)
        Text(text, style = px(10, p.text), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Memos(memos: List<CallMemo>, name: String) {
    val p = LocalPalette.current
    SectionTitle("Call notes & recordings")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        memos.take(10).forEach { m ->
            key(m.id) {
                Card(Modifier.fillMaxWidth()) {
                    Text(DateUtils.getRelativeTimeSpanString(m.start).toString(), style = px(8, p.dim), modifier = Modifier.padding(bottom = 6.dp))
                    MemoPanel(m, name)
                }
            }
        }
    }
}

@Composable
private fun History(history: List<CallEntry>) {
    val p = LocalPalette.current
    SectionTitle("Recent calls")
    Card(Modifier.fillMaxWidth()) {
        history.forEach { e ->
            val (icon, kind) = callKind(e.type)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelIcon(icon, size = 16.dp)
                Text(kind, style = px(10, p.text), modifier = Modifier.weight(1f))
                Text(
                    DateUtils.getRelativeTimeSpanString(e.date).toString() + if (e.durationSec > 0) " · " + DateUtils.formatElapsedTime(e.durationSec) else "",
                    style = px(9, p.dim),
                )
            }
        }
    }
}

/** Their own chiptune and sprite colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Style(name: String) {
    val s = LocalBitSettings.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val tune = s.contactTunes[name]?.takeIf { it in ChipSound.TUNES.indices }
    fun pick(i: Int?) {
        Settings.update { it.copy(contactTunes = if (i == null) it.contactTunes - name else it.contactTunes + (name to i)) }
        if (i != null) scope.launch(Dispatchers.Default) { ChipSound.preview(context, i) }
    }
    SectionTitle("Ringtone")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BigChip("🔔 Normal", tune == null) { pick(null) }
        unlockedTunes(tune).forEach { i -> val label = ChipSound.TUNES[i].first; BigChip("♪ $label", tune == i) { pick(i) } }
    }
    SectionTitle("Colour")
    SwatchGrid(s.contactColors[name], none = "AUTO") { c ->
        Settings.update { it.copy(contactColors = if (c == null) it.contactColors - name else it.contactColors + (name to c)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Manage(c: ContactInfo, enemy: Boolean, keys: Set<String>, onBlock: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    SectionTitle("Manage")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BigChip("✎ EDIT") { safeStart(context, Intent(Intent.ACTION_EDIT, c.lookupUri).putExtra("finishActivityOnSaveCompleted", true)) }
        BigChip("📤 SHARE") {
            // Contact card (vCard) via the lookup key, e.g. to text it to someone.
            val key = c.lookupUri.pathSegments.getOrNull(2)
            if (key != null) safeStart(
                context,
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/x-vcard")
                        .putExtra(Intent.EXTRA_STREAM, Uri.withAppendedPath(android.provider.ContactsContract.Contacts.CONTENT_VCARD_URI, key))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    "Share ${c.name}",
                ),
            )
        }
        if (keys.isNotEmpty()) {
            BigChip(if (enemy) "✓ NOT SPAM" else "👾 SPAM") { Settings.update { it.copy(spamNumbers = if (enemy) it.spamNumbers - keys else it.spamNumbers + keys) } }
            BigChip("⊘ BLOCK", onClick = onBlock)
        }
        BigChip("🗑 DELETE", onClick = onDelete)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedDialDialog(number: String, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    PixelDialog("Speed dial key", onDismiss, icon = "bolt", confirm = null) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Hold this key on the keypad to call ${Phone.pretty(number)}.", style = px(10, p.text))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                (2..9).forEach { d ->
                    val taken = s.speedDial[d]
                    val mine = taken != null && Phone.key(taken) == Phone.key(number)
                    BigChip("$d" + if (taken != null && !mine) " (in use)" else "", mine) {
                        Settings.update { it.copy(speedDial = if (mine) it.speedDial - d else it.speedDial + (d to number)) }
                        toast(context, if (mine) "Key $d is free again." else "Hold $d to call.")
                        onDismiss()
                    }
                }
            }
        }
    }
}
