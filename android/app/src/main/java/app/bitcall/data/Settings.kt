package app.bitcall.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Every user-tweakable option in one immutable snapshot. */
data class BitSettings(
    val palette: String = "PIXEL_NIGHT",
    val keyColors: Map<Int, Long> = emptyMap(), // keypad index (0..11) -> ARGB override
    val crt: Boolean = true,
    val keySounds: Boolean = true,
    val chipRingtone: Boolean = true,
    // Call Assist
    val rejectSpam: Boolean = false,
    val silenceUnknown: Boolean = false,
    val autoRecord: Boolean = false,
    val recordOnSpeaker: Boolean = true,
    val holdForMe: Boolean = true,
    val liveTranscript: Boolean = false,
    val magicCue: Boolean = true,
    // Do Not Disturb schedule (minutes after midnight)
    val dndEnabled: Boolean = false,
    val dndStart: Int = 22 * 60,
    val dndEnd: Int = 7 * 60,
    val dndAllowFavorites: Boolean = true,
    // Lists
    val quickReplies: List<String> = DEFAULT_REPLIES,
    val speedDial: Map<Int, String> = emptyMap(), // digit 2..9 -> number
    val spamNumbers: Set<String> = emptySet(),    // normalized keys
    val googleAccount: String? = null,
    // Call audio
    val autoHeadphones: Boolean = true,
    val assistedDialing: Boolean = true,
    val largeText: Boolean = false,
    val drivingMode: Boolean = false,
    // Per-contact chiptune (index into ChipSound.TUNES) and sprite colour, keyed by contact name.
    val contactTunes: Map<String, Int> = emptyMap(),
    val contactColors: Map<String, Long> = emptyMap(),
    val neverAutoAudio: Set<String> = emptySet(), // device names that never get audio automatically
    // On-device AI: off until the user opts in after install.
    val aiMode: String = "OFF", // OFF | FAST | FULL
    val aiAsked: Boolean = false,
    val aiMainModel: String = "qwen3.5-4b",
    val aiFastModel: String = "qwen3.5-0.8b",
    val aiSpeechModel: String = "whisper-base",
    // Cloud boost (off by default). The API key itself lives encrypted in KeyVault, not here.
    val cloudOn: Boolean = false,
    val cloudProvider: String = "groq",
    val cloudModel: String = "",
    val cloudJobs: Set<String> = setOf("summary", "ask"),
    val tourSeen: Boolean = false,
    // Fun
    val gameOn: Boolean = true,
    val defaultTune: Int = 0, // index into ChipSound.TUNES, for callers without their own tune
    val scenePlace: String = "CITY",
    /** Which way of hearing calls without the speaker passed the ear test (an EarMode name); "" = none. */
    val earsMode: String = "",
) {
    companion object {
        val DEFAULT_REPLIES = listOf(
            "Can't talk now. What's up?",
            "I'll call you right back.",
            "I'll call you later.",
            "Can't talk now. Call me later?",
        )
    }
}

object Settings {
    private lateinit var prefs: SharedPreferences
    private val _state = MutableStateFlow(BitSettings())
    val state: StateFlow<BitSettings> = _state
    val now: BitSettings get() = _state.value

    fun init(context: Context) {
        prefs = context.getSharedPreferences("bitcall", Context.MODE_PRIVATE)
        _state.value = load()
    }

    /** Takes effect right away ([now] and [state] are new when this returns); saving happens in the background. */
    @Synchronized
    fun update(block: (BitSettings) -> BitSettings) {
        val old = _state.value
        val next = block(old)
        if (next == old) return
        _state.value = next
        val e = prefs.edit()
        FIELDS.filter { it.changed(old, next) }.forEach { it.write(e, next) }
        e.apply()
    }

