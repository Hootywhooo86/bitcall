package app.bitcall.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.CallLog
import android.text.format.DateUtils
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.bitcall.ai.BitAi
import app.bitcall.data.Blocklist
import app.bitcall.data.CallEntry
import app.bitcall.game.GameStore
import app.bitcall.data.CallMemo
import app.bitcall.data.Contact
import app.bitcall.data.NotesStore
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class RecentFilter(val label: String) { ALL("ALL"), MISSED("MISSED"), ENEMIES("SPAM") }

/* ---------------------------------------------------------------------------------------------
 * Work that outlives the row (or screen) that started it
 * ------------------------------------------------------------------------------------------- */

/**
 * AI and storage jobs run here, not in a row's scope, so collapsing a row, scrolling or rotating
 * never cancels them. Rows watch [states] under the memo id (or another stable key).
 */
object RecentJobs {
    /** [busy] is what to show while it runs; [error] is why the last try didn't work. */
    data class State(val busy: String? = null, val error: String? = null)

    /** What the ASK box is doing. [query] is the parsed question once it's ready. */
    data class Ask(val question: String, val busy: Boolean, val query: BitAi.CallQuery? = null, val error: String? = null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states
    val ask = MutableStateFlow<Ask?>(null)
    private var askJob: Job? = null

    /** Runs [block] once per [key] at a time. It returns an error message, or null when it worked. */
    fun run(key: String, busy: String, block: suspend () -> String?) {
        if (_states.value[key]?.busy != null) return
        _states.update { it + (key to State(busy = busy)) }
        scope.launch {
            val error = try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { "That didn't work. Try again." }
            _states.update { if (error == null) it - key else it + (key to State(error = error)) }
        }
    }

    fun ask(context: Context, question: String, contacts: List<Contact>) {
        askJob?.cancel()
        val app = context.applicationContext
        ask.value = Ask(question, busy = true)
        askJob = scope.launch {
            ask.value = try { Ask(question, false, BitAi.parseQuestion(app, question, contacts)) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                Ask(question, false, error = "Bit couldn't work that out. Try other words.")
            }
        }
    }

    fun clearAsk() { askJob?.cancel(); ask.value = null }

    /** Storage work off the main thread, then a toast with what happened, then [then] on the main thread. */
    fun io(context: Context, then: () -> Unit = {}, work: suspend () -> String?) {
        val app = context.applicationContext
        scope.launch {
            val message = withContext(Dispatchers.IO) { runCatching { work() }.getOrElse { "That didn't work." } }
            withContext(Dispatchers.Main) { message?.let { toast(app, it) }; then() }
        }
    }
}

/** The memo as it is now, so a slow job never writes back an old copy. */
private fun fresh(memo: CallMemo) = NotesStore.memos.value.firstOrNull { it.id == memo.id } ?: memo

/** The memo for a call, or an empty one ready to be filled in: that's how any call can get a note. */
fun memoFor(e: CallEntry): CallMemo =
    NotesStore.match(e.number, e.date) ?: CallMemo("log-${e.date}", e.number, e.name, e.date)

/** Text a number; says so if no app can. */
fun textNumber(context: Context, number: String): Boolean {
    GameStore.event("text:${Phone.key(number)}")
    return safeStart(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))
}

fun blockNumbers(context: Context, numbers: List<String>, onChanged: () -> Unit) = RecentJobs.io(context, onChanged) {
    val app = context.applicationContext
    numbers.forEach { GameStore.event("block:${Phone.key(it)}") }
    if (numbers.isNotEmpty() && numbers.map { Blocklist.block(app, it) }.all { it }) "Blocked. Undo it in Settings, Blocked numbers."
    else "Couldn't block. Bitcall must be your phone app."
}

/* ---------------------------------------------------------------------------------------------
 * Small shared pieces
 * ------------------------------------------------------------------------------------------- */

