package blue.steen.categoryshortcutlauncher.voice

import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** How one Claude call went, for the session recording. */
data class CallStats(
    /** Milliseconds until the first piece of the response arrived. */
    val firstMs: Long,
    /** Milliseconds until the chosen step started to arrive (after any thinking). */
    val toolMs: Long,
    val totalMs: Long,
    val inputTokens: Long,
    val outputTokens: Long,
    val cacheReadTokens: Long,
    val cacheWriteTokens: Long,
    /** The model that actually answered (a fallback can differ from the one asked for). */
    val model: String,
    val stop: String
)

/**
 * The recording of one voice session: a timeline of what happened and when,
 * plus, for every step, what Claude was shown and what it chose. Times are
 * milliseconds since the talk button first went down. Never holds API keys.
 */
class SessionLog(
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    val startedAt: Long = System.currentTimeMillis()
) {
    private val t0 = clock()
    private val events = JSONArray()
    private val steps = JSONArray()
    private val screens = JSONArray()
    private var lastScreen: String? = null
    private var transcript = ""
    private var ending = ""
    private var endedMs = 0L
    var model = ""
    var app = ""

    val now: Long get() = clock() - t0

    @Synchronized
    fun event(type: String, fields: Map<String, Any?> = emptyMap()) {
        val e = JSONObject().put("t", now).put("type", type)
        fields.forEach { (k, v) -> e.put(k, v ?: JSONObject.NULL) }
        events.put(e)
    }

    /** Stores a screen's text once and returns its index; a repeat of the last one is not stored again. */
    @Synchronized
    fun screen(text: String): Int {
        if (text != lastScreen) {
            screens.put(text)
            lastScreen = text
        }
        return screens.length() - 1
    }

    @Synchronized
    fun setTranscript(text: String) {
        transcript = text
    }

    @Synchronized
    fun step(fields: Map<String, Any?>) {
        val s = JSONObject().put("n", steps.length() + 1)
        fields.forEach { (k, v) ->
            s.put(k, when (v) {
                null -> JSONObject.NULL
                is Map<*, *> -> JSONObject(v)
                else -> v
            })
        }
        steps.put(s)
    }

    @Synchronized
    fun end(reason: String) {
        if (ending.isNotEmpty()) return
        ending = reason
        endedMs = now
        event("end", mapOf("reason" to reason))
    }

    @Synchronized
    fun toJson(): JSONObject = JSONObject()
        .put("format", 1)
        .put("startedAt", startedAt)
        .put("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        .put("model", model)
        .put("app", app)
        .put("transcript", transcript)
        .put("ending", ending)
        .put("totalMs", if (ending.isEmpty()) now else endedMs)
        .put("summary", VoiceLogSummary.totals(steps, events))
        .put("events", events)
        .put("steps", steps)
        .put("screens", screens)
}

/** What the settings screen shows for one recording. */
data class VoiceLogSummary(
    val file: File,
    val startedAt: Long,
    val said: String,
    val steps: Int,
    val totalMs: Long,
    /** Where the time went, largest first: label to milliseconds. */
    val parts: List<Pair<String, Long>>,
    val speechLagMs: Long?
) {
    companion object {
        private val PARTS = listOf(
            "settleSpeechMs" to "waiting for speech to settle",
            "captureMs" to "reading the screen",
            "claudeMs" to "Claude",
            "actionMs" to "acting",
            "settleScreenMs" to "waiting for the app"
        )

        /** Adds up each part of the steps' time, and the typical lag between speech and its text. */
        fun totals(steps: JSONArray, events: JSONArray): JSONObject {
            val out = JSONObject()
            for ((key, _) in PARTS) {
                var sum = 0L
                for (i in 0 until steps.length()) sum += steps.getJSONObject(i).optLong(key, 0)
                out.put(key, sum)
            }
            val lags = (0 until events.length())
                .map { events.getJSONObject(it) }
                .filter { it.optString("type") == "words" && it.has("lagMs") }
                .map { it.getLong("lagMs") }
                .sorted()
            if (lags.isNotEmpty()) out.put("speechLagMs", lags[lags.size / 2])
            return out
        }

        fun of(file: File, json: JSONObject): VoiceLogSummary {
            val summary = json.optJSONObject("summary") ?: JSONObject()
            return VoiceLogSummary(
                file = file,
                startedAt = json.optLong("startedAt"),
                said = json.optString("transcript"),
                steps = json.optJSONArray("steps")?.length() ?: 0,
                totalMs = json.optLong("totalMs"),
                parts = PARTS.map { (key, label) -> label to summary.optLong(key, 0) }
                    .filter { it.second > 0 }
                    .sortedByDescending { it.second },
                speechLagMs = if (summary.has("speechLagMs")) summary.getLong("speechLagMs") else null
            )
        }
    }
}

/** Recordings kept on the device, newest first, capped at [KEEP]. */
class VoiceLogStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, DIR)
    private val prefs = context.applicationContext.getSharedPreferences("voice_logs", Context.MODE_PRIVATE)

    fun save(log: SessionLog): File {
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(log.startedAt))
        val file = File(dir, "voice-$stamp.json")
        file.writeText(log.toJson().toString(1))
        files().drop(KEEP).forEach { it.delete() }
        return file
    }

    fun files(): List<File> =
        dir.listFiles { f -> f.name.startsWith("voice-") && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name }
            .orEmpty()

    fun list(): List<VoiceLogSummary> = files().mapNotNull { file ->
        runCatching { VoiceLogSummary.of(file, JSONObject(file.readText())) }.getOrNull()
    }

    fun isUploaded(file: File): Boolean = prefs.getBoolean(file.name, false)

    fun markUploaded(file: File) {
        prefs.edit().putBoolean(file.name, true).apply()
    }

    fun deleteAll() {
        files().forEach { it.delete() }
        prefs.edit().clear().apply()
    }

    companion object {
        const val DIR = "voice-logs"
        const val KEEP = 30
        /** Where uploads go in the Dropbox app folder. */
        const val DROPBOX_DIR = "/voice-logs"
    }
}
