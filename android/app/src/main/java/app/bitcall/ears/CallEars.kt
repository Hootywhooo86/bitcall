package app.bitcall.ears

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import app.bitcall.data.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.DataInputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** The ways to get at the call's sound, best first. What works differs per phone; the ear test finds out. */
enum class EarMode {
    /** Your side and theirs, each straight from the phone line. */
    SPLIT,
    /** Theirs from the line, yours from the microphone. */
    MIC,
    /** One stream with both of you in it. */
    MIXED,
}

/**
 * Hears both sides of a call without the speaker, through Shizuku. One helper serves everybody who
 * listens (transcript, recording, Hold for Me, the test) and is shut down when the last one stops.
 */
object CallEars {
    enum class State { TOO_OLD, NOT_INSTALLED, NOT_RUNNING, NOT_ALLOWED, READY }

    const val SHIZUKU = "moe.shizuku.privileged.api"

    interface Listener {
        /** 100 ms of sound, on a background thread. The arrays are reused: copy what you keep. */
        fun onSound(you: ShortArray, them: ShortArray)
        /** The helper went away by itself (Shizuku stopped, for example). */
        fun onLost() {}
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val gate = Mutex()
    private var stream: Stream? = null

    private class Stream(val mode: EarMode, val args: Shizuku.UserServiceArgs, val conn: ServiceConnection, val ears: IEars, val pipe: ParcelFileDescriptor) {
        @Volatile var closing = false
    }

    fun state(context: Context): State = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> State.TOO_OLD
        !runCatching { Shizuku.pingBinder() }.getOrDefault(false) ->
            if (runCatching { context.packageManager.getPackageInfo(SHIZUKU, 0) }.isSuccess) State.NOT_RUNNING else State.NOT_INSTALLED
        runCatching { Shizuku.checkSelfPermission() }.getOrNull() != PackageManager.PERMISSION_GRANTED -> State.NOT_ALLOWED
        else -> State.READY
    }

    /** The way that passed the ear test on this phone. */
    val tested: EarMode? get() = EarMode.entries.firstOrNull { it.name == Settings.now.earsMode }

    /** True when calls can be heard without the speaker right now. */
    fun usable(context: Context) = tested != null && state(context) == State.READY

    fun askPermission() { runCatching { Shizuku.requestPermission(77) } }

    /** Starts sending sound to [listener]. Null when it's running, else what went wrong. */
    suspend fun listen(context: Context, listener: Listener, mode: EarMode? = tested): String? =
        // Never abandoned halfway: that would leave the helper running with nobody listening.
        withContext(NonCancellable) { gate.withLock { join(context, listener, mode) } }

    private suspend fun join(context: Context, listener: Listener, mode: EarMode?): String? {
        val m = mode ?: return "not tested yet"
        if (stream?.mode != m) {
            // Only the test asks for another way, and it only runs when nothing else listens.
            if (stream != null && listeners.isNotEmpty()) return "already listening another way"
            close()
            stream = try { open(context.applicationContext, m) } catch (e: EarsProblem) { return e.message }
        }
        listeners += listener
        return null
    }

    suspend fun unlisten(listener: Listener) = withContext(NonCancellable) {
        gate.withLock {
            listeners -= listener
            if (listeners.isEmpty()) close()
        }
    }

    private class EarsProblem(message: String) : Exception(message)

    private suspend fun open(context: Context, mode: EarMode): Stream = withContext(Dispatchers.IO) {
        if (state(context) != State.READY) throw EarsProblem("Shizuku isn't running")
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt() }.getOrDefault(1)
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, EarsService::class.java.name))
            .daemon(false).processNameSuffix("ears").tag("ears").version(version)
        val bound = CompletableDeferred<IBinder>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) { binder?.let { bound.complete(it) } }
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        fun drop() { runCatching { Shizuku.unbindUserService(args, conn, true) } }
        try {
            Shizuku.bindUserService(args, conn)
            val binder = withTimeoutOrNull(10_000) { bound.await() } ?: throw EarsProblem("the helper didn't start")
            val ears = IEars.Stub.asInterface(binder)
            val (read, write) = ParcelFileDescriptor.createPipe()
            val problem = try { ears.start(mode.ordinal, write) } catch (e: Exception) { read.close(); throw e } finally { write.close() }
            if (problem.isNotEmpty()) { read.close(); throw EarsProblem(problem) }
            Stream(mode, args, conn, ears, read).also { s -> thread(name = "ears-in") { pump(s) } }
        } catch (e: EarsProblem) { drop(); throw e }
        catch (e: kotlinx.coroutines.CancellationException) { drop(); throw e }
        catch (e: Exception) { drop(); throw EarsProblem("${e.javaClass.simpleName} ${e.message.orEmpty()}".take(160)) }
    }

    private fun pump(s: Stream) {
        val bytes = ByteArray(EarFormat.CHUNK_BYTES)
        val you = ShortArray(EarFormat.CHUNK)
        val them = ShortArray(EarFormat.CHUNK)
        runCatching {
            DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(s.pipe)).use { input ->
                while (!s.closing) {
                    input.readFully(bytes)
                    EarFormat.unpack(bytes, you, them)
                    listeners.forEach { l -> runCatching { l.onSound(you, them) } }
                }
            }
        }
        if (!s.closing) listeners.forEach { l -> runCatching { l.onLost() } }
    }

    private suspend fun close() {
        val s = stream ?: return
        stream = null
        s.closing = true
        withContext(Dispatchers.IO) {
            runCatching { s.ears.stop() }
            runCatching { Shizuku.unbindUserService(s.args, s.conn, true) }
        }
    }
}
