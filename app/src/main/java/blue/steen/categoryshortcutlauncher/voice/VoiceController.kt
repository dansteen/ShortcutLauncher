package blue.steen.categoryshortcutlauncher.voice

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "VoiceController"
private const val DEBUG_TAG = "VoiceDebug"
private const val DEBUG_ACTION = "blue.steen.categoryshortcutlauncher.VOICE_DEBUG"

/**
 * Voice control. A tap on the talk button starts listening and a second tap
 * stops; speech streams to a live transcript, and while the user is still
 * speaking the agent reads the screen and carries out the instruction step
 * by step in the real apps. Pressing and holding the button stops and
 * dismisses whatever is going on; dragging it moves it.
 */
class VoiceController(
    private val service: AccessibilityService,
    private val scope: CoroutineScope
) {
    private val settings = VoiceSettings.get(service)
    private val agent = VoiceAgent()
    private val actions = VoiceActions(service).also { it.avoid = { buttonRect() } }
    private val logs = VoiceLogStore(service)
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density get() = service.resources.displayMetrics.density

    private var config: VoiceConfig = settings.config.value
    private var hidden = false

    private var button: TextView? = null
    private var buttonParams: WindowManager.LayoutParams? = null
    private var strip: LinearLayout? = null
    private var transcriptView: TextView? = null
    private var stepsView: TextView? = null
    private var highlight: HighlightView? = null

    private class Session(
        val starting: ScreenSnapshot,
        val apps: List<String>,
        val defaults: Map<String, String>,
        val names: List<String>,
        var appNotes: List<Pair<String, String>> = emptyList()
    ) {
        var transcript = ""
        var speaking = false
        var transcriber: Transcriber? = null
        val steps = mutableListOf<StepRecord>()
        /** Lines for the progress strip. */
        val shown = mutableListOf<String>()
        var status = ""
        /** Bumped whenever the transcript or speaking state has settled into something new. */
        var version = 0
        var decidedVersion = -1
        /** A step just ran, so the next one should be chosen without waiting for more speech. */
        var followUp = false
        var finished = false
        var stepCount = 0
        /** The recording of this session, when recording is switched on. */
        var log: SessionLog? = null
        /** How long the newest words were held before being acted on. */
        var settledAfterMs = 0L
        var trigger = "speech"
        var lastHeardAt = 0L
        /** The user went quiet with the microphone still open; cleared by their next words. */
        var paused = false
        /** "Look again" steps in a row that found the screen no different. */
        var sameLooks = 0
        /** What the model chose to remember from screens that have since changed. */
        val notes = mutableListOf<String>()
        /** The model waited straight after its own step and is being asked once whether it meant to. */
        var nudge = false
        var nudged = false
        /** Answers in a row that did nothing (wait, or done again); many means nobody is giving an instruction. */
        var idleAnswers = 0
        /** Whether the answer before this one was also "done". */
        var finished0 = false
        /** When a step last did something, or listening began. */
        var lastActedAt = SystemClock.elapsedRealtime()
        /** The last thing tapped that left the screen unchanged; tapping it again touches the screen instead. */
        var deadTap: String? = null
        /** Steps this session may take; test runs get fewer. */
        var maxSteps = MAX_STEPS
    }

    private var session: Session? = null
    /** Installed app names, refreshed in the background so a session never waits for them. */
    @Volatile private var apps: List<String> = emptyList()
    @Volatile private var defaults: Map<String, String> = emptyMap()
    private var loop: Job? = null
    private var debounce: Job? = null
    private var dismiss: Job? = null
    private var silence: Job? = null
    private var pauseWatch: Job? = null
    private var testLimit: Job? = null

    private fun refreshApps() {
        scope.launch(Dispatchers.IO) {
            runCatching { actions.appNames() }.onSuccess { apps = it }
            runCatching { actions.defaultApps() }.onSuccess { defaults = it }
        }
    }

    /**
     * Test hook for a development machine: runs one step, or reads the screen,
     * on request. Only the adb shell can send it (it must hold DUMP), so no
     * other app on the phone can drive this.
     */
    private val debugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            scope.launch {
                val tool = intent.getStringExtra("tool") ?: "read"
                val screen = ScreenReader.capture(service)
                val args = HashMap<String, Any?>()
                @Suppress("DEPRECATION")
                intent.extras?.let { extras -> extras.keySet().forEach { args[it] = extras.get(it) } }
                val result = when (tool) {
                    "read" -> "${screen.lines.size} nodes"
                    "restore" -> "restored ${actions.restoreScrolls()}"
                    "keep" -> { actions.keepScrolls(); "kept" }
                    "apps" -> "defaults ${actions.defaultApps()} apps ${actions.appNames().size}"
                    "say" -> {
                        debugSay(
                            intent.getStringExtra("text").orEmpty(),
                            intent.getIntExtra("words", 3),
                            intent.getIntExtra("beatMs", 900).toLong(),
                            intent.getBooleanExtra("stop", true),
                            intent.getIntExtra("limitS", 60) * 1000L,
                            intent.getIntExtra("maxSteps", DEBUG_MAX_STEPS)
                        )
                        "saying"
                    }
                    "stop" -> { session?.let { listeningFinished(it) }; "stopped listening" }
                    "dismiss" -> { endSession("dismissed by test"); "dismissed" }
                    "status" -> session?.let {
                        "speaking=${it.speaking} finished=${it.finished} busy=${loop?.isActive == true} " +
                            "steps=${it.stepCount} status=${it.status}"
                    } ?: "no session"
                    else -> actions.run(Decision(tool, args, 0), screen)
                }
                Log.i(DEBUG_TAG, "RESULT $tool: $result")
                if (tool == "read") screen.text.lines().forEach { Log.i(DEBUG_TAG, "| $it") }
                Log.i(DEBUG_TAG, "END")
            }
        }
    }

    fun start() {
        runCatching {
            ContextCompat.registerReceiver(
                service, debugReceiver, IntentFilter(DEBUG_ACTION),
                Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
            )
        }
        refreshApps()
        scope.launch {
            settings.config.collect {
                config = it
                if (!it.ready) endSession("voice control switched off")
                placeButton()
            }
        }
    }

    /** Lock screen, screen off: nothing of ours stays up and nothing keeps running. */
    fun setHidden(value: Boolean) {
        if (hidden == value) return
        hidden = value
        if (value) endSession("screen locked or off")
        placeButton()
    }

    fun relayout() = placeButton()

    fun destroy() {
        runCatching { service.unregisterReceiver(debugReceiver) }
        endSession("service stopped")
        button?.let { runCatching { windowManager.removeView(it) } }
        button = null
        buttonParams = null
    }

    // ------------------------------------------------------------ talk button

    @SuppressLint("ClickableViewAccessibility")
    private fun placeButton() {
        button?.let { runCatching { windowManager.removeView(it) } }
        button = null
        buttonParams = null
        if (!config.ready || hidden) return
        val size = (52 * density).toInt()
        val view = TextView(service).apply {
            text = "🎤"
            textSize = 22f
            gravity = Gravity.CENTER
        }
        val bounds = screenBounds()
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (bounds.width() - size) * config.buttonXPercent / 100
            y = (bounds.height() - size) * config.buttonYPercent / 100
            fullScreen()
        }
        var pressedAt = 0L
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moving = false
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressedAt = SystemClock.elapsedRealtime()
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moving = false
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    // Dragging moves the button and changes nothing else.
                    if (!moving && hypot(dx, dy) > DRAG_DP * density) {
                        moving = true
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    if (moving) {
                        val area = screenBounds()
                        params.x = (startX + dx).toInt().coerceIn(0, max(0, area.width() - size))
                        params.y = (startY + dy).toInt().coerceIn(0, max(0, area.height() - size))
                        runCatching { windowManager.updateViewLayout(v, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moving) {
                        moving = false
                        val area = screenBounds()
                        val x = VoiceControllerMath.percent(params.x, area.width() - size)
                        val y = VoiceControllerMath.percent(params.y, area.height() - size)
                        settings.update { it.copy(buttonXPercent = x, buttonYPercent = y) }
                    } else {
                        when (VoiceControllerMath.press(
                            SystemClock.elapsedRealtime() - pressedAt, session?.speaking == true
                        )) {
                            Press.DISMISS -> endSession("stopped by press and hold")
                            Press.STOP_LISTENING -> {
                                session?.log?.event("tap_to_stop")
                                stopListening()
                            }
                            Press.START_LISTENING -> startListening()
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    // A touch the system took away (for example by a simulated touch) is not a tap.
                    if (moving) {
                        moving = false
                        placeButton()
                    }
                }
            }
            true
        }
        try {
            windowManager.addView(view, params)
            button = view
            buttonParams = params
            paintButton()
        } catch (e: Exception) {
            Log.w(TAG, "could not add talk button", e)
        }
    }

    private fun paintButton() {
        val s = session
        val color = when {
            s?.speaking == true -> 0xD0D32F2F.toInt()
            loop?.isActive == true -> 0xD0F9A825.toInt()
            else -> 0x806750A4.toInt()
        }
        button?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke((2 * density).toInt(), 0xC0FFFFFF.toInt())
        }
    }

    private fun buttonRect(): Rect? {
        val p = buttonParams ?: return null
        if (button == null) return null
        return Rect(p.x, p.y, p.x + p.width, p.y + p.height)
    }

    // --------------------------------------------------------------- listening

    private fun newSession(alwaysRecord: Boolean = false): Session {
        session?.let { closeLog(it, "replaced by a new session") }
        val started = SystemClock.elapsedRealtime()
        val log = if (config.recordSessions || alwaysRecord) SessionLog() else null
        val screen = ScreenReader.capture(service)
        val s = Session(screen, apps, defaults, settings.names(), settings.appNotes())
        if (log != null) {
            log.model = config.model.id +
                if (config.model == VoiceModel.HAIKU && config.skipThinking) " (thinking off)" else ""
            log.app = screen.appPackage
            log.event(
                "tap_to_talk",
                mapOf(
                    "startingScreen" to log.screen(screen.text),
                    "captureMs" to SystemClock.elapsedRealtime() - started,
                    "nodes" to screen.lines.size,
                    "chars" to screen.text.length,
                    "windowsRead" to screen.windowsRead,
                    "ownWindowsSkipped" to screen.windowsSkipped,
                    "installedApps" to s.apps.size,
                    "defaultApps" to s.defaults,
                    "knownNames" to s.names.size
                )
            )
            s.log = log
        }
        session = s
        return s
    }

    /** Finishes the session's recording and writes it to the device. */
    private fun closeLog(s: Session, reason: String) {
        val log = s.log ?: return
        s.log = null
        log.setTranscript(s.transcript)
        log.end(reason)
        scope.launch(Dispatchers.IO) {
            runCatching { logs.save(log) }.onFailure { Log.w(TAG, "could not save the recording", it) }
        }
    }

    private fun startListening() {
        dismiss?.cancel()
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val s = newSession()
            s.log?.event("microphone_not_allowed")
            s.status = "Allow the microphone in Settings → Voice control first."
            s.finished = true
            render()
            dismissLater(5000)
            return
        }
        var s = session
        if (s == null || s.finished) {
            loop?.cancel()
            clearHighlight()
            s = newSession()
        } else {
            s.log?.event("tap_to_talk", mapOf("resumed" to true))
        }
        s.transcriber?.cancel()
        s.speaking = true
        s.status = LISTENING
        s.lastHeardAt = SystemClock.elapsedRealtime()
        s.paused = false
        val current = s
        val keyterms = VoiceGuard.keyterms(s.names, settings.usedApps(), s.defaults.values, s.apps)
        // Nobody is holding the button down any more, so a forgotten microphone must stop itself.
        silence?.cancel()
        current.lastActedAt = SystemClock.elapsedRealtime()
        silence = scope.launch {
            while (session === current && current.speaking) {
                delay(1000)
                val now = SystemClock.elapsedRealtime()
                if (now - current.lastHeardAt > SILENCE_MS && current.speaking) {
                    current.log?.event("stopped_listening_after_silence")
                    stopListening()
                } else if (now - current.lastActedAt > NO_INSTRUCTION_MS && current.speaking) {
                    // Talk that never becomes an instruction: the microphone was probably left on by mistake.
                    current.log?.event("stopped_listening_no_instruction")
                    stopListening()
                }
            }
        }
        // Speech after a pause continues the same instruction (for example, dictating a reply).
        val carryOver = if (s.transcript.isBlank()) "" else s.transcript + " [the user paused, then went on:]"
        val transcriber = Transcriber(
            apiKey = config.deepgramKey,
            carryOver = carryOver,
            onTranscript = { text -> heard(current, text) },
            onError = { message ->
                if (session === current) {
                    current.speaking = false
                    current.finished = true
                    current.status = message
                    current.log?.event("transcription_error", mapOf("message" to message))
                    loop?.cancel()
                    render()
                    dismissLater(6000)
                }
            },
            onFinished = { listeningFinished(current) },
            keyterms = keyterms,
            onPause = { paused(current, "recogniser") },
            onEvent = { name, fields -> current.log?.event(name, fields) }
        )
        current.log?.event("expected_words", mapOf("count" to keyterms.size))
        s.transcriber = transcriber
        transcriber.start()
        render()
    }

    /** The transcript grew or changed. */
    private fun heard(current: Session, text: String) {
        if (session !== current) return
        current.transcript = text
        current.lastHeardAt = SystemClock.elapsedRealtime()
        current.paused = false
        current.log?.setTranscript(text)
        render()
        settleSoon(current)
        // The recogniser normally reports a pause itself; this covers the times it does not.
        pauseWatch?.cancel()
        pauseWatch = scope.launch {
            delay(PAUSE_FALLBACK_MS)
            paused(current, "quiet")
        }
    }

    /** The microphone is off and the last words are in. */
    private fun listeningFinished(current: Session) {
        if (session !== current || !current.speaking) return
        current.speaking = false
        debounce?.cancel()
        current.version++
        current.trigger = "release"
        current.settledAfterMs = 0
        current.log?.event("listening_finished")
        render()
        kick()
    }

    /**
     * Test hook: an instruction arrives as typed words instead of speech, a
     * few at a time at talking pace, then a pause, and optionally the stop
     * tap. Everything after the words (deciding, acting, recording) is the
     * real thing. Always recorded, so the run can be read back afterwards.
     */
    private fun debugSay(
        text: String, wordsPerBeat: Int, beatMs: Long, thenStop: Boolean, limitMs: Long, maxSteps: Int
    ) {
        dismiss?.cancel()
        var s = session
        if (s == null || s.finished) {
            loop?.cancel()
            clearHighlight()
            s = newSession(alwaysRecord = true)
        }
        s.transcriber?.cancel()
        s.transcriber = null
        s.speaking = true
        s.paused = false
        s.status = LISTENING
        val current = s
        // A test must not be able to run up a bill: it gets a fixed number of steps and a hard stop.
        current.maxSteps = maxSteps.coerceIn(1, MAX_STEPS)
        testLimit?.cancel()
        testLimit = scope.launch {
            delay(limitMs.coerceIn(5_000, DEBUG_LIMIT_MAX_MS))
            if (session === current) endSession("test time limit reached")
        }
        current.log?.event(
            "typed_instruction",
            mapOf("words" to text.split(' ').size, "limitMs" to limitMs, "maxSteps" to current.maxSteps)
        )
        val before = if (current.transcript.isBlank()) "" else current.transcript + " [the user paused, then went on:] "
        render()
        scope.launch {
            val words = text.trim().split(' ').filter { it.isNotBlank() }
            var said = 0
            while (said < words.size && session === current) {
                delay(beatMs)
                said = minOf(words.size, said + wordsPerBeat)
                heard(current, before + words.take(said).joinToString(" "))
            }
            delay(Transcriber.PAUSE_MS.toLong())
            paused(current, "typed")
            if (thenStop) {
                delay(DEBUG_STOP_AFTER_MS)
                listeningFinished(current)
            }
        }
    }

    private fun stopListening() {
        val s = session ?: return
        if (!s.speaking) return
        s.status = "Finishing…"
        s.transcriber?.stop()
        render()
    }

    /**
     * The user stopped talking with the microphone still open. Whatever was
     * decided while they were mid-sentence is asked again, this time knowing
     * the sentence is over, so the work does not sit waiting for the next tap.
     */
    private fun paused(s: Session, source: String) {
        if (session !== s || !s.speaking || s.paused || s.transcript.isBlank()) return
        s.paused = true
        s.log?.event("pause", mapOf("source" to source))
        // Words still being held will be acted on in a moment and will carry the pause with them.
        if (debounce?.isActive == true) return
        s.trigger = "pause"
        s.version++
        kick()
    }

    /** Act on new words once they have held still for a moment. */
    private fun settleSoon(s: Session) {
        debounce?.cancel()
        debounce = scope.launch {
            val heard = SystemClock.elapsedRealtime()
            delay(SETTLE_SPEECH_MS)
            // After a run of answers that did nothing, only a pause is worth another question.
            if (session === s && VoiceControllerMath.holdForPause(s.idleAnswers, s.paused, s.speaking)) return@launch
            if (session === s) {
                s.trigger = "speech"
                s.settledAfterMs = SystemClock.elapsedRealtime() - heard
                s.version++
                kick()
            }
        }
    }

    // --------------------------------------------------------------- the loop

    private fun kick() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            try {
                runSteps()
            } finally {
                paintButton()
            }
        }
        paintButton()
    }

    private suspend fun runSteps() {
        while (scope.isActive) {
            val s = session ?: return
            if (s.version == s.decidedVersion && !s.followUp) return
            val version = s.version
            s.followUp = false
            if (s.transcript.isBlank()) {
                s.decidedVersion = version
                if (!s.speaking) {
                    s.status = "Didn't catch anything."
                    s.finished = true
                    render()
                    dismissLater(3000)
                }
                return
            }
            if (s.stepCount >= s.maxSteps) {
                s.status = "Stopped after ${s.maxSteps} steps."
                s.finished = true
                render()
                dismissLater(8000)
                return
            }
            val log = s.log
            val entry = linkedMapOf<String, Any?>(
                "at" to log?.now,
                "trigger" to s.trigger,
                "settleSpeechMs" to s.settledAfterMs,
                "transcript" to s.transcript,
                "stillSpeaking" to s.speaking,
                "paused" to (s.speaking && s.paused)
            )
            s.settledAfterMs = 0
            s.trigger = "followup"
            val captureStarted = SystemClock.elapsedRealtime()
            val screen = ScreenReader.capture(service)
            entry["captureMs"] = SystemClock.elapsedRealtime() - captureStarted
            entry["screen"] = log?.screen(screen.text)
            entry["nodes"] = screen.lines.size
            entry["chars"] = screen.text.length
            entry["windowsRead"] = screen.windowsRead
            entry["ownWindowsSkipped"] = screen.windowsSkipped
            s.status = "Thinking…"
            render()
            val asked = SystemClock.elapsedRealtime()
            val decision = try {
                agent.decide(
                    config,
                    DecisionInput(
                        transcript = s.transcript,
                        stillSpeaking = s.speaking,
                        startingScreen = s.starting.text,
                        currentScreen = screen.text.takeIf { it != s.starting.text },
                        steps = s.steps.toList(),
                        apps = s.apps,
                        defaults = s.defaults,
                        paused = s.speaking && s.paused,
                        names = s.names,
                        appNotes = s.appNotes,
                        notes = s.notes.toList(),
                        nudge = s.nudge
                    )
                )
            } catch (e: VoiceAgentException) {
                if (session !== s) return
                s.status = e.message ?: "Something went wrong."
                entry["claudeMs"] = SystemClock.elapsedRealtime() - asked
                entry["error"] = s.status
                log?.step(entry)
                s.finished = true
                s.transcriber?.cancel()
                s.speaking = false
                render()
                dismissLater(8000)
                return
            }
            // Stopped while Claude was answering; that recording is already closed.
            if (session !== s) return
            entry["claudeMs"] = decision.elapsedMs
            decision.stats?.let { c ->
                entry["claude"] = mapOf(
                    "firstMs" to c.firstMs, "toolMs" to c.toolMs, "totalMs" to c.totalMs,
                    "inputTokens" to c.inputTokens, "outputTokens" to c.outputTokens,
                    "cacheReadTokens" to c.cacheReadTokens, "cacheWriteTokens" to c.cacheWriteTokens,
                    "model" to c.model, "stop" to c.stop
                )
            }
            entry["tool"] = decision.tool
            entry["args"] = decision.args
            decision.note?.let { note ->
                s.notes += note.take(NOTE_CHARS)
                while (s.notes.size > NOTES_KEPT) s.notes.removeAt(0)
            }
            s.decidedVersion = version
            s.finished0 = s.finished
            s.finished = false
            val seconds = "%.1fs".format(decision.elapsedMs / 1000.0)
            if (decision.tool != "look_again") s.sameLooks = 0
            val afterOwnStep = entry["trigger"] == "followup"
            val wasNudge = s.nudge
            s.nudge = false
            if (wasNudge) entry["nudged"] = true
            if (decision.tool != "wait") s.nudged = false
            if (decision.tool == "wait" || (decision.tool == "done" && s.finished0)) s.idleAnswers++
            else {
                if (decision.tool != "done") s.idleAnswers = 0
                s.lastActedAt = SystemClock.elapsedRealtime()
            }
            when (decision.tool) {
                "wait" -> {
                    log?.step(entry)
                    // Stopping to listen in the middle of its own work is nearly always a slip: ask once more.
                    if (afterOwnStep && !s.nudged) {
                        s.nudged = true
                        s.nudge = true
                        s.followUp = true
                        continue
                    }
                    s.status = if (s.speaking) LISTENING else "Tap to continue · hold to dismiss"
                    render()
                    if (!s.speaking && s.version == version) dismissLater(IDLE_MS)
                }
                "done" -> {
                    // Names used in this instruction, as the screen spelled them, for next time.
                    val learned = VoiceGuard.cleanNames(decision.args["names"] as? List<*>, s.apps)
                    settings.noteNames(learned)
                    entry["namesLearned"] = learned.size
                    // What it found out about the apps it used, for the next session.
                    val appNotes = VoiceGuard.cleanAppNotes(decision.args["app_notes"] as? List<*>, s.apps)
                    settings.noteApps(appNotes)
                    // Later answers in this session see them too, so the same thing is not noted twice.
                    if (appNotes.isNotEmpty()) s.appNotes = settings.appNotes()
                    entry["appNotesLearned"] = appNotes.size
                    // Anything scrolled just to look around goes back where it was.
                    if (!s.speaking) entry["scrollsRestored"] = actions.restoreScrolls()
                    log?.step(entry)
                    s.finished = true
                    s.status = decision.string("summary")?.takeIf { it.isNotBlank() } ?: "Done."
                    render()
                    if (!s.speaking) dismissLater(8000)
                }
                "look_again" -> {
                    s.stepCount++
                    s.followUp = true
                    s.status = "Waiting for the screen…"
                    render()
                    delay(LOOK_AGAIN_MS)
                    // Each call starts from scratch, so the outcome has to be written down
                    // or the same look is asked for again and again.
                    val changed = ScreenReader.capture(service).text != screen.text
                    s.sameLooks = if (changed) 0 else s.sameLooks + 1
                    val result = VoiceControllerMath.lookResult(changed, s.sameLooks)
                    if (s.steps.lastOrNull()?.tool == "look_again") s.steps.removeAt(s.steps.lastIndex)
                    s.steps += StepRecord("look_again", decision.label, result)
                    entry["settleScreenMs"] = LOOK_AGAIN_MS
                    entry["result"] = result
                    log?.step(entry)
                }
                "highlight" -> {
                    val id = decision.int("id") ?: -1
                    val line = screen.line(id)
                    val rect = screen.boundsOf(id)
                    val result = when {
                        line == null || rect == null -> "failed: no such node on this screen"
                        line.offscreen || rect.isEmpty -> "ok, but it is off screen so the user cannot see the outline"
                        else -> {
                            showHighlight(rect)
                            // The user is being shown this, so the page stays where it is.
                            actions.keepScrolls()
                            "ok"
                        }
                    }
                    entry["result"] = result
                    entry["target"] = line?.let { ScreenFormat.line(it).trim() }
                    log?.step(entry)
                    record(s, decision, result, seconds)
                }
                else -> {
                    clearHighlight()
                    // Show what is about to be acted on, so no separate step is spent pointing at it.
                    decision.int("id")?.let { id ->
                        val rect = screen.boundsOf(id)
                        if (rect != null && !rect.isEmpty && screen.line(id)?.offscreen == false) showHighlight(rect)
                    }
                    // Leaving this app: first put back anything scrolled only to look around.
                    if (decision.tool == "open_app" || decision.tool == "home") {
                        entry["scrollsRestored"] = actions.restoreScrolls()
                    }
                    val acted = SystemClock.elapsedRealtime()
                    val aimed = decision.int("id")?.let { screen.line(it) }?.let { ScreenFormat.line(it).trim() }
                    val pressing = decision.tool == "tap" || decision.tool == "long_press"
                    actions.touchNext = decision.tool == "tap" && aimed != null && aimed == s.deadTap
                    if (!pressing || aimed != s.deadTap) s.deadTap = null
                    val result = actions.run(decision, screen)
                    if (decision.tool == "open_app" && result.startsWith("ok: opened ")) {
                        settings.noteUsedApp(result.removePrefix("ok: opened "))
                    }
                    entry["actionMs"] = SystemClock.elapsedRealtime() - acted
                    entry["result"] = result
                    entry["target"] = decision.int("id")?.let { screen.line(it) }?.let { ScreenFormat.line(it).trim() }
                    record(s, decision, result, seconds)
                    // Let the app react before the next decision: wait until the screen stops changing.
                    val settling = SystemClock.elapsedRealtime()
                    try {
                        if (decision.tool != "copy" && result.startsWith("ok")) settle(screen.text)
                        // A press the app accepted and then ignored looks like success unless it is checked.
                        if (pressing && result.startsWith("ok")) {
                            val same = ScreenReader.capture(service).text == screen.text
                            val outcome = VoiceControllerMath.pressOutcome(result, same)
                            s.deadTap = if (same && result == "ok") aimed else null
                            if (outcome != result) {
                                entry["result"] = outcome
                                s.steps[s.steps.lastIndex] = s.steps.last().copy(result = outcome)
                            }
                        }
                        // A scroll is only useful if it says where it landed; "ok" alone leads to scrolling in circles.
                        if (decision.tool == "scroll" && result.startsWith("ok")) {
                            val after = ScreenReader.capture(service)
                            val landed = VoiceControllerMath.scrollOutcome(
                                changed = after.text != screen.text,
                                list = decision.int("id")?.let { after.line(it) }
                            )
                            entry["result"] = landed
                            if (s.steps.lastOrNull()?.tool == "scroll") {
                                s.steps[s.steps.lastIndex] = s.steps.last().copy(result = landed)
                            }
                        }
                    } finally {
                        // The outline marked where the step landed; the screen has moved on.
                        if (decision.args["id"] != null) clearHighlight()
                        entry["settleScreenMs"] = SystemClock.elapsedRealtime() - settling
                        log?.step(entry)
                    }
                }
            }
        }
    }

    private suspend fun settle(before: String) {
        val started = SystemClock.elapsedRealtime()
        val tracker = ScreenSettle(before)
        delay(ScreenSettle.FIRST_MS)
        while (true) {
            val text = ScreenReader.capture(service).text
            if (tracker.observe(text, SystemClock.elapsedRealtime() - started)) return
            delay(ScreenSettle.POLL_MS)
        }
    }

    private fun record(s: Session, decision: Decision, result: String, seconds: String) {
        s.steps += StepRecord(decision.tool, decision.label, result)
        s.stepCount++
        s.followUp = true
        val mark = if (result.startsWith("ok")) "✓" else "✗"
        val detail = if (result.startsWith("ok")) seconds else "${result.substringAfter(": ", result)} · $seconds"
        s.shown += "$mark ${decision.label} · $detail"
        render()
    }

    // ----------------------------------------------------------------- ending

    private fun dismissLater(afterMs: Long) {
        dismiss?.cancel()
        dismiss = scope.launch {
            delay(afterMs)
            endSession("closed after: ${session?.status.orEmpty()}")
        }
    }

    private fun endSession(reason: String) {
        dismiss?.cancel()
        debounce?.cancel()
        silence?.cancel()
        pauseWatch?.cancel()
        testLimit?.cancel()
        loop?.cancel()
        session?.transcriber?.cancel()
        session?.let {
            closeLog(it, reason)
            refreshApps()
        }
        if (actions.hasMoved) scope.launch { actions.restoreScrolls() }
        session = null
        clearHighlight()
        strip?.let { runCatching { windowManager.removeView(it) } }
        strip = null
        transcriptView = null
        stepsView = null
        paintButton()
    }

    // ------------------------------------------------------------------ strip

    private fun render() {
        val s = session ?: return
        if (strip == null) addStrip()
        transcriptView?.let { view ->
            view.text = s.transcript.ifBlank { "…" }
            // Keep the newest words in view: older lines roll up and out of the window.
            view.post {
                val layout = view.layout ?: return@post
                val room = view.height - view.paddingTop - view.paddingBottom
                view.scrollTo(0, max(0, layout.height - room))
            }
        }
        stepsView?.text = (s.shown.takeLast(5) + s.status).filter { it.isNotBlank() }.joinToString("\n")
        paintButton()
    }

    private fun addStrip() {
        val pad = (12 * density).toInt()
        val transcript = TextView(service).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = TRANSCRIPT_LINES
        }
        val steps = TextView(service).apply {
            setTextColor(0xFFCFD8DC.toInt())
            textSize = 13f
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 16 * density
                setColor(0xE6202124.toInt())
            }
            addView(transcript)
            addView(steps)
        }
        val margin = (10 * density).toInt()
        val params = WindowManager.LayoutParams(
            screenBounds().width() - margin * 2,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (36 * density).toInt()
        }
        try {
            windowManager.addView(box, params)
            strip = box
            transcriptView = transcript
            stepsView = steps
        } catch (e: Exception) {
            Log.w(TAG, "could not add strip", e)
        }
    }

    // -------------------------------------------------------------- highlight

    private class HighlightView(context: Context, private val rect: RectF, density: Float) : View(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3 * density
            color = 0xFFFFC107.toInt()
        }
        private val fill = Paint().apply { color = 0x22FFC107 }
        private val radius = 6 * density

        override fun onDraw(canvas: Canvas) {
            canvas.drawRoundRect(rect, radius, radius, fill)
            canvas.drawRoundRect(rect, radius, radius, stroke)
        }
    }

    private fun showHighlight(bounds: Rect) {
        clearHighlight()
        val view = HighlightView(service, RectF(bounds), density)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            fullScreen()
        }
        try {
            windowManager.addView(view, params)
            highlight = view
        } catch (e: Exception) {
            Log.w(TAG, "could not add highlight", e)
        }
    }

    private fun clearHighlight() {
        highlight?.let { runCatching { windowManager.removeView(it) } }
        highlight = null
    }

    // ---------------------------------------------------------------- helpers

    private fun screenBounds(): Rect =
        if (Build.VERSION.SDK_INT >= 30) windowManager.currentWindowMetrics.bounds
        else service.resources.displayMetrics.let { Rect(0, 0, it.widthPixels, it.heightPixels) }

    private fun WindowManager.LayoutParams.fullScreen() {
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private companion object {
        const val LISTENING = "Listening… tap to finish"
        /** Listening stops by itself after this long without any new words. */
        const val SILENCE_MS = 20_000L
        /** Listening stops after this long without a single step being taken. */
        const val NO_INSTRUCTION_MS = 75_000L
        /** New words must hold still this long before they are acted on. */
        const val SETTLE_SPEECH_MS = 350L
        /** How long "look again" waits for a screen that is still loading. */
        const val LOOK_AGAIN_MS = 600L
        /** Without new words for this long, the user has paused even if the recogniser did not say so. */
        const val PAUSE_FALLBACK_MS = 1800L
        /** Typed test instructions: how long after the last word the stop tap comes. */
        const val DEBUG_STOP_AFTER_MS = 8000L
        /** Typed test instructions stop themselves: by default after 60 s or 16 steps, never later than this. */
        const val DEBUG_LIMIT_MAX_MS = 180_000L
        const val DEBUG_MAX_STEPS = 16
        /** Notes the model keeps for itself, and how long each may be. */
        const val NOTES_KEPT = 12
        const val NOTE_CHARS = 400
        /** How long a paused instruction waits for the user to continue. */
        const val IDLE_MS = 45_000L
        const val MAX_STEPS = 30
        /** Moving a pressed button farther than this is a drag, not a tap. */
        const val DRAG_DP = 28
        /** Lines of speech shown at once; older lines scroll away. */
        const val TRANSCRIPT_LINES = 3
    }
}