/** A chip that's always big enough to hit. */
@Composable
internal fun BigChip(label: String, selected: Boolean = false, modifier: Modifier = Modifier, color: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val c = color ?: if (selected) p.accent else p.surface2
    PixelButton(c, modifier.heightIn(min = 48.dp), enabled = enabled, onClick = onClick) {
        val (icon, text) = remember(label) { splitIcon(label) }
        Row(Modifier.padding(horizontal = if (icon != null) 8.dp else 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) PixelIcon(icon, ramp = if (!enabled) "steel" else if (color != null && color != p.surface2) "bone" else null)
            Text(text, style = px(10, if (enabled) onColor(c) else p.dim), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Icon over label, for the big action rows. */
@Composable
internal fun ActionButton(icon: String, label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    PixelButton(color, modifier.heightIn(min = 72.dp), onClick = onClick) {
        Column(Modifier.padding(horizontal = 2.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // On a coloured key the icon goes bone-white so it doesn't disappear into it.
            PixelIcon(icon, ramp = if (color == LocalPalette.current.surface2) null else "bone")
            Text(label, style = px(10, onColor(color)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** True once [ms] have passed: keeps "nothing here" from flashing while lists are still loading. */
@Composable
internal fun rememberLate(ms: Long = 700): Boolean {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(ms); late = true }
    return late
}

/** Runs [block] every time the screen comes back to the front. */
@Composable
internal fun OnResume(block: () -> Unit) {
    val now by rememberUpdatedState(block)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) now() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
}

internal class Access(val granted: Boolean, val ask: () -> Unit)

/** Whether a permission is granted, kept up to date. Asking falls back to the app's info page when Android won't ask again. */
@Composable
internal fun rememberAccess(permission: String, onGranted: () -> Unit): Access {
    val context = LocalContext.current
    fun check() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(check()) }
    OnResume { granted = check() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (ok) onGranted()
        else safeStart(context, Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
    return Access(granted) { launcher.launch(permission) }
}

/* ---------------------------------------------------------------------------------------------
 * The list model, built once off the main thread
 * ------------------------------------------------------------------------------------------- */

private class RecentsIndex(
    val calls: List<CallEntry>, val scores: Map<String, Int>, val people: Map<String, Contact>, val memos: Map<Long, CallMemo>, val spam: Set<String>,
) {
    fun score(e: CallEntry) = scores[e.number] ?: 0
    fun enemy(e: CallEntry) = Phone.key(e.number) in spam || score(e) >= 70
    fun name(e: CallEntry) = e.name?.takeIf { it.isNotBlank() } ?: people[Phone.key(e.number)]?.name
}

private fun buildIndex(calls: List<CallEntry>, contacts: List<Contact>, memos: List<CallMemo>, spam: Set<String>): RecentsIndex {
    val people = HashMap<String, Contact>()
    for (c in contacts) for (n in c.numbers) Phone.key(n).let { if (it.isNotEmpty()) people.putIfAbsent(it, c) }
    val scores = BitAi.spamScores(calls, contacts)
    val memosByKey = memos.groupBy { Phone.key(it.number) }
    val matched = HashMap<Long, CallMemo>()
    for (e in calls) memosByKey[Phone.key(e.number)]?.filter { abs(it.start - e.date) < 60_000 }?.maxByOrNull { it.start }?.let { matched[e.id] = it }
    return RecentsIndex(calls, scores, people, matched, spam)
}

private sealed interface RecentItem {
    data class Day(val label: String, val start: Long) : RecentItem
    data class Calls(val entries: List<CallEntry>) : RecentItem
}

private fun dayStart(ms: Long): Long = Calendar.getInstance().run {
    timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); timeInMillis
}

private fun dayLabel(start: Long, today: Long): String {
    val days = ((today - start) / 86_400_000.0).roundToInt() // rounding absorbs daylight-saving days
    return when {
        days <= 0 -> "TODAY"
        days == 1 -> "YESTERDAY"
        days < 7 -> java.text.SimpleDateFormat("EEEE", Locale.getDefault()).format(start).uppercase()
        else -> java.text.SimpleDateFormat(if (days < 300) "MMM d" else "MMM d, yyyy", Locale.getDefault()).format(start).uppercase()
    }
}

private fun buildItems(index: RecentsIndex, filter: RecentFilter, search: String, asked: RecentJobs.Ask?): List<RecentItem> {
    val q = asked?.query
    val text = search.trim().lowercase()
    val digits = text.filter { it.isDigit() }.takeIf { d -> d.length >= 2 && text.none { it.isLetter() } }
    val words = (asked?.question ?: "").lowercase().split(' ').filter { it.length > 2 }
    fun memoText(e: CallEntry) = index.memos[e.id]?.let { (it.notes + " " + it.transcript).lowercase() }
    val base = when {
        // Nothing the parser understood: look through call notes and transcripts instead.
        q != null && q.name == null && q.types.isEmpty() && q.sinceDays == null && q.untilDays == null ->
            index.calls.filter { e -> memoText(e)?.let { t -> words.isNotEmpty() && words.all { it in t } } ?: false }
        q != null -> BitAi.apply(q, index.calls.map { if (it.name == null) it.copy(name = index.name(it)) else it })
        text.isNotEmpty() -> index.calls.filter { e ->
            index.name(e)?.lowercase()?.contains(text) == true || (digits != null && digits in e.number.filter { it.isDigit() }) || memoText(e)?.contains(text) == true
        }
        else -> index.calls
    }
    val shown = when (filter) {
        RecentFilter.ALL -> base
        RecentFilter.MISSED -> base.filter { it.missed }
        RecentFilter.ENEMIES -> base.filter(index::enemy)
    }
    val today = dayStart(System.currentTimeMillis())
    return buildList {
        for ((day, entries) in shown.groupBy { dayStart(it.date) }) {
            add(RecentItem.Day(dayLabel(day, today), day))
            groupRepeats(entries).forEach { add(RecentItem.Calls(it)) }
        }
    }
}

/** Consecutive calls with the same number become one group (newest first). */
fun groupRepeats(calls: List<CallEntry>): List<List<CallEntry>> {
    val out = mutableListOf<MutableList<CallEntry>>()
    for (e in calls) {
        val last = out.lastOrNull()
        if (last != null && Phone.key(last.first().number) == Phone.key(e.number) && Phone.key(e.number).isNotEmpty()) last += e
        else out += mutableListOf(e)
    }
    return out
}

/* ---------------------------------------------------------------------------------------------
 * The screen
 * ------------------------------------------------------------------------------------------- */

@Composable
fun RecentsScreen(calls: List<CallEntry>, contacts: List<Contact>, onChanged: () -> Unit, onOpen: (Long) -> Unit) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    var filter by rememberSaveable { mutableStateOf(RecentFilter.ALL) }
    // Coming back to an answered question brings the question back too.
    var searching by rememberSaveable { mutableStateOf(RecentJobs.ask.value != null) }
    var search by rememberSaveable { mutableStateOf(RecentJobs.ask.value?.question.orEmpty()) }
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    var more by rememberSaveable { mutableStateOf(false) }
    var addNumber by rememberSaveable { mutableStateOf<String?>(null) }
    var noteFor by rememberSaveable { mutableStateOf<Long?>(null) }
    var menu by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val memos by NotesStore.memos.collectAsState()
    val asked by RecentJobs.ask.collectAsState()
    val access = rememberAccess(Manifest.permission.READ_CALL_LOG, onChanged)
    val late = rememberLate()

    var index by remember { mutableStateOf<RecentsIndex?>(null) }
    var rows by remember { mutableStateOf<List<RecentItem>?>(null) }
    var today by remember { mutableIntStateOf(0) }
    OnResume { today = Calendar.getInstance().get(Calendar.DAY_OF_YEAR) } // "TODAY" moves on at midnight
    LaunchedEffect(calls, contacts, memos, s.spamNumbers) {
        index = withContext(Dispatchers.Default) { buildIndex(calls, contacts, memos, s.spamNumbers) }
    }
    LaunchedEffect(index, filter, search, asked, today) {
        val ix = index ?: return@LaunchedEffect
        rows = withContext(Dispatchers.Default) { buildItems(ix, filter, search, asked) }
    }
    // "Call Mom" typed into the box: dial when it can only mean one person, otherwise just show them.
    LaunchedEffect(asked) {
        val q = asked?.query ?: return@LaunchedEffect
        if (!q.call || q.name == null) return@LaunchedEffect
        val hits = contacts.filter { it.name.equals(q.name, true) }.ifEmpty { contacts.filter { it.name.contains(q.name, true) } }
        val one = hits.singleOrNull() ?: return@LaunchedEffect
        RecentJobs.clearAsk(); search = ""; searching = false
        Phone.call(context, one.primary)
    }
    fun ask() { if (search.isBlank()) RecentJobs.clearAsk() else RecentJobs.ask(context, search.trim(), contacts) }
    fun closeSearch() { searching = false; search = ""; RecentJobs.clearAsk() }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecentFilter.entries.forEach { f -> BigChip(f.label, f == filter) { filter = f } }
            }
            PixelIconButton(if (searching) "close" else "search", if (searching) "Close search" else "Search calls") { if (searching) closeSearch() else searching = true }
            PixelIconButton("more", "More options") { menu = true }
        }
        if (searching) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelTextField(
                    search, { search = it; if (asked != null) RecentJobs.clearAsk() }, Modifier.weight(1f), placeholder = "Name, or \"who called last week?\"",
                    icon = "search", onClear = { search = ""; RecentJobs.clearAsk() },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { ask() }),
                )
                BigChip("ASK", asked != null, color = if (search.isBlank()) p.surface2 else p.accent) { ask() }
            }
            AskStatus(asked, rows?.sumOf { (it as? RecentItem.Calls)?.entries?.size ?: 0 } ?: 0)
        }
        val list = rows
        val ix = index
        when {
            !access.granted -> Scrolls {
                EmptyState("BITCALL CAN'T SEE YOUR CALLS", "Allow access to your call log and they'll show up here.", anim = "panic", action = "ALLOW ACCESS", onAction = access.ask)
            }
            calls.isEmpty() -> if (late) Scrolls {
                EmptyState("NO CALLS YET", "Calls you make and get will land here.", action = "CHECK AGAIN", onAction = onChanged)
            }
            list == null || ix == null -> {}
            list.isEmpty() -> Scrolls {
                when {
                    asked?.busy == true -> {}
                    asked != null || search.isNotBlank() -> EmptyState("NOTHING FOUND", if (asked == null) "Asking a question? Tap ASK." else "Try a name, part of a number, or a word from your notes.", anim = "idle", action = "CLEAR SEARCH") { search = ""; RecentJobs.clearAsk() }
                    filter == RecentFilter.MISSED -> EmptyState("NO MISSED CALLS", "Nice. You're all caught up.", anim = "wave")
                    filter == RecentFilter.ENEMIES -> EmptyState("NO SPAM HERE", "Calls that look like spam show up in this list.", anim = "wave")
                    else -> EmptyState("NO CALLS YET", "Calls you make and get will land here.")
                }
            }
            else -> CoinRefresh(onRefresh = onChanged) {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(
                        list,
                        key = { if (it is RecentItem.Calls) it.entries.first().id else "d" + (it as RecentItem.Day).start },
                        contentType = { it is RecentItem.Calls },
                    ) { item ->
                        when (item) {
                            is RecentItem.Day -> Text(item.label, style = px(10, p.accent), modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp))
                            is RecentItem.Calls -> {
                                val e = item.entries.first()
                                val open = expanded == e.id
                                val person = ix.people[Phone.key(e.number)]
                                val notes = remember(ix, item) { item.entries.mapNotNull { ix.memos[it.id] }.distinctBy { it.id } }
                                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    SwipeRow(e.number) {
                                        RecentRow(e, ix.name(e), person?.photoUri, notes, ix.enemy(e), ix.score(e), open, item.entries.size) {
                                            expanded = if (open) null else e.id
                                            more = false
                                        }
                                    }
                                    if (open) RecentDetails(
                                        item.entries, ix.name(e), ix.memos[e.id], notes, person?.id, Phone.key(e.number) in ix.spam, more, { more = !more },
                                        onOpen, onAdd = { addNumber = e.number }, onNote = { noteFor = e.id }, onChanged = onChanged,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    addNumber?.let { n -> AddContactDialog(n, onDismiss = { addNumber = null }, onSaved = { addNumber = null; onChanged() }) }
    noteFor?.let { id -> calls.firstOrNull { it.id == id }?.let { e -> NoteDialog(e, index?.name(e)) { noteFor = null } } }
    if (menu) PixelDialog("RECENTS", { menu = false }, icon = "recents", confirm = null, cancel = "CLOSE") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BigChip("🔄 REFRESH", modifier = Modifier.fillMaxWidth()) { menu = false; onChanged() }
            BigChip("🗑 CLEAR ALL HISTORY", modifier = Modifier.fillMaxWidth(), enabled = calls.isNotEmpty()) { menu = false; confirmClear = true }
        }
    }
    if (confirmClear) PixelDialog(
        "Clear all history?", { confirmClear = false }, icon = "trash", confirm = "CLEAR", danger = true,
        onConfirm = {
            confirmClear = false
            val app = context.applicationContext
            RecentJobs.io(context, onChanged) {
                val n = app.contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null)
                if (n > 0) "Cleared $n calls." else "Nothing was cleared."
            }
        },
    ) { Text("Every call in Recents is removed from this phone. Your notes and recordings stay.", style = px(10, p.text)) }
}

/** Centres an empty state and lets it scroll when the screen is short. */
@Composable
internal fun Scrolls(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Column(Modifier.verticalScroll(rememberScrollState())) { content() } }
}

@Composable
private fun AskStatus(asked: RecentJobs.Ask?, count: Int) {
    val p = LocalPalette.current
    val a = asked ?: return
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PixelIcon(if (a.busy) "hourglass" else if (a.error != null) "warning" else "check")
        Text(
            when { a.busy -> "Bit is thinking..."; a.error != null -> a.error; count == 1 -> "1 call found"; else -> "$count calls found" },
            style = px(9, if (a.error != null) p.bad else p.text), modifier = Modifier.weight(1f),
        )
        PixelIconButton("close", if (a.busy) "Stop" else "Clear answer") { RecentJobs.clearAsk() }
    }
}

/**
 * Swipe right to call, left to text. It fires once, when you let go past 40% of the width; let go
 * earlier and the row just snaps back.
 */
@Composable
private fun SwipeRow(number: String, content: @Composable () -> Unit) {
    if (number.isBlank()) { content(); return }
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var width by remember { mutableIntStateOf(1) }
    val x = remember { mutableFloatStateOf(0f) }
    val side by remember { derivedStateOf { if (x.floatValue > 1f) 1 else if (x.floatValue < -1f) -1 else 0 } }
    val armed by remember { derivedStateOf { abs(x.floatValue) >= width * 0.4f } }
    val drag = rememberDraggableState { d ->
        val was = armed
        x.floatValue = (x.floatValue + d).coerceIn(-width * 0.6f, width * 0.6f)
        if (armed != was) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    Box(
        Modifier.fillMaxWidth().onSizeChanged { width = it.width.coerceAtLeast(1) }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Call") { Phone.call(context, number); true },
                    CustomAccessibilityAction("Text") { textNumber(context, number) },
                )
            }
            .draggable(drag, Orientation.Horizontal, onDragStopped = {
                val go = if (armed) side else 0
                if (go != 0) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                scope.launch { animate(x.floatValue, 0f, animationSpec = tween(140, easing = LinearEasing)) { v, _ -> x.floatValue = v } }
                if (go == 1) Phone.call(context, number) else if (go == -1) textNumber(context, number)
            }),
    ) {
        if (side != 0) {
            val c = (if (side == 1) p.good else p.accent).let { if (armed) it else darken(it, 0.55f) }
            Row(
                Modifier.matchParentSize().drawBehind { pixelBlock(c, 0f, 0f, size.width, size.height, ap().toFloat()) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, if (side == 1) Alignment.Start else Alignment.End),
            ) {
                PixelIcon(if (side == 1) "phone" else "chat", ramp = "bone")
                Text(if (side == 1) "CALL" else "TEXT", style = px(12, onColor(c)))
            }
        }
        // Moves in whole art pixels, like everything else.
        Box(Modifier.absoluteOffset { val a = 2.dp.roundToPx().coerceAtLeast(1); IntOffset((x.floatValue / a).roundToInt() * a, 0) }.then(if (side != 0) Modifier.background(p.bg) else Modifier)) { content() }
    }
}

/** "3:42 PM · 4:12" */
internal fun callWhen(context: Context, e: CallEntry): String =
    DateUtils.formatDateTime(context, e.date, DateUtils.FORMAT_SHOW_TIME) + if (e.durationSec > 0) " · " + DateUtils.formatElapsedTime(e.durationSec) else ""

/** Sprite and word for a call's direction. */
internal fun callKind(type: Int): Pair<String, String> = when (type) {
    CallLog.Calls.OUTGOING_TYPE -> "call_out" to "Outgoing"
    CallLog.Calls.MISSED_TYPE -> "call_missed" to "Missed"
    CallLog.Calls.REJECTED_TYPE -> "call_missed" to "Declined"
    CallLog.Calls.BLOCKED_TYPE -> "block" to "Blocked"
    CallLog.Calls.VOICEMAIL_TYPE -> "voicemail" to "Voicemail"
    else -> "call_in" to "Incoming"
}

@Composable
private fun RecentRow(e: CallEntry, name: String?, photo: String?, memos: List<CallMemo>, enemy: Boolean, score: Int, open: Boolean, count: Int, onClick: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val title = remember(e, name) { name ?: if (e.number.isBlank()) "Private number" else Phone.pretty(e.number) }
    val sub = remember(e) { callWhen(context, e) }
    val (icon, kind) = callKind(e.type)
    Row(
        Modifier.fillMaxWidth().then(if (open) Modifier.drawBehind { drawRect(p.surface2) } else Modifier).clickable(onClick = onClick).heightIn(min = 72.dp).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PixelAvatar(name ?: e.number, photo, 60.dp, enemy)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = px(13, if (e.missed) lighten(p.bad, if (p.dark) 0.35f else 0f) else p.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (count > 1) Text(" x$count", style = px(11, p.dim))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PixelIcon(icon, size = 16.dp, label = kind)
                Text(sub, style = px(10, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (memos.any { it.notes.isNotBlank() || it.transcript.isNotBlank() }) PixelIcon("note", size = 16.dp, label = "Has a note")
                if (memos.any { it.recordingUri != null }) PixelIcon("record", size = 16.dp, label = "Has a recording")
            }
            if (enemy) Row(verticalAlignment = Alignment.CenterVertically) {
                EnemyBadge()
                if (score >= 70) Text("  SCORE $score", style = px(8, p.dim))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentDetails(
    entries: List<CallEntry>, name: String?, memo: CallMemo?, memos: List<CallMemo>, contactId: Long?, flagged: Boolean, more: Boolean, onMore: () -> Unit,
    onOpen: (Long) -> Unit, onAdd: () -> Unit, onNote: () -> Unit, onChanged: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val e = entries.first()
    val who = name ?: Phone.pretty(e.number)
    val known = e.number.isNotBlank()
    var confirmBlock by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().drawBehind { drawRect(p.surface) }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (name != null && known) Text(Phone.pretty(e.number), style = px(10, p.dim), modifier = Modifier.padding(start = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (known) {
                ActionButton("phone", "CALL", p.good, Modifier.weight(1f)) { Phone.call(context, e.number) }
                ActionButton("chat", "TEXT", p.surface2, Modifier.weight(1f)) { textNumber(context, e.number) }
            }
            ActionButton("note", if (memo?.notes.isNullOrBlank()) "+ NOTE" else "NOTE", p.surface2, Modifier.weight(1f), onNote)
            ActionButton("more", if (more) "LESS" else "MORE", p.surface2, Modifier.weight(1f), onMore)
        }
        if (more) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (contactId != null) BigChip("👤 DETAILS") { onOpen(contactId) } else if (known) BigChip("➕ CONTACT", onClick = onAdd)
            if (known) {
                BigChip("⏰ REMIND ME IN 1 HOUR") {
                    app.bitcall.telecom.ReminderReceiver.schedule(context, e.number, who, 60)
                    GameStore.event("remind:${Phone.key(e.number)}")
                    toast(context, "I'll remind you to call back in an hour.")
                }
                // Reverse lookup: search the web for who owns this number.
                if (contactId == null) BigChip("🔎 LOOK UP") {
                    safeStart(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode("\"" + Phone.pretty(e.number) + "\" phone"))))
                }
                BigChip(if (flagged) "✓ NOT SPAM" else "👾 SPAM") { toggleSpam(e.number); toast(context, if (flagged) "Taken off your spam list." else "Marked as spam.") }
                BigChip("⊘ BLOCK") { confirmBlock = true }
            }
            BigChip(if (entries.size > 1) "🗑 DELETE ${entries.size} CALLS" else "🗑 DELETE") {
                val app = context.applicationContext
                RecentJobs.io(context, onChanged) {
                    val n = entries.sumOf { app.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID}=?", arrayOf(it.id.toString())) }
                    if (n > 0) "Deleted." else "Couldn't delete that call."
                }
            }
        }
        // Repeated calls share a row, so show what was kept from each of them, newest first.
        memos.forEach { m -> androidx.compose.runtime.key(m.id) { MemoPanel(m, who) } }
    }
    if (confirmBlock) PixelDialog("Block $who?", { confirmBlock = false }, icon = "block", confirm = "BLOCK", danger = true, onConfirm = { confirmBlock = false; blockNumbers(context, listOf(e.number), onChanged) }) {
        Text("They can't call or text you any more. You can undo this in Settings.", style = px(10, p.text))
    }
}

/** Notes, recording and transcript of one call, with the AI helpers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemoPanel(memo: CallMemo, who: String) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val jobs by RecentJobs.states.collectAsState()
    val job = jobs[memo.id]
    val app = context.applicationContext
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (memo.notes.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PixelIcon("note")
            Text(memo.notes, style = px(10, p.text), modifier = Modifier.weight(1f).padding(top = 4.dp))
        }
        memo.recordingUri?.let { RecordingPlayer(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val free = job?.busy == null
            if (memo.recordingUri != null && memo.transcript.isBlank() && LocalBitSettings.current.aiMode != "OFF") BigChip("🧠 TRANSCRIBE", enabled = free) {
                RecentJobs.run(memo.id, "Listening to the recording...") {
                    val text = BitAi.transcribe(app, Uri.parse(memo.recordingUri))
                    if (text != null) { withContext(Dispatchers.IO) { NotesStore.upsert(fresh(memo).copy(transcript = text)) }; null }
                    else "Couldn't transcribe it. Check that the speech model is downloaded in Settings, On-device AI."
                }
            }
            if (memo.notes.isNotBlank() || memo.transcript.isNotBlank()) {
                BigChip(if (memo.notes.isBlank()) "✨ MAKE NOTES" else "✨ TIDY", enabled = free) {
                    RecentJobs.run(memo.id, "Tidying up...") {
                        val now = fresh(memo)
                        val source = now.notes.ifBlank { now.transcript }
                        val tidy = BitAi.tidyNote(app, source)
                        when {
                            tidy.isBlank() -> "Nothing to tidy."
                            // Edited while Bit was working: your version wins.
                            fresh(memo).notes != now.notes -> "The note changed, so I left it alone."
                            else -> { withContext(Dispatchers.IO) { NotesStore.upsert(fresh(memo).copy(notes = tidy)) }; null }
                        }
                    }
                }
                BigChip("📅 EVENT") {
                    val text = memo.notes.ifBlank { memo.transcript }
                    val title = text.lines().firstOrNull { it.isNotBlank() }.orEmpty().removePrefix("• ").take(60)
                    safeStart(
                        context,
                        Intent(Intent.ACTION_INSERT, android.provider.CalendarContract.Events.CONTENT_URI)
                            .putExtra(android.provider.CalendarContract.Events.TITLE, title)
                            .putExtra(android.provider.CalendarContract.Events.DESCRIPTION, "From call with $who:\n$text"),
                    )
                }
            }
        }
        JobLine(job)
        if (memo.transcript.isNotBlank()) {
            Text("TRANSCRIPT", style = px(9, p.accent))
            LongText(memo.id, memo.transcript, 6, p.dim)
        }
    }
}

/** Text cut to [lines] with SHOW ALL, but only when something is actually hidden. */
@Composable
internal fun LongText(id: String, text: String, lines: Int, color: Color) {
    var full by rememberSaveable(id) { mutableStateOf(false) }
    var cut by remember(id, text) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = px(10, color), maxLines = if (full) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis, onTextLayout = { if (!full) cut = it.hasVisualOverflow })
        if (cut || full) BigChip(if (full) "SHOW LESS" else "SHOW ALL") { full = !full }
    }
}

/** Progress or failure of a background job, in words. */
@Composable
internal fun JobLine(job: RecentJobs.State?) {
    val p = LocalPalette.current
    val text = job?.busy ?: job?.error ?: return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PixelIcon(if (job?.busy != null) "hourglass" else "warning")
        Text(text, style = px(9, if (job?.busy != null) p.accent else p.text), modifier = Modifier.weight(1f))
    }
}

