package app.bitcall.game

import android.content.Context
import android.telephony.TelephonyManager
import app.bitcall.data.CallEntry
import app.bitcall.data.Contact
import app.bitcall.data.NotesStore
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import app.bitcall.data.VoicemailRepo
import app.bitcall.telecom.CallManager
import app.bitcall.ui.Outfits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.ZoneId

/**
 * game.json, written the AtomicFile way (new file, sync, rename) so a crash leaves the old save
 * whole. Plain java.io, so it can be unit tested. A file that can't be read is set aside as
 * game.corrupt.json, never overwritten.
 */
class SaveFile(private val dir: File) {
    private val file = File(dir, "game.json")

    fun load(): GameSave {
        if (!file.exists()) return GameSave()
        return runCatching { GameCodec.decode(file.readText()) }.getOrElse {
            val aside = File(dir, "game.corrupt.json").let { f -> if (f.exists()) File(dir, "game.corrupt.${System.currentTimeMillis()}.json") else f }
            file.renameTo(aside)
            GameSave()
        }
    }

    fun write(s: GameSave): Boolean = runCatching {
        val tmp = File(dir, "game.json.new")
        FileOutputStream(tmp).use { it.write(GameCodec.encode(s).toByteArray()); it.fd.sync() }
        tmp.renameTo(file)
    }.getOrDefault(false)
}

/** The one owner of the save. Every change runs one at a time, off the main thread, in the order asked. */
object GameStore {
    private val _state = MutableStateFlow(GameSave())
    val state: StateFlow<GameSave> = _state

    /** False until the save has been read; the Room shows nothing countable before that. */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    /** Plays "coin", "quest", "levelUp", "buy" or "pat". Set by the app; silent until then. */
    @Volatile var sfx: (String) -> Unit = {}

    /** Called (off the main thread) when Bit moves to a place or a tune is bought, so Settings can follow. */
    @Volatile var onUnlock: (ShopItem) -> Unit = {}

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val mutex = Mutex()
    private var file: SaveFile? = null
    private var ignored: Set<String> = emptySet()
    @Volatile private var last: GameInput? = null
    private val early = LinkedHashSet<String>() // events from before the first sync of the day

    fun init(context: Context) {
        val app = context.applicationContext
        scope.launch {
            mutex.withLock {
                if (_ready.value) return@withLock
                runCatching { Outfits.init(app) }
                file = SaveFile(app.filesDir)
                _state.value = file!!.load()
                @Suppress("MissingPermission") // refused = we just don't know the voicemail number
                ignored = runCatching { setOf(Phone.key(app.getSystemService(TelephonyManager::class.java).voiceMailNumber)) }
                    .getOrDefault(emptySet()).filterTo(HashSet()) { it.isNotEmpty() }
                _ready.value = true
            }
        }
    }

    /** How far back [sync]'s calls must reach: pass it to CallLogRepo.since. 0 means the whole log. */
    val syncSince: Long get() = _state.value.let { if (it.importedAt == 0L || it.counters.conversations == 0) 0L else it.watermark }

    /**
     * Counts whatever is new. [calls] = null means the log couldn't be read (or there's no
     * permission): nothing happens. An empty list means there really are no calls. Skipped
     * during a call; just sync again on the next resume.
     */
    suspend fun sync(context: Context, calls: List<CallEntry>?, contacts: List<Contact>) {
        if (calls == null || CallManager.calls.value.isNotEmpty()) return
        val app = context.applicationContext
        val unheard = VoicemailRepo.all(app).any { !it.read }
        withContext(io) {
            mutex.withLock {
                if (!_ready.value) return@withLock
                val input = GameInput(
                    now = System.currentTimeMillis(), zone = ZoneId.systemDefault(), calls = calls, contacts = contacts,
                    memos = NotesStore.memos.value, settings = Settings.now, unheardVoicemail = unheard, events = early.toSet(),
                    recentsSeen = app.getSharedPreferences("seen", Context.MODE_PRIVATE).getLong("recents", 0),
                    legacyLevel = app.getSharedPreferences("xp", Context.MODE_PRIVATE).getInt("level", 0), ignored = ignored,
                )
                early.clear()
                last = input
                commit(reduce(_state.value, input))
            }
        }
    }

    /**
     * Something happened that a quest may be waiting for: "recents_opened", "voicemail_played:<id>",
     * "text:<Phone.key>", "remind:<Phone.key>", "block:<Phone.key>", "ring_check_done", "year_opened".
     * Fine to call from anywhere, any number of times.
     */
    fun event(id: String) = change { s ->
        val i = fresh()
        if (i == null || s.day == null) { early += id; s } else reduce(s, i.copy(events = setOf(id)))
    }

    fun buy(id: String) = change { s ->
        val next = app.bitcall.game.buy(s, id)
        if (next !== s) { sfx("buy"); shopItem(id)?.let(onUnlock) }
        settle(next)
    }

    fun equip(id: String) = change { s ->
        val next = app.bitcall.game.equip(s, id)
        val item = shopItem(id)
        if (next.place != s.place && item != null) onUnlock(item)
        settle(next)
    }

    fun pat() = change { s -> settle(app.bitcall.game.pat(s)) }
    fun reroll(index: Int) = change { s -> fresh()?.let { app.bitcall.game.reroll(s, index, it) } ?: s }
    fun markShown(pendingId: String) = markShown(listOf(pendingId))
    fun markShown(pendingIds: List<String>) = change { s -> pendingIds.fold(s, ::shown) }

    /** "RESET GAME": back to level 1. Calls made before now stay uncounted. */
    fun reset() = change { _ ->
        early.clear()
        shopItem("place_city")?.let(onUnlock)
        settle(freshStart(System.currentTimeMillis()))
    }

    /** What the reducer is going to pay for a call that just ended; null when nothing. Ask before syncing. */
    fun callXp(durationSec: Long, number: String?): Int? {
        if (!_ready.value) return null
        return previewCallXp(_state.value, durationSec, number, System.currentTimeMillis() - durationSec * 1000, ZoneId.systemDefault(), Settings.now.spamNumbers, ignored)
    }

    /** The last sync's view of the phone with the clock and settings of right now. */
    private fun fresh(): GameInput? = last?.copy(now = System.currentTimeMillis(), zone = ZoneId.systemDefault(), settings = Settings.now, memos = NotesStore.memos.value, events = emptySet())
    private fun settle(s: GameSave) = fresh()?.let { reduce(s, it) } ?: s

    private fun change(block: (GameSave) -> GameSave) {
        scope.launch { mutex.withLock { if (_ready.value) commit(runCatching { block(_state.value) }.getOrDefault(_state.value)) } }
    }

    private fun commit(next: GameSave) {
        if (next == _state.value) return
        _state.value = next
        file?.write(next)
    }
}

/** What the reducer will pay for the call that just ended, or null when nothing (short, spam, or already counted today). */
fun callXp(durationSec: Long, number: String?): Int? = GameStore.callXp(durationSec, number)
