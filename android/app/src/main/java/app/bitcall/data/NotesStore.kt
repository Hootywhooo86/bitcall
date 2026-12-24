package app.bitcall.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/** What Bitcall remembers about a call beyond the system call log. */
data class CallMemo(
    val id: String,
    val number: String,
    val name: String?,
    val start: Long,
    val notes: String = "",
    val transcript: String = "",
    val recordingUri: String? = null,
)

/**
 * Notes, transcripts and recording links. [memos] changes at once; the file is read and written by
 * one background worker, in order, so nothing blocks the screen and no write overtakes another.
 */
object NotesStore {
    private lateinit var file: File
    private val _memos = MutableStateFlow<List<CallMemo>>(emptyList())
    val memos: StateFlow<List<CallMemo>> = _memos

    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val lock = Any()
    private var loaded = false
    /** clear() was tapped before the file had been read: what's in the file is unwanted. */
    private var clearedEarly = false

    fun init(context: Context) {
        file = File(context.filesDir, "call_memos.json")
        disk.launch {
            val saved = load()
            synchronized(lock) {
                _memos.value = mergeLoaded(if (clearedEarly) emptyList() else saved, _memos.value)
                loaded = true
            }
        }
    }

    /** Notes made while the file was still loading win over the saved copy of the same call. */
    internal fun mergeLoaded(saved: List<CallMemo>, early: List<CallMemo>): List<CallMemo> {
        val ids = early.map { it.id }.toSet()
        return saved.filterNot { it.id in ids } + early
    }

    fun forNumber(number: String?): List<CallMemo> {
        // Private callers have no number: their notes must never show up for each other.
        val k = Phone.key(number).ifEmpty { return emptyList() }
        return _memos.value.filter { Phone.key(it.number) == k }.sortedByDescending { it.start }
    }

    /** Memo for a call-log row: same number, started within a minute of the log's timestamp. */
    fun match(number: String, date: Long): CallMemo? = matchIn(_memos.value, number, date)

    internal fun matchIn(memos: List<CallMemo>, number: String, date: Long): CallMemo? {
        val k = Phone.key(number)
        return memos.filter { Phone.key(it.number) == k && kotlin.math.abs(it.start - date) < 60_000 }
            .minByOrNull { kotlin.math.abs(it.start - date) }
    }

    fun upsert(memo: CallMemo) {
        if (memo.notes.isBlank() && memo.transcript.isBlank() && memo.recordingUri == null) return
        change { list -> list.filterNot { it.id == memo.id } + memo }
    }

    /** Changes one saved memo without overwriting what someone else just added to it. False if there's no such memo. */
    fun edit(id: String, block: (CallMemo) -> CallMemo): Boolean {
        var found = false
        change { list -> list.map { if (it.id == id) { found = true; block(it) } else it } }
        return found
    }

    fun clear() {
        synchronized(lock) { if (!loaded) clearedEarly = true }
        change { emptyList() }
    }

    private fun change(block: (List<CallMemo>) -> List<CallMemo>) {
        synchronized(lock) {
            val next = block(_memos.value)
            _memos.value = next
        }
        disk.launch { persist() } // queued behind the load, so it never saves a half-read list
    }

    private fun load(): List<CallMemo> = try {
        val a = JSONArray(String(AtomicFile(file).readFully()))
        List(a.length()) { i ->
            a.getJSONObject(i).run {
                CallMemo(
                    getString("id"), getString("number"), optString("name").ifEmpty { null }, getLong("start"),
                    optString("notes"), optString("transcript"), optString("recordingUri").ifEmpty { null },
                )
            }
        }
    } catch (_: FileNotFoundException) {
        emptyList() // no notes yet
    } catch (e: Exception) {
        // Damaged: put it aside instead of saving over it, so the notes can still be rescued.
        Log.w("Bitcall", "notes file is damaged, keeping a copy", e)
        val aside = File(File(file.parentFile, "corrupt").apply { mkdirs() }, "call_memos-${System.currentTimeMillis()}.json")
        if (!file.renameTo(aside)) runCatching { file.copyTo(aside) }
        emptyList()
    }

    private fun persist() {
        val a = JSONArray()
        _memos.value.forEach { m ->
            a.put(JSONObject().apply {
                put("id", m.id); put("number", m.number); put("name", m.name ?: ""); put("start", m.start)
                put("notes", m.notes); put("transcript", m.transcript); put("recordingUri", m.recordingUri ?: "")
            })
        }
        val f = AtomicFile(file)
        runCatching {
            val out = f.startWrite()
            try { out.write(a.toString().toByteArray()); f.finishWrite(out) } catch (e: Exception) { f.failWrite(out); throw e }
        }.onFailure { Log.w("Bitcall", "couldn't save notes", it) }
    }
}
