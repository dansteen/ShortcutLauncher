package blue.steen.categoryshortcutlauncher.fire

import android.app.Activity
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.widget.Toast

/**
 * Generic, app-agnostic entry point for firing shortcuts. Any app that can
 * send an intent (Tasker, KeyMapper, macro apps, `am start`) can use this —
 * no plugin integration required. Two payload forms:
 *
 *  - Deep shortcuts: [EXTRA_PACKAGE] + [EXTRA_SHORTCUT_ID], fired via
 *    LauncherApps.startShortcut (requires this app to be the default
 *    launcher at fire time)
 *  - Configurable/legacy shortcuts: [EXTRA_SHORTCUT_INTENT_URI], a full
 *    intent URI produced by an app's ACTION_CREATE_SHORTCUT config flow,
 *    fired with a plain startActivity — the same trust model every
 *    launcher uses for stored shortcut intents
 *
 * Either form may also arrive as query parameters on a
 * shortcutlauncher://fire data URI (package/id or intent_uri).
 */
class FireShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val data = intent.data
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: data?.getQueryParameter("package")
        val shortcutId = intent.getStringExtra(EXTRA_SHORTCUT_ID) ?: data?.getQueryParameter("id")
        val intentUri = intent.getStringExtra(EXTRA_SHORTCUT_INTENT_URI)
            ?: data?.getQueryParameter("intent_uri")

        when {
            pkg != null && shortcutId != null -> fireDeepShortcut(pkg, shortcutId)
            intentUri != null -> fireIntentUri(intentUri)
            else -> Toast.makeText(
                this,
                "Missing extras: package + shortcut_id, or shortcut_intent_uri",
                Toast.LENGTH_LONG
            ).show()
        }
        finish()
    }

    private fun fireDeepShortcut(pkg: String, shortcutId: String) {
        val launcherApps = getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
        try {
            launcherApps.startShortcut(pkg, shortcutId, null, null, Process.myUserHandle())
        } catch (e: SecurityException) {
            Toast.makeText(
                this,
                "Keyboard Launcher must be the default launcher to fire shortcuts",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to fire shortcut: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun fireIntentUri(uri: String) {
        try {
            val target = Intent.parseUri(uri, 0)
            // Confused-deputy guard: never let another app use this exported
            // relay to start our own components.
            if (target.`package` == packageName || target.component?.packageName == packageName) {
                Toast.makeText(this, "Refusing self-targeted intent", Toast.LENGTH_LONG).show()
                return
            }
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(target)
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to fire shortcut intent: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val ACTION_FIRE = "blue.steen.categoryshortcutlauncher.action.FIRE_SHORTCUT"
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_SHORTCUT_ID = "shortcut_id"
        const val EXTRA_SHORTCUT_INTENT_URI = "shortcut_intent_uri"
    }
}
