package blue.steen.categoryshortcutlauncher.keys

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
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
class KeyShortcutService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var bindings: Map<Pair<Int, Int>, KeyBindingEntity> = emptyMap()
    private var contextsById: Map<Long, KeyContextEntity> = emptyMap()
    private val consumedDowns = mutableSetOf<Int>()
    private var flashView: View? = null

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
            repo.observeContexts().collect { list ->
                contextsById = list.associateBy { it.id }
            }
        }
        scope.launch {
            repo.keyFilterBypass.collect { count -> setKeyFiltering(enabled = count == 0) }
        }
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

    private fun runAction(binding: KeyBindingEntity) {
        when (binding.actionType) {
            KeyActionType.LAUNCH -> launchApp(binding)
            KeyActionType.CONSOLE -> {
                // Stop filtering BEFORE the window exists so the very first
                // keystrokes skip this process; the activity holds its own
                // bypass from onStart, this timed one just covers startup.
                val repo = KeyShortcutRepository.get(this)
                repo.acquireKeyFilterBypass()
                scope.launch {
                    delay(3000)
                    repo.releaseKeyFilterBypass()
                }
                tryStart(
                    Intent(this, blue.steen.categoryshortcutlauncher.console.ConsoleActivity::class.java)
                )
            }
            KeyActionType.CONTEXT -> {
                KeyShortcutRepository.get(this).activateContext(binding.targetContextId)
                val context = binding.targetContextId?.let { contextsById[it] }
                flashContext(context?.icon, context?.name ?: "none")
            }
            KeyActionType.APP_SHORTCUT -> {
                val argument = binding.argument ?: return
                val pkg = binding.targetPackage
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
                val task = binding.argument ?: return
                // Tasker's external-access API; "Allow External Access" must be
                // enabled in Tasker preferences.
                sendBroadcast(
                    Intent("net.dinglisch.android.tasker.ACTION_TASK")
                        .putExtra("task_name", task)
                )
            }
            KeyActionType.OPEN_URL -> {
                val raw = binding.argument ?: return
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

    private fun launchApp(binding: KeyBindingEntity) {
        val pkg = binding.targetPackage ?: return
        val cls = binding.targetClass ?: return
        try {
            val launcherApps = getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
            launcherApps.startMainActivity(
                ComponentName(pkg, cls), Process.myUserHandle(), null, null
            )
        } catch (e: Exception) {
            toast("Failed to launch ${binding.label}: ${e.message}")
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        flashView?.let {
            runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        }
        flashView = null
        scope.cancel()
        super.onDestroy()
    }
}
