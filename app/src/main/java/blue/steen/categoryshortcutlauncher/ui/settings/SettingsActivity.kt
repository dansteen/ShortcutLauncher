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
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCommandKey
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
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
        var gestureAreaDialog by remember { mutableStateOf(false) }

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
                subtitle = "Edges, position, and size of the draw handles"
            ) {
                gestureAreaDialog = true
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

        if (gestureAreaDialog) {
            GestureAreaDialog(onDone = { gestureAreaDialog = false })
        }
    }

    /**
     * Edits the gesture-handle placement. Changes apply live (the
     * accessibility service re-places the handles as you drag), so the
     * effect is visible immediately at the screen edges.
     */
    @Composable
    private fun GestureAreaDialog(onDone: () -> Unit) {
        val repo = remember { KeyShortcutRepository.get(this) }
        var config by remember { mutableStateOf(repo.gestureArea.value) }

        fun update(new: KeyShortcutRepository.GestureAreaConfig) {
            config = new
            repo.setGestureArea(new)
        }

        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("Gesture area") },
            text = {
                Column {
                    Text(
                        "Drags starting on an edge handle draw a gesture. " +
                            "Changes apply immediately — watch the screen edges.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Right edge", modifier = Modifier.weight(1f))
                        Switch(
                            checked = config.rightEdge,
                            onCheckedChange = { update(config.copy(rightEdge = it)) }
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Left edge", modifier = Modifier.weight(1f))
                        Switch(
                            checked = config.leftEdge,
                            onCheckedChange = { update(config.copy(leftEdge = it)) }
                        )
                    }
                    if (!config.leftEdge && !config.rightEdge) {
                        Text(
                            "Both edges off — gesture shortcuts are disabled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Match mirrored gestures")
                            Text(
                                "A glyph also fires drawn flipped left-to-right",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Switch(
                            checked = config.matchMirrored,
                            onCheckedChange = { update(config.copy(matchMirrored = it)) }
                        )
                    }
                    Text(
                        "Vertical position — ${config.positionPercent}%",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                    Slider(
                        value = config.positionPercent.toFloat(),
                        onValueChange = { update(config.copy(positionPercent = it.toInt())) },
                        valueRange = 0f..100f
                    )
                    Text(
                        "Length — ${config.lengthDp} dp",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = config.lengthDp.toFloat(),
                        onValueChange = { update(config.copy(lengthDp = it.toInt())) },
                        valueRange = 60f..480f
                    )
                    Text(
                        "Thickness — ${config.thicknessDp} dp",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = config.thicknessDp.toFloat(),
                        onValueChange = { update(config.copy(thicknessDp = it.toInt())) },
                        valueRange = 6f..48f
                    )
                }
            },
            confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
            dismissButton = {
                TextButton(onClick = {
                    update(
                        KeyShortcutRepository.GestureAreaConfig(
                            leftEdge = false,
                            rightEdge = true,
                            positionPercent = 50,
                            lengthDp = 140,
                            thicknessDp = 10,
                            matchMirrored = true
                        )
                    )
                }) { Text("Reset") }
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
