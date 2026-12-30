package blue.steen.categoryshortcutlauncher.keys

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.content.pm.LauncherApps
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Global hardware-keyboard shortcuts: an accessibility service that filters
 * key events system-wide (the launcher does not need to be frontmost).
 * Matched combos run their bound action; everything else passes through.
 */
private const val TAG = "KeyShortcutService"
private const val LOCK_RECHECK_MS = 600L

/**
 * Opens system settings as close to this app's accessibility toggle as the
 * device allows: the per-service detail page (API 30+), else the
 * accessibility list scrolled to our service, else the plain list.
 */
fun openAccessibilityServiceSettings(context: Context) {
    val component =
        ComponentName(context, KeyShortcutService::class.java).flattenToString()
    if (Build.VERSION.SDK_INT >= 30) {
        try {
            // The constant is @SystemApi, but the action itself is handled
            // by the Settings app for third-party callers since API 30.
            context.startActivity(
                Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                    .putExtra(Intent.EXTRA_COMPONENT_NAME, component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        } catch (e: Exception) {
            // Not every OEM ships the details screen; fall through.
        }
    }
    try {
        // The fragment-args extras make AOSP-based settings highlight and
        // scroll to our row; others just open the list.
        val args = Bundle().apply { putString(":settings:fragment_args_key", component) }
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", component)
                .putExtra(":settings:show_fragment_args", args)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

class KeyShortcutService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var bindings: Map<Pair<Int, Int>, KeyBindingEntity> = emptyMap()
    private var actionsByBinding: Map<Long, List<BindingActionEntity>> = emptyMap()
    private var gestureCandidates: List<Pair<KeyBindingEntity, String>> = emptyList()
    private var activeContextId: Long? = null
    private var matchMirrored: Boolean = true
    private var hideInFullscreen: Boolean = false
    /** Screen bounds the overlays were last laid out against. */
    private var lastLayoutBounds: Rect? = null
    /** The foreground app has hidden the status bar (immersive video/game). */
    private var fullscreenApp: Boolean = false
    private var fullscreenProbe: View? = null
    private var contextsById: Map<Long, KeyContextEntity> = emptyMap()
    private val consumedDowns = mutableSetOf<Int>()
    private var flashView: View? = null
    private val gestureStrips = mutableListOf<View>()
    private var gestureCanvas: GestureTrailView? = null
    private val arcStrips = mutableListOf<View>()
    private var arcFloatIcon: View? = null
    private var arcController: ArcOverlayController? = null
    private var voice: blue.steen.categoryshortcutlauncher.voice.VoiceController? = null
    private var lastGestureArea: KeyShortcutRepository.GestureAreaConfig? = null
    private var lastArcArea: KeyShortcutRepository.ArcAreaConfig? = null
    private var keyboardPresent = false

    private val inputManager by lazy { getSystemService(INPUT_SERVICE) as InputManager }
    private val keyguardManager by lazy { getSystemService(KEYGUARD_SERVICE) as KeyguardManager }
    /**
     * The display is on and interactive. Tracked from the screen broadcasts
     * rather than read from the keyguard: at SCREEN_OFF the keyguard has
     * usually not engaged yet (and with a lock delay may not for a while),
     * which used to leave every overlay window up over the dark screen and
     * the always-on display.
     */
    private var screenOn = true

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refreshKeyboardPresence()
        override fun onInputDeviceRemoved(deviceId: Int) = refreshKeyboardPresence()
        override fun onInputDeviceChanged(deviceId: Int) = refreshKeyboardPresence()
    }

    /** Lock/unlock transitions, to keep activation surfaces off the keyguard. */
    private val lockStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            screenOn = intent?.action != Intent.ACTION_SCREEN_OFF
            if (!screenOn) hideGestureCanvas()
            refreshFullscreenState()
            updateLockVisibility()
            // The keyguard can settle a beat after the broadcast (waking
            // straight onto the lock screen): look once more.
            scope.launch {
                delay(LOCK_RECHECK_MS)
                updateLockVisibility()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = (serviceInfo ?: AccessibilityServiceInfo()).apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
        val repo = KeyShortcutRepository.get(this)
        scope.launch {
            repo.effectiveBindings.collect { bindings = it }
        }
        scope.launch {
            repo.bindingActions.collect { actionsByBinding = it }
        }
        scope.launch {
            repo.observeContexts().collect { list ->
                contextsById = list.associateBy { it.id }
            }
        }
        scope.launch {
            repo.keyFilterBypass.collect { count -> setKeyFiltering(enabled = count == 0) }
        }
        scope.launch {
            repo.gestureCandidates.collect { gestureCandidates = it }
        }
        scope.launch {
            repo.activeContextId.collect { activeContextId = it }
        }
        scope.launch {
            repo.gestureArea.collect {
                matchMirrored = it.matchMirrored
                hideInFullscreen = it.hideInFullscreen
                applyGestureArea(it)
            }
        }
        val controller = ArcOverlayController(this, scope) { binding ->
            // Fired from an arc interaction: any arc this shortcut opens
            // shows at the same origin as the arc it was fired from.
            val at = arcController?.origin
            runAction(binding, at?.let { PointF(it.x, it.y) })
        }
        arcController = controller
        scope.launch {
            repo.arcSlots.collect { controller.itemsByArc = it }
        }
        scope.launch {
            repo.observeArcs().collect { controller.arcsById = it.associateBy { a -> a.id } }
        }
        keyboardPresent = physicalKeyboardPresent()
        screenOn = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
        inputManager.registerInputDeviceListener(inputDeviceListener, null)
        registerReceiver(
            lockStateReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        )
        scope.launch {
            repo.arcArea.collect { applyArcArea(it) }
        }
        voice = blue.steen.categoryshortcutlauncher.voice.VoiceController(this, scope).also {
            it.setHidden(!screenOn || keyguardManager.isKeyguardLocked)
            it.start()
        }
    }

    // ------------------------------------------------------- screen metrics

    /**
     * The full display bounds. displayMetrics can exclude the gesture-nav
     * band on some devices, which kept edge strips from reaching the
     * bottom of the screen.
     */
    private val screenBounds: Rect
        get() {
            val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            return if (Build.VERSION.SDK_INT >= 30) {
                windowManager.currentWindowMetrics.bounds
            } else {
                val metrics = resources.displayMetrics
                Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
            }
        }

    /** Lets an overlay window be placed across the whole display, insets included. */
    private fun WindowManager.LayoutParams.spanFullScreen() {
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    // ---------------------------------------------------- physical keyboard

    private fun physicalKeyboardPresent(): Boolean =
        InputDevice.getDeviceIds().any { id ->
            val device = InputDevice.getDevice(id)
            device != null && !device.isVirtual &&
                device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
                device.sources and InputDevice.SOURCE_KEYBOARD == InputDevice.SOURCE_KEYBOARD
        }

    private fun refreshKeyboardPresence() {
        val now = physicalKeyboardPresent()
        if (now == keyboardPresent) return
        keyboardPresent = now
        // Zones with "hide with keyboard" set come and go with the keyboard.
        lastGestureArea?.let { applyGestureArea(it) }
        lastArcArea?.let { applyArcArea(it) }
    }

    /**
     * Toggles FLAG_REQUEST_FILTER_KEY_EVENTS. While disabled, physical keys
     * skip the round-trip through this process entirely — no matching, and
     * no reply racing the system's per-event dispatch timeout.
     */
    private fun setKeyFiltering(enabled: Boolean) {
        val info = serviceInfo ?: return
        val has = info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0
        if (enabled == has) return
        // Any tracked DOWNs will never see their UP through the filter.
        consumedDowns.clear()
        serviceInfo = info.apply {
            flags = if (enabled) {
                flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            } else {
                flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP) {
            return consumedDowns.remove(event.keyCode)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false

        // Bypass active (console open / detect modal): pass everything
        // through untouched even if the flag change hasn't landed yet.
        if (KeyShortcutRepository.get(this).keyFilterBypass.value > 0) return false

        val combo = event.keyCode to KeyShortcutRepository.normalizeMeta(event.metaState)
        val binding = bindings[combo] ?: return false
        consumedDowns.add(event.keyCode)
        runAction(binding)
        return true
    }

    /** Runs every action of the shortcut, in their configured order. */
    private fun runAction(binding: KeyBindingEntity, origin: PointF? = null) {
        actionsByBinding[binding.id].orEmpty().forEach { executeAction(it, origin) }
    }

    private fun executeAction(action: BindingActionEntity, origin: PointF? = null) {
        when (action.actionType) {
            KeyActionType.LAUNCH -> launchApp(action)
            KeyActionType.CONSOLE -> tryStart(
                Intent(this, blue.steen.categoryshortcutlauncher.console.ConsoleActivity::class.java)
            )
            KeyActionType.SHOW_ARC -> {
                val arcId = action.argument?.toLongOrNull()
                if (arcId != null) showArcSticky(arcId, origin)
            }
            KeyActionType.CONTEXT -> {
                KeyShortcutRepository.get(this).activateContext(action.targetContextId)
                val context = action.targetContextId?.let { contextsById[it] }
                flashContext(context?.icon, context?.name ?: "none")
            }
            KeyActionType.APP_SHORTCUT -> {
                val argument = action.argument ?: return
                val pkg = action.targetPackage
                if (pkg != null) {
                    // Deep shortcut reference.
                    try {
                        val launcherApps = getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
                        launcherApps.startShortcut(pkg, argument, null, null, Process.myUserHandle())
                    } catch (e: Exception) {
                        toast("Failed to fire shortcut: ${e.message}")
                    }
                } else {
                    // Configurable shortcut: the argument is a full intent URI.
                    try {
                        val target = Intent.parseUri(argument, 0)
                        if (target.`package` == packageName ||
                            target.component?.packageName == packageName
                        ) {
                            toast("Refusing self-targeted intent")
                        } else {
                            startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    } catch (e: Exception) {
                        toast("Failed to fire shortcut intent: ${e.message}")
                    }
                }
            }
            KeyActionType.TASKER -> {
                val task = action.argument ?: return
                // Tasker's external-access API; "Allow External Access" must be
                // enabled in Tasker preferences.
                sendBroadcast(
                    Intent("net.dinglisch.android.tasker.ACTION_TASK")
                        .putExtra("task_name", task)
                )
            }
            KeyActionType.OPEN_URL -> {
                val raw = action.argument ?: return
                val url = if (raw.contains("://")) raw else "https://$raw"
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) {
                    toast("Failed to open URL: ${e.message}")
                }
            }
            KeyActionType.KEY_ENTER -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    focusedInput()?.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                    )
                }
            }
            KeyActionType.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            KeyActionType.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            KeyActionType.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            KeyActionType.LAST_APP -> scope.launch {
                // Standard trick: opening recents twice jumps to the previous app.
                performGlobalAction(GLOBAL_ACTION_RECENTS)
                delay(300)
                performGlobalAction(GLOBAL_ACTION_RECENTS)
            }
            KeyActionType.VOLUME_UP -> audio().adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
            )
            KeyActionType.VOLUME_DOWN -> audio().adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
            )
            KeyActionType.TOGGLE_MUTE -> audio().adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI
            )
            KeyActionType.TOGGLE_MIC -> {
                val audio = audio()
                audio.isMicrophoneMute = !audio.isMicrophoneMute
                toast(if (audio.isMicrophoneMute) "Microphone muted" else "Microphone on")
            }
            KeyActionType.ASSISTANT -> tryStart(Intent(Intent.ACTION_ASSIST))
            KeyActionType.VOICE_ASSISTANT -> tryStart(Intent(Intent.ACTION_VOICE_COMMAND))
            KeyActionType.COPY -> focusedInput()?.performAction(AccessibilityNodeInfo.ACTION_COPY)
            KeyActionType.CUT -> focusedInput()?.performAction(AccessibilityNodeInfo.ACTION_CUT)
            KeyActionType.PASTE -> focusedInput()?.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            KeyActionType.SELECT_ALL -> focusedInput()?.let { node ->
                val length = node.text?.length ?: 0
                val args = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
            }
        }
    }

    /**
     * Shows an arc sticky (touch-driven, stays up). Anchor preference: the
     * origin of the interaction that fired it (a chaining arc's own center,
     * a gesture's stroke end), else the floating icon if visible, else the
     * edge strip, else the middle of the screen — the user's finger may not
     * be on the screen at all when this fires.
     */
    private fun showArcSticky(arcId: Long, origin: PointF?) {
        val controller = arcController ?: return
        val metrics = resources.displayMetrics
        val anchor = origin
            ?: floatIconAnchor()
            ?: arcStripAnchor(arcId)
            ?: PointF(metrics.widthPixels / 2f, metrics.heightPixels / 2f)
        controller.showTapMode(arcId, anchor.x, anchor.y)
    }

    private fun floatIconAnchor(): PointF? {
        val icon = arcFloatIcon ?: return null
        if (icon.visibility != View.VISIBLE) return null
        val lp = icon.layoutParams as? WindowManager.LayoutParams ?: return null
        return PointF(lp.x + lp.width / 2f, lp.y + lp.height / 2f)
    }

    private fun arcStripAnchor(arcId: Long): PointF? {
        val config = lastArcArea ?: return null
        if (arcStrips.isEmpty()) return null
        val bounds = screenBounds
        // Sit the arc's own start distance in from the strip's edge, like
        // an edge drag would.
        val inset = (arcController?.arcsById?.get(arcId)?.startDistanceDp ?: 0) *
            resources.displayMetrics.density
        val y = bounds.height() * config.positionPercent / 100f
        return if (config.rightEdge) {
            PointF(bounds.width() - inset, y)
        } else {
            PointF(inset, y)
        }
    }

    private fun launchApp(action: BindingActionEntity) {
        val pkg = action.targetPackage ?: return
        val cls = action.targetClass ?: return
        try {
            val launcherApps = getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
            launcherApps.startMainActivity(
                ComponentName(pkg, cls), Process.myUserHandle(), null, null
            )
        } catch (e: Exception) {
            toast("Failed to launch ${action.label}: ${e.message}")
        }
    }

    /**
     * Briefly (100ms) shows the context's icon in the bottom-left corner —
     * the a11y-service overlay type needs no extra permission. Falls back to
     * the context name when no icon is set.
     */
    private fun flashContext(icon: String?, name: String) {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        flashView?.let { runCatching { windowManager.removeView(it) } }
        flashView = null
        val density = resources.displayMetrics.density
        val imageBitmap = icon?.let { ContextIcons.bitmapFor(this, it) }
        var viewWidth = WindowManager.LayoutParams.WRAP_CONTENT
        var viewHeight = WindowManager.LayoutParams.WRAP_CONTENT
        val view: View = when {
            imageBitmap != null -> {
                viewWidth = (64 * density).toInt()
                viewHeight = (64 * density).toInt()
                ImageView(this).apply {
                    setImageBitmap(imageBitmap)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
            }
            icon != null && !ContextIcons.isFile(icon) -> TextView(this).apply {
                text = icon
                textSize = 44f
            }
            else -> TextView(this).apply {
                text = name
                textSize = 18f
                setTextColor(0xFFFFFFFF.toInt())
                val padH = (12 * density).toInt()
                val padV = (6 * density).toInt()
                setPadding(padH, padV, padH, padV)
                background = GradientDrawable().apply {
                    setColor(0xCC202020.toInt())
                    cornerRadius = 12 * density
                }
            }
        }
        val params = WindowManager.LayoutParams(
            viewWidth,
            viewHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            x = (24 * density).toInt()
            y = (24 * density).toInt()
        }
        try {
            windowManager.addView(view, params)
        } catch (e: Exception) {
            return
        }
        flashView = view
        scope.launch {
            delay(100)
            if (flashView === view) {
                flashView = null
                runCatching { windowManager.removeView(view) }
            }
        }
    }

    // ------------------------------------------------------------- gestures

    /**
     * Thin always-on handles at screen edges, per the user's gesture-area
     * config. A drag starting on one becomes a glyph: the strip window
     * received the DOWN so it owns the pointer stream for the whole stroke
     * (raw coordinates roam the full screen), while a full-screen
     * non-touchable overlay draws the trail.
     */
    private fun applyGestureArea(config: KeyShortcutRepository.GestureAreaConfig) {
        lastGestureArea = config
        lastLayoutBounds = screenBounds
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        gestureStrips.forEach { runCatching { windowManager.removeView(it) } }
        gestureStrips.clear()
        syncFullscreenProbe(windowManager, wanted = config.hideInFullscreen && config.triggers.isNotEmpty())
        if (config.hideWithKeyboard && keyboardPresent) return
        config.triggers.forEach { trigger ->
            when (trigger.side) {
                KeyShortcutRepository.GestureSide.LEFT ->
                    addGestureStrip(windowManager, trigger, leftSide = true)
                KeyShortcutRepository.GestureSide.RIGHT ->
                    addGestureStrip(windowManager, trigger, leftSide = false)
                KeyShortcutRepository.GestureSide.MIRROR -> {
                    addGestureStrip(windowManager, trigger, leftSide = true)
                    addGestureStrip(windowManager, trigger, leftSide = false)
                }
            }
        }
        updateLockVisibility()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addGestureStrip(
        windowManager: WindowManager,
        trigger: KeyShortcutRepository.GestureTrigger,
        leftSide: Boolean
    ) {
        val density = resources.displayMetrics.density
        // A see-through trapezoid with a light outline — the long side
        // hugs the screen edge, the slanted top and bottom make it read as
        // a tab attached to the side.
        val strip = View(this).apply {
            background = TrapezoidDrawable(leftSide, 0x0AFFFFFF, 0xB0E8E8E8.toInt(), 1.5f * density)
        }
        val stroke = mutableListOf<GestureGlyphs.Point>()
        strip.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stroke.clear()
                    stroke.add(GestureGlyphs.Point(event.rawX, event.rawY))
                    showGestureCanvas()
                    gestureCanvas?.begin(event.rawX, event.rawY)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    stroke.add(GestureGlyphs.Point(event.rawX, event.rawY))
                    gestureCanvas?.extend(event.rawX, event.rawY)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    hideGestureCanvas()
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        recognizeStroke(stroke.toList(), trigger)
                    }
                    stroke.clear()
                    true
                }
                else -> false
            }
        }
        val lengthPx = (trigger.lengthDp * density).toInt()
        val screenHeight = screenBounds.height()
        val params = WindowManager.LayoutParams(
            (trigger.thicknessDp * density).toInt(),
            lengthPx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or (if (leftSide) Gravity.START else Gravity.END)
            y = (screenHeight * trigger.positionPercent / 100 - lengthPx / 2)
                .coerceIn(0, maxOf(0, screenHeight - lengthPx))
            spanFullScreen()
        }
        try {
            windowManager.addView(strip, params)
        } catch (e: Exception) {
            Log.w(TAG, "gesture strip addView failed", e)
            return
        }
        // Keep the system's own edge-back gesture out of the strip.
        strip.post {
            strip.systemGestureExclusionRects =
                listOf(Rect(0, 0, strip.width, strip.height))
        }
        gestureStrips.add(strip)
    }

    /**
     * A 1px overlay that only listens to window insets: when the
     * foreground app hides the status bar (immersive video, games) the
     * insets report it hidden, and the gesture handles get out of the way.
     */
    private fun syncFullscreenProbe(windowManager: WindowManager, wanted: Boolean) {
        if (!wanted) {
            fullscreenProbe?.let { runCatching { windowManager.removeView(it) } }
            fullscreenProbe = null
            if (fullscreenApp) {
                fullscreenApp = false
                updateLockVisibility()
            }
            return
        }
        refreshFullscreenState()
        if (fullscreenProbe != null) return
        val probe = View(this)
        // Dispatch to this window is unreliable on One UI (often exactly one
        // delivery, at attach): treat it as just another nudge to re-read
        // the authoritative state.
        probe.setOnApplyWindowInsetsListener { _, insets ->
            refreshFullscreenState()
            insets
        }
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Without this the window fits (consumes) the system bars, and
            // the insets it receives no longer carry their visibility —
            // it would read "hidden" forever.
            spanFullScreen()
        }
        try {
            windowManager.addView(probe, params)
            fullscreenProbe = probe
        } catch (e: Exception) {
            Log.w(TAG, "fullscreen probe addView failed", e)
        }
    }

    private fun showGestureCanvas() {
        if (gestureCanvas != null) return
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = GestureTrailView()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        try {
            windowManager.addView(view, params)
            gestureCanvas = view
        } catch (e: Exception) {
            // Trail is cosmetic; recognition still works without it.
        }
    }

    private fun hideGestureCanvas() {
        gestureCanvas?.let {
            runCatching {
                (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
            }
        }
        gestureCanvas = null
    }

    /**
     * Launch-arc activation strips. A drag starting on one opens the root
     * arc at the finger; the strip owns the pointer stream for the whole
     * interaction. Left-edge strips mirror the arc's slots.
     */
    private fun applyArcArea(config: KeyShortcutRepository.ArcAreaConfig) {
        lastArcArea = config
        arcController?.vibrateOnSelection = config.vibrate
        arcController?.vibrationIntensityPercent = config.vibrateIntensityPercent
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        arcStrips.forEach { runCatching { windowManager.removeView(it) } }
        arcStrips.clear()
        arcFloatIcon?.let { runCatching { windowManager.removeView(it) } }
        arcFloatIcon = null
        val rootArcId = config.rootArcId ?: return
        val hideEdges = config.edgesHideWithKeyboard && keyboardPresent
        val hideFloat = config.floatHideWithKeyboard && keyboardPresent
        if (config.rightEdge && !hideEdges) {
            addArcStrip(windowManager, config, rootArcId, leftSide = false)
        }
        if (config.leftEdge && !hideEdges) {
            addArcStrip(windowManager, config, rootArcId, leftSide = true)
        }
        if (config.floatingIcon && !hideFloat) {
            addArcFloatIcon(windowManager, config, rootArcId)
        }
        updateLockVisibility()
    }

    /**
     * Re-reads whether the foreground app is hiding the status bar from the
     * window manager's current metrics — the server truth, independent of
     * insets dispatch (which One UI delivers to overlay windows at most
     * once). Nudged by accessibility window-state events, lock/unlock
     * transitions, and whatever insets dispatch does arrive.
     */
    private fun refreshFullscreenState() {
        val hidden = hideInFullscreen && Build.VERSION.SDK_INT >= 30 &&
            !(getSystemService(WINDOW_SERVICE) as WindowManager)
                .currentWindowMetrics.windowInsets
                .isVisible(WindowInsets.Type.statusBars())
        if (hidden != fullscreenApp) {
            Log.d(TAG, "fullscreen state -> statusBarHidden=$hidden")
            fullscreenApp = hidden
            updateLockVisibility()
        }
    }

    /**
     * No activation surface has any business being visible on the keyguard
     * or while the screen is off: the floating icon, the arc edge strips,
     * and the gesture handles all hide (and any open arc is dropped). GONE
     * on a window's root view releases its surface, so nothing of ours is
     * left on the display for the always-on screen or a powered-down panel.
     */
    private fun updateLockVisibility() {
        val visibility =
            if (!screenOn || keyguardManager.isKeyguardLocked) View.GONE else View.VISIBLE
        fullscreenProbe?.visibility = visibility
        arcFloatIcon?.visibility = visibility
        arcStrips.forEach { it.visibility = visibility }
        val gestureVisibility =
            if (hideInFullscreen && fullscreenApp) View.GONE else visibility
        gestureStrips.forEach { it.visibility = gestureVisibility }
        if (visibility == View.GONE) arcController?.hide()
        voice?.setHidden(visibility == View.GONE)
    }

    /**
     * The floating activator: a small circle anywhere on screen. A drag
     * starting on it opens the root arc centered on the icon — same
     * interaction as the edge strips, but reachable without an edge.
     * Long-pressing (holding still) instead picks the icon up: it follows
     * the finger and its resting spot is saved on release.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun addArcFloatIcon(
        windowManager: WindowManager,
        config: KeyShortcutRepository.ArcAreaConfig,
        rootArcId: Long
    ) {
        val density = resources.displayMetrics.density
        val size = (config.floatSizeDp * density).toInt()
        arcController?.floatIconRadiusPx = size / 2f
        val icon = ImageView(this).apply {
            setImageResource(com.agnostic.apollo.taskerlaunchershortcut.R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = (4 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x606750A4)
                setStroke((2 * density).toInt(), 0xC06750A4.toInt())
            }
            alpha = config.floatAlphaPercent.coerceIn(5, 100) / 100f
        }
        val bounds = screenBounds
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (bounds.width() - size) * config.floatXPercent / 100
            y = (bounds.height() - size) * config.floatYPercent / 100
            spanFullScreen()
        }
        var downX = 0f
        var downY = 0f
        var moveMode = false
        var longPressArmed = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val enterMoveMode = Runnable {
            longPressArmed = false
            moveMode = true
            // The arc that opened on DOWN gives way to carrying the icon.
            arcController?.endDrag(fire = false)
            icon.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        icon.setOnTouchListener { _, event ->
            val controller = arcController ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    moveMode = false
                    longPressArmed = true
                    icon.postDelayed(enterMoveMode, ViewConfiguration.getLongPressTimeout().toLong())
                    controller.beginFloatDrag(
                        params.x + size / 2f, params.y + size / 2f, rootArcId
                    )
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (moveMode) {
                        val b = screenBounds
                        params.x = (event.rawX - size / 2f).toInt()
                            .coerceIn(0, maxOf(0, b.width() - size))
                        params.y = (event.rawY - size / 2f).toInt()
                            .coerceIn(0, maxOf(0, b.height() - size))
                        runCatching { windowManager.updateViewLayout(icon, params) }
                    } else {
                        if (longPressArmed &&
                            (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop)
                        ) {
                            // A real drag: this is an arc gesture, not a hold.
                            longPressArmed = false
                            icon.removeCallbacks(enterMoveMode)
                        }
                        controller.dragMove(event.rawX, event.rawY)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    icon.removeCallbacks(enterMoveMode)
                    longPressArmed = false
                    if (moveMode) {
                        moveMode = false
                        saveFloatIconPosition(params, size)
                    } else {
                        controller.endDrag(fire = true)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    icon.removeCallbacks(enterMoveMode)
                    longPressArmed = false
                    if (moveMode) {
                        moveMode = false
                        saveFloatIconPosition(params, size)
                    } else {
                        controller.endDrag(fire = false)
                    }
                    true
                }
                else -> false
            }
        }
        try {
            windowManager.addView(icon, params)
        } catch (e: Exception) {
            Log.w(TAG, "float icon addView failed", e)
            return
        }
        arcFloatIcon = icon
        updateLockVisibility()
    }

    /**
     * Persists where a carried icon was dropped (as screen percentages, so
     * it survives rotation). Setting the config re-applies the overlays.
     */
    private fun saveFloatIconPosition(params: WindowManager.LayoutParams, size: Int) {
        val bounds = screenBounds
        val xPct = (params.x * 100f / maxOf(1, bounds.width() - size))
            .roundToInt().coerceIn(0, 100)
        val yPct = (params.y * 100f / maxOf(1, bounds.height() - size))
            .roundToInt().coerceIn(0, 100)
        val repo = KeyShortcutRepository.get(this)
        repo.setArcArea(
            repo.arcArea.value.copy(floatXPercent = xPct, floatYPercent = yPct)
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addArcStrip(
        windowManager: WindowManager,
        config: KeyShortcutRepository.ArcAreaConfig,
        rootArcId: Long,
        leftSide: Boolean
    ) {
        val density = resources.displayMetrics.density
        val strip = View(this).apply {
            background = GradientDrawable().apply {
                setColor(0x406750A4)
                cornerRadius = 8 * density
            }
        }
        strip.setOnTouchListener { _, event ->
            val controller = arcController ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    controller.beginDrag(event.rawX, event.rawY, rootArcId, leftSide)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    controller.dragMove(event.rawX, event.rawY)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    controller.endDrag(fire = true)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    controller.endDrag(fire = false)
                    true
                }
                else -> false
            }
        }
        val lengthPx = (config.lengthDp * density).toInt()
        val screenHeight = screenBounds.height()
        val params = WindowManager.LayoutParams(
            (config.thicknessDp * density).toInt(),
            lengthPx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or (if (leftSide) Gravity.START else Gravity.END)
            y = (screenHeight * config.positionPercent / 100 - lengthPx / 2)
                .coerceIn(0, maxOf(0, screenHeight - lengthPx))
            spanFullScreen()
        }
        try {
            windowManager.addView(strip, params)
        } catch (e: Exception) {
            Log.w(TAG, "arc strip addView failed", e)
            return
        }
        strip.post {
            strip.systemGestureExclusionRects =
                listOf(Rect(0, 0, strip.width, strip.height))
        }
        arcStrips.add(strip)
    }

    private fun recognizeStroke(
        stroke: List<GestureGlyphs.Point>,
        trigger: KeyShortcutRepository.GestureTrigger
    ) {
        val density = resources.displayMetrics.density
        // Too short to be a deliberate glyph — likely an accidental brush.
        if (GestureGlyphs.pathLength(stroke) < 48 * density) return
        // A gesture editor is recording: hand the stroke to it instead of
        // matching, so templates are captured with runtime geometry.
        val repo = KeyShortcutRepository.get(this)
        if (repo.gestureCaptureActive) {
            val normalized = GestureGlyphs.normalize(stroke)
            if (normalized.isNotEmpty()) {
                // The editor dialog previews the result — no flash here.
                repo.offerCapturedStroke(GestureGlyphs.serialize(normalized))
            }
            return
        }
        // A trigger bound to contexts (or explicitly to Global) only knows
        // that selection's gestures; an unbound one sees global gestures
        // plus the active context's.
        val bound = trigger.contextIds
        val active = activeContextId
        val candidates = gestureCandidates.filter { (binding, _) ->
            if (bound.isEmpty() && !trigger.includeGlobal) {
                binding.contextId == null || binding.contextId == active
            } else {
                (binding.contextId == null && trigger.includeGlobal) ||
                    binding.contextId in bound
            }
        }
        val ranked = GestureGlyphs.rank(stroke, candidates, matchMirrored)
        val best = ranked.firstOrNull()
        if (best == null || best.score < GestureGlyphs.MATCH_THRESHOLD) {
            flashLabel("?")
            return
        }
        val runnerUp = ranked.firstOrNull { it.binding.id != best.binding.id }
        if (runnerUp != null &&
            runnerUp.score >= GestureGlyphs.MATCH_THRESHOLD &&
            best.score - runnerUp.score < GestureGlyphs.MATCH_MARGIN
        ) {
            flashLabel("?")
            return
        }
        flashLabel(best.binding.label)
        // A gesture ends with the finger somewhere: anchor any shown arc there.
        val last = stroke.lastOrNull()
        runAction(best.binding, last?.let { PointF(it.x, it.y) })
    }

    /**
     * The gesture handle's shape: a trapezoid whose long side hugs the
     * screen edge, tapering toward the screen so it reads as a tab
     * attached to the side.
     */
    private class TrapezoidDrawable(
        private val leftSide: Boolean,
        fillColor: Int,
        strokeColor: Int,
        strokeWidthPx: Float
    ) : android.graphics.drawable.Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokeWidthPx
            pathEffect = android.graphics.CornerPathEffect(strokeWidthPx * 2)
        }
        private val path = Path()

        override fun onBoundsChange(bounds: Rect) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            // The slanted run of the taper: enough to look attached, never
            // eating more than a quarter of the length per end.
            val slant = minOf(w * 1.2f, h / 4f)
            val inset = stroke.strokeWidth / 2f
            path.reset()
            if (leftSide) {
                path.moveTo(bounds.left - stroke.strokeWidth, bounds.top + inset)
                path.lineTo(bounds.right - inset, bounds.top + slant)
                path.lineTo(bounds.right - inset, bounds.bottom - slant)
                path.lineTo(bounds.left - stroke.strokeWidth, bounds.bottom - inset)
            } else {
                path.moveTo(bounds.right + stroke.strokeWidth, bounds.top + inset)
                path.lineTo(bounds.left + inset, bounds.top + slant)
                path.lineTo(bounds.left + inset, bounds.bottom - slant)
                path.lineTo(bounds.right + stroke.strokeWidth, bounds.bottom - inset)
            }
            path.close()
        }

        override fun draw(canvas: Canvas) {
            canvas.drawPath(path, fill)
            canvas.drawPath(path, stroke)
        }

        override fun setAlpha(alpha: Int) {
            fill.alpha = alpha
            stroke.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            fill.colorFilter = colorFilter
            stroke.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Trail rendering for an in-progress gesture. */
    private inner class GestureTrailView : View(this@KeyShortcutService) {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5 * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = 0xCCFFFFFF.toInt()
            setShadowLayer(4 * resources.displayMetrics.density, 0f, 0f, 0x80000000.toInt())
        }

        fun begin(x: Float, y: Float) {
            path.moveTo(x, y)
            invalidate()
        }

        fun extend(x: Float, y: Float) {
            path.lineTo(x, y)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            // No scrim: the trail floats over the undimmed app.
            canvas.drawPath(path, paint)
        }
    }

    /** Brief centered pill naming what a gesture matched (or "?"). */
    private fun flashLabel(text: String) {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            this.text = text
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            val padH = (16 * density).toInt()
            val padV = (8 * density).toInt()
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                setColor(0xCC202020.toInt())
                cornerRadius = 14 * density
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        try {
            windowManager.addView(view, params)
        } catch (e: Exception) {
            return
        }
        scope.launch {
            delay(250)
            runCatching { windowManager.removeView(view) }
        }
    }

    private fun focusedInput(): AccessibilityNodeInfo? =
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    private fun audio(): AudioManager = getSystemService(AUDIO_SERVICE) as AudioManager

    private fun tryStart(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast("No handler available: ${e.message}")
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    /**
     * Rotation, fold/unfold, or a density change moves the usable screen
     * out from under the edge strips (their y comes from the height at
     * layout time). Reposition them and drop any open overlays whose
     * geometry is now stale.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        arcController?.hide()
        hideGestureCanvas()
        lastGestureArea?.let { applyGestureArea(it) }
        lastArcArea?.let { applyArcArea(it) }
        voice?.relayout()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            refreshFullscreenState()
            // The keyguard coming up or going away is a window change too,
            // and it does not always come with a screen broadcast (lock
            // delay expiring, folding onto the cover screen).
            updateLockVisibility()
            // A rotation the service missed (restart races, One UI display
            // swaps) leaves the overlays laid out for the wrong bounds:
            // catch it on the next window event and re-place everything.
            val bounds = screenBounds
            if (lastLayoutBounds != null && lastLayoutBounds != bounds) {
                Log.d(TAG, "screen bounds changed ($lastLayoutBounds -> $bounds), re-applying overlays")
                arcController?.hide()
                hideGestureCanvas()
                lastGestureArea?.let { applyGestureArea(it) }
                lastArcArea?.let { applyArcArea(it) }
                voice?.relayout()
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        runCatching { inputManager.unregisterInputDeviceListener(inputDeviceListener) }
        runCatching { unregisterReceiver(lockStateReceiver) }
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        flashView?.let { runCatching { windowManager.removeView(it) } }
        flashView = null
        hideGestureCanvas()
        gestureStrips.forEach { runCatching { windowManager.removeView(it) } }
        gestureStrips.clear()
        fullscreenProbe?.let { runCatching { windowManager.removeView(it) } }
        fullscreenProbe = null
        arcController?.hide()
        arcStrips.forEach { runCatching { windowManager.removeView(it) } }
        arcStrips.clear()
        arcFloatIcon?.let { runCatching { windowManager.removeView(it) } }
        arcFloatIcon = null
        voice?.destroy()
        voice = null
        scope.cancel()
        super.onDestroy()
    }
}
