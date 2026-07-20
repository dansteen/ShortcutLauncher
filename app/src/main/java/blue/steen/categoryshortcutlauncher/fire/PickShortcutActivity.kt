package blue.steen.categoryshortcutlauncher.fire

import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ACTION_CREATE_SHORTCUT provider ("Trigger App Shortcut"): lets any host app
 * (KeyMapper, Tasker, widget pickers, …) bind one of the system's deep
 * shortcuts as a plain launchable shortcut. The returned shortcut intent
 * targets [FireShortcutActivity], which relays through
 * LauncherApps.startShortcut, and carries the source shortcut's own icon.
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

    data class AppGroup(
        val packageName: String,
        val appLabel: String,
        val entries: List<Entry>
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                        Text(
                            "Trigger App Shortcut",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(16.dp)
                        )
                        PickerList()
                    }
                }
            }
        }
    }

    private fun loadGroups(): Pair<List<AppGroup>, String?> {
        if (!launcherApps.hasShortcutHostPermission()) {
            return emptyList<AppGroup>() to
                "Shortcuts can only be listed while Keyboard Launcher is the default launcher."
        }
        // Query per package rather than globally: global queries can omit
        // some apps' manifest (static) shortcuts, so walk every launchable
        // package and ask for its manifest + dynamic + pinned shortcuts.
        val user = Process.myUserHandle()
        val packages = try {
            launcherApps.getActivityList(null, user)
                .mapTo(LinkedHashSet()) { it.componentName.packageName }
        } catch (e: Exception) {
            return emptyList<AppGroup>() to "Failed to list apps: ${e.message}"
        }
        val shortcuts = packages.flatMap { pkg ->
            try {
                val query = LauncherApps.ShortcutQuery()
                    .setPackage(pkg)
                    .setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                    )
                launcherApps.getShortcuts(query, user).orEmpty()
            } catch (e: Exception) {
                emptyList()
            }
        }
        val pm = packageManager
        val groups = shortcuts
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
            .groupBy { it.packageName }
            .map { (pkg, entries) ->
                AppGroup(
                    packageName = pkg,
                    appLabel = entries.first().appLabel,
                    entries = entries.sortedBy { it.label.lowercase() }
                )
            }
            .sortedBy { it.appLabel.lowercase() }
        return groups to null
    }

    @Composable
    private fun PickerList() {
        val state by produceState<Pair<List<AppGroup>, String?>?>(null) {
            value = withContext(Dispatchers.IO) { loadGroups() }
        }
        val loaded = state
        if (loaded == null) {
            Text("Loading…", modifier = Modifier.padding(16.dp))
            return
        }
        val (groups, error) = loaded
        if (error != null) {
            Text(error, modifier = Modifier.padding(16.dp))
            return
        }
        // Each app is a collapsible category, collapsed by default.
        var expanded by remember { mutableStateOf(setOf<String>()) }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            groups.forEach { group ->
                item(key = "app:" + group.packageName) {
                    AppHeaderRow(
                        group = group,
                        expanded = group.packageName in expanded,
                        onToggle = {
                            expanded = if (group.packageName in expanded)
                                expanded - group.packageName
                            else
                                expanded + group.packageName
                        }
                    )
                }
                if (group.packageName in expanded) {
                    items(
                        group.entries,
                        key = { it.packageName + "/" + it.shortcutId }
                    ) { entry ->
                        EntryRow(entry)
                    }
                }
            }
        }
    }

    @Composable
    private fun AppHeaderRow(group: AppGroup, expanded: Boolean, onToggle: () -> Unit) {
        val icon by produceState<ImageBitmap?>(null, group.packageName) {
            value = withContext(Dispatchers.IO) { appIconBitmap(group.packageName)?.asImageBitmap() }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (expanded) "▾" else "▸",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.outline
            )
            val bitmap = icon
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 12.dp).size(32.dp)
                )
            } else {
                Box(modifier = Modifier.padding(start = 12.dp).size(32.dp))
            }
            Text(
                group.appLabel,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp).weight(1f)
            )
            Text(
                group.entries.size.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }

    @Composable
    private fun EntryRow(entry: Entry) {
        val icon by produceState<ImageBitmap?>(null, entry.packageName, entry.shortcutId) {
            value = withContext(Dispatchers.IO) { entryIconBitmap(entry)?.asImageBitmap() }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { returnResult(entry) }
                .padding(start = 48.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val bitmap = icon
            if (bitmap != null) {
                Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(36.dp))
            } else {
                Box(modifier = Modifier.size(36.dp))
            }
            Text(
                entry.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp)
            )
        }
    }

    private fun shortcutInfoFor(entry: Entry): ShortcutInfo? = try {
        val query = LauncherApps.ShortcutQuery()
            .setPackage(entry.packageName)
            .setShortcutIds(listOf(entry.shortcutId))
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
            )
        launcherApps.getShortcuts(query, Process.myUserHandle())?.firstOrNull()
    } catch (e: Exception) {
        null
    }

    private fun appIconBitmap(packageName: String, sizePx: Int = 108): Bitmap? = try {
        packageManager.getApplicationIcon(packageName).toBitmap(sizePx, sizePx)
    } catch (e: Exception) {
        null
    }

    /** The shortcut's own icon, falling back to its source app's icon. */
    private fun entryIconBitmap(entry: Entry, sizePx: Int = 108): Bitmap? {
        val shortcutIcon = try {
            shortcutInfoFor(entry)?.let {
                launcherApps.getShortcutIconDrawable(it, resources.displayMetrics.densityDpi)
                    ?.toBitmap(sizePx, sizePx)
            }
        } catch (e: Exception) {
            null
        }
        return shortcutIcon ?: appIconBitmap(entry.packageName, sizePx)
    }

    private fun returnResult(entry: Entry) {
        val fireIntent = Intent(FireShortcutActivity.ACTION_FIRE)
            .setClass(this, FireShortcutActivity::class.java)
            .putExtra(FireShortcutActivity.EXTRA_PACKAGE, entry.packageName)
            .putExtra(FireShortcutActivity.EXTRA_SHORTCUT_ID, entry.shortcutId)

        val result = Intent()
            .putExtra(Intent.EXTRA_SHORTCUT_INTENT, fireIntent)
            .putExtra(Intent.EXTRA_SHORTCUT_NAME, entry.label)

        // Hand the host the source shortcut's icon (or its app's icon) so the
        // bound shortcut doesn't wear our launcher's icon. Provide it both as
        // a bitmap and as an icon resource reference into the source app —
        // hosts differ in which extra they honor, and some fall back to the
        // shortcut intent's target activity icon (ours) if their preferred
        // extra is absent.
        val bitmap = entryIconBitmap(entry, 192)
        bitmap?.let { result.putExtra(Intent.EXTRA_SHORTCUT_ICON, it) }
        val iconResource = sourceAppIconResource(entry.packageName)
        iconResource?.let { result.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE, it) }

        // Modern hosts read the O+ PinItemRequest format (the same one
        // ShortcutManager.createShortcutResultIntent produces) and take the
        // icon from the embedded ShortcutInfo — set that icon to the source
        // shortcut's own image too.
        var modern = false
        try {
            val shortcutManager = getSystemService(ShortcutManager::class.java)
            val builder = ShortcutInfo.Builder(this, "fire:${entry.packageName}:${entry.shortcutId}")
                .setShortLabel(entry.label)
                .setIntent(Intent(fireIntent))
            bitmap?.let { builder.setIcon(Icon.createWithBitmap(it)) }
            shortcutManager.createShortcutResultIntent(builder.build())?.extras?.let {
                result.putExtras(it)
                modern = true
            }
        } catch (e: Exception) {
            android.util.Log.w("PickShortcut", "modern result intent failed: $e")
        }

        android.util.Log.d(
            "PickShortcut",
            "returnResult ${entry.packageName}/${entry.shortcutId} " +
                "bitmap=${bitmap != null} iconRes=${iconResource?.resourceName} modern=$modern"
        )

        setResult(RESULT_OK, result)
        finish()
    }

    /** A ShortcutIconResource pointing at the source app's own launcher icon. */
    private fun sourceAppIconResource(packageName: String): Intent.ShortcutIconResource? = try {
        val appInfo = packageManager.getApplicationInfo(packageName, 0)
        if (appInfo.icon != 0) {
            val resources = packageManager.getResourcesForApplication(appInfo)
            Intent.ShortcutIconResource().apply {
                this.packageName = packageName
                this.resourceName = resources.getResourceName(appInfo.icon)
            }
        } else null
    } catch (e: Exception) {
        null
    }
}