/** Write or change the note on any call, whether or not it already has one. */
@Composable
private fun NoteDialog(e: CallEntry, name: String?, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val memo = remember(e.id) { memoFor(e) }
    var text by rememberSaveable(e.id) { mutableStateOf(memo.notes) }
    PixelDialog(
        "Call note", onDismiss, icon = "note", confirm = "SAVE",
        // NotesStore ignores a memo with nothing in it, so an empty note can only be saved over other content.
        confirmEnabled = text.isNotBlank() || memo.transcript.isNotBlank() || memo.recordingUri != null,
        onConfirm = {
            RecentJobs.io(context) { NotesStore.upsert(fresh(memo).copy(notes = text.trim(), name = memo.name ?: name)); "Note saved." }
            onDismiss()
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name ?: Phone.pretty(e.number), style = px(11, p.text), textAlign = TextAlign.Start)
            PixelTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = "What was it about?", singleLine = false, minLines = 4)
        }
    }
}

fun toggleSpam(number: String) {
    val k = Phone.key(number)
    if (k.isEmpty()) return
    Settings.update { s -> s.copy(spamNumbers = if (k in s.spamNumbers) s.spamNumbers - k else s.spamNumbers + k) }
}

/* ---------------------------------------------------------------------------------------------
 * Player for recordings and voicemail
 * ------------------------------------------------------------------------------------------- */

