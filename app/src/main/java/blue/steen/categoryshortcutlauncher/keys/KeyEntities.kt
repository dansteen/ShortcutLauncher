package blue.steen.categoryshortcutlauncher.keys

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
 * OPEN_URL -> argument (url); the rest are parameterless.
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
    val gestureId: Long? = null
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
}
