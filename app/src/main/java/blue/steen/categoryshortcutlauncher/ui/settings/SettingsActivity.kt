package blue.steen.categoryshortcutlauncher.ui.settings

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.BubbleChart
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCommandKey
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import blue.steen.categoryshortcutlauncher.console.ConsoleActivity
import blue.steen.categoryshortcutlauncher.keys.KeyShortcutRepository
import blue.steen.categoryshortcutlauncher.keys.KeyboardShortcutsActivity
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import com.agnostic.apollo.taskerlaunchershortcut.utils.LauncherUtils

/**
 * The app-drawer face of Direct Launcher: tapping the app icon (here or in
 * any other launcher) opens this settings hub instead of the homescreen.
 */
class SettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SettingsScreen()
                }
            }
        }
    }

    private fun serviceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains(packageName)
    }

    @Composable
    private fun SettingsScreen() {
        // Re-check the accessibility state whenever we resume (e.g. coming
        // back from the accessibility settings screen).
        var tick by remember { mutableIntStateOf(0) }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) tick++
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        val keysEnabled = remember(tick) { serviceEnabled() }

        val version = remember {
            try {
                packageManager.getPackageInfo(packageName, 0).versionName
            } catch (e: Exception) {
                null
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text("Direct Launcher", style = MaterialTheme.typography.titleLarge)
            Text(
                "Settings",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            SettingsRow(
                icon = Icons.Filled.Keyboard,
                title = "Shortcuts",
                subtitle = "Key combos, drawn gestures, contexts, and actions"
            ) {
                startActivity(Intent(this@SettingsActivity, KeyboardShortcutsActivity::class.java))
            }

            SettingsRow(
                icon = Icons.Filled.Terminal,
                title = "Console",
                subtitle = "Launch apps, math, unit and timezone conversion"
            ) {
                startActivity(Intent(this@SettingsActivity, ConsoleActivity::class.java))
            }

            SettingsRow(
                icon = Icons.Filled.Gesture,
                title = "Gesture area",
                subtitle = "Draw handles and the gesture library"
            ) {
                startActivity(Intent(this@SettingsActivity, GestureAreaActivity::class.java))
            }

            SettingsRow(
                icon = Icons.Filled.BubbleChart,
                title = "Launch arcs",
                subtitle = "Radial menus you slide into from an edge"
            ) {
                startActivity(Intent(this@SettingsActivity, ArcActivity::class.java))
            }

            SettingsRow(
                icon = Icons.Filled.Accessibility,
                title = "Accessibility service",
                subtitle = if (keysEnabled) {
                    "Enabled — global shortcuts are active"
                } else {
                    "Disabled — enable it so shortcuts work everywhere"
                }
            ) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            SettingsRow(
                icon = Icons.Filled.Wallpaper,
                title = "Set wallpaper",
                subtitle = "The homescreen shows the system wallpaper"
            ) {
                startActivity(
                    Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Set wallpaper")
                )
            }

            SettingsRow(
                icon = Icons.Filled.KeyboardCommandKey,
                title = "Physical keyboard",
                subtitle = "System layouts, including Caps Lock as Escape"
            ) {
                startActivity(Intent(Settings.ACTION_HARD_KEYBOARD_SETTINGS))
            }

            var noopDialog by remember { mutableStateOf(false) }
            SettingsRow(
                icon = Icons.Filled.KeyboardHide,
                title = "No-op keyboard",
                subtitle = "Kill the soft-keyboard bar when typing on a physical keyboard"
            ) {
                noopDialog = true
            }
            if (noopDialog) {
                NoOpKeyboardDialog(onDismiss = { noopDialog = false })
            }

            SettingsRow(
                icon = Icons.Filled.Home,
                title = "Change default launcher",
                subtitle = "Shortcut firing requires being the default launcher"
            ) {
                LauncherUtils.changeDefaultLauncherInitiate(this@SettingsActivity)
            }

            if (version != null) {
                Text(
                    "Version $version",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 16.dp)
                )
            }
        }

    }

    /**
     * The no-op IME: a keyboard that shows nothing. Enabled here as an
     * automatic switch — when a physical keyboard connects, the service
     * makes it the default IME (so no soft-keyboard bar appears over text
     * fields) and restores the previous keyboard on disconnect. The
     * switching itself needs WRITE_SECURE_SETTINGS, granted once over adb.
     */
    @Composable
    private fun NoOpKeyboardDialog(onDismiss: () -> Unit) {
        val repo = remember { KeyShortcutRepository.get(this) }
        val autoSwitch by repo.noopImeAutoSwitch.collectAsState()
        val permissionGranted = remember {
            checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("No-op keyboard") },
            text = {
                Column {
                    Text(
                        "With a physical keyboard connected, Android still pops " +
                            "up the soft keyboard's toolbar over every text " +
                            "field. The no-op keyboard is an input method that " +
                            "shows nothing at all — hardware keys work normally.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    ) {
                        Text(
                            "Switch to it automatically while a physical " +
                                "keyboard is connected, and back when it " +
                                "disconnects",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Switch(
                            checked = autoSwitch,
                            onCheckedChange = { repo.setNoopImeAutoSwitch(it) }
                        )
                    }
                    if (!permissionGranted) {
                        Text(
                            "Switching keyboards programmatically needs a " +
                                "one-time permission grant over adb:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            "adb shell pm grant $packageName " +
                                "android.permission.WRITE_SECURE_SETTINGS",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace
                            ),
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    } else {
                        Text(
                            "adb permission granted — automatic switching is " +
                                "ready.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    TextButton(
                        onClick = {
                            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                        },
                        modifier = Modifier.padding(top = 4.dp)
                    ) { Text("Open system keyboard list") }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        )
    }

    @Composable
    private fun SettingsRow(
        icon: ImageVector,
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 14.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(20.dp))
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}