/** Plays one clip. Loading happens off the main thread and a clip that can't play says so. */
private class ClipPlayer(context: Context) {
    enum class State { IDLE, LOADING, PLAYING, FAILED }
    var state by mutableStateOf(State.IDLE)
        private set
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private var mp: MediaPlayer? = null
    private var turn = 0
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop() }.build()

    suspend fun play(uri: Uri, onStarted: () -> Unit) {
        playing?.stop()
        playing = this
        val mine = ++turn
        val m = MediaPlayer()
        mp = m
        state = State.LOADING
        fun fail() { if (mine == turn) { stop(); state = State.FAILED } }
        m.setAudioAttributes(attrs)
        m.setOnPreparedListener {
            if (mine != turn) return@setOnPreparedListener
            audio?.requestAudioFocus(focus)
            it.start(); state = State.PLAYING; onStarted()
        }
        m.setOnCompletionListener { if (mine == turn) stop() }
        m.setOnErrorListener { _, _, _ -> fail(); true }
        try {
            withContext(Dispatchers.IO) { m.setDataSource(app, uri) }
            if (mine == turn) m.prepareAsync()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { fail() }
    }

    fun stop() {
        turn++
        mp?.release()
        mp = null
        audio?.abandonAudioFocusRequest(focus)
        state = State.IDLE
        if (playing === this) playing = null
    }

    companion object { private var playing: ClipPlayer? = null }
}

