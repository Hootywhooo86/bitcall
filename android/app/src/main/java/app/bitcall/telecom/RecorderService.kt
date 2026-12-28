package app.bitcall.telecom

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.telecom.Call
import android.widget.Toast
import app.bitcall.R
import app.bitcall.data.Settings
import app.bitcall.ears.AacWriter
import app.bitcall.ears.Announcer
import app.bitcall.ears.CallEars
import app.bitcall.ears.EarFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records calls into the phone's Recordings/Bitcall folder.
 *
 * With Shizuku and a passed ear test it records both sides of the call itself. Otherwise Android
 * keeps the call's sound from apps, so it records the microphone with the call on speaker. Every recording opens with a spoken notice, since Canadian law requires the
 * consent of at least one party and announcing it keeps everyone informed. If the notice can't be
 * spoken, nothing is recorded.
 *
 * One recording belongs to one call: it stops when that call ends, goes on hold, is swapped away
 * or gets merged (the people joining haven't heard the notice).
 */
class RecorderService : Service() {
    companion object {
        private const val START = "start"
        private const val STOP = "stop"
        const val NOTICE = "This call is being recorded."

        private var running: RecorderService? = null
        /** Saves files after the service itself is gone. */
        private val saver = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Starts recording the call you're on. False (with a message) if that's not possible. Main thread. */
        fun start(context: Context): Boolean {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                say(context, "Not recording: Bitcall needs the Microphone permission.")
                return false
            }
            if (CallManager.primary?.state != Call.STATE_ACTIVE) {
                say(context, "Recording starts once you're connected.")
                return false
            }
            return runCatching {
                context.startForegroundService(Intent(context, RecorderService::class.java).setAction(START))
            }.onFailure { say(context, "Android didn't let Bitcall record this call.") }.isSuccess
        }

        /** Stops and saves. Does nothing if nothing is being recorded. */
        fun stop(@Suppress("UNUSED_PARAMETER") context: Context) { running?.finish() }

        /** CallManager calls this on every change, so a recording never outlives its call. */
        internal fun callsChanged() { running?.checkCall() }

        private fun say(context: Context, text: String) {
            val app = context.applicationContext
            Handler(Looper.getMainLooper()).post { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }
        }
    }

    private abstract class Recording(val pfd: ParcelFileDescriptor, val uri: Uri) {
        /** No sound is coming in. */
        abstract val blocked: Boolean
        /** Stops; false if nothing usable was recorded. */
        abstract suspend fun end(): Boolean
    }

    private class MicRecording(val recorder: MediaRecorder, pfd: ParcelFileDescriptor, uri: Uri) : Recording(pfd, uri) {
        /** Android gives the app silence instead of sound while something else owns the microphone. */
        override val blocked get() = runCatching { recorder.activeRecordingConfiguration?.isClientSilenced }.getOrNull() == true
        /** stop() throws when there's no sound at all. */
        override suspend fun end() = runCatching { recorder.stop() }.isSuccess.also { recorder.release() }
    }

    /** Both sides of the call itself, no speaker needed. */
    private class CallRecording(pfd: ParcelFileDescriptor, uri: Uri) : Recording(pfd, uri), CallEars.Listener {
        private val writer = AacWriter(pfd.fileDescriptor)
        @Volatile private var lost = false
        @Volatile private var heard = false
        override val blocked get() = lost
        override fun onLost() { lost = true }
        override fun onSound(you: ShortArray, them: ShortArray) {
            if (!heard) heard = EarFormat.loudness(them) > 20 || EarFormat.loudness(you) > 20
            writer.write(you, them)
        }
        override suspend fun end(): Boolean { CallEars.unlisten(this); return writer.close() && heard }
    }

    private val scope = MainScope()
    private var target: Call? = null
    private var parties = 0
    private var session: CallSession? = null
    private var recording: Recording? = null
    private var finished = false

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (target == null && !finished) begin() else {
                runCatching { foreground() } // Android insists on this after every start request
                if (finished) stopSelf()
            }
            else -> finish()
        }
        return START_NOT_STICKY
    }

    private fun foreground() {
        val stop = PendingIntent.getService(
            this, 7, Intent(this, RecorderService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CallNotifications.CH_RECORDER)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("● REC")
            .setContentText("Recording this call")
            .setOngoing(true)
            .setContentIntent(CallNotifications.openCallScreen(this))
            .addAction(Notification.Action.Builder(null, "Stop recording", stop).build())
            .build()
        startForeground(CallNotifications.ID_RECORDER, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    private fun begin() {
        // Android 14+ refuses a microphone service it thinks was started from the background.
        try { foreground() } catch (_: Exception) {
            finish("Android didn't let Bitcall record this call.")
            return
        }
        val ui = CallManager.primary
        target = ui?.call
        parties = ui?.call?.children?.size ?: 0
        session = CallManager.session.value
        if (!onCall()) { finish(); return }
        CallManager.recording.value = true
        val direct = CallEars.usable(this)
        if (!direct && Settings.now.recordOnSpeaker) CallManager.speakerForListening()
        scope.launch {
            Announcer.say(applicationContext, NOTICE, viaSpeaker = direct)?.let { finish("Not recording: $it"); return@launch }
            if (!onCall()) { finish(); return@launch }
            val who = (ui?.let { it.name ?: it.number } ?: "call").replace(Regex("[^A-Za-z0-9+]"), "_")
            // Never cancelled halfway: if stop is tapped meanwhile, the microphone is let go right here.
            withContext(NonCancellable) {
                val r = withContext(Dispatchers.IO) { (if (direct) open(who, direct = true) else null) ?: open(who, direct = false) }
                if (finished) r?.let { saver.launch { discard(it) } } else recording = r
            }
            if (finished) return@launch
            val r = recording
            if (r == null) { finish("The recording couldn't be started."); return@launch }
            if (!onCall()) { finish(); return@launch }
            if (direct && r is MicRecording) {
                say(this@RecorderService, "Couldn't hear the call directly, so it's on speaker.")
                if (Settings.now.recordOnSpeaker) CallManager.speakerForListening()
            }
            watchForSilence(r)
        }
    }

    /** Honest about it: a file full of silence is worse than no file. */
    private suspend fun watchForSilence(r: Recording) {
        delay(2_000)
        if (r.blocked) {
            recording = null
            saver.launch { discard(r) }
            finish("Android is blocking call audio on this phone, so this call can't be recorded.")
            return
        }
        var bad = 0
        while (true) {
            delay(5_000)
            bad = if (r.blocked) bad + 1 else 0
            if (bad >= 2) { finish("Android started blocking call audio. The recording so far is saved."); return }
        }
    }

    private fun onCall(): Boolean = target?.let { CallManager.isActive(it) && it.children.size <= parties } == true

    private fun checkCall() {
        val t = target ?: return
        if (finished || onCall()) return
        finish(if (CallManager.isActive(t) || t.parent != null) "Calls merged, so the recording stopped. Tap record to start a new one." else null)
    }

    private suspend fun open(who: String, direct: Boolean): Recording? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "Bitcall_${who}_$stamp.m4a")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "$dir/Bitcall")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        var uri: Uri? = null
        var pfd: ParcelFileDescriptor? = null
        var recorder: MediaRecorder? = null
        return runCatching {
            uri = contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)!!
            pfd = contentResolver.openFileDescriptor(uri!!, if (direct) "rw" else "w")!!
            if (direct) {
                val r = CallRecording(pfd!!, uri!!)
                CallEars.listen(applicationContext, r)?.let { r.end(); error(it) }
                return@runCatching r
            }
            @Suppress("DEPRECATION")
            val m = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()
            recorder = m
            m.setAudioSource(MediaRecorder.AudioSource.MIC)
            m.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            m.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            m.setAudioEncodingBitRate(96_000)
            m.setAudioSamplingRate(44_100)
            m.setOutputFile(pfd!!.fileDescriptor)
            m.prepare()
            m.start()
            MicRecording(m, pfd!!, uri!!)
        }.onFailure {
            recorder?.release()
            pfd?.runCatching { close() }
            uri?.let { u -> runCatching { contentResolver.delete(u, null, null) } }
        }.getOrNull()
    }

    private suspend fun close(r: Recording): Boolean {
        val ok = r.end()
        runCatching { r.pfd.close() }
        return ok
    }

    private suspend fun discard(r: Recording) {
        close(r)
        runCatching { applicationContext.contentResolver.delete(r.uri, null, null) }
    }

    /** Ends the recording, saves what there is, and says [why] if the user should know. Safe to call twice. */
    private fun finish(why: String? = null) {
        if (finished) return
        finished = true
        if (running === this) running = null
        CallManager.recording.value = false
        why?.let { say(this, it) }
        val r = recording
        val s = session
        recording = null
        if (r != null) saver.launch {
            val app = applicationContext
            val saved = runCatching { close(r) }.getOrDefault(false) && runCatching {
                app.contentResolver.update(r.uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null) > 0
            }.getOrDefault(false)
            if (saved) { if (s != null) CallManager.onRecordingSaved(r.uri.toString(), s) }
            else {
                runCatching { app.contentResolver.delete(r.uri, null, null) }
                say(app, "Nothing was recorded.")
            }
        }
        stopSelf()
        scope.cancel()
    }

    override fun onDestroy() {
        finish()
        super.onDestroy()
    }
}
