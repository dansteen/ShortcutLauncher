package blue.steen.categoryshortcutlauncher.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

/**
 * Builds the running transcript from the service's messages: settled
 * segments accumulate, and the newest unsettled words ride on the end.
 */
class TranscriptBuffer(initial: String = "") {

    private val settled = StringBuilder(initial.trim())
    private var interim = ""

    /** How far into the audio the latest message reaches, in milliseconds; -1 if unknown. */
    var audioEndMs = -1L
        private set
    /** The words of the latest message alone, and whether they are settled. */
    var lastWords = ""
        private set
    var lastFinal = false
        private set
    /** The service heard the speaker stop: the latest message closes an utterance. */
    var lastSpeechFinal = false
        private set

    val text: String
        get() = listOf(settled.toString(), interim).filter { it.isNotBlank() }.joinToString(" ")

    /** True when the message changed the transcript. */
    fun accept(message: String): Boolean {
        val json = runCatching { JSONObject(message) }.getOrNull() ?: return false
        if (json.optString("type") != "Results") return false
        lastSpeechFinal = false
        val words = json.optJSONObject("channel")
            ?.optJSONArray("alternatives")?.optJSONObject(0)
            ?.optString("transcript").orEmpty().trim()
        val before = text
        if (json.has("start") && json.has("duration")) {
            audioEndMs = ((json.optDouble("start") + json.optDouble("duration")) * 1000).toLong()
        }
        lastWords = words
        lastFinal = json.optBoolean("is_final")
        lastSpeechFinal = json.optBoolean("speech_final")
        if (json.optBoolean("is_final")) {
            if (words.isNotEmpty()) {
                if (settled.isNotEmpty()) settled.append(' ')
                settled.append(words)
            }
            interim = ""
        } else {
            interim = words
        }
        return text != before
    }
}

/**
 * Streams the microphone to Deepgram and reports the transcript as it
 * forms. Audio captured before the connection is up is held and sent once
 * it opens, so the first words are not lost.
 */
