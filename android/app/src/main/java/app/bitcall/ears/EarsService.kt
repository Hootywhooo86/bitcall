package app.bitcall.ears

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder.AudioSource
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.Keep
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs outside the app, started by Shizuku with the permissions of Android's own "shell" user. That
 * user may listen to the two sides of a phone call; a normal app, even the phone app, may not.
 * It only passes sound on to Bitcall: nothing is stored or sent anywhere here.
 *
 * Asking for the sound in the shell's name is how scrcpy (Apache 2.0) does it.
 */
@Keep
class EarsService @Keep constructor(private val context: Context) : IEars.Stub() {
    private class Mic(val side: Int, val rec: AudioRecord)
    private class Run { @Volatile var on = true; var thread: Thread? = null }
    private var run: Run? = null

    /** The system checks that the caller's name and user match, and this process is the shell user. */
    @TargetApi(Build.VERSION_CODES.S)
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = SHELL
        override fun getOpPackageName() = SHELL
        override fun getAttributionSource() = AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()
        override fun getApplicationContext(): Context = this
    }

    @Synchronized
    override fun start(mode: Int, sound: ParcelFileDescriptor): String {
        stop()
        val wanted = when (EarMode.entries.getOrNull(mode)) {
            EarMode.SPLIT -> listOf(0 to AudioSource.VOICE_UPLINK, 1 to AudioSource.VOICE_DOWNLINK)
            EarMode.MIC -> listOf(0 to AudioSource.VOICE_RECOGNITION, 1 to AudioSource.VOICE_DOWNLINK)
            EarMode.MIXED -> listOf(1 to AudioSource.VOICE_CALL)
            null -> { sound.close(); return "unknown mode $mode" }
        }
        val mics = ArrayList<Mic>()
        val problems = ArrayList<String>()
        for ((side, source) in wanted) runCatching { open(source) }
            .onSuccess { mics += Mic(side, it) }
            .onFailure { problems += "source $source: ${it.javaClass.simpleName} ${it.message.orEmpty()}".take(160) }
        // One side is still worth having; the test shows which.
        if (mics.isEmpty()) { sound.close(); return problems.joinToString("; ").ifEmpty { "no sound source" } }
        run = Run().also { r -> r.thread = thread(name = "ears") { pump(r, mics, sound, both = mode == EarMode.MIXED.ordinal) } }
        return ""
    }

    @SuppressLint("MissingPermission") // the shell user has it
    private fun open(source: Int): AudioRecord {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) throw UnsupportedOperationException("needs Android 12")
        val min = AudioRecord.getMinBufferSize(EarFormat.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val b = AudioRecord.Builder().setContext(ShellContext(context)).setAudioSource(source)
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(EarFormat.RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build(),
            )
            .setBufferSizeInBytes(maxOf(min * 4, EarFormat.RATE)) // half a second of slack
        // Never take the microphone away from the call itself.
        if (source == AudioSource.VOICE_RECOGNITION) b.setPrivacySensitive(false)
        val rec = b.build()
        try {
            rec.startRecording()
            check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "didn't start" }
        } catch (e: Exception) { rec.release(); throw e }
        return rec
    }

    private fun pump(run: Run, mics: List<Mic>, out: ParcelFileDescriptor, both: Boolean) {
        val mixer = SideMixer()
        val buf = ShortArray(EarFormat.CHUNK)
        val you = ShortArray(EarFormat.CHUNK)
        val them = ShortArray(EarFormat.CHUNK)
        val bytes = ByteArray(EarFormat.CHUNK_BYTES)
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(out).use { pipe ->
                while (run.on) {
                    var bad = 0
                    for (m in mics) while (true) {
                        val n = m.rec.read(buf, 0, buf.size, AudioRecord.READ_NON_BLOCKING)
                        if (n < 0) bad++
                        if (n <= 0) break
                        mixer.push(m.side, buf, n)
                        if (both) mixer.push(1 - m.side, buf, n)
                    }
                    if (bad == mics.size) break
                    while (mixer.poll(you, them)) { EarFormat.pack(you, them, bytes); pipe.write(bytes) }
                    Thread.sleep(20)
                }
            }
        } catch (_: Exception) {
            // Bitcall closed its end, or stop() was called.
        } finally {
            mics.forEach { runCatching { it.rec.stop() }; it.rec.release() }
        }
    }

    @Synchronized
    override fun stop() {
        val r = run ?: return
        run = null
        r.on = false
        r.thread?.join(1_000)
    }

    override fun destroy() { stop(); exitProcess(0) }

    private companion object { const val SHELL = "com.android.shell" }
}