/** [onStarted] runs each time playback really begins; [big] fills the width with a large button. */
@Composable
fun RecordingPlayer(uri: String, label: String = "PLAY RECORDING", modifier: Modifier = Modifier, big: Boolean = false, onStarted: () -> Unit = {}) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember(uri) { ClipPlayer(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) player.stop() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); player.stop() }
    }
    val on = player.state == ClipPlayer.State.PLAYING || player.state == ClipPlayer.State.LOADING
    val c = if (on) p.accent else if (big) p.good else p.surface2
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PixelButton(c, Modifier.then(if (big) Modifier.fillMaxWidth() else Modifier).heightIn(min = if (big) 64.dp else 48.dp), onClick = { if (on) player.stop() else scope.launch { player.play(Uri.parse(uri), onStarted) } }) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelIcon(when (player.state) { ClipPlayer.State.LOADING -> "hourglass"; ClipPlayer.State.PLAYING -> "stop"; else -> "play" }, ramp = if (big || on) "bone" else null)
                Text(when (player.state) { ClipPlayer.State.LOADING -> "LOADING"; ClipPlayer.State.PLAYING -> "STOP"; else -> splitIcon(label).second }, style = px(if (big) 12 else 10, onColor(c)), maxLines = 1)
            }
        }
        if (player.state == ClipPlayer.State.FAILED) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PixelIcon("warning")
            Text("Can't play this. The file may have been moved or deleted.", style = px(9, p.text))
        }
    }
}