    private fun load(): BitSettings {
        val d = BitSettings()
        return BitSettings(
            palette = prefs.getString("palette", d.palette)!!,
            keyColors = json("keyColors") { j ->
                JSONObject(j).let { o -> o.keys().asSequence().associate { it.toInt() to o.getLong(it) } }
            } ?: d.keyColors,
            crt = prefs.getBoolean("crt", d.crt),
            keySounds = prefs.getBoolean("keySounds", d.keySounds),
            chipRingtone = prefs.getBoolean("chipRingtone", d.chipRingtone),
            rejectSpam = prefs.getBoolean("rejectSpam", d.rejectSpam),
            silenceUnknown = prefs.getBoolean("silenceUnknown", d.silenceUnknown),
            autoRecord = prefs.getBoolean("autoRecord", d.autoRecord),
            recordOnSpeaker = prefs.getBoolean("recordOnSpeaker", d.recordOnSpeaker),
            holdForMe = prefs.getBoolean("holdForMe", d.holdForMe),
            liveTranscript = prefs.getBoolean("liveTranscript", d.liveTranscript),
            magicCue = prefs.getBoolean("magicCue", d.magicCue),
            dndEnabled = prefs.getBoolean("dndEnabled", d.dndEnabled),
            dndStart = prefs.getInt("dndStart", d.dndStart),
            dndEnd = prefs.getInt("dndEnd", d.dndEnd),
            dndAllowFavorites = prefs.getBoolean("dndAllowFavorites", d.dndAllowFavorites),
            quickReplies = json("quickReplies") { j ->
                JSONArray(j).let { a -> List(a.length()) { a.getString(it) } }
            } ?: d.quickReplies,
            speedDial = json("speedDial") { j ->
                JSONObject(j).let { o -> o.keys().asSequence().associate { it.toInt() to o.getString(it) } }
            } ?: d.speedDial,
            spamNumbers = prefs.getStringSet("spamNumbers", d.spamNumbers)!!.toSet(),
            googleAccount = prefs.getString("googleAccount", null),
            autoHeadphones = prefs.getBoolean("autoHeadphones", d.autoHeadphones),
            assistedDialing = prefs.getBoolean("assistedDialing", d.assistedDialing),
            largeText = prefs.getBoolean("largeText", d.largeText),
            drivingMode = prefs.getBoolean("drivingMode", d.drivingMode),
            contactTunes = json("contactTunes") { j ->
                JSONObject(j).let { o -> o.keys().asSequence().associateWith { o.getInt(it) } }
            } ?: d.contactTunes,
            contactColors = json("contactColors") { j ->
                JSONObject(j).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } }
            } ?: d.contactColors,
            neverAutoAudio = prefs.getStringSet("neverAutoAudio", d.neverAutoAudio)!!.toSet(),
            aiMode = prefs.getString("aiMode", d.aiMode)!!,
            aiAsked = prefs.getBoolean("aiAsked", d.aiAsked),
            aiMainModel = prefs.getString("aiMainModel", d.aiMainModel)!!,
            aiFastModel = prefs.getString("aiFastModel", d.aiFastModel)!!,
            aiSpeechModel = prefs.getString("aiSpeechModel", d.aiSpeechModel)!!,
            cloudOn = prefs.getBoolean("cloudOn", d.cloudOn),
            cloudProvider = prefs.getString("cloudProvider", d.cloudProvider)!!,
            cloudModel = prefs.getString("cloudModel", d.cloudModel)!!,
            cloudJobs = prefs.getStringSet("cloudJobs", d.cloudJobs)!!.toSet(),
            tourSeen = prefs.getBoolean("tourSeen", d.tourSeen),
            gameOn = prefs.getBoolean("gameOn", d.gameOn),
            defaultTune = prefs.getInt("defaultTune", d.defaultTune),
            scenePlace = prefs.getString("scenePlace", d.scenePlace)!!,
            earsMode = prefs.getString("earsMode", d.earsMode)!!,
        )
    }

    /** One damaged list must not stop the app from starting: that one goes back to its default. */
    private fun <T> json(key: String, parse: (String) -> T): T? =
        prefs.getString(key, null)?.let { j -> runCatching { parse(j) }.getOrNull() }

    /** One saved setting: how to compare it and how to write it. */
    private class Field(val key: String, val get: (BitSettings) -> Any?, val write: (SharedPreferences.Editor, BitSettings) -> Unit) {
        fun changed(a: BitSettings, b: BitSettings) = get(a) != get(b)
    }

    private val FIELDS = listOf(
        Field("palette", { it.palette }) { e, s -> e.putString("palette", s.palette) },
        Field("keyColors", { it.keyColors }) { e, s -> e.putString("keyColors", JSONObject(s.keyColors.mapKeys { it.key.toString() }).toString()) },
        Field("crt", { it.crt }) { e, s -> e.putBoolean("crt", s.crt) },
        Field("keySounds", { it.keySounds }) { e, s -> e.putBoolean("keySounds", s.keySounds) },
        Field("chipRingtone", { it.chipRingtone }) { e, s -> e.putBoolean("chipRingtone", s.chipRingtone) },
        Field("rejectSpam", { it.rejectSpam }) { e, s -> e.putBoolean("rejectSpam", s.rejectSpam) },
        Field("silenceUnknown", { it.silenceUnknown }) { e, s -> e.putBoolean("silenceUnknown", s.silenceUnknown) },
        Field("autoRecord", { it.autoRecord }) { e, s -> e.putBoolean("autoRecord", s.autoRecord) },
        Field("recordOnSpeaker", { it.recordOnSpeaker }) { e, s -> e.putBoolean("recordOnSpeaker", s.recordOnSpeaker) },
        Field("holdForMe", { it.holdForMe }) { e, s -> e.putBoolean("holdForMe", s.holdForMe) },
        Field("liveTranscript", { it.liveTranscript }) { e, s -> e.putBoolean("liveTranscript", s.liveTranscript) },
        Field("magicCue", { it.magicCue }) { e, s -> e.putBoolean("magicCue", s.magicCue) },
        Field("dndEnabled", { it.dndEnabled }) { e, s -> e.putBoolean("dndEnabled", s.dndEnabled) },
        Field("dndStart", { it.dndStart }) { e, s -> e.putInt("dndStart", s.dndStart) },
        Field("dndEnd", { it.dndEnd }) { e, s -> e.putInt("dndEnd", s.dndEnd) },
        Field("dndAllowFavorites", { it.dndAllowFavorites }) { e, s -> e.putBoolean("dndAllowFavorites", s.dndAllowFavorites) },
        Field("quickReplies", { it.quickReplies }) { e, s -> e.putString("quickReplies", JSONArray(s.quickReplies).toString()) },
        Field("speedDial", { it.speedDial }) { e, s -> e.putString("speedDial", JSONObject(s.speedDial.mapKeys { it.key.toString() }).toString()) },
        Field("spamNumbers", { it.spamNumbers }) { e, s -> e.putStringSet("spamNumbers", s.spamNumbers) },
        Field("googleAccount", { it.googleAccount }) { e, s -> e.putString("googleAccount", s.googleAccount) },
        Field("autoHeadphones", { it.autoHeadphones }) { e, s -> e.putBoolean("autoHeadphones", s.autoHeadphones) },
        Field("assistedDialing", { it.assistedDialing }) { e, s -> e.putBoolean("assistedDialing", s.assistedDialing) },
        Field("largeText", { it.largeText }) { e, s -> e.putBoolean("largeText", s.largeText) },
        Field("drivingMode", { it.drivingMode }) { e, s -> e.putBoolean("drivingMode", s.drivingMode) },
        Field("contactTunes", { it.contactTunes }) { e, s -> e.putString("contactTunes", JSONObject(s.contactTunes).toString()) },
        Field("contactColors", { it.contactColors }) { e, s -> e.putString("contactColors", JSONObject(s.contactColors).toString()) },
        Field("neverAutoAudio", { it.neverAutoAudio }) { e, s -> e.putStringSet("neverAutoAudio", s.neverAutoAudio) },
        Field("aiMode", { it.aiMode }) { e, s -> e.putString("aiMode", s.aiMode) },
        Field("aiAsked", { it.aiAsked }) { e, s -> e.putBoolean("aiAsked", s.aiAsked) },
        Field("aiMainModel", { it.aiMainModel }) { e, s -> e.putString("aiMainModel", s.aiMainModel) },
        Field("aiFastModel", { it.aiFastModel }) { e, s -> e.putString("aiFastModel", s.aiFastModel) },
        Field("aiSpeechModel", { it.aiSpeechModel }) { e, s -> e.putString("aiSpeechModel", s.aiSpeechModel) },
        Field("cloudOn", { it.cloudOn }) { e, s -> e.putBoolean("cloudOn", s.cloudOn) },
        Field("cloudProvider", { it.cloudProvider }) { e, s -> e.putString("cloudProvider", s.cloudProvider) },
        Field("cloudModel", { it.cloudModel }) { e, s -> e.putString("cloudModel", s.cloudModel) },
        Field("cloudJobs", { it.cloudJobs }) { e, s -> e.putStringSet("cloudJobs", s.cloudJobs) },
        Field("tourSeen", { it.tourSeen }) { e, s -> e.putBoolean("tourSeen", s.tourSeen) },
        Field("gameOn", { it.gameOn }) { e, s -> e.putBoolean("gameOn", s.gameOn) },
        Field("defaultTune", { it.defaultTune }) { e, s -> e.putInt("defaultTune", s.defaultTune) },
        Field("scenePlace", { it.scenePlace }) { e, s -> e.putString("scenePlace", s.scenePlace) },
        Field("earsMode", { it.earsMode }) { e, s -> e.putString("earsMode", s.earsMode) },
    )

    /** The keys an update from [a] to [b] writes. */
    internal fun changedKeys(a: BitSettings, b: BitSettings): Set<String> = FIELDS.filter { it.changed(a, b) }.map { it.key }.toSet()
    internal val savedKeys: Set<String> get() = FIELDS.map { it.key }.toSet()

    fun inDndWindow(minuteOfDay: Int, s: BitSettings = now): Boolean {
        if (!s.dndEnabled) return false
        return if (s.dndStart <= s.dndEnd) minuteOfDay in s.dndStart until s.dndEnd
        else minuteOfDay >= s.dndStart || minuteOfDay < s.dndEnd // wraps midnight
    }
}
