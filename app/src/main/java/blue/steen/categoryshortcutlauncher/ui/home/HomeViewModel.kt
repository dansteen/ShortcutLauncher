package blue.steen.categoryshortcutlauncher.ui.home

import android.app.Application
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import blue.steen.categoryshortcutlauncher.data.ItemEntity
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import blue.steen.categoryshortcutlauncher.data.RegionEntity
import blue.steen.categoryshortcutlauncher.data.RegionKind
import blue.steen.categoryshortcutlauncher.data.WallpaperRotation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = LauncherRepository.get(application)

    val query = MutableStateFlow("")

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events

    data class RegionUi(val region: RegionEntity, val items: List<ItemEntity>)

    /** All regions (including empty ones) — used by the "Move to…" picker. */
    val allRegions: StateFlow<List<RegionEntity>> = repo.observeRegions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Regions for the strip, in display order: every populated region, plus
     * empty CUSTOM ones — a freshly created region must appear so apps can
     * be dropped into it. Empty auto-created regions stay hidden.
     */
    val regions: StateFlow<List<RegionUi>> =
        combine(repo.observeRegions(), repo.observeItems()) { regions, items ->
            val byRegion = items.groupBy { it.regionId }
            regions.mapNotNull { region ->
                val list = byRegion[region.id].orEmpty()
                if (list.isEmpty() && region.kind != RegionKind.CUSTOM) null
                else RegionUi(region, list)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Items matching the query, across every region (empty when not searching). */
    val searchResults: StateFlow<List<ItemEntity>> =
        combine(repo.observeItems(), query) { items, q ->
            if (q.isBlank()) emptyList()
            else items.filter { matches(it.label, q.trim()) }
                .sortedBy { it.label.lowercase() }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        repo.start()
    }

    private fun matches(label: String, q: String): Boolean =
        label.startsWith(q, ignoreCase = true) ||
            label.split(' ', '-', '_', '.').any { it.startsWith(q, ignoreCase = true) }

    fun setQuery(q: String) {
        query.value = q
    }

    /**
     * The section shown in the icon area (null = the first region).
     * Session state only.
     */
    val selectedRegion = MutableStateFlow<Long?>(null)

    fun selectRegion(regionId: Long) {
        selectedRegion.value = regionId
    }

    /** Which screen edge the section strip sits on: left/right/top/bottom. */
    val stripEdge: StateFlow<String> = repo.homeStripEdge

    fun setStripEdge(edge: String) = repo.setHomeStripEdge(edge)

    /** App icon size on the homescreen, in dp. */
    val iconSizeDp: StateFlow<Int> = repo.homeIconSizeDp

    fun setIconSizeDp(size: Int) = repo.setHomeIconSizeDp(size)

    fun setRegionIcon(region: RegionEntity, icon: String?) {
        viewModelScope.launch { repo.setRegionIcon(region.id, icon) }
    }

    /** Pinterest wallpaper rotation config. */
    val wallpaperRotation: StateFlow<LauncherRepository.WallpaperRotationConfig> =
        repo.wallpaperRotation

    /**
     * Persists the rotation config, resolving a changed link to its board
     * (a pin link resolves to the board it was saved to).
     */
    private suspend fun persistWallpaperRotation(
        config: LauncherRepository.WallpaperRotationConfig
    ) {
        var resolved = config
        val previous = repo.wallpaperRotation.value
        if (config.boardUrl.isNotBlank() && config.boardUrl != previous.boardUrl) {
            val path = withContext(Dispatchers.IO) {
                runCatching { WallpaperRotation.resolveBoardPath(config.boardUrl) }
                    .getOrNull()
            }
            if (path == null) {
                resolved = config.copy(boardPath = "")
                _events.emit("Couldn't find a Pinterest board at that link")
            } else {
                resolved = config.copy(boardPath = path)
                _events.emit("Board set: $path")
            }
        }
        repo.setWallpaperRotation(resolved)
    }

    private suspend fun rotateWallpaper() {
        _events.emit("Fetching a wallpaper from Pinterest…")
        val result = withContext(Dispatchers.IO) {
            runCatching { WallpaperRotation.rotate(getApplication()) }
        }
        _events.emit(
            result.fold(
                { "Wallpaper updated" },
                { "Wallpaper rotation failed — ${it.message}" }
            )
        )
    }

    fun saveWallpaperRotation(config: LauncherRepository.WallpaperRotationConfig) {
        viewModelScope.launch { persistWallpaperRotation(config) }
    }

    /** Rotate now: the link must be saved (and resolved) before rotating. */
    fun saveAndRotateWallpaper(config: LauncherRepository.WallpaperRotationConfig) {
        viewModelScope.launch {
            persistWallpaperRotation(config)
            rotateWallpaper()
        }
    }

    /** Bumped when hardware-keyboard type-ahead wants the search field focused. */
    val searchFocusRequests = MutableStateFlow(0)

    /** Kept in sync by the UI so the activity knows whether to intercept keys. */
    @Volatile
    var searchFocused: Boolean = false

    fun typeAhead(c: Char) {
        query.value += c
        searchFocusRequests.value += 1
    }

    fun launch(item: ItemEntity) {
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) { repo.inventory.launch(item) }
            if (error != null) {
                _events.emit(error)
            } else {
                query.value = ""
                if (item.isNew) repo.clearNewFlag(item.id)
            }
        }
    }

    /** Synchronous cache hit — avoids an async hop (and placeholder flash) while scrolling. */
    fun cachedIcon(item: ItemEntity): ImageBitmap? = repo.inventory.cachedIcon(item)

    suspend fun iconFor(item: ItemEntity): ImageBitmap? =
        withContext(Dispatchers.IO) { repo.inventory.iconFor(item) }

    fun moveItem(item: ItemEntity, regionId: Long) {
        viewModelScope.launch { repo.moveItem(item.id, regionId) }
    }

    /** Same, by id — used by strip-chip drops, which only carry the item id. */
    fun moveItemById(itemId: Long, regionId: Long) {
        viewModelScope.launch { repo.moveItem(itemId, regionId) }
    }

    suspend fun shortcutsFor(item: ItemEntity): List<Pair<String, String>> =
        withContext(Dispatchers.IO) { repo.inventory.shortcutsFor(item.packageName) }

    fun launchShortcutOf(item: ItemEntity, shortcutId: String) {
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                repo.inventory.launchDeepShortcut(item.packageName, shortcutId)
            }
            if (error != null) {
                _events.emit(error)
            } else {
                query.value = ""
                if (item.isNew) repo.clearNewFlag(item.id)
            }
        }
    }

    fun hideItem(item: ItemEntity) {
        viewModelScope.launch { repo.hideItem(item.id) }
    }

    fun removeItem(item: ItemEntity) {
        viewModelScope.launch { repo.removeItem(item.id) }
    }

    fun openAppInfo(item: ItemEntity) {
        viewModelScope.launch(Dispatchers.IO) { repo.inventory.openAppDetails(item) }
    }

    fun createRegion(label: String) {
        viewModelScope.launch {
            repo.createCustomRegion(label)
            _events.emit("Region \"$label\" created — move apps into it via long-press")
        }
    }

    fun renameRegion(region: RegionEntity, label: String) {
        viewModelScope.launch { repo.renameRegion(region.id, label) }
    }

    fun deleteRegion(region: RegionEntity) {
        viewModelScope.launch {
            repo.deleteRegion(region.id)
            _events.emit("Region \"${region.label}\" deleted — its apps moved to Other")
        }
    }

    fun shiftRegion(region: RegionEntity, up: Boolean) {
        viewModelScope.launch { repo.shiftRegion(region.id, up) }
    }

    fun moveRegionBefore(draggedRegionId: Long, targetRegionId: Long) {
        viewModelScope.launch { repo.moveRegionBefore(draggedRegionId, targetRegionId) }
    }

    fun canRename(region: RegionEntity): Boolean = region.kind != RegionKind.HIDDEN
}
