package blue.steen.categoryshortcutlauncher.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object RegionKind {
    const val CATEGORY = "CATEGORY"
    const val CUSTOM = "CUSTOM"
    const val HIDDEN = "HIDDEN"
}

object ItemKind {
    const val APP = "APP"
    const val SHORTCUT = "SHORTCUT"
}

@Entity(
    tableName = "regions",
    indices = [Index(value = ["categoryKey"], unique = true)]
)
data class RegionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val sortOrder: Int,
    val kind: String,
    // Stable identity for auto-created regions: category key for CATEGORY kind,
    // "HIDDEN" for the hidden region, "custom:<uuid>" for user-created regions.
    val categoryKey: String,
    // Frozen bin-packing width (in sixths of the row). Only changes when the
    // user explicitly triggers "Optimize layout" — moving icons around never
    // reshuffles the layout on its own.
    @ColumnInfo(defaultValue = "2")
    val widthUnits: Int = 2,
    // Optional emoji or "file:<name>" image (see ContextIcons), shown on the
    // region's collapsed header (and small when expanded).
    val icon: String? = null
)

@Entity(
    tableName = "items",
    indices = [
        Index(value = ["regionId"]),
        // className/shortcutId use "" (not null) so the unique index actually dedupes.
        Index(value = ["packageName", "className", "shortcutId"], unique = true)
    ]
)
data class ItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val packageName: String,
    val className: String = "",
    val shortcutId: String = "",
    val label: String,
    val regionId: Long,
    val sortOrder: Int = 0,
    // Set once the user moves or hides the item; sync never reassigns such items.
    val manuallyPlaced: Boolean = false,
    // Newly installed (or newly pinned) marker: shows a dot on the icon and its
    // region title until the item is launched or moved.
    @ColumnInfo(defaultValue = "0")
    val isNew: Boolean = false
)
