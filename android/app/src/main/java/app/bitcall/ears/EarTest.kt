package app.bitcall.ears

import android.content.Context
import android.os.Build
import app.bitcall.data.Settings
import app.bitcall.telecom.CallManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What one way of listening heard. In MIXED the two sides can't be told apart, so they take turns. */
data class EarResult(val mode: EarMode, val you: Boolean, val them: Boolean, val problem: String? = null) {
    val both get() = you && them
}

/** The way to use: the first that hears both, else the first that at least hears them. */
fun bestEars(results: List<EarResult>): EarResult? = results.firstOrNull { it.both } ?: results.firstOrNull { it.them }

/** The ear test: during a call, tries each way of listening and measures loudness. Keeps no sound. */
object EarTest {
    data class Progress(
        val running: Boolean = false, val ask: String = "", val step: Int = 0, val youLevel: Int = 0, val themLevel: Int = 0,
        val results: List<EarResult> = emptyList(), val done: Boolean = false,
    )

    val progress = MutableStateFlow(Progress())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        progress.value = Progress(running = true, ask = "Getting ready...")
        job = scope.launch {
            val results = ArrayList<EarResult>()
            for (mode in EarMode.entries) {
                if (CallManager.primary == null) break
                results += tryOut(app, mode)
                progress.value = progress.value.copy(results = results.toList(), youLevel = 0, themLevel = 0)
                if (results.last().both) break
            }
            val best = bestEars(results)
            Settings.update { it.copy(earsMode = best?.mode?.name.orEmpty()) }
            progress.value = Progress(results = results.toList(), done = true)
        }
    }

    /** The call ended: no point in going on. */
    fun stop() { job?.cancel(); if (progress.value.running) progress.value = Progress() }

    private suspend fun tryOut(app: Context, mode: EarMode): EarResult {
        val you = VoiceMeter()
        val them = VoiceMeter()
        var turn = 0 // MIXED only: 1 = they talk, 2 = you talk
        val split = mode != EarMode.MIXED
        val listener = object : CallEars.Listener {
            override fun onSound(y: ShortArray, t: ShortArray) {
                if (split || turn == 2) you.add(y)
                if (split || turn == 1) them.add(t)
                progress.value = progress.value.copy(youLevel = if (split || turn == 2) you.level else 0, themLevel = if (split || turn == 1) them.level else 0)
            }
        }
        val step = mode.ordinal + 1
        progress.value = progress.value.copy(running = true, step = step, ask = "Connecting...")
        CallEars.listen(app, listener, mode)?.let { return EarResult(mode, false, false, it) }
        try {
            if (split) {
                progress.value = progress.value.copy(ask = "Both of you: count to ten out loud.")
                wait(12) { you.heard && them.heard }
            } else {
                turn = 1
                progress.value = progress.value.copy(ask = "Now ONLY THEM: count to five. You stay quiet.")
                wait(9) { them.heard }
                turn = 0
                progress.value = progress.value.copy(ask = "Now ONLY YOU: count to five.")
                delay(1_500) // their last words
                turn = 2
                wait(9) { you.heard }
            }
        } finally {
            withContext(NonCancellable) { CallEars.unlisten(listener) }
        }
        return EarResult(mode, you.heard, them.heard)
    }

    private suspend fun wait(seconds: Int, enough: () -> Boolean) {
        repeat(seconds * 5) { if (enough()) return; delay(200) }
    }

    /** Plain text to send when something doesn't work. No names or numbers in it. */
    fun report(results: List<EarResult>): String = buildString {
        appendLine("Bitcall ear test")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SECURITY_PATCH})")
        results.forEach { r -> appendLine("${r.mode}: you=${r.you} them=${r.them}" + (r.problem?.let { " problem=$it" } ?: "")) }
    }.trim()
}
