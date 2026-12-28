package app.bitcall.assist

import android.annotation.TargetApi
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import app.bitcall.ears.EarFormat
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Continuous speech recognition. On its own it listens to the microphone, so it only hears the
 * other side when the call is on speaker (hit or miss). With [fromCall] the sound of the call itself
 * is handed in through [feed] instead, and is only ever recognised on this phone.
 */
class Transcriber(
    private val context: Context,
    private val fromCall: Boolean = false,
    private val onProblem: (String) -> Unit = {},
    private val onText: (text: String, final: Boolean) -> Unit,
) {
    companion object {
        fun micAvailable(context: Context) = SpeechRecognizer.isRecognitionAvailable(context)
        /** Handing in sound needs Android 13, and a recogniser that works without the internet. */
        fun callAvailable(context: Context) = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        /** This many failures in a row means it isn't going to work. */
        private const val GIVE_UP = 6
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var pipe: Pipe? = null
    private var running = false
    private var failures = 0

    val available: Boolean get() = if (fromCall) callAvailable(context) else micAvailable(context)

    fun start() = main.post {
        if (running || !available) return@post
        running = true
        recognizer = (if (fromCall && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)).apply { setRecognitionListener(listener) }
        listen()
    }

    fun stop() = main.post {
        running = false
        recognizer?.destroy()
        recognizer = null
        pipe?.close()
        pipe = null
    }

    /** 100 ms of the call, 16-bit mono at 16 kHz. Any thread; never blocks. */
    fun feed(pcm: ByteArray) { pipe?.offer(pcm) }

    /** Between the call and the recogniser. If that is slow the oldest sound is dropped, never the call held up. */
    private class Pipe {
        val read: ParcelFileDescriptor
        private val write: ParcelFileDescriptor
        private val queue = ArrayBlockingQueue<ByteArray>(50)
        @Volatile private var open = true

        init {
            val (r, w) = ParcelFileDescriptor.createPipe()
            read = r; write = w
            thread(name = "ears-words") {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                        while (open) queue.poll(500, TimeUnit.MILLISECONDS)?.let(out::write)
                    }
                }
            }
        }

        fun offer(pcm: ByteArray) { while (!queue.offer(pcm)) queue.poll() }
        fun close() { open = false; runCatching { read.close() } }
    }

    private fun listen() {
        if (!running) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        if (fromCall && Build.VERSION.SDK_INT >= 33) handIn(intent)
        runCatching { recognizer?.startListening(intent) }
    }

    @TargetApi(33)
    private fun handIn(intent: Intent) {
        pipe?.close()
        val p = Pipe().also { pipe = it }
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, p.read)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, EarFormat.RATE)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            // One long session that hands back sentence after sentence, instead of stopping at each pause.
            .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
    }

    private fun said(results: Bundle?, final: Boolean) {
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() } ?: return
        failures = 0
        onText(text, final)
    }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) { said(results, true); listen() }
        override fun onPartialResults(partial: Bundle?) = said(partial, false)
        override fun onSegmentResults(segmentResults: Bundle) = said(segmentResults, true)
        override fun onEndOfSegmentedSession() = listen()
        override fun onError(error: Int) {
            if (!running) return
            if (fromCall && !quiet(error) && ++failures >= GIVE_UP) {
                onProblem("This phone's speech recogniser can't write down calls (error $error).")
                return
            }
            if (fromCall && Build.VERSION.SDK_INT >= 33 && (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)) {
                runCatching { recognizer?.triggerModelDownload(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)) }
                onProblem("Your phone needs its offline speech pack first. The download was started: try again in a few minutes.")
                return
            }
            main.postDelayed({ listen() }, 400)
        }
        /** Nobody said anything for a while: normal in a call. */
        private fun quiet(error: Int) = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
