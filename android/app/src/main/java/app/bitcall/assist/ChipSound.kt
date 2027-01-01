package app.bitcall.assist

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Tiny square-wave synth for 8-bit keypad blips and the chiptune ringtone. */
object ChipSound {
    private const val RATE = 22_050

    // Pentatonic-ish ladder so any key sequence sounds musical.
    private val keyFreqs = doubleArrayOf(523.3, 587.3, 659.3, 784.0, 880.0, 1046.5, 1174.7, 1318.5, 1568.0, 1760.0, 440.0, 2093.0)
    private val blips = HashMap<Int, AudioTrack>()

    internal fun square(freq: Double, ms: Int, volume: Double = 0.25, duty: Double = 0.5): ShortArray {
        val n = RATE * ms / 1000
        val period = RATE / freq
        val fadeOut = n / 5
        return ShortArray(n) { i ->
            val on = (i % period) < period * duty
            val env = if (i > n - fadeOut) (n - i).toDouble() / fadeOut else 1.0
            // Quantise to 4-bit steps for an authentic crunchy NES-style edge.
            val v = ((if (on) 1.0 else -1.0) * volume * env * 8).toInt() / 8.0
            (v * Short.MAX_VALUE).toInt().toShort()
        }
    }

    /**
     * One ringtone note, as loud as the phone can play it. Small speakers hardly carry low notes, so
     * the octave above (and for deep notes the one above that) is mixed in, then cut off at the top.
     */
    internal fun ringNote(freq: Double, ms: Int): ShortArray {
        val n = RATE * ms / 1000
        val fadeOut = n / 8
        fun wave(i: Int, f: Double): Double { val p = RATE / f; return if (i % p < p / 2) 1.0 else -1.0 }
        return ShortArray(n) { i ->
            val mix = 0.5 * wave(i, freq) + 0.6 * wave(i, freq * 2) + (if (freq < 500) 0.6 * wave(i, freq * 4) else 0.0)
            val env = if (i > n - fadeOut) (n - i).toDouble() / fadeOut else 1.0
            // The same crunchy 4-bit steps as [square].
            val v = Math.round(mix.coerceIn(-0.95, 0.95) * env * 8) / 8.0
            (v * 0.98 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    internal fun track(pcm: ShortArray, usage: Int, loop: Boolean = false): AudioTrack {
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        t.write(pcm, 0, pcm.size)
        if (loop) t.setLoopPoints(0, pcm.size, -1)
        return t
    }

    fun keyBlip(index: Int) {
        runCatching {
            val t = blips.getOrPut(index) { track(square(keyFreqs[index % keyFreqs.size], 70), AudioAttributes.USAGE_ASSISTANCE_SONIFICATION) }
            t.stop(); t.reloadStaticData(); t.play()
        }
    }

    /** Short "1-UP" jingle, used by Hold for Me when a human picks up. */
    fun powerUp() {
        runCatching {
            val notes = listOf(659.3, 784.0, 1318.5, 1046.5, 1174.7, 1568.0)
            val pcm = notes.flatMap { square(it, 90, 0.35).asList() }.toShortArray()
            val t = track(pcm, AudioAttributes.USAGE_NOTIFICATION_EVENT)
            t.play()
            Thread { Thread.sleep(800); t.release() }.start()
        }
    }

    private val waitingPcm by lazy { square(440.0, 120, 0.12) + ShortArray(RATE / 10) + square(440.0, 120, 0.12) }

    /** Two quiet beeps, played into the call audio, when a second call is waiting. */
    fun waitingBeep() {
        runCatching {
            val t = track(waitingPcm, AudioAttributes.USAGE_VOICE_COMMUNICATION)
            t.play()
            Thread { Thread.sleep(600); t.release() }.start()
        }
    }

    /**
     * Chiptune ringtones (Hz, ms; 0 = rest). Favorites can each get their own.
     * Contacts remember a tune by its place in this list: only ever add at the end.
     */
    val TUNES: List<Pair<String, List<Pair<Double, Int>>>> = listOf(
        "Classic" to listOf(
            784.0 to 120, 0.0 to 30, 784.0 to 120, 0.0 to 30, 1046.5 to 240, 0.0 to 60,
            988.0 to 120, 880.0 to 120, 784.0 to 240, 0.0 to 60,
            659.3 to 120, 784.0 to 120, 880.0 to 120, 1046.5 to 360, 0.0 to 700,
        ),
        "Coin Rush" to listOf(988.0 to 80, 1318.5 to 320, 0.0 to 80, 988.0 to 80, 1318.5 to 320, 0.0 to 80, 1568.0 to 120, 1318.5 to 120, 1046.5 to 240, 0.0 to 700),
        "Dungeon" to listOf(440.0 to 200, 523.3 to 200, 659.3 to 200, 622.3 to 400, 0.0 to 100, 587.3 to 200, 523.3 to 200, 493.9 to 400, 0.0 to 700),
        "Boss Theme" to listOf(330.0 to 100, 330.0 to 100, 392.0 to 100, 330.0 to 100, 466.2 to 200, 440.0 to 200, 0.0 to 80, 330.0 to 100, 330.0 to 100, 587.3 to 300, 0.0 to 700),
        "Victory" to listOf(523.3 to 100, 659.3 to 100, 784.0 to 100, 1046.5 to 300, 0.0 to 60, 784.0 to 100, 1046.5 to 500, 0.0 to 700),
        "Lullaby" to listOf(659.3 to 300, 587.3 to 300, 523.3 to 300, 587.3 to 300, 659.3 to 300, 659.3 to 300, 659.3 to 500, 0.0 to 700),
        // Slow, twinkling broken chords.
        "Starlight" to listOf(
            587.3 to 160, 880.0 to 160, 1174.7 to 160, 1480.0 to 320, 1174.7 to 160, 880.0 to 160, 0.0 to 60,
            493.9 to 160, 740.0 to 160, 1174.7 to 160, 1318.5 to 320, 1174.7 to 160, 740.0 to 160, 0.0 to 60,
            587.3 to 160, 880.0 to 160, 1174.7 to 480, 0.0 to 700,
        ),
        // Damp, sneaking bass steps with a drip at the end of each line.
        "Sewer Run" to listOf(
            196.0 to 110, 0.0 to 50, 196.0 to 110, 233.1 to 110, 0.0 to 50, 220.0 to 110, 185.0 to 220, 0.0 to 90, 1568.0 to 40, 0.0 to 130,
            196.0 to 110, 0.0 to 50, 196.0 to 110, 277.2 to 110, 0.0 to 50, 261.6 to 110, 233.1 to 220, 0.0 to 90, 1318.5 to 40, 0.0 to 130,
            293.7 to 110, 277.2 to 110, 233.1 to 110, 196.0 to 330, 0.0 to 600,
        ),
        // Bouncy brass: one more lap for the crowd.
        "Victory Lap" to listOf(
            587.3 to 100, 587.3 to 100, 740.0 to 100, 880.0 to 200, 740.0 to 100, 880.0 to 100, 1174.7 to 300, 0.0 to 60,
            987.8 to 100, 987.8 to 100, 880.0 to 100, 740.0 to 200, 880.0 to 100, 740.0 to 100, 587.3 to 300, 0.0 to 60,
            880.0 to 100, 987.8 to 100, 1108.7 to 100, 1174.7 to 400, 0.0 to 700,
        ),
        // Fast, low and out of breath.
        "Final Boss" to listOf(
            220.0 to 80, 220.0 to 80, 440.0 to 80, 220.0 to 80, 415.3 to 80, 220.0 to 80, 392.0 to 80, 349.2 to 160,
            220.0 to 80, 220.0 to 80, 466.2 to 80, 220.0 to 80, 440.0 to 80, 220.0 to 80, 415.3 to 80, 329.6 to 160,
            659.3 to 120, 622.3 to 120, 587.3 to 120, 554.4 to 120, 880.0 to 400, 0.0 to 600,
        ),
    )

    private val tunes = ConcurrentHashMap<Int, ShortArray>()

    /** The sound data for a tune; worked out once, then remembered, so ringing starts at once. */
    internal fun tunePcm(tune: Int): ShortArray = tunes.getOrPut(Math.floorMod(tune, TUNES.size)) {
        join(TUNES[Math.floorMod(tune, TUNES.size)].second.map { (f, ms) ->
            if (f == 0.0) ShortArray(RATE * ms / 1000) else ringNote(f, ms)
        })
    }

    internal fun join(parts: List<ShortArray>): ShortArray {
        val out = ShortArray(parts.sumOf { it.size })
        var at = 0
        parts.forEach { it.copyInto(out, at); at += it.size }
        return out
    }

    fun ringtoneTrack(usage: Int = AudioAttributes.USAGE_NOTIFICATION_RINGTONE, tune: Int = 0): AudioTrack =
        track(tunePcm(tune), usage, loop = true)

    private val player = Executors.newSingleThreadExecutor()
    @Volatile private var previewing: AudioTrack? = null

    /**
     * Plays a tune once, as loud as a real call would ring; a new preview replaces the last one.
     * With the ringer off or Do Not Disturb on that would be silent, so then it uses the media volume.
     */
    fun preview(context: Context, tune: Int) {
        val app = context.applicationContext
        player.execute {
            stopPreview()
            runCatching {
                val rings = app.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL &&
                    app.getSystemService(NotificationManager::class.java).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
                val usage = if (rings) AudioAttributes.USAGE_NOTIFICATION_RINGTONE else AudioAttributes.USAGE_MEDIA
                previewing = track(tunePcm(tune), usage).also { it.play() }
            }
        }
    }

    private fun stopPreview() {
        previewing?.runCatching { stop() }
        previewing?.release()
        previewing = null
    }
}
