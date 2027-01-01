package blue.steen.categoryshortcutlauncher.voice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The models the step-by-step decisions can run on, fastest last. */
enum class VoiceModel(val id: String, val title: String, val note: String) {
    OPUS("claude-opus-5-6", "Claude Opus 5.6", "Best judgment, slowest"),
    SONNET("claude-sonnet-5-6", "Claude Sonnet 5.6", "Faster, still strong"),
    HAIKU("claude-haiku-5-5", "Claude Haiku 5.5", "Fastest, least careful");

    companion object {
        fun of(id: String?): VoiceModel = entries.firstOrNull { it.id == id } ?: OPUS
    }
}

data class VoiceConfig(
    val enabled: Boolean,
    val anthropicKey: String,
    val deepgramKey: String,
    val model: VoiceModel,
    /** Talk button position, as a percentage of the free screen space. */
    val buttonXPercent: Int,
    val buttonYPercent: Int,
    /** Keep a recording of each session on this device for debugging. */
    val recordSessions: Boolean = false,
    /** Haiku only: answer without thinking first. Faster, possibly less careful. */
    val skipThinking: Boolean = false
) {
    val ready: Boolean get() = enabled && anthropicKey.isNotBlank() && deepgramKey.isNotBlank()
}

/**
 * Voice control preferences. The two API keys stay on this device, in the
 * app's private storage; they are never part of settings sync.
 */
class VoiceSettings private constructor(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("voice", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val config: StateFlow<VoiceConfig> = state

    private fun read() = VoiceConfig(
        enabled = prefs.getBoolean("enabled", false),
        anthropicKey = prefs.getString("anthropic_key", "") ?: "",
        deepgramKey = prefs.getString("deepgram_key", "") ?: "",
        model = VoiceModel.of(prefs.getString("model", null)),
        buttonXPercent = prefs.getInt("button_x", 96),
        buttonYPercent = prefs.getInt("button_y", 62),
        recordSessions = prefs.getBoolean("record_sessions", false),
        skipThinking = prefs.getBoolean("skip_thinking", false)
    )

    fun update(change: (VoiceConfig) -> VoiceConfig) {
        val next = change(state.value)
        prefs.edit()
            .putBoolean("enabled", next.enabled)
            .putString("anthropic_key", next.anthropicKey.trim())
            .putString("deepgram_key", next.deepgramKey.trim())
            .putString("model", next.model.id)
            .putInt("button_x", next.buttonXPercent.coerceIn(0, 100))
            .putInt("button_y", next.buttonYPercent.coerceIn(0, 100))
            .putBoolean("record_sessions", next.recordSessions)
            .putBoolean("skip_thinking", next.skipThinking)
            .apply()
        state.value = read()
    }

    /** Apps opened by voice, most recent first; they lead the recogniser's expected words. */
    fun usedApps(): List<String> =
        (prefs.getString("used_apps", "") ?: "").split('\n').filter { it.isNotBlank() }

    fun noteUsedApp(name: String) {
        val next = (listOf(name.trim()) + usedApps()).filter { it.isNotBlank() }.distinct().take(USED_APPS)
        prefs.edit().putString("used_apps", next.joinToString("\n")).apply()
    }

    /** Names typed into settings, one per line or separated by commas. */
    fun manualNames(): String = prefs.getString("names", "") ?: ""

    fun setManualNames(text: String) = prefs.edit().putString("names", text).apply()

    /** Names picked up from finished instructions, most recent first. */
    fun learnedNames(): List<String> =
        (prefs.getString("learned_names", "") ?: "").split('\n').filter { it.isNotBlank() }

    fun noteNames(names: List<String>) {
        if (names.isEmpty()) return
        val next = (names + learnedNames()).distinctBy { it.lowercase() }.take(LEARNED_NAMES)
        prefs.edit().putString("learned_names", next.joinToString("\n")).apply()
    }

    fun forgetLearnedNames() = prefs.edit().remove("learned_names").apply()

    /** What the model noted about how apps behave, newest first: app name and one sentence. */
    fun appNotes(): List<Pair<String, String>> =
        (prefs.getString("app_notes", "") ?: "").split('\n').mapNotNull { line ->
            val cut = line.indexOf('\t')
            if (cut <= 0 || cut == line.length - 1) null else line.substring(0, cut) to line.substring(cut + 1)
        }

    fun noteApps(notes: List<Pair<String, String>>) {
        if (notes.isEmpty()) return
        saveAppNotes(VoiceGuard.mergeAppNotes(appNotes(), notes))
    }

    /** Forgets the notes about [app], or about every app when it is null. */
    fun forgetAppNotes(app: String? = null) {
        if (app == null) prefs.edit().remove("app_notes").apply()
        else saveAppNotes(appNotes().filterNot { it.first.equals(app, ignoreCase = true) })
    }

    private fun saveAppNotes(notes: List<Pair<String, String>>) =
        prefs.edit().putString("app_notes", notes.joinToString("\n") { "${it.first}\t${it.second}" }).apply()

    /** Every name known, the ones typed in by hand first. */
    fun names(): List<String> =
        (VoiceGuard.parseNames(manualNames()) + learnedNames()).distinctBy { it.lowercase() }

    companion object {
        private const val LEARNED_NAMES = 40
        private const val USED_APPS = 30
        @Volatile private var instance: VoiceSettings? = null
        fun get(context: Context): VoiceSettings =
            instance ?: synchronized(this) {
                instance ?: VoiceSettings(context).also { instance = it }
            }
    }
}
