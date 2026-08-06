package blue.steen.categoryshortcutlauncher.ui.settings

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import blue.steen.categoryshortcutlauncher.data.WallpaperRotation
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import com.agnostic.apollo.taskerlaunchershortcut.utils.LauncherUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * All wallpaper configuration in one place: the system picker, and the
 * Pinterest rotation with separate sources for the main and cover screens
 * of dual-screen devices.
 */
class WallpaperActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    WallpaperScreen()
                }
            }
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    @Composable
    private fun WallpaperScreen() {
        val repo = remember { LauncherRepository.get(this) }
        // Foldables carry a hinge-angle sensor; plain phones and tablets
        // don't — so this gates the cover-screen source cleanly.
        val dualScreen = remember {
            packageManager.hasSystemFeature("android.hardware.sensor.hinge_angle")
        }
        val config by repo.wallpaperRotation.collectAsState()
        var url by remember { mutableStateOf(config.boardUrl) }
        var coverUrl by remember { mutableStateOf(config.coverBoardUrl) }
        var enabled by remember { mutableStateOf(config.enabled) }
        var interval by remember { mutableStateOf(config.intervalMinutes) }
        var applyToLock by remember { mutableStateOf(config.applyToLock) }
        var wifiOnly by remember { mutableStateOf(config.wifiOnly) }

        fun current() = config.copy(
            boardUrl = url.trim(),
            coverBoardUrl = coverUrl.trim(),
            enabled = enabled,
            intervalMinutes = interval,
            applyToLock = applyToLock,
            wifiOnly = wifiOnly
        )

        /** Persists, re-resolving the links; optionally rotates after. */
        fun saveThen(rotate: Boolean) {
            val candidate = current()
            lifecycleScope.launch {
                // Always re-resolve on save: it self-heals a stale or
                // wrongly resolved board from an earlier version, at the
                // cost of one small fetch.
                var resolved = candidate
                if (candidate.boardUrl.isNotBlank()) {
                    val path = withContext(Dispatchers.IO) {
                        runCatching {
                            WallpaperRotation.resolveBoardPath(candidate.boardUrl)
                        }.getOrNull()
                    }
                    resolved = resolved.copy(boardPath = path ?: "")
                    if (path == null) toast("Couldn't find a board at the main link")
                }
                if (candidate.coverBoardUrl.isNotBlank()) {
                    val path = withContext(Dispatchers.IO) {
                        runCatching {
                            WallpaperRotation.resolveBoardPath(candidate.coverBoardUrl)
                        }.getOrNull()
                    }
                    resolved = resolved.copy(coverBoardPath = path ?: "")
                    if (path == null) toast("Couldn't find a board at the cover link")
                }
                repo.setWallpaperRotation(resolved)
                if (rotate) {
                    toast("Fetching wallpapers from Pinterest…")
                    val result = withContext(Dispatchers.IO) {
                        runCatching { WallpaperRotation.rotate(this@WallpaperActivity) }
                    }
                    toast(
                        result.fold(
                            { "Wallpaper updated" },
                            { "Rotation failed — ${it.message}" }
                        )
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text("Wallpaper", style = MaterialTheme.typography.titleLarge)
            Text(
                "The homescreen shows the system wallpaper.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            OutlinedButton(onClick = {
                LauncherUtils.openWallpaperPicker(this@WallpaperActivity)
            }) { Text("Open the system wallpaper picker") }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text("Pinterest rotation", style = MaterialTheme.typography.titleMedium)
            Text(
                "Rotates the wallpaper through a public board's ~25 most " +
                    "recent pins. Paste a board or pin link — pin.it share " +
                    "links work too, and a pin resolves to the board it " +
                    "was saved to.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                singleLine = true,
                label = { Text("Board — main screen") },
                placeholder = { Text("pinterest.com/user/board") },
                modifier = Modifier.fillMaxWidth()
            )
            if (config.boardPath.isNotBlank()) {
                Text(
                    "Board: ${config.boardPath}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            if (dualScreen) {
                OutlinedTextField(
                    value = coverUrl,
                    onValueChange = { coverUrl = it },
                    singleLine = true,
                    label = { Text("Board — cover screen") },
                    placeholder = { Text("Blank = same wallpaper everywhere") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                if (config.coverBoardPath.isNotBlank()) {
                    Text(
                        "Board: ${config.coverBoardPath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Text(
                    "Android has one system wallpaper, so the cover-screen " +
                        "image is drawn by the launcher itself on the cover " +
                        "display.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) {
                Text("Rotate automatically", modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = {
                    enabled = it
                    saveThen(rotate = false)
                })
            }
            if (enabled) {
                listOf(
                    60 to "Every hour",
                    180 to "Every 3 hours",
                    360 to "Every 6 hours",
                    1440 to "Once a day"
                ).forEach { (minutes, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                interval = minutes
                                saveThen(rotate = false)
                            }
                    ) {
                        RadioButton(
                            selected = interval == minutes,
                            onClick = {
                                interval = minutes
                                saveThen(rotate = false)
                            }
                        )
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Also set the lock screen", modifier = Modifier.weight(1f))
                Switch(checked = applyToLock, onCheckedChange = {
                    applyToLock = it
                    saveThen(rotate = false)
                })
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Wi-Fi only", modifier = Modifier.weight(1f))
                Switch(checked = wifiOnly, onCheckedChange = {
                    wifiOnly = it
                    saveThen(rotate = false)
                })
            }

            Row(modifier = Modifier.padding(top = 8.dp)) {
                Button(
                    enabled = url.isNotBlank() || coverUrl.isNotBlank(),
                    onClick = { saveThen(rotate = true) }
                ) { Text("Save and rotate now") }
                OutlinedButton(
                    onClick = { saveThen(rotate = false); toast("Saved") },
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("Save") }
            }
        }
    }
}
