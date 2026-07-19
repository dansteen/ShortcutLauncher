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
 * installed launchable apps. Manual placements always survive sync.
 */
class LauncherRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dao = LauncherDatabase.get(appContext).launcherDao()
    val inventory = AppInventory(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var started = false

    fun observeRegions(): Flow<List<RegionEntity>> = dao.observeRegions()
    fun observeItems(): Flow<List<ItemEntity>> = dao.observeItems()

    @Synchronized
    fun start() {
        if (started) return
        started = true
        inventory.registerCallback { scope.launch { syncInstalledApps() } }
        scope.launch { syncInstalledApps() }
    }

    suspend fun syncInstalledApps(): Unit = syncMutex.withLock {
        ensureRegion(Categorizer.KEY_HIDDEN, RegionKind.HIDDEN, "Hidden", Int.MAX_VALUE)

        val activities = inventory.launcherActivities()
        val existingApps = dao.getItems()
            .filter { it.kind == ItemKind.APP }
            .associateBy { "${it.packageName}/${it.className}" }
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
                    regionId = regionId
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
        ensureRegion(Categorizer.KEY_HIDDEN, RegionKind.HIDDEN, "Hidden", Int.MAX_VALUE)

    suspend fun moveItem(itemId: Long, regionId: Long) = dao.moveItemToRegion(itemId, regionId)

    suspend fun hideItem(itemId: Long) = dao.moveItemToRegion(itemId, hiddenRegionId())

    suspend fun addPinnedShortcut(packageName: String, shortcutId: String, label: String) {
        // Land the pin in the same region as its source app when possible.
        val items = dao.getItems()
        val sourceApp = items.firstOrNull { it.kind == ItemKind.APP && it.packageName == packageName }
        val regionId = sourceApp?.regionId ?: ensureRegion(
            Categorizer.KEY_OTHER,
            RegionKind.CATEGORY,
            Categorizer.labelFor(Categorizer.KEY_OTHER),
            Categorizer.defaultSortOrderFor(Categorizer.KEY_OTHER)
        )
        dao.insertItem(
            ItemEntity(
                kind = ItemKind.SHORTCUT,
                packageName = packageName,
                shortcutId = shortcutId,
                label = label,
                regionId = regionId,
                manuallyPlaced = true
            )
        )
    }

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

    suspend fun deleteEmptyCustomRegion(regionId: Long) = dao.deleteEmptyCustomRegion(regionId)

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
        @Volatile
        private var instance: LauncherRepository? = null

        fun get(context: Context): LauncherRepository =
            instance ?: synchronized(this) {
                instance ?: LauncherRepository(context).also { instance = it }
            }
    }
}