class Transcriber(
    private val apiKey: String,
    carryOver: String,
    private val onTranscript: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onFinished: () -> Unit,
    /** Names the recogniser should expect to hear (app names), most important first. */
    private val keyterms: List<String> = emptyList(),
    /** The speaker stopped talking for a moment; the microphone is still open. */
    private val onPause: () -> Unit = {},
    /** Timeline points for the session recording; may be called from any thread. */
    private val onEvent: (String, Map<String, Any?>) -> Unit = { _, _ -> }
) {
    private val main = Handler(Looper.getMainLooper())
    private val buffer = TranscriptBuffer(carryOver)
    private val pending = ArrayDeque<ByteArray>()
    private val lock = Any()
    @Volatile private var recording = false
    @Volatile private var open = false
    @Volatile private var finished = false
    @Volatile private var micStartedAt = 0L
    private var socket: WebSocket? = null

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    @SuppressLint("MissingPermission")
    fun start() {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, CHUNK_BYTES * 8)
            ).also { check(it.state == AudioRecord.STATE_INITIALIZED) }
        } catch (e: Exception) {
            fail("The microphone is not available. Check the permission in Voice settings.")
            return
        }
        recording = true
        thread(name = "voice-mic") {
            val chunk = ByteArray(CHUNK_BYTES)
            try {
                recorder.startRecording()
                micStartedAt = SystemClock.elapsedRealtime()
                onEvent("mic_started", emptyMap())
                while (recording) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read <= 0) continue
                    val copy = chunk.copyOf(read)
                    synchronized(lock) {
                        if (open) socket?.send(copy.toByteString()) else pending.addLast(copy)
                    }
                }
            } catch (e: Exception) {
                fail("Recording stopped: ${e.message}")
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
                // Ask for the last words to be settled, then close.
                // (If the connection is not up yet, onOpen does this after the held audio.)
                synchronized(lock) {
                    if (open) {
                        socket?.send("{\"type\":\"Finalize\"}")
                        socket?.send("{\"type\":\"CloseStream\"}")
                    }
                }
            }
        }
        connect(keyterms)
    }

    private fun connect(terms: List<String>) {
        val request = Request.Builder()
            .url(listenUrl(terms))
            .header("Authorization", "Token $apiKey")
            .build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(lock) {
                    val held = pending.size
                    while (pending.isNotEmpty()) webSocket.send(pending.removeFirst().toByteString())
                    open = true
                    onEvent("deepgram_connected", mapOf("heldAudioMs" to held * 50))
                    if (!recording) {
                        webSocket.send("{\"type\":\"Finalize\"}")
                        webSocket.send("{\"type\":\"CloseStream\"}")
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val changed = synchronized(buffer) { buffer.accept(text) }
                val paused = synchronized(buffer) { buffer.lastSpeechFinal && buffer.text.isNotBlank() }
                if (changed) {
                    val (words, final, audioEnd) = synchronized(buffer) {
                        Triple(buffer.lastWords, buffer.lastFinal, buffer.audioEndMs)
                    }
                    val fields = mutableMapOf<String, Any?>("text" to words, "final" to final)
                    // Lag: how long after the words were spoken their text arrived.
                    if (audioEnd >= 0 && micStartedAt > 0) {
                        fields["lagMs"] = SystemClock.elapsedRealtime() - micStartedAt - audioEnd
                    }
                    onEvent("words", fields)
                }
                if (changed) {
                    val now = synchronized(buffer) { buffer.text }
                    main.post { if (!finished) onTranscript(now) }
                }
                if (paused) main.post { if (!finished && recording) onPause() }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onEvent("deepgram_closed", emptyMap())
                finish()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val why = when (response?.code) {
                    401, 403 -> "Deepgram rejected the API key."
                    402 -> "The Deepgram account has no credit."
                    null -> "Could not reach Deepgram: ${t.message ?: t.javaClass.simpleName}"
                    else -> "Deepgram error ${response.code}."
                }
                // The expected-words list is an extra: if the service turns the request
                // down with it, connect again without. No audio has been sent yet.
                if (response?.code == 400 && terms.isNotEmpty() && !open && !finished) {
                    onEvent("deepgram_keyterms_rejected", mapOf("count" to terms.size))
                    connect(emptyList())
                    return
                }
                // After release, a dropped connection just ends the listening.
                onEvent("deepgram_failed", mapOf("why" to why))
                if (response != null || recording) fail(why) else finish()
            }
        })
    }

    /** The talk button was released: stop recording and let the last words arrive. */
    fun stop() {
        recording = false
        // If the connection never closes on its own, do not leave the session hanging.
        main.postDelayed({ finish() }, 2500)
    }

    /** Drop everything now, without waiting for the last words. */
    fun cancel() {
        finished = true
        recording = false
        runCatching { socket?.cancel() }
    }

    val transcript: String get() = synchronized(buffer) { buffer.text }

    private fun fail(message: String) {
        recording = false
        main.post {
            if (finished) return@post
            finished = true
            runCatching { socket?.cancel() }
            onError(message)
        }
    }

    private fun finish() {
        main.post {
            if (finished) return@post
            finished = true
            recording = false
            onFinished()
        }
    }

    internal companion object {
        const val SAMPLE_RATE = 16000
        /** 50 ms of 16-bit mono audio. */
        const val CHUNK_BYTES = 1600
        /** Silence after speech that counts as the speaker pausing. */
        const val PAUSE_MS = 600

        fun listenUrl(keyterms: List<String>): String =
            "wss://api.deepgram.com/v1/listen?model=nova-3&encoding=linear16" +
                "&sample_rate=$SAMPLE_RATE&channels=1&interim_results=true&punctuate=true&numerals=true" +
                "&endpointing=$PAUSE_MS" +
                keyterms.joinToString("") { "&keyterm=" + java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
    }
}
