package app.bitcall.assist

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import app.bitcall.data.Settings
import app.bitcall.telecom.CallManager
import java.util.EnumMap
import java.util.concurrent.Executors

/**
 * Tiny sound effects for the game. Never heard when the phone is on silent or vibrate, during any
 * call (ringing included), or with key sounds turned off. Safe to call from anywhere: the sounds
 * are made and played on their own thread, and kept for next time.
 */
object Sfx {
    /** Notes as (Hz, ms); 0 Hz is a rest. */
    enum class Sound(internal val notes: List<Pair<Double, Int>>) {
        COIN(listOf(1174.7 to 60, 1760.0 to 180)),
        QUEST(listOf(659.3 to 80, 880.0 to 80, 987.8 to 80, 1318.5 to 220)),
        LEVEL_UP(listOf(523.3 to 70, 659.3 to 70, 784.0 to 70, 1046.5 to 70, 1318.5 to 70, 1568.0 to 70, 2093.0 to 260)),
        CALL_OVER(listOf(784.0 to 110, 659.3 to 110, 523.3 to 110, 392.0 to 240)),
        BUY(listOf(880.0 to 50, 0.0 to 30, 880.0 to 50, 0.0 to 30, 1396.9 to 160)),
        PAT(listOf(987.8 to 40, 1244.5 to 40, 1480.0 to 70)),
    }

    fun coin(context: Context) = play(context, Sound.COIN)
    fun quest(context: Context) = play(context, Sound.QUEST)
    fun levelUp(context: Context) = play(context, Sound.LEVEL_UP)
    /** Play this once the call has really ended; while any call remains it stays silent. */
    fun callOver(context: Context) = play(context, Sound.CALL_OVER)
    fun buy(context: Context) = play(context, Sound.BUY)
    fun pat(context: Context) = play(context, Sound.PAT)

    private val player = Executors.newSingleThreadExecutor()
    private val tracks = EnumMap<Sound, AudioTrack>(Sound::class.java) // only touched on [player]

    internal fun allowed(keySounds: Boolean, ringerMode: Int, inCall: Boolean) =
        keySounds && ringerMode == AudioManager.RINGER_MODE_NORMAL && !inCall

    fun play(context: Context, sound: Sound) {
        val app = context.applicationContext
        player.execute {
            runCatching {
                val ringer = app.getSystemService(AudioManager::class.java).ringerMode
                if (!allowed(Settings.now.keySounds, ringer, CallManager.calls.value.isNotEmpty())) return@runCatching
                val t = tracks.getOrPut(sound) {
                    val pcm = ChipSound.join(sound.notes.map { (f, ms) -> ChipSound.square(if (f == 0.0) 440.0 else f, ms, if (f == 0.0) 0.0 else 0.25) })
                    ChipSound.track(pcm, AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                }
                t.stop(); t.reloadStaticData(); t.play()
            }
        }
    }
}
