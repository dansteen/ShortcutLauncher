package blue.steen.categoryshortcutlauncher.keys

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A named set of key bindings; at most one context is active at a time. */
@Entity(tableName = "key_contexts")
data class KeyContextEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String
)

object KeyActionType {
    const val LAUNCH = "LAUNCH"
    const val CONTEXT = "CONTEXT"
}

/**
 * A global (contextId == null) or per-context key binding that either
 * launches an app or activates a context.
 */
@Entity(tableName = "key_bindings")
data class KeyBindingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contextId: Long?,
    val keyCode: Int,
    val metaMask: Int,
    val actionType: String,
    val targetPackage: String?,
    val targetClass: String?,
    val targetContextId: Long?,
    val label: String
)

@Dao
interface KeyDao {

    @Query("SELECT * FROM key_contexts ORDER BY name COLLATE NOCASE")
    fun observeContexts(): Flow<List<KeyContextEntity>>

    @Query("SELECT * FROM key_bindings")
    fun observeBindings(): Flow<List<KeyBindingEntity>>

    @Insert
    suspend fun insertContext(context: KeyContextEntity): Long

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
}
