package blue.steen.categoryshortcutlauncher.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LauncherDao {

    @Query("SELECT * FROM regions ORDER BY CASE WHEN kind = 'HIDDEN' THEN 1 ELSE 0 END, sortOrder, label COLLATE NOCASE")
    fun observeRegions(): Flow<List<RegionEntity>>

    @Query("SELECT * FROM items ORDER BY label COLLATE NOCASE")
    fun observeItems(): Flow<List<ItemEntity>>

    @Query("SELECT * FROM regions")
    suspend fun getRegions(): List<RegionEntity>

    @Query("SELECT * FROM regions WHERE categoryKey = :categoryKey LIMIT 1")
    suspend fun getRegionByCategoryKey(categoryKey: String): RegionEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRegion(region: RegionEntity): Long

    @Query("UPDATE regions SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateRegionSortOrder(id: Long, sortOrder: Int)

    @Query("UPDATE regions SET label = :label WHERE id = :id")
    suspend fun renameRegion(id: Long, label: String)

    @Query("UPDATE regions SET icon = :icon WHERE id = :id")
    suspend fun setRegionIcon(id: Long, icon: String?)

    @Query("SELECT icon FROM regions WHERE id = :id")
    suspend fun getRegionIcon(id: Long): String?

    @Query("DELETE FROM regions WHERE id = :id AND kind = 'CUSTOM' AND NOT EXISTS (SELECT 1 FROM items WHERE regionId = :id)")
    suspend fun deleteEmptyCustomRegion(id: Long)

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM regions WHERE kind != 'HIDDEN'")
    suspend fun maxRegionSortOrder(): Int

    @Query("SELECT * FROM items")
    suspend fun getItems(): List<ItemEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItem(item: ItemEntity): Long

    @Query("DELETE FROM items WHERE id IN (:ids)")
    suspend fun deleteItems(ids: List<Long>)

    @Query("DELETE FROM items WHERE packageName = :packageName")
    suspend fun deleteItemsForPackage(packageName: String)

    @Query("UPDATE items SET label = :label WHERE id = :id")
    suspend fun updateItemLabel(id: Long, label: String)

    @Query("UPDATE items SET regionId = :regionId, manuallyPlaced = 1, isNew = 0 WHERE id = :id")
    suspend fun moveItemToRegion(id: Long, regionId: Long)

    @Query("UPDATE items SET isNew = 0 WHERE id = :id AND isNew = 1")
    suspend fun clearNewFlag(id: Long)

    @Query("UPDATE items SET isNew = 0 WHERE isNew = 1")
    suspend fun clearAllNewFlags()

    /** Reassignment during scheme migration — does NOT mark the item as manually placed. */
    @Query("UPDATE items SET regionId = :regionId WHERE id = :id")
    suspend fun reassignItemRegion(id: Long, regionId: Long)

    /** Full-reset reassignment: also clears the manual-placement flag. */
    @Query("UPDATE items SET regionId = :regionId, manuallyPlaced = 0 WHERE id = :id")
    suspend fun resetAndReassignItemRegion(id: Long, regionId: Long)

    @Query("UPDATE regions SET widthUnits = :units WHERE id = :id")
    suspend fun updateRegionWidthUnits(id: Long, units: Int)

    @Query("DELETE FROM regions WHERE kind = 'CATEGORY' AND id NOT IN (SELECT DISTINCT regionId FROM items)")
    suspend fun deleteEmptyCategoryRegions()

    @Query("UPDATE items SET regionId = :toRegion WHERE regionId = :fromRegion")
    suspend fun moveAllItems(fromRegion: Long, toRegion: Long)

    @Query("DELETE FROM regions WHERE id = :id AND kind != 'HIDDEN'")
    suspend fun deleteRegionById(id: Long)

    @Query("DELETE FROM regions WHERE id = :id AND kind = 'CATEGORY' AND NOT EXISTS (SELECT 1 FROM items WHERE regionId = :id)")
    suspend fun deleteEmptyCategoryRegion(id: Long)
}
