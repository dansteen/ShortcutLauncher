package blue.steen.categoryshortcutlauncher.voice

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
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
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "VoiceController"

/**
 * Hold-to-talk voice control. Holding the talk button streams speech to a
 * live transcript; while the user is still speaking, the agent reads the
 * screen and carries out the instruction step by step in the real apps.
 * A quick tap on the button stops and dismisses whatever is going on.
 */
class VoiceController(
    private val service: AccessibilityService,
    private val scope: CoroutineScope
) {
    private val settings = VoiceSettings.get(service)
    private val agent = VoiceAgent()
    private val actions = VoiceActions(service)
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density get() = service.resources.displayMetrics.density

    private var config: VoiceConfig = settings.config.value
    private var hidden = false

    private var button: TextView? = null
    private var strip: LinearLayout? = null
    private var transcriptView: TextView? = null
    private var stepsView: TextView? = null
    private var highlight: HighlightView? = null

    private class Session(val starting: ScreenSnapshot) {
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
    }

    private var session: Session? = null
    private var loop: Job? = null
    private var debounce: Job? = null
    private var dismiss: Job? = null

    fun start() {
        scope.launch {
            settings.config.collect {
                config = it
                if (!it.ready) endSession()
                placeButton()
            }
        }
    }

    /** Lock screen, screen off: nothing of ours stays up and nothing keeps running. */
    fun setHidden(value: Boolean) {
        if (hidden == value) return
        hidden = value
        if (value) endSession()
        placeButton()
    }

    fun relayout() = placeButton()

    fun destroy() {
        endSession()
        button?.let { runCatching { windowManager.removeView(it) } }
        button = null
    }

    // ------------------------------------------------------------ talk button

    @SuppressLint("ClickableViewAccessibility")
    private fun placeButton() {
        button?.let { runCatching { windowManager.removeView(it) } }
        button = null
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
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressedAt = SystemClock.elapsedRealtime()
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    startListening()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // A quick tap means stop; a hold means "that was my instruction".
                    if (SystemClock.elapsedRealtime() - pressedAt < TAP_MS) endSession()
                    else stopListening()
                }
            }
            true
        }
        try {
            windowManager.addView(view, params)
            button = view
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

    // --------------------------------------------------------------- listening

    private fun startListening() {
        dismiss?.cancel()
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val s = Session(ScreenReader.capture(service)).also { session = it }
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
            s = Session(ScreenReader.capture(service))
            session = s
        }
        s.transcriber?.cancel()
        s.speaking = true
        s.status = "Listening…"
        val current = s
        // Speech after a pause continues the same instruction (for example, dictating a reply).
        val carryOver = if (s.transcript.isBlank()) "" else s.transcript + " [the user paused, then went on:]"
        val transcriber = Transcriber(
            apiKey = config.deepgramKey,
            carryOver = carryOver,
            onTranscript = { text ->
                if (session === current) {
                    current.transcript = text
                    render()
                    settleSoon(current)
                }
            },
            onError = { message ->
                if (session === current) {
                    current.speaking = false
                    current.finished = true
                    current.status = message
                    loop?.cancel()
                    render()
                    dismissLater(6000)
                }
            },
            onFinished = {
                if (session === current && current.speaking) {
                    current.speaking = false
                    debounce?.cancel()
                    current.version++
                    render()
                    kick()
                }
            }
        )
        s.transcriber = transcriber
        transcriber.start()
        render()
    }

    private fun stopListening() {
        val s = session ?: return
        if (!s.speaking) return
        s.status = "Finishing…"
        s.transcriber?.stop()
        render()
    }

    /** Act on new words once they have held still for a moment. */
    private fun settleSoon(s: Session) {
        debounce?.cancel()
        debounce = scope.launch {
            delay(SETTLE_SPEECH_MS)
            if (session === s) {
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
            if (s.stepCount >= MAX_STEPS) {
                s.status = "Stopped after $MAX_STEPS steps."
                s.finished = true
                render()
                dismissLater(8000)
                return
            }
            val screen = ScreenReader.capture(service)
            s.status = "Thinking…"
            render()
            val decision = try {
                agent.decide(
                    config,
                    DecisionInput(
                        transcript = s.transcript,
                        stillSpeaking = s.speaking,
                        startingScreen = s.starting.text,
                        currentScreen = screen.text.takeIf { it != s.starting.text },
                        steps = s.steps.toList()
                    )
                )
            } catch (e: VoiceAgentException) {
                if (session !== s) return
                s.status = e.message ?: "Something went wrong."
                s.finished = true
                s.transcriber?.cancel()
                s.speaking = false
                render()
                dismissLater(8000)
                return
            }
            if (session !== s) return
            s.decidedVersion = version
            s.finished = false
            val seconds = "%.1fs".format(decision.elapsedMs / 1000.0)
            when (decision.tool) {
                "wait" -> {
                    s.status = if (s.speaking) "Listening…" else "Hold to continue · tap to dismiss"
                    render()
                    if (!s.speaking && s.version == version) dismissLater(IDLE_MS)
                }
                "done" -> {
                    s.finished = true
                    s.status = decision.string("summary")?.takeIf { it.isNotBlank() } ?: "Done."
                    render()
                    if (!s.speaking) dismissLater(8000)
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
                            "ok"
                        }
                    }
                    record(s, decision, result, seconds)
                }
                else -> {
                    clearHighlight()
                    val result = actions.run(decision, screen)
                    record(s, decision, result, seconds)
                    // Let the app react before reading the screen again.
                    delay(SETTLE_SCREEN_MS)
                }
            }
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
            endSession()
        }
    }

    private fun endSession() {
        dismiss?.cancel()
        debounce?.cancel()
        loop?.cancel()
        session?.transcriber?.cancel()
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
        transcriptView?.text = s.transcript.ifBlank { "…" }.takeLast(220)
        stepsView?.text = (s.shown.takeLast(5) + s.status).filter { it.isNotBlank() }.joinToString("\n")
        paintButton()
    }

    private fun addStrip() {
        val pad = (12 * density).toInt()
        val transcript = TextView(service).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.START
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
        /** A press shorter than this is a tap (stop), not a hold (talk). */
        const val TAP_MS = 300L
        /** New words must hold still this long before they are acted on. */
        const val SETTLE_SPEECH_MS = 350L
        /** Time an app gets to react to a step before the screen is read again. */
        const val SETTLE_SCREEN_MS = 700L
        /** How long a paused instruction waits for the user to continue. */
        const val IDLE_MS = 45_000L
        const val MAX_STEPS = 30
    }
}
