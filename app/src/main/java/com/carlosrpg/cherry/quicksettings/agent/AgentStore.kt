package com.carlosrpg.cherry.quicksettings.agent

import android.content.Context
import com.carlosrpg.cherry.quicksettings.automation.SecurePassword
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * @property enabled the assistant can be started (drawer button, wake phrase).
 * @property wake listen all the time for the wake phrase. Off by default: the microphone stays open.
 * @property wakePhrase the driver's own wake phrase, or several separated by commas; blank = the language's default.
 * @property pauseMs how long the driver must be quiet for a spoken request to count as finished.
 * @property duplex the microphone stays open while the car speaks ([Duplex]), so the driver can speak over an answer.
 * @property overlay while a conversation is under way, a button at the top left that ends it.
 * @property voice the car's sound channel the answers are spoken on: NAVIGATION, ASSISTANT or MEDIA.
 * @property speaker whose voice it is, one of [Gemini.VOICES].
 * @property carVoiceForMessages read messages and announcements out in the car's own built-in voice (local, quick to start)
 *   instead of the conversations' voice. Off by default: on, spoken messages no longer match the conversation voice.
 * @property model the Gemini model id; editable because the ids change every few months.
 * @property answering the models that answered the settings screen's last test, fastest first: where a request goes
 *   when the chosen model is busy.
 * @property hasKey a Gemini API key is stored.
 * @property memories what the assistant was told to keep (preferred apps and the like), by key.
 */
data class AgentConfig(
    val enabled: Boolean = false,
    val wake: Boolean = false,
    val wakePhrase: String = "",
    val pauseMs: Int = DEFAULT_PAUSE_MS,
    val voice: String = "NAVIGATION",
    val speaker: String = Gemini.VOICES.first(),
    val carVoiceForMessages: Boolean = false,
    val duplex: Boolean = false,
    val overlay: Boolean = true,
    val model: String = DEFAULT_MODEL,
    val answering: List<String> = emptyList(),
    val hasKey: Boolean = false,
    val memories: Map<String, String> = emptyMap(),
)

/** Long enough for a breath between words, short enough that the answer does not feel late. */
const val DEFAULT_PAUSE_MS = 800

/** Google's alias for its current light Flash model, so the default does not go stale when a version is retired. */
const val DEFAULT_MODEL = "gemini-flash-lite-latest"

/**
 * The models to try for a request, in order: the chosen one, then the ones that answered the last test, then the
 * default. Which model is refused for "high demand" changes by the minute, so one fixed model fails at random.
 */
fun modelsToTry(config: AgentConfig): List<String> =
    (listOf(config.model.ifBlank { DEFAULT_MODEL }) + config.answering + DEFAULT_MODEL).map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_MODELS_TRIED)

private const val MAX_MODELS_TRIED = 4

/** The assistant's settings and memories. The API key is encrypted at rest and never part of [config]. */
class AgentStore(context: Context) {
    private val prefs = context.getSharedPreferences("agent", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(
        AgentConfig(
            enabled = prefs.getBoolean("enabled", false),
            wake = prefs.getBoolean("wake", false),
            wakePhrase = prefs.getString("wake_phrase", null).orEmpty(),
            pauseMs = prefs.getInt("pause_ms", DEFAULT_PAUSE_MS),
            voice = prefs.getString("voice", null) ?: "NAVIGATION",
            speaker = prefs.getString("speaker", null)?.takeIf { it in Gemini.VOICES } ?: Gemini.VOICES.first(),
            carVoiceForMessages = prefs.getBoolean("car_voice_messages", false),
            duplex = prefs.getBoolean("duplex", false),
            overlay = prefs.getBoolean("overlay", true),
            model = prefs.getString("model", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL,
            answering = prefs.getString("answering", null).orEmpty().split(',').filter { it.isNotBlank() },
            hasKey = SecurePassword.isSet(prefs),
            memories = decodeMemories(prefs.getString("memories", null)),
        )
    )
    val config: StateFlow<AgentConfig> = _config.asStateFlow()

    // Same keystore key as the adb password, in this file's own preferences. Decrypted once: the keystore takes a
    // moment on every read, which a request started by the wake phrase should not wait for.
    @Volatile private var cachedKey: String? = null
    var apiKey: String
        get() = cachedKey ?: SecurePassword.load(prefs).orEmpty().also { cachedKey = it }
        set(value) {
            SecurePassword.save(prefs, value.trim())
            cachedKey = value.trim()
            _config.value = _config.value.copy(hasKey = value.isNotBlank())
        }

    fun update(transform: (AgentConfig) -> AgentConfig) {
        val next = transform(_config.value)
        _config.value = next
        prefs.edit().putBoolean("enabled", next.enabled).putBoolean("wake", next.wake).putString("wake_phrase", next.wakePhrase).putInt("pause_ms", next.pauseMs).putString("voice", next.voice).putString("speaker", next.speaker).putBoolean("car_voice_messages", next.carVoiceForMessages).putBoolean("duplex", next.duplex).putBoolean("overlay", next.overlay).putString("model", next.model.trim()).putString("answering", next.answering.joinToString(","))
            .putString("memories", JSONObject(next.memories).toString()).apply()
    }

    /** Keeps [value] under [key]; a blank value forgets the key. */
    fun remember(key: String, value: String) = update {
        val k = key.trim().lowercase().take(MAX_KEY)
        it.copy(memories = if (value.isBlank()) it.memories - k else (it.memories + (k to value.trim().take(MAX_VALUE))).entries.toList().takeLast(MAX_MEMORIES).associate { e -> e.key to e.value })
    }

    companion object {
        private const val MAX_KEY = 40
        private const val MAX_VALUE = 300
        private const val MAX_MEMORIES = 60

        internal fun decodeMemories(json: String?): Map<String, String> = runCatching {
            val o = JSONObject(json ?: return emptyMap())
            o.keys().asSequence().associateWith { o.getString(it) }
        }.getOrDefault(emptyMap())
    }
}
