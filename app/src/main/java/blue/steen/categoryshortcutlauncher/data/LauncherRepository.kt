package blue.steen.categoryshortcutlauncher.data

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the region/item database and keeps it in sync with the set of
 * installed launchable apps. Region membership is user-curated: newly
 * installed apps land in "Other" and are moved by hand from there —
 * there is no automatic categorization.
 */
class LauncherRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dao = LauncherDatabase.get(appContext).launcherDao()
    private val prefs =
        appContext.getSharedPreferences("launcher_repository", Context.MODE_PRIVATE)
    val inventory = AppInventory(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var started = false

    fun observeRegions(): Flow<List<RegionEntity>> = dao.observeRegions()
    fun observeItems(): Flow<List<ItemEntity>> = dao.observeItems()

    /** Which screen edge the homescreen's section strip sits on. */
    val homeStripEdge = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getString(PREF_STRIP_EDGE, "left") ?: "left"
    )

    fun setHomeStripEdge(edge: String) {
        prefs.edit().putString(PREF_STRIP_EDGE, edge).apply()
        homeStripEdge.value = edge
    }

    /** Homescreen app-icon size in dp. */
    val homeIconSizeDp = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getInt(PREF_ICON_SIZE, 60)
    )

    fun setHomeIconSizeDp(size: Int) {
        prefs.edit().putInt(PREF_ICON_SIZE, size).apply()
        homeIconSizeDp.value = size
    }

    /** Section-rail icon cell size in dp. */
    val homeRailIconSizeDp = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getInt(PREF_RAIL_ICON_SIZE, 46)
    )

    fun setHomeRailIconSizeDp(size: Int) {
        prefs.edit().putInt(PREF_RAIL_ICON_SIZE, size).apply()
        homeRailIconSizeDp.value = size
    }

    /** Double-tapping the homescreen background hides the chrome. */
    val homeDoubleTapHide = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getBoolean(PREF_DOUBLE_TAP_HIDE, true)
    )

    fun setHomeDoubleTapHide(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_DOUBLE_TAP_HIDE, enabled).apply()
        homeDoubleTapHide.value = enabled
    }

    /** Intermittent Pinterest wallpapers (see [WallpaperRotation]). */
    data class WallpaperRotationConfig(
        val enabled: Boolean,
        /** As the user entered it — a board or pin URL. */
        val boardUrl: String,
        /** Resolved "/user/board" path; blank until first resolution. */
        val boardPath: String,
        /** Separate source for the cover/compact screen of dual-screen devices. */
        val coverBoardUrl: String,
        val coverBoardPath: String,
        val intervalMinutes: Int,
        val applyToLock: Boolean,
        val wifiOnly: Boolean
    )

    val wallpaperRotation = kotlinx.coroutines.flow.MutableStateFlow(
        WallpaperRotationConfig(
            enabled = prefs.getBoolean(PREF_WP_ENABLED, false),
            boardUrl = prefs.getString(PREF_WP_URL, "") ?: "",
            boardPath = prefs.getString(PREF_WP_BOARD, "") ?: "",
            coverBoardUrl = prefs.getString(PREF_WP_COVER_URL, "") ?: "",
            coverBoardPath = prefs.getString(PREF_WP_COVER_BOARD, "") ?: "",
            intervalMinutes = prefs.getInt(PREF_WP_INTERVAL, 360),
            applyToLock = prefs.getBoolean(PREF_WP_LOCK, false),
            wifiOnly = prefs.getBoolean(PREF_WP_WIFI, true)
        )
    )

    fun setWallpaperRotation(raw: WallpaperRotationConfig) {
        // A cleared link clears its resolved board too.
        val config = raw.copy(
            boardPath = if (raw.boardUrl.isBlank()) "" else raw.boardPath,
            coverBoardPath = if (raw.coverBoardUrl.isBlank()) "" else raw.coverBoardPath
        )
        prefs.edit()
            .putBoolean(PREF_WP_ENABLED, config.enabled)
            .putString(PREF_WP_URL, config.boardUrl)
            .putString(PREF_WP_BOARD, config.boardPath)
            .putString(PREF_WP_COVER_URL, config.coverBoardUrl)
            .putString(PREF_WP_COVER_BOARD, config.coverBoardPath)
            .putInt(PREF_WP_INTERVAL, config.intervalMinutes)
            .putBoolean(PREF_WP_LOCK, config.applyToLock)
            .putBoolean(PREF_WP_WIFI, config.wifiOnly)
            .apply()
        wallpaperRotation.value = config
        if (config.coverBoardUrl.isBlank()) {
            // Cover source removed: drop the rendered file so the compact
            // screen goes back to the system wallpaper.
            if (WallpaperRotation.coverFile(appContext).delete()) {
                bumpCoverWallpaperVersion()
            }
        }
        if (config.boardUrl.isBlank()) {
            if (WallpaperRotation.mainFile(appContext).delete()) {
                bumpMainWallpaperVersion()
            }
        }
        WallpaperRotation.syncSchedule(appContext, config)
    }

    /** The pin last used per surface, to avoid an immediate repeat. */
    var lastWallpaperUrl: String?
        get() = prefs.getString(PREF_WP_LAST, null)
        set(value) {
            prefs.edit().putString(PREF_WP_LAST, value).apply()
        }

    var lastCoverWallpaperUrl: String?
        get() = prefs.getString(PREF_WP_COVER_LAST, null)
        set(value) {
            prefs.edit().putString(PREF_WP_COVER_LAST, value).apply()
        }

    /**
     * Bumped whenever the cover-screen wallpaper file is rewritten, so the
     * homescreen reloads it (the file name never changes).
     */
    val coverWallpaperVersion = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getInt(PREF_WP_COVER_VERSION, 0)
    )

    fun bumpCoverWallpaperVersion() {
        val next = coverWallpaperVersion.value + 1
        prefs.edit().putInt(PREF_WP_COVER_VERSION, next).apply()
        coverWallpaperVersion.value = next
    }

    /** Same, for the main-screen rotation image the launcher letterboxes. */
    val mainWallpaperVersion = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getInt(PREF_WP_MAIN_VERSION, 0)
    )

    fun bumpMainWallpaperVersion() {
        val next = mainWallpaperVersion.value + 1
        prefs.edit().putInt(PREF_WP_MAIN_VERSION, next).apply()
        mainWallpaperVersion.value = next
    }

    /**
     * The system-wallpaper id our rotation last set. When the current id
     * differs, the user changed wallpaper elsewhere — the launcher then
     * shows the system wallpaper instead of the rotation's fitted image.
     */
    var mainWallpaperSetId: Int
        get() = prefs.getInt(PREF_WP_MAIN_SET_ID, -1)
        set(value) {
            prefs.edit().putInt(PREF_WP_MAIN_SET_ID, value).apply()
        }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        inventory.registerCallback { scope.launch { syncInstalledApps() } }
        scope.launch { syncInstalledApps() }
    }

    suspend fun syncInstalledApps(): Unit = syncMutex.withLock {
        ensureRegion(KEY_HIDDEN, RegionKind.HIDDEN, "Hidden", Int.MAX_VALUE)

        val activities = inventory.launcherActivities()
        val existingApps = dao.getItems()
            .filter { it.kind == ItemKind.APP }
            .associateBy { "${it.packageName}/${it.className}" }
        // On the very first population nothing is "newly installed"; after
        // that, inserts are real installs and get the new-item dot.
        val markNew = existingApps.isNotEmpty()
        val seen = mutableSetOf<String>()

        for (activity in activities) {
            val component = activity.componentName
            val key = "${component.packageName}/${component.className}"
            seen += key
            val label = activity.label?.toString() ?: component.packageName
            val existing = existingApps[key]
            if (existing != null) {
                if (existing.label != label) dao.updateItemLabel(existing.id, label)
                continue
            }
            // Categorize newly seen apps once (Play Store lookup with local
            // fallbacks); after that, placement is entirely user-curated.
            val categoryKey = Categorizer.categoryKeyFor(activity.applicationInfo, label)
            val regionId = ensureRegion(
                categoryKey,
                RegionKind.CATEGORY,
                Categorizer.labelFor(categoryKey),
                Categorizer.defaultSortOrderFor(categoryKey)
            )
            dao.insertItem(
                ItemEntity(
                    kind = ItemKind.APP,
                    packageName = component.packageName,
                    className = component.className,
                    label = label,
                    regionId = regionId,
                    isNew = markNew
                )
            )
        }

        val gone = existingApps.filterKeys { it !in seen }.values.map { it.id }
        if (gone.isNotEmpty()) dao.deleteItems(gone)

        // Drop pinned shortcuts whose owning package is no longer installed.
        val installedPackages = activities.mapTo(mutableSetOf()) { it.componentName.packageName }
        val orphanedShortcuts = dao.getItems()
            .filter { it.kind == ItemKind.SHORTCUT && it.packageName !in installedPackages }
            .map { it.id }
        if (orphanedShortcuts.isNotEmpty()) dao.deleteItems(orphanedShortcuts)
    }

    /**
     * Runs [block] while the installed-apps reconciliation is held off, so
     * a settings-sync import never interleaves with it.
     */
    suspend fun <T> withInventoryLock(block: suspend () -> T): T =
        syncMutex.withLock { block() }

    private suspend fun ensureRegion(
        categoryKey: String,
        kind: String,
        label: String,
        sortOrder: Int
    ): Long {
        dao.getRegionByCategoryKey(categoryKey)?.let { return it.id }
        val id = dao.insertRegion(
            RegionEntity(label = label, sortOrder = sortOrder, kind = kind, categoryKey = categoryKey)
        )
        // IGNORE conflict (concurrent insert) returns -1; re-query.
        return if (id != -1L) id else dao.getRegionByCategoryKey(categoryKey)!!.id
    }

    suspend fun hiddenRegionId(): Long =
        ensureRegion(KEY_HIDDEN, RegionKind.HIDDEN, "Hidden", Int.MAX_VALUE)

    private suspend fun otherRegionId(): Long =
        ensureRegion(KEY_OTHER, RegionKind.CATEGORY, "Other", 1000)

    suspend fun moveItem(itemId: Long, regionId: Long) = dao.moveItemToRegion(itemId, regionId)

    suspend fun hideItem(itemId: Long) = dao.moveItemToRegion(itemId, hiddenRegionId())

    suspend fun addPinnedShortcut(packageName: String, shortcutId: String, label: String) {
        // Land the pin in the same region as its source app when possible.
        val sourceApp = dao.getItems()
            .firstOrNull { it.kind == ItemKind.APP && it.packageName == packageName }
        dao.insertItem(
            ItemEntity(
                kind = ItemKind.SHORTCUT,
                packageName = packageName,
                shortcutId = shortcutId,
                label = label,
                regionId = sourceApp?.regionId ?: otherRegionId(),
                manuallyPlaced = true,
                isNew = true
            )
        )
    }

    suspend fun clearNewFlag(itemId: Long) = dao.clearNewFlag(itemId)

    /** Dismisses every new-app dot at once. */
    suspend fun clearAllNewFlags() = dao.clearAllNewFlags()

    suspend fun removeItem(itemId: Long) = dao.deleteItems(listOf(itemId))

    suspend fun createCustomRegion(label: String): Long {
        val order = dao.maxRegionSortOrder() + 10
        return dao.insertRegion(
            RegionEntity(
                label = label,
                sortOrder = order,
                kind = RegionKind.CUSTOM,
                categoryKey = "custom:${UUID.randomUUID()}"
            )
        )
    }

    suspend fun renameRegion(regionId: Long, label: String) = dao.renameRegion(regionId, label)

    /** Sets (or clears) a region's icon; a replaced image loses its backing file. */
    suspend fun setRegionIcon(regionId: Long, icon: String?) {
        val old = dao.getRegionIcon(regionId)
        if (old != icon) {
            blue.steen.categoryshortcutlauncher.keys.ContextIcons.delete(appContext, old)
        }
        dao.setRegionIcon(regionId, icon)
    }

    suspend fun deleteEmptyCustomRegion(regionId: Long) = dao.deleteEmptyCustomRegion(regionId)

    /**
     * Deletes a region (never the Hidden region); its items move to Other.
     */
    suspend fun deleteRegion(regionId: Long) {
        val region = dao.getRegions().firstOrNull { it.id == regionId } ?: return
        if (region.kind == RegionKind.HIDDEN) return
        val otherId = otherRegionId()
        if (regionId == otherId) return
        dao.moveAllItems(regionId, otherId)
        dao.deleteRegionById(regionId)
    }

    /** Recompute every region's frozen width from its current item count. */
    suspend fun repackLayout() = syncMutex.withLock {
        val counts = dao.getItems().groupBy { it.regionId }
        dao.getRegions().filter { it.kind != RegionKind.HIDDEN }.forEach { region ->
            val units = LayoutPacking.unitsFor(counts[region.id]?.size ?: 0)
            if (units != region.widthUnits) dao.updateRegionWidthUnits(region.id, units)
        }
    }

    /**
     * Reorder by drag: the dragged region takes the target's ORIGINAL slot.
     * The index is computed before removal so the move works in both
     * directions — insert-before-target semantics made dragging a region
     * one step DOWN a silent no-op.
     */
    suspend fun moveRegionBefore(draggedRegionId: Long, targetRegionId: Long) {
        if (draggedRegionId == targetRegionId) return
        val ordered = dao.getRegions()
            .filter { it.kind != RegionKind.HIDDEN }
            .sortedWith(compareBy({ it.sortOrder }, { it.label.lowercase() }))
            .toMutableList()
        val dragged = ordered.firstOrNull { it.id == draggedRegionId } ?: return
        val targetIndex = ordered.indexOfFirst { it.id == targetRegionId }
        if (targetIndex == -1) return
        ordered.removeAll { it.id == draggedRegionId }
        ordered.add(targetIndex.coerceAtMost(ordered.size), dragged)
        ordered.forEachIndexed { index, region ->
            val order = (index + 1) * 10
            if (region.sortOrder != order) dao.updateRegionSortOrder(region.id, order)
        }
    }

    /** Move a region one step up or down among the visible (non-hidden) regions. */
    suspend fun shiftRegion(regionId: Long, up: Boolean) {
        val ordered = dao.getRegions()
            .filter { it.kind != RegionKind.HIDDEN }
            .sortedWith(compareBy({ it.sortOrder }, { it.label.lowercase() }))
        val index = ordered.indexOfFirst { it.id == regionId }
        if (index == -1) return
        val target = if (up) index - 1 else index + 1
        if (target < 0 || target >= ordered.size) return
        val reordered = ordered.toMutableList().apply {
            val tmp = this[index]
            this[index] = this[target]
            this[target] = tmp
        }
        reordered.forEachIndexed { i, region ->
            val order = (i + 1) * 10
            if (region.sortOrder != order) dao.updateRegionSortOrder(region.id, order)
        }
    }

    companion object {
        private const val KEY_OTHER = "OTHER"
        private const val KEY_HIDDEN = "HIDDEN"
        private const val PREF_STRIP_EDGE = "home_strip_edge"
        private const val PREF_ICON_SIZE = "home_icon_size"
        private const val PREF_WP_ENABLED = "wp_rotation_enabled"
        private const val PREF_WP_URL = "wp_rotation_url"
        private const val PREF_WP_BOARD = "wp_rotation_board"
        private const val PREF_WP_INTERVAL = "wp_rotation_interval_min"
        private const val PREF_WP_LOCK = "wp_rotation_lock"
        private const val PREF_WP_WIFI = "wp_rotation_wifi_only"
        private const val PREF_WP_LAST = "wp_rotation_last_url"
        private const val PREF_WP_COVER_URL = "wp_rotation_cover_url"
        private const val PREF_WP_COVER_BOARD = "wp_rotation_cover_board"
        private const val PREF_WP_COVER_LAST = "wp_rotation_cover_last_url"
        private const val PREF_WP_COVER_VERSION = "wp_rotation_cover_version"
        private const val PREF_WP_MAIN_VERSION = "wp_rotation_main_version"
        private const val PREF_WP_MAIN_SET_ID = "wp_rotation_main_set_id"
        private const val PREF_RAIL_ICON_SIZE = "home_rail_icon_size"
        private const val PREF_DOUBLE_TAP_HIDE = "home_double_tap_hide"

        @Volatile
        private var instance: LauncherRepository? = null

        fun get(context: Context): LauncherRepository =
            instance ?: synchronized(this) {
                instance ?: LauncherRepository(context).also { instance = it }
            }
    }
}
