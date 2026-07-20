package com.agnostic.apollo.taskerlaunchershortcut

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
import com.agnostic.apollo.taskerlaunchershortcut.utils.LauncherUtils
import kotlinx.coroutines.launch

/** The HOME activity: hosts the Compose category-region homescreen. */
class LauncherHomeActivity : ComponentActivity() {

    private val viewModel: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            HomeScreen(
                viewModel = viewModel,
                menuActions = HomeMenuActions(
                    onChangeLauncher = { LauncherUtils.changeDefaultLauncherInitiate(this) },
                    onKeyboardShortcuts = {
                        startActivity(
                            Intent(this, blue.steen.categoryshortcutlauncher.keys.KeyboardShortcutsActivity::class.java)
                        )
                    },
                    onConsole = {
                        startActivity(
                            Intent(this, blue.steen.categoryshortcutlauncher.console.ConsoleActivity::class.java)
                        )
                    },
                    onSetWallpaper = {
                        // Android owns the wallpaper; just open its chooser.
                        startActivity(
                            Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Set wallpaper")
                        )
                    }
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    /**
     * Hardware-keyboard type-ahead: typing a letter or digit anywhere on the
     * homescreen focuses the search field and starts filtering with it.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN &&
            !viewModel.searchFocused &&
            !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        ) {
            val code = event.unicodeChar
            if (code != 0 && Character.isLetterOrDigit(code)) {
                viewModel.typeAhead(code.toChar())
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
