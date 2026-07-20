package blue.steen.categoryshortcutlauncher.fire

import android.app.Activity
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.widget.Toast

/**
 * Generic, app-agnostic entry point for firing deep shortcuts. Any app that
 * can send an intent (Tasker, KeyMapper, macro apps, `am start`) can use
 * this — no plugin integration required. Expects string extras
 * [EXTRA_PACKAGE] + [EXTRA_SHORTCUT_ID] (or the same as query parameters on
 * a shortcutlauncher://fire data URI) and fires via
 * LauncherApps.startShortcut, which requires this app to be the default
 * launcher at fire time.
 */
class FireShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val data = intent.data
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: data?.getQueryParameter("package")
        val shortcutId = intent.getStringExtra(EXTRA_SHORTCUT_ID) ?: data?.getQueryParameter("id")

        if (pkg != null && shortcutId != null) {
            fireDeepShortcut(pkg, shortcutId)
        } else {
            Toast.makeText(this, "Missing extras: package + shortcut_id", Toast.LENGTH_LONG).show()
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
                "CategoryShortcutLauncher must be the default launcher to fire shortcuts",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to fire shortcut: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val ACTION_FIRE = "blue.steen.categoryshortcutlauncher.action.FIRE_SHORTCUT"
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_SHORTCUT_ID = "shortcut_id"
    }
}
