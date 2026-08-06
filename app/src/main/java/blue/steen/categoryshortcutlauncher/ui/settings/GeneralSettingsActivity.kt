package blue.steen.categoryshortcutlauncher.ui.settings

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import blue.steen.categoryshortcutlauncher.keys.openAccessibilityServiceSettings
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import com.agnostic.apollo.taskerlaunchershortcut.utils.LauncherUtils
import kotlinx.coroutines.launch

/** The hub's housekeeping drawer: service status, defaults, and toggles. */
class GeneralSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    GeneralScreen()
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
    private fun GeneralScreen() {
        val repo = remember { LauncherRepository.get(this) }
        val doubleTapHide by repo.homeDoubleTapHide.collectAsState()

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

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text("Settings", style = MaterialTheme.typography.titleLarge)
            Text(
                "Service status, defaults, and behavior toggles.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            SettingsRow(
                icon = Icons.Filled.Accessibility,
                title = "Accessibility service",
                subtitle = if (keysEnabled) {
                    "Enabled — global shortcuts are active"
                } else {
                    "Disabled — enable it so shortcuts work everywhere"
                }
            ) {
                openAccessibilityServiceSettings(this@GeneralSettingsActivity)
            }

            SettingsRow(
                icon = Icons.Filled.ClearAll,
                title = "Clear new-app markers",
                subtitle = "Remove the dots on recently installed apps"
            ) {
                lifecycleScope.launch {
                    LauncherRepository.get(this@GeneralSettingsActivity).clearAllNewFlags()
                    Toast.makeText(
                        this@GeneralSettingsActivity,
                        "New-app markers cleared",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            SettingsRow(
                icon = Icons.Filled.Home,
                title = "Change default launcher",
                subtitle = "Shortcut firing requires being the default launcher"
            ) {
                LauncherUtils.changeDefaultLauncherInitiate(this@GeneralSettingsActivity)
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Double-tap to hide the homescreen",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        "Double-tap the wallpaper to hide the icons, rail, " +
                            "and search; a single tap brings them back.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = doubleTapHide,
                    onCheckedChange = { repo.setHomeDoubleTapHide(it) }
                )
            }
        }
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
