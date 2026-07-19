package blue.steen.categoryshortcutlauncher.fire

import android.app.Activity
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import com.agnostic.apollo.taskerlaunchershortcut.LauncherHomeActivity
import com.agnostic.apollo.taskerlaunchershortcut.shortcuts.ShortcutFirer

/**
 * Generic, app-agnostic entry point for firing shortcuts. Any app that can
 * send an intent (Tasker, KeyMapper, macro apps, `am start`) can use this —
 * no plugin integration required. Supports:
 *
 *  - Deep shortcuts: string extras [EXTRA_PACKAGE] + [EXTRA_SHORTCUT_ID]
 *    (fired via LauncherApps.startShortcut; requires this app to be the
 *    default launcher at fire time)
 *  - Legacy/intent-URI shortcuts: string extra [EXTRA_SHORTCUT_INTENT_URI]
 *    (the same URI format the Tasker plugin uses)
 *  - Either can also be passed as query parameters on the data URI:
 *    shortcutlauncher://fire?package=X&id=Y  or  ?intent_uri=...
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
                "CategoryShortcutLauncher must be the default launcher to fire shortcuts",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to fire shortcut: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun fireIntentUri(uri: String) {
        val fireIntent = Intent()
            .putExtra(LauncherHomeActivity.ARG_SHORTCUT_INTENT_URI, uri)
        ShortcutFirer.fireShortcutIntentUriIntent(this, fireIntent)
    }

    companion object {
        const val ACTION_FIRE = "blue.steen.categoryshortcutlauncher.action.FIRE_SHORTCUT"
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_SHORTCUT_ID = "shortcut_id"
        const val EXTRA_SHORTCUT_INTENT_URI = "shortcut_intent_uri"
    }
}
