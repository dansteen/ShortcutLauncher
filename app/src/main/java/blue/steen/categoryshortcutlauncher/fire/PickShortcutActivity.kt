package blue.steen.categoryshortcutlauncher.fire

import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcelable
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
 * (KeyMapper, Tasker, widget pickers, …) bind an app shortcut as a plain
 * launchable shortcut. Lists deep shortcuts (manifest/dynamic/pinned) AND
 * configurable ACTION_CREATE_SHORTCUT factories in the same per-app groups —
 * no distinction. The returned shortcut intent targets
 * [FireShortcutActivity], relaying via LauncherApps.startShortcut for deep
 * shortcuts or an embedded intent URI for configured ones, and carries the
 * source shortcut's own icon.
 */
class PickShortcutActivity : ComponentActivity() {

    private val launcherApps by lazy {
        getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
    }

    /** configComponent == null -> deep shortcut; else a CREATE_SHORTCUT factory. */
    data class Entry(
        val packageName: String,
        val shortcutId: String,
        val label: String,
        val appLabel: String,
        val configComponent: ComponentName? = null
    )

    data class AppGroup(
        val packageName: String,
        val appLabel: String,
        val entries: List<Entry>
    )

    private var pendingFactory: Entry? = null
    private lateinit var configLauncher: ActivityResultLauncher<Intent>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val entry = pendingFactory
            pendingFactory = null
            if (result.resultCode == RESULT_OK && entry != null) {
                handleConfigResult(entry, result.data)
            }
        }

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

    private fun appLabelOf(packageName: String): String = try {
        packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(packageName, 0)
        ).toString()
    } catch (e: Exception) {
        packageName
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
        val deepEntries = packages.flatMap { pkg ->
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
            .distinctBy { it.`package` + "/" + it.id }
            .map { info ->
                Entry(
                    packageName = info.`package`,
                    shortcutId = info.id,
                    label = info.shortLabel?.toString() ?: info.longLabel?.toString() ?: info.id,
                    appLabel = appLabelOf(info.`package`)
                )
            }

        // Configurable shortcut factories, listed in the same groups.
        val factoryEntries = try {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_CREATE_SHORTCUT), 0)
        } catch (e: Exception) {
            emptyList()
        }.mapNotNull { resolveInfo ->
            val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
            if (activityInfo.packageName == packageName) return@mapNotNull null
            Entry(
                packageName = activityInfo.packageName,
                shortcutId = "",
                label = resolveInfo.loadLabel(packageManager)?.toString() ?: activityInfo.name,
                appLabel = appLabelOf(activityInfo.packageName),
                configComponent = ComponentName(activityInfo.packageName, activityInfo.name)
            )
        }

        val groups = (deepEntries + factoryEntries)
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
        var query by remember { mutableStateOf("") }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text("Search apps and shortcuts") }
        )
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
        // A matching app name keeps the whole group; otherwise the group is
        // narrowed to its matching entries. Search results render expanded.
        val trimmed = query.trim()
        val searching = trimmed.isNotEmpty()
        val shown = if (!searching) groups else groups.mapNotNull { group ->
            if (group.appLabel.contains(trimmed, ignoreCase = true)) {
                group
            } else {
                group.entries.filter { it.label.contains(trimmed, ignoreCase = true) }
                    .takeIf { it.isNotEmpty() }
                    ?.let { group.copy(entries = it) }
            }
        }
        // Each app is a collapsible category, collapsed by default.
        var expanded by remember { mutableStateOf(setOf<String>()) }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            shown.forEach { group ->
                item(key = "app:" + group.packageName) {
                    AppHeaderRow(
                        group = group,
                        expanded = searching || group.packageName in expanded,
                        onToggle = {
                            expanded = if (group.packageName in expanded)
                                expanded - group.packageName
                            else
                                expanded + group.packageName
                        }
                    )
                }
                if (searching || group.packageName in expanded) {
                    items(
                        group.entries,
                        key = {
                            it.configComponent?.let { c -> "cfg:" + c.flattenToString() }
                                ?: (it.packageName + "/" + it.shortcutId)
                        }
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
        val icon by produceState<ImageBitmap?>(null, entry.packageName, entry.shortcutId, entry.configComponent) {
            value = withContext(Dispatchers.IO) { entryIconBitmap(entry)?.asImageBitmap() }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    val component = entry.configComponent
                    if (component == null) {
                        returnDeepResult(entry)
                    } else {
                        // Run the app's config UI; its result comes back to
                        // configLauncher and is normalized in handleConfigResult.
                        pendingFactory = entry
                        configLauncher.launch(
                            Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(component)
                        )
                    }
                }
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

    /** Normalizes a factory's config result into our uniform relay contract. */
    private fun handleConfigResult(entry: Entry, data: Intent?) {
        if (data == null) return

        // Modern apps return a PinItemRequest — secretly a deep shortcut.
        val request = data
            .getParcelableExtra<Parcelable>(LauncherApps.EXTRA_PIN_ITEM_REQUEST)
            as? LauncherApps.PinItemRequest
        if (request != null &&
            request.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT &&
            request.isValid
        ) {
            val info = request.shortcutInfo
            if (info != null) {
                request.accept()
                returnDeepResult(
                    Entry(
                        packageName = info.`package`,
                        shortcutId = info.id,
                        label = info.shortLabel?.toString() ?: info.longLabel?.toString() ?: info.id,
                        appLabel = appLabelOf(info.`package`)
                    )
                )
                return
            }
        }

        // Legacy result: a raw launchable intent.
        @Suppress("DEPRECATION")
        val rawIntent = data.getParcelableExtra<Intent>(Intent.EXTRA_SHORTCUT_INTENT) ?: return
        val name = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME) ?: entry.label
        @Suppress("DEPRECATION")
        val resultIcon = data.getParcelableExtra<Bitmap>(Intent.EXTRA_SHORTCUT_ICON)

        val fireIntent = Intent(FireShortcutActivity.ACTION_FIRE)
            .setClass(this, FireShortcutActivity::class.java)
            .putExtra(FireShortcutActivity.EXTRA_SHORTCUT_INTENT_URI, rawIntent.toUri(0))
        finishWithResult(
            fireIntent = fireIntent,
            label = name,
            iconBitmap = resultIcon ?: appIconBitmap(entry.packageName),
            iconResourcePackage = entry.packageName,
            shortcutIdForModernResult = "fire-uri:${rawIntent.toUri(0).hashCode()}"
        )
    }

    private fun returnDeepResult(entry: Entry) {
        val fireIntent = Intent(FireShortcutActivity.ACTION_FIRE)
            .setClass(this, FireShortcutActivity::class.java)
            .putExtra(FireShortcutActivity.EXTRA_PACKAGE, entry.packageName)
            .putExtra(FireShortcutActivity.EXTRA_SHORTCUT_ID, entry.shortcutId)
        finishWithResult(
            fireIntent = fireIntent,
            label = entry.label,
            iconBitmap = entryIconBitmap(entry, 192),
            iconResourcePackage = entry.packageName,
            shortcutIdForModernResult = "fire:${entry.packageName}:${entry.shortcutId}"
        )
    }

    /** Shared result contract for hosts: legacy extras + modern PinItemRequest. */
    private fun finishWithResult(
        fireIntent: Intent,
        label: String,
        iconBitmap: Bitmap?,
        iconResourcePackage: String,
        shortcutIdForModernResult: String
    ) {
        val result = Intent()
            .putExtra(Intent.EXTRA_SHORTCUT_INTENT, fireIntent)
            .putExtra(Intent.EXTRA_SHORTCUT_NAME, label)
        iconBitmap?.let { result.putExtra(Intent.EXTRA_SHORTCUT_ICON, it) }
        sourceAppIconResource(iconResourcePackage)?.let {
            result.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE, it)
        }

        // Modern hosts read the O+ PinItemRequest format and take the icon
        // from the embedded ShortcutInfo.
        var modern = false
        try {
            val shortcutManager = getSystemService(ShortcutManager::class.java)
            val builder = ShortcutInfo.Builder(this, shortcutIdForModernResult)
                .setShortLabel(label)
                .setIntent(Intent(fireIntent))
            iconBitmap?.let { builder.setIcon(Icon.createWithBitmap(it)) }
            shortcutManager.createShortcutResultIntent(builder.build())?.extras?.let {
                result.putExtras(it)
                modern = true
            }
        } catch (e: Exception) {
            android.util.Log.w("PickShortcut", "modern result intent failed: $e")
        }

        android.util.Log.d(
            "PickShortcut",
            "returnResult label=$label bitmap=${iconBitmap != null} modern=$modern"
        )
        setResult(RESULT_OK, result)
        finish()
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

    /** The entry's own icon: shortcut icon, factory activity icon, or app icon. */
    private fun entryIconBitmap(entry: Entry, sizePx: Int = 108): Bitmap? {
        entry.configComponent?.let { component ->
            return try {
                packageManager.getActivityIcon(component).toBitmap(sizePx, sizePx)
            } catch (e: Exception) {
                appIconBitmap(entry.packageName, sizePx)
            }
        }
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
