package blue.steen.categoryshortcutlauncher.data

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
    val categoryKey: String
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
    val manuallyPlaced: Boolean = false
)
