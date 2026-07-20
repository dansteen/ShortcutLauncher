package blue.steen.categoryshortcutlauncher.keys

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.pm.LauncherApps
import android.os.Process
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Global hardware-keyboard shortcuts: an accessibility service that filters
 * key events system-wide (the launcher does not need to be frontmost).
 * Matched combos either launch an app or activate a bindings context;
 * everything else passes through untouched.
 */
class KeyShortcutService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var bindings: Map<Pair<Int, Int>, KeyBindingEntity> = emptyMap()
    private var contextNames: Map<Long, String> = emptyMap()
    private val consumedDowns = mutableSetOf<Int>()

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
                contextNames = list.associate { it.id to it.name }
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP) {
            return consumedDowns.remove(event.keyCode)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false

        val combo = event.keyCode to KeyShortcutRepository.normalizeMeta(event.metaState)
        val binding = bindings[combo] ?: return false
        consumedDowns.add(event.keyCode)

        when (binding.actionType) {
            KeyActionType.LAUNCH -> launchApp(binding)
            KeyActionType.CONTEXT -> {
                KeyShortcutRepository.get(this).activateContext(binding.targetContextId)
                val name = binding.targetContextId?.let { contextNames[it] } ?: "none"
                Toast.makeText(this, "Context: $name", Toast.LENGTH_SHORT).show()
            }
        }
        return true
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
            Toast.makeText(this, "Failed to launch ${binding.label}: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
