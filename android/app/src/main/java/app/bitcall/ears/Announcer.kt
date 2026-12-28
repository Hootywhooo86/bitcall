package app.bitcall.ears

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.bitcall.telecom.CallManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Says out loud, into the call, that it's being recorded or written down. Nobody is listened to in
 * Bitcall without this, so callers must not go on when it returns a problem.
 */
object Announcer {
    /** Long enough for a cold text-to-speech engine to start and say the notice. */
    private const val LIMIT_MS = 10_000L
    private val turn = Mutex()

    /**
     * Null once [text] was said, else why it wasn't. With [viaSpeaker] the call goes to the speaker
     * just for the notice, because the other person only hears it through the microphone.
     */
    suspend fun say(context: Context, text: String, viaSpeaker: Boolean): String? = turn.withLock {
        withContext(Dispatchers.Main.immediate) {
            if (viaSpeaker && CallManager.audio.value.muted) return@withContext "you're muted, so they wouldn't hear the notice. Unmute and try again."
            val before = CallManager.audio.value.current
            val move = viaSpeaker && !CallManager.audio.value.speaker
            try {
                if (move) {
                    CallManager.setSpeaker(true)
                    withTimeoutOrNull(2_000) { CallManager.audio.first { it.speaker } }
                        ?: return@withContext "the notice couldn't be played on the speaker."
                    delay(300)
                }
                if (speak(context, text)) null else "your phone couldn't say the notice."
            } finally {
                if (move && before != null) CallManager.selectRoute(before)
            }
        }
    }

    private suspend fun speak(context: Context, text: String): Boolean {
        val ready = CompletableDeferred<Boolean>()
        val said = CompletableDeferred<Boolean>()
        val t = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
        try {
            return withTimeoutOrNull(LIMIT_MS) {
                if (!ready.await()) return@withTimeoutOrNull false
                t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { said.complete(true) }
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) { said.complete(false) }
                })
                if (t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "notice") != TextToSpeech.SUCCESS) return@withTimeoutOrNull false
                said.await()
            } == true
        } finally { t.shutdown() }
    }
}
