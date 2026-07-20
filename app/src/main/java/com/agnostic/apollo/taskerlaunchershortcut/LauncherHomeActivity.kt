package com.agnostic.apollo.taskerlaunchershortcut

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import blue.steen.categoryshortcutlauncher.ui.home.HomeMenuActions
import blue.steen.categoryshortcutlauncher.ui.home.HomeScreen
import blue.steen.categoryshortcutlauncher.ui.home.HomeViewModel
import com.agnostic.apollo.taskerlaunchershortcut.shortcuts.ShortcutFirer
import com.agnostic.apollo.taskerlaunchershortcut.utils.LauncherUtils
import kotlinx.coroutines.launch

/**
 * The HOME activity. Hosts the Compose category-region homescreen and
 * preserves the original Tasker contract: FireReceiver starts this activity
 * with ACTION_FIRE_SHORTCUT_INTENT_URI to fire shortcut intents from
 * background Tasker tasks (required by Android 10+ background start rules).
 */
class LauncherHomeActivity : ComponentActivity() {

    private val viewModel: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        processFireIntent(intent)

        setContent {
            HomeScreen(
                viewModel = viewModel,
                menuActions = HomeMenuActions(
                    onSearchShortcuts = {
                        startActivity(
                            ShortcutChooserActivity.newShortcutTypeChooserIntent(this)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onChangeLauncher = { LauncherUtils.changeDefaultLauncherInitiate(this) }
                )
            )
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { message ->
                    Toast.makeText(this@LauncherHomeActivity, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Key codes whose ACTION_DOWN we consumed for type-ahead; their ACTION_UP
    // must be swallowed too so no half-delivered event leaks to the system.
    private val typeAheadConsumedKeys = mutableSetOf<Int>()

    /**
     * Hardware-keyboard type-ahead: typing a letter or digit anywhere on the
     * homescreen focuses the search field and starts filtering with it.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        android.util.Log.d(
            "LauncherHomeKeys",
            "action=${event.action} keyCode=${event.keyCode} unicode=${event.unicodeChar} " +
                "meta=${event.metaState} searchFocused=${viewModel.searchFocused}"
        )
        if (event.action == KeyEvent.ACTION_UP && typeAheadConsumedKeys.remove(event.keyCode)) {
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN &&
            !viewModel.searchFocused &&
            !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        ) {
            val code = event.unicodeChar
            if (code != 0 && Character.isLetterOrDigit(code)) {
                viewModel.typeAhead(code.toChar())
                typeAheadConsumedKeys.add(event.keyCode)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processFireIntent(intent)
    }

    private fun processFireIntent(intent: Intent?) {
        if (intent?.action == ACTION_FIRE_SHORTCUT_INTENT_URI) {
            ShortcutFirer.fireShortcutIntentUriIntent(this, intent)
            // Blank the extra so a config change or relaunch can't re-fire it.
            intent.putExtra(ARG_SHORTCUT_INTENT_URI, "")
            setIntent(intent)
        }
    }

    companion object {
        const val ARG_SHORTCUT_INTENT_URI = "arg_shortcut_intent_uri"
        const val ARG_FIRE_INTENT_FROM_HOST = "arg_fire_intent_from_host"
        const val ACTION_FIRE_SHORTCUT_INTENT_URI = "action_fire_shortcut_intent_uri"

        @JvmStatic
        fun newFireShortcutIntentUriIntent(
            context: Context,
            shortcutIntentUri: String?,
            fireIntentFromHost: Intent?
        ): Intent {
            val newIntent = Intent(context, LauncherHomeActivity::class.java)
            newIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                Intent.FLAG_ACTIVITY_NO_HISTORY
            newIntent.action = ACTION_FIRE_SHORTCUT_INTENT_URI
            newIntent.putExtra(ARG_SHORTCUT_INTENT_URI, shortcutIntentUri)
            newIntent.putExtra(ARG_FIRE_INTENT_FROM_HOST, fireIntentFromHost)
            return newIntent
        }
    }
}
