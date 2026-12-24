package app.bitcall.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.bitcall.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Optional "Cloud boost": send TEXT jobs you pick (never audio, never live-call audio) to a bigger
 * model on Groq or OpenRouter with your own free API key. Off by default; falls back to the
 * on-device model when offline, out of free requests, or on any error.
 */
object Cloud {
    enum class Provider(val id: String, val label: String, val base: String, val keyPage: String, val defaultModel: String) {
        GROQ("groq", "Groq", "https://api.groq.com/openai/v1", "https://console.groq.com/keys", "openai/gpt-oss-20b"),
        OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "https://openrouter.ai/settings/keys", "openrouter/free"),
    }

    /** Jobs the user can allow; transcription and anything with call audio always stay on the phone. */
    enum class Job(val id: String, val label: String, val detail: String) {
        SUMMARY("summary", "Summaries & notes", "Voicemail summaries, tidy notes, after-call summaries (sends the transcript text)"),
        ASK("ask", "Call-log questions", "\"Who called me last week?\" (sends your question only)"),
        REPLY("reply", "Smart decline texts", "Sends the caller's name while the phone rings"),
    }

    fun provider(): Provider = Provider.entries.firstOrNull { it.id == Settings.now.cloudProvider } ?: Provider.GROQ

    /** A cloud engine for [job], or null if Cloud boost is off, the job isn't allowed, or there's no key. */
    fun engine(context: Context, job: Job): TextEngine? {
        val s = Settings.now
        if (!s.cloudOn || job.id !in s.cloudJobs) return null
        val key = KeyVault.get(context) ?: return null
        return CloudEngine(provider(), s.cloudModel.ifBlank { provider().defaultModel }, key)
    }

    /** Last cloud error, shown in Settings ("rate limited", "bad key"…). */
    @Volatile var lastError: String? = null

    /** Free model ids for the picker: OpenRouter's public list (":free"), or Groq's list with your key. */
    suspend fun models(context: Context, provider: Provider): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL("${provider.base}/models").openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000; conn.readTimeout = 15_000
            if (provider == Provider.GROQ) KeyVault.get(context)?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            val data = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("data")
            val ids = List(data.length()) { data.getJSONObject(it).getString("id") }
            when (provider) {
                Provider.OPENROUTER -> listOf("openrouter/free") + ids.filter { it.endsWith(":free") }.sorted()
                Provider.GROQ -> ids.filter { !it.contains("whisper") && !it.contains("tts") && !it.contains("guard") }.sorted()
            }
        }.getOrDefault(emptyList())
    }
}

/** OpenAI-style /chat/completions call; both Groq and OpenRouter speak it. */
class CloudEngine(private val provider: Cloud.Provider, private val model: String, private val key: String) : TextEngine {
    override suspend fun generate(system: String, user: String, maxTokens: Int, temperature: Float): String? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL("${provider.base}/chat/completions").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 8_000; conn.readTimeout = 20_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $key")
            if (provider == Cloud.Provider.OPENROUTER) conn.setRequestProperty("X-Title", "Bitcall")
            val body = JSONObject()
                .put("model", model)
                .put("max_tokens", maxTokens * 4) // reasoning models spend some tokens thinking first
                .put("temperature", temperature.toDouble())
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user)))
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code != 200) {
                Cloud.lastError = when (code) {
                    401, 403 -> "Key rejected ($code): check it in Settings"
                    429 -> "Out of free requests for now (429): using the phone's AI"
                    else -> "Cloud error $code: using the phone's AI"
                }
                return@runCatching null
            }
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            Cloud.lastError = null
            json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
                .replace(Regex("(?s)<think>.*?</think>"), "").trim().ifEmpty { null }
        }.getOrElse { Cloud.lastError = "Offline or unreachable: using the phone's AI"; null }
    }
}

/** Tries the cloud first; if it fails for any reason, the on-device model answers. */
class FallbackEngine(private val first: TextEngine, private val second: TextEngine?) : TextEngine {
    override suspend fun generate(system: String, user: String, maxTokens: Int, temperature: Float): String? =
        first.generate(system, user, maxTokens, temperature) ?: second?.generate(system, user, maxTokens, temperature)
}

/**
 * The API key, encrypted with a key that never leaves the phone's secure hardware (Android Keystore).
 * That hardware can take a while to answer: from the main thread use the suspending versions.
 */
object KeyVault {
    private const val ALIAS = "bitcall-cloud-key"
    private fun prefs(c: Context) = c.getSharedPreferences("vault", Context.MODE_PRIVATE)

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }

    fun set(c: Context, key: String?) {
        if (key.isNullOrBlank()) { prefs(c).edit().clear().apply(); return }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        val enc = cipher.doFinal(key.trim().toByteArray())
        prefs(c).edit()
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("key", Base64.encodeToString(enc, Base64.NO_WRAP))
            .apply()
    }

    fun get(c: Context): String? = runCatching {
        val p = prefs(c)
        val iv = Base64.decode(p.getString("iv", null) ?: return null, Base64.NO_WRAP)
        val enc = Base64.decode(p.getString("key", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv)) }
        String(cipher.doFinal(enc))
    }.getOrNull()

    suspend fun load(c: Context): String? = withContext(Dispatchers.IO) { get(c) }
    suspend fun loadMasked(c: Context): String? = withContext(Dispatchers.IO) { masked(c) }
    /** False if the phone's key store refused to save it. */
    suspend fun save(c: Context, key: String?): Boolean = withContext(Dispatchers.IO) { runCatching { set(c, key) }.isSuccess }

    fun has(c: Context) = prefs(c).contains("key")

    /** "gsk_…1a2b" so you can tell which key is saved without showing it. */
    fun masked(c: Context): String? = get(c)?.let { k -> if (k.length > 10) k.take(4) + "…" + k.takeLast(4) else "••••" }
}
