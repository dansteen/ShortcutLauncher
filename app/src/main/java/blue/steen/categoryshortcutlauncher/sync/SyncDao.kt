package blue.steen.categoryshortcutlauncher.sync

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import blue.steen.categoryshortcutlauncher.data.ItemEntity
import blue.steen.categoryshortcutlauncher.data.RegionEntity
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.BindingActionEntity
import blue.steen.categoryshortcutlauncher.keys.GestureEntity
import blue.steen.categoryshortcutlauncher.keys.KeyBindingEntity
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity

/**
 * Whole-table reads and replacements for settings sync. Everything is
 * ordered by id so an unchanged table always exports identically (the
 * export's hash is how a device knows whether it has local changes).
 */
@Dao
interface SyncDao {

    @Query("SELECT * FROM gestures ORDER BY id")
    suspend fun gestures(): List<GestureEntity>

    @Query("SELECT * FROM key_contexts ORDER BY id")
    suspend fun contexts(): List<KeyContextEntity>

    @Query("SELECT * FROM key_bindings ORDER BY id")
    suspend fun bindings(): List<KeyBindingEntity>

    @Query("SELECT * FROM binding_actions ORDER BY bindingId, position, id")
    suspend fun actions(): List<BindingActionEntity>

    @Query("SELECT * FROM arcs ORDER BY id")
    suspend fun arcs(): List<ArcEntity>

    @Query("SELECT * FROM arc_items ORDER BY arcId, slot, id")
    suspend fun arcItems(): List<ArcItemEntity>

    @Query("DELETE FROM gestures")
    suspend fun clearGestures()

    @Query("DELETE FROM key_contexts")
    suspend fun clearContexts()

    @Query("DELETE FROM key_bindings")
    suspend fun clearBindings()

    @Query("DELETE FROM binding_actions")
    suspend fun clearActions()

    @Query("DELETE FROM arcs")
    suspend fun clearArcs()

    @Query("DELETE FROM arc_items")
    suspend fun clearArcItems()

    @Insert
    suspend fun insertGestures(rows: List<GestureEntity>)

    @Insert
    suspend fun insertContexts(rows: List<KeyContextEntity>)

    @Insert
    suspend fun insertBindings(rows: List<KeyBindingEntity>)

    @Insert
    suspend fun insertActions(rows: List<BindingActionEntity>)

    @Insert
    suspend fun insertArcs(rows: List<ArcEntity>)

    @Insert
    suspend fun insertArcItems(rows: List<ArcItemEntity>)

    @Query("UPDATE key_bindings SET gestureId = :gestureId WHERE id = :id")
    suspend fun setBindingGesture(id: Long, gestureId: Long?)

    @Query("UPDATE binding_actions SET argument = :argument WHERE id = :id")
    suspend fun setActionArgument(id: Long, argument: String?)

    @Query("DELETE FROM binding_actions WHERE id = :id")
    suspend fun deleteAction(id: Long)

    @Query("UPDATE arc_items SET bindingId = :bindingId WHERE id = :id")
    suspend fun setArcItemBinding(id: Long, bindingId: Long?)

    @Query("DELETE FROM arc_items WHERE id = :id")
    suspend fun deleteArcItem(id: Long)

    // ------------------------------------------------------------ homescreen

    @Query("SELECT * FROM regions ORDER BY categoryKey")
    suspend fun regions(): List<RegionEntity>

    @Query("SELECT * FROM items ORDER BY packageName, className, shortcutId")
    suspend fun items(): List<ItemEntity>

    @Query(
        "UPDATE regions SET label = :label, sortOrder = :sortOrder, " +
            "widthUnits = :widthUnits, icon = :icon WHERE id = :id"
    )
    suspend fun updateRegion(id: Long, label: String, sortOrder: Int, widthUnits: Int, icon: String?)

    @Query(
        "UPDATE items SET regionId = :regionId, sortOrder = :sortOrder, " +
            "manuallyPlaced = :manuallyPlaced WHERE id = :id"
    )
    suspend fun placeItem(id: Long, regionId: Long, sortOrder: Int, manuallyPlaced: Boolean)

    @Query(
        "DELETE FROM regions WHERE id = :id AND kind != 'HIDDEN' " +
            "AND NOT EXISTS (SELECT 1 FROM items WHERE regionId = :id)"
    )
    suspend fun deleteRegionIfEmpty(id: Long)
}
