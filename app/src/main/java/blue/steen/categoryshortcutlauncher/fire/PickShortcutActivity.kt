package blue.steen.categoryshortcutlauncher.fire

import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import blue.steen.categoryshortcutlauncher.ui.home.LauncherTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ACTION_CREATE_SHORTCUT provider: lets any host app (KeyMapper, Tasker,
 * widget pickers, …) bind one of the system's deep shortcuts as a plain
 * launchable shortcut. The returned shortcut intent targets
 * [FireShortcutActivity], which relays through LauncherApps.startShortcut.
 */
class PickShortcutActivity : ComponentActivity() {

    private val launcherApps by lazy {
        getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
    }

    data class Entry(
        val packageName: String,
        val shortcutId: String,
        val label: String,
        val appLabel: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LauncherTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                        Text(
                            "Pick a shortcut to fire",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(16.dp)
                        )
                        PickerList()
                    }
                }
            }
        }
    }

    private fun loadEntries(): Pair<List<Entry>, String?> {
        if (!launcherApps.hasShortcutHostPermission()) {
            return emptyList<Entry>() to
                "Shortcuts can only be listed while CategoryShortcutLauncher is the default launcher."
        }
        val query = LauncherApps.ShortcutQuery().setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
        )
        val shortcuts = try {
            launcherApps.getShortcuts(query, Process.myUserHandle()).orEmpty()
        } catch (e: Exception) {
            return emptyList<Entry>() to "Failed to query shortcuts: ${e.message}"
        }
        val pm = packageManager
        val entries = shortcuts
            .distinctBy { it.`package` + "/" + it.id }
            .map { info ->
                val appLabel = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(info.`package`, 0)).toString()
                } catch (e: Exception) {
                    info.`package`
                }
                Entry(
                    packageName = info.`package`,
                    shortcutId = info.id,
                    label = info.shortLabel?.toString() ?: info.longLabel?.toString() ?: info.id,
                    appLabel = appLabel
                )
            }
            .sortedWith(compareBy({ it.appLabel.lowercase() }, { it.label.lowercase() }))
        return entries to null
    }

    @Composable
    private fun PickerList() {
        val state by produceState<Pair<List<Entry>, String?>?>(null) {
            value = withContext(Dispatchers.IO) { loadEntries() }
        }
        val loaded = state
        if (loaded == null) {
            Text("Loading…", modifier = Modifier.padding(16.dp))
            return
        }
        val (entries, error) = loaded
        if (error != null) {
            Text(error, modifier = Modifier.padding(16.dp))
            return
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(entries, key = { it.packageName + "/" + it.shortcutId }) { entry ->
                EntryRow(entry)
            }
        }
    }

    @Composable
    private fun EntryRow(entry: Entry) {
        val icon by produceState<ImageBitmap?>(null, entry.packageName, entry.shortcutId) {
            value = withContext(Dispatchers.IO) { iconBitmapFor(entry)?.asImageBitmap() }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { returnResult(entry) }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val bitmap = icon
            if (bitmap != null) {
                Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(40.dp))
            } else {
                Box(modifier = Modifier.size(40.dp))
            }
            Column(modifier = Modifier.padding(start = 16.dp)) {
                Text(entry.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    entry.appLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    private fun iconBitmapFor(entry: Entry, sizePx: Int = 108): Bitmap? = try {
        val query = LauncherApps.ShortcutQuery()
            .setPackage(entry.packageName)
            .setShortcutIds(listOf(entry.shortcutId))
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
            )
        val info: ShortcutInfo? =
            launcherApps.getShortcuts(query, Process.myUserHandle())?.firstOrNull()
        info?.let {
            launcherApps.getShortcutIconDrawable(it, resources.displayMetrics.densityDpi)
                ?.toBitmap(sizePx, sizePx)
        }
    } catch (e: Exception) {
        null
    }

    private fun returnResult(entry: Entry) {
        val fireIntent = Intent(FireShortcutActivity.ACTION_FIRE)
            .setClass(this, FireShortcutActivity::class.java)
            .putExtra(FireShortcutActivity.EXTRA_PACKAGE, entry.packageName)
            .putExtra(FireShortcutActivity.EXTRA_SHORTCUT_ID, entry.shortcutId)

        val result = Intent()
            .putExtra(Intent.EXTRA_SHORTCUT_INTENT, fireIntent)
            .putExtra(Intent.EXTRA_SHORTCUT_NAME, entry.label)
        iconBitmapFor(entry, 96)?.let { result.putExtra(Intent.EXTRA_SHORTCUT_ICON, it) }

        setResult(RESULT_OK, result)
        finish()
    }
}
