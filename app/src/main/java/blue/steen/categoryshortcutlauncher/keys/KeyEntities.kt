package blue.steen.categoryshortcutlauncher.keys

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A named set of key bindings; at most one context is active at a time.
 * [icon] is an emoji flashed on screen when the context activates.
 */
@Entity(tableName = "key_contexts")
data class KeyContextEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val icon: String? = null
)

object KeyActionType {
    const val LAUNCH = "LAUNCH"
    const val CONSOLE = "CONSOLE"
    const val SHOW_ARC = "SHOW_ARC"
    const val CONTEXT = "CONTEXT"
    const val APP_SHORTCUT = "APP_SHORTCUT"
    const val TASKER = "TASKER"
    const val OPEN_URL = "OPEN_URL"
    const val KEY_ENTER = "KEY_ENTER"
    const val HOME = "HOME"
    const val BACK = "BACK"
    const val RECENTS = "RECENTS"
    const val LAST_APP = "LAST_APP"
    const val VOLUME_UP = "VOLUME_UP"
    const val VOLUME_DOWN = "VOLUME_DOWN"
    const val TOGGLE_MUTE = "TOGGLE_MUTE"
    const val TOGGLE_MIC = "TOGGLE_MIC"
    const val ASSISTANT = "ASSISTANT"
    const val VOICE_ASSISTANT = "VOICE_ASSISTANT"
    const val COPY = "COPY"
    const val CUT = "CUT"
    const val PASTE = "PASTE"
    const val SELECT_ALL = "SELECT_ALL"
}

/**
 * A launch arc: a radial menu of items at fixed compass slots. Items keep
 * their angle forever (path memory); arcs nest by giving a slot a
 * "show launch arc" shortcut ([KeyActionType.SHOW_ARC]).
 */
@Entity(tableName = "arcs")
data class ArcEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Distance from this arc's center to its pill centers. */
    @ColumnInfo(defaultValue = "150") val radiusDp: Int = 150,
    /** When this arc opens from an edge: how far in the center starts. */
    @ColumnInfo(defaultValue = "0") val startDistanceDp: Int = 0
)

/**
 * One slot of an arc. [slot] is a compass position (0=N, 1=NE, 2=E, 3=SE,
 * 4=S, 5=SW, 6=W, 7=NW) — chosen by the user, stable forever, mirrored
 * left-right when the arc opens from the opposite edge. The slot runs one
 * or more shortcuts (ordered rows in [ArcItemBindingEntity]); an arc is
 * just another trigger for them, alongside key combos and gestures. A
 * slot that should open another arc simply holds a "show launch arc"
 * shortcut. [label] overrides the pill's label; blank means follow the
 * first shortcut.
 */
@Entity(tableName = "arc_items")
data class ArcItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val arcId: Long,
    val slot: Int,
    val label: String = ""
)

/**
 * One shortcut of an arc slot. A slot fires all its shortcuts in
 * [position] order.
 */
@Entity(tableName = "arc_item_bindings")
data class ArcItemBindingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemId: Long,
    val bindingId: Long,
    val position: Int
)

/**
 * A named glyph in the gesture library ([stroke] is a normalized stroke,
 * see [GestureGlyphs]). Shortcuts reference gestures by id, so one glyph
 * can trigger different actions in different contexts.
 */
@Entity(tableName = "gestures")
data class GestureEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val stroke: String
)

/**
 * A global (contextId == null) or per-context shortcut: an action plus at
 * least one trigger — a key combo (keyCode/metaMask) and/or a library
 * gesture ([gestureId]). Parameter use by action type: LAUNCH ->
 * targetPackage/targetClass; CONTEXT -> targetContextId; APP_SHORTCUT ->
 * targetPackage + argument (shortcut id); TASKER -> argument (task name);
 * OPEN_URL -> argument (url); the rest are parameterless. [icon] is an
 * optional emoji or "file:<name>" image (see [ContextIcons]) shown
 * wherever the shortcut appears visually (arc pills, lists).
 */
@Entity(tableName = "key_bindings")
data class KeyBindingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contextId: Long?,
    val keyCode: Int?,
    val metaMask: Int?,
    val actionType: String,
    val targetPackage: String?,
    val targetClass: String?,
    val targetContextId: Long?,
    val label: String,
    val argument: String? = null,
    val gestureId: Long? = null,
    val icon: String? = null
)

@Dao
interface KeyDao {

    @Query("SELECT * FROM key_contexts ORDER BY name COLLATE NOCASE")
    fun observeContexts(): Flow<List<KeyContextEntity>>

    @Query("SELECT * FROM key_bindings")
    fun observeBindings(): Flow<List<KeyBindingEntity>>

    @Insert
    suspend fun insertContext(context: KeyContextEntity): Long

    @Query("UPDATE key_contexts SET name = :name, icon = :icon WHERE id = :id")
    suspend fun updateContext(id: Long, name: String, icon: String?)

    @Query("SELECT icon FROM key_contexts WHERE id = :id")
    suspend fun getContextIcon(id: Long): String?

    @Query("DELETE FROM key_contexts WHERE id = :id")
    suspend fun deleteContext(id: Long)

    @Query("DELETE FROM key_bindings WHERE contextId = :id OR targetContextId = :id")
    suspend fun deleteBindingsReferencingContext(id: Long)

    /** Moves a deleted context's own bindings to global. */
    @Query("UPDATE key_bindings SET contextId = NULL WHERE contextId = :id")
    suspend fun migrateContextBindingsToGlobal(id: Long)

    /** Removes bindings elsewhere whose action activates the given context. */
    @Query("DELETE FROM key_bindings WHERE targetContextId = :id")
    suspend fun deleteBindingsTargetingContext(id: Long)

