package blue.steen.categoryshortcutlauncher.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Process
import android.os.UserHandle
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/**
 * Thin wrapper over LauncherApps for the primary user profile: enumerating
 * launchable activities, resolving icons (with an in-memory cache), and
 * starting apps and deep shortcuts.
 */
class AppInventory(private val context: Context) {

    private val launcherApps =
        context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
    private val user: UserHandle = Process.myUserHandle()
    private val density: Int get() = context.resources.displayMetrics.densityDpi

    private val iconCache = LruCache<String, ImageBitmap>(512)

    fun launcherActivities(): List<LauncherActivityInfo> =
        launcherApps.getActivityList(null, user)

    fun registerCallback(onChanged: () -> Unit): LauncherApps.Callback {
        val callback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackageAdded(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackageChanged(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackagesAvailable(p: Array<out String>?, u: UserHandle?, r: Boolean) = onChanged()
            override fun onPackagesUnavailable(p: Array<out String>?, u: UserHandle?, r: Boolean) = onChanged()
        }
        launcherApps.registerCallback(callback)
        return callback
    }

    private fun cacheKey(item: ItemEntity) =
        "${item.kind}:${item.packageName}/${item.className}/${item.shortcutId}"

    /** Non-blocking cache lookup; null if the icon hasn't been rendered yet. */
    fun cachedIcon(item: ItemEntity): ImageBitmap? = iconCache.get(cacheKey(item))

    /** Blocking; call from a background dispatcher. */
    fun iconFor(item: ItemEntity): ImageBitmap? {
        val key = cacheKey(item)
        iconCache.get(key)?.let { return it }
        val drawable = try {
            when (item.kind) {
                ItemKind.APP ->
                    launcherApps.getActivityList(item.packageName, user)
                        .firstOrNull { it.componentName.className == item.className }
                        ?.getIcon(density)
                ItemKind.SHORTCUT ->
                    pinnedShortcut(item)?.let {
                        launcherApps.getShortcutIconDrawable(it, density)
                    }
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "iconFor ${item.packageName}: $e")
            null
        } ?: return null
        return try {
            drawable.toBitmap().asImageBitmap().also { iconCache.put(key, it) }
        } catch (e: Exception) {
            Log.w(TAG, "toBitmap ${item.packageName}: $e")
            null
        }
    }

    private fun pinnedShortcut(item: ItemEntity): ShortcutInfo? {
        if (!launcherApps.hasShortcutHostPermission()) return null
        val query = LauncherApps.ShortcutQuery()
            .setPackage(item.packageName)
            .setShortcutIds(listOf(item.shortcutId))
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
            )
        return try {
            launcherApps.getShortcuts(query, user)?.firstOrNull()
        } catch (e: Exception) {
            Log.w(TAG, "pinnedShortcut ${item.packageName}/${item.shortcutId}: $e")
            null
        }
    }

    /** Returns null on success, or a short human-readable failure reason. */
    fun launch(item: ItemEntity): String? = try {
        when (item.kind) {
            ItemKind.APP -> {
                launcherApps.startMainActivity(
                    ComponentName(item.packageName, item.className), user, null, null
                )
                null
            }
            ItemKind.SHORTCUT -> {
                launcherApps.startShortcut(item.packageName, item.shortcutId, null, null, user)
                null
            }
            else -> "Unknown item kind"
        }
    } catch (e: SecurityException) {
        "Not allowed — set ${context.applicationInfo.loadLabel(context.packageManager)} as the default launcher"
    } catch (e: Exception) {
        e.message ?: "Failed to launch"
    }

    /** App icon for a specific launcher component. Blocking; cached. */
    fun appIcon(packageName: String, className: String): ImageBitmap? =
        iconFor(
            ItemEntity(
                kind = ItemKind.APP,
                packageName = packageName,
                className = className,
                label = "",
                regionId = 0
            )
        )

    /** Manifest + dynamic shortcuts for a package (id -> label). Blocking. */
    fun shortcutsFor(packageName: String): List<Pair<String, String>> {
        if (!launcherApps.hasShortcutHostPermission()) return emptyList()
        val query = LauncherApps.ShortcutQuery()
            .setPackage(packageName)
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
            )
        return try {
            launcherApps.getShortcuts(query, user).orEmpty()
                .map { it.id to (it.shortLabel?.toString() ?: it.longLabel?.toString() ?: it.id) }
        } catch (e: Exception) {
            Log.w(TAG, "shortcutsFor $packageName: $e")
            emptyList()
        }
    }

    /** Returns null on success, or a short human-readable failure reason. */
    fun launchDeepShortcut(packageName: String, shortcutId: String): String? = try {
        launcherApps.startShortcut(packageName, shortcutId, null, null, user)
        null
    } catch (e: SecurityException) {
        "Not allowed — set ${context.applicationInfo.loadLabel(context.packageManager)} as the default launcher"
    } catch (e: Exception) {
        e.message ?: "Failed to launch shortcut"
    }

    fun openAppDetails(item: ItemEntity) {
        try {
            launcherApps.startAppDetailsActivity(
                ComponentName(item.packageName, item.className), user, null, null
            )
        } catch (e: Exception) {
            Log.w(TAG, "openAppDetails ${item.packageName}: $e")
        }
    }

    companion object {
        private const val TAG = "AppInventory"
    }
}