internal enum class Press { START_LISTENING, STOP_LISTENING, DISMISS }

internal object VoiceControllerMath {
    /** Answers in a row that did nothing before questions are saved for pauses. */
    const val IDLE_ANSWERS = 6

    /** True when new words alone should not trigger another question: nothing so far has been an instruction. */
    fun holdForPause(idleAnswers: Int, paused: Boolean, speaking: Boolean): Boolean =
        speaking && !paused && idleAnswers >= IDLE_ANSWERS

    /** What a tap or long press led to, given whether the screen is [same] as before it. */
    fun pressOutcome(result: String, same: Boolean): String = when {
        !same -> result
        result == "ok" -> "ok, but nothing on screen changed: the app ignored it or is slow to show it. " +
            "Tapping this again will touch the screen there instead; if it is a switch, look_again first, " +
            "since a second tap could undo the first"
        else -> "$result, but nothing on screen changed. It does not respond to presses here, or is slow to show it; " +
            "look_again once, then try another way"
    }

    /** A press at least this long, without dragging, stops and dismisses everything. */
    const val HOLD_MS = 600L

    /** What a press on the talk button that did not move means. */
    fun press(heldMs: Long, listening: Boolean): Press = when {
        heldMs >= HOLD_MS -> Press.DISMISS
        listening -> Press.STOP_LISTENING
        else -> Press.START_LISTENING
    }

    /** Where a scroll left its list or page, as the model is told on its next call. */
    fun scrollOutcome(changed: Boolean, list: NodeLine?): String = when {
        !changed -> "ok, but nothing new came into view: that is the end in this direction"
        list != null && list.shownFrom >= 0 && list.rows > 0 ->
            "ok: now showing rows ${list.shownFrom + 1}-${list.shownTo + 1} of ${list.rows}"
        else -> "ok: different content is in view now"
    }

    /** What a "look again" found, as the model is told on its next call. */
    fun lookResult(changed: Boolean, sameInARow: Int): String = when {
        changed -> "the screen changed while waiting"
        sameInARow >= 2 -> "still the same after $sameInARow looks: it is not loading, this is the screen. " +
            "Do not look again; act on it, try another way, or call done"
        else -> "the screen is the same as before"
    }

    /** A dragged position as a percentage of the room the button has to move in. */
    fun percent(position: Int, room: Int): Int =
        if (room <= 0) 0 else (position * 100.0 / room).roundToInt().coerceIn(0, 100)
}