    /** REPLACE so saving an edited binding (same id) updates it in place. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBinding(binding: KeyBindingEntity): Long

    @Query("SELECT icon FROM key_bindings WHERE id = :id")
    suspend fun getBindingIcon(id: Long): String?

    @Query("DELETE FROM key_bindings WHERE id = :id")
    suspend fun deleteBinding(id: Long)

    @Query("SELECT * FROM gestures ORDER BY name COLLATE NOCASE")
    fun observeGestures(): Flow<List<GestureEntity>>

    @Insert
    suspend fun insertGesture(gesture: GestureEntity): Long

    @Query("UPDATE gestures SET name = :name, stroke = :stroke WHERE id = :id")
    suspend fun updateGesture(id: Long, name: String, stroke: String)

    @Query("DELETE FROM gestures WHERE id = :id")
    suspend fun deleteGesture(id: Long)

    /** Detaches a deleted gesture from any shortcuts that used it. */
    @Query("UPDATE key_bindings SET gestureId = NULL WHERE gestureId = :id")
    suspend fun clearGestureReferences(id: Long)

    /** Attaches (or with null, detaches) a gesture on one shortcut. */
    @Query("UPDATE key_bindings SET gestureId = :gestureId WHERE id = :bindingId")
    suspend fun setBindingGesture(bindingId: Long, gestureId: Long?)

    @Query("SELECT * FROM arcs ORDER BY name COLLATE NOCASE")
    fun observeArcs(): Flow<List<ArcEntity>>

    @Query("SELECT * FROM arc_items")
    fun observeArcItems(): Flow<List<ArcItemEntity>>

    @Insert
    suspend fun insertArc(arc: ArcEntity): Long

    @Query("UPDATE arcs SET radiusDp = :radiusDp, startDistanceDp = :startDistanceDp WHERE id = :id")
    suspend fun setArcGeometry(id: Long, radiusDp: Int, startDistanceDp: Int)

    /** One-time carry-over of the old global size/start-distance prefs. */
    @Query("UPDATE arcs SET radiusDp = :radiusDp, startDistanceDp = :startDistanceDp")
    suspend fun setAllArcGeometry(radiusDp: Int, startDistanceDp: Int)

    @Query("UPDATE arcs SET name = :name WHERE id = :id")
    suspend fun renameArc(id: Long, name: String)

    @Query("DELETE FROM arcs WHERE id = :id")
    suspend fun deleteArc(id: Long)

    @Query("DELETE FROM arc_items WHERE arcId = :arcId")
    suspend fun deleteArcItems(arcId: Long)

    /** Removes shortcuts whose action shows a deleted arc. */
    @Query("DELETE FROM key_bindings WHERE actionType = 'SHOW_ARC' AND argument = :arcIdText")
    suspend fun deleteBindingsShowingArc(arcIdText: String)

    /** Slot rows holding those doomed SHOW_ARC shortcuts go with them. */
    @Query(
        "DELETE FROM arc_item_bindings WHERE bindingId IN " +
            "(SELECT id FROM key_bindings WHERE actionType = 'SHOW_ARC' AND argument = :arcIdText)"
    )
    suspend fun deleteJoinsForBindingsShowingArc(arcIdText: String)

    /** REPLACE keeps one item per (arc, slot) when re-inserting with the same id. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArcItem(item: ArcItemEntity): Long

    @Query("SELECT * FROM arc_items WHERE arcId = :arcId AND slot = :slot")
    suspend fun getArcItemAt(arcId: Long, slot: Int): ArcItemEntity?

    @Query("DELETE FROM arc_items WHERE arcId = :arcId AND slot = :slot")
    suspend fun deleteArcItemAt(arcId: Long, slot: Int)

    @Query("SELECT * FROM arc_item_bindings")
    fun observeArcItemBindings(): Flow<List<ArcItemBindingEntity>>

    @Insert
    suspend fun insertArcItemBinding(join: ArcItemBindingEntity): Long

    @Query("DELETE FROM arc_item_bindings WHERE itemId = :itemId")
    suspend fun deleteBindingsForItem(itemId: Long)

    @Query(
        "DELETE FROM arc_item_bindings WHERE itemId IN " +
            "(SELECT id FROM arc_items WHERE arcId = :arcId)"
    )
    suspend fun deleteJoinsForArc(arcId: Long)

    /** A deleted shortcut leaves every slot list it was part of. */
    @Query("DELETE FROM arc_item_bindings WHERE bindingId = :bindingId")
    suspend fun deleteJoinsForBinding(bindingId: Long)

    /** Same, but scoped to one slot (removing a single arc membership). */
    @Query(
        "DELETE FROM arc_item_bindings WHERE bindingId = :bindingId AND itemId = " +
            "(SELECT id FROM arc_items WHERE arcId = :arcId AND slot = :slot)"
    )
    suspend fun deleteJoinForSlot(arcId: Long, slot: Int, bindingId: Long)

    /** Slots left with no shortcuts at all vanish. */
    @Query(
        "DELETE FROM arc_items WHERE id NOT IN " +
            "(SELECT DISTINCT itemId FROM arc_item_bindings)"
    )
    suspend fun deleteEmptyArcItems()

    @Query("SELECT COUNT(*) FROM arc_item_bindings WHERE itemId = :itemId")
    suspend fun countBindingsForItem(itemId: Long): Int

    @Query(
        "SELECT COUNT(*) FROM arc_item_bindings " +
            "WHERE itemId = :itemId AND bindingId = :bindingId"
    )
    suspend fun countJoin(itemId: Long, bindingId: Long): Int
}
