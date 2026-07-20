package blue.steen.categoryshortcutlauncher.keys

import android.content.Context
import android.view.KeyEvent
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

/**
 * Key bindings + contexts. The active context is process-wide state
 * persisted in prefs; only bindings that are global or in the active
 * context resolve, with context bindings overriding global ones.
 */
class KeyShortcutRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dao = LauncherDatabase.get(appContext).keyDao()
    private val prefs = appContext.getSharedPreferences("key_shortcuts", Context.MODE_PRIVATE)

    private val _activeContextId = MutableStateFlow(
        prefs.getLong(PREF_ACTIVE, -1L).takeIf { it >= 0 }
    )
    val activeContextId: StateFlow<Long?> = _activeContextId

    fun observeContexts(): Flow<List<KeyContextEntity>> = dao.observeContexts()
    fun observeBindings(): Flow<List<KeyBindingEntity>> = dao.observeBindings()

    /** (keyCode, normalized meta) -> binding, for the currently active context. */
    val effectiveBindings: Flow<Map<Pair<Int, Int>, KeyBindingEntity>> =
        combine(dao.observeBindings(), _activeContextId) { bindings, active ->
            val resolved = HashMap<Pair<Int, Int>, KeyBindingEntity>()
            bindings.filter { it.contextId == null }
                .forEach { resolved[it.keyCode to it.metaMask] = it }
            bindings.filter { it.contextId != null && it.contextId == active }
                .forEach { resolved[it.keyCode to it.metaMask] = it }
            resolved
        }

    /**
     * While true (the Detect-keys modal is open) the accessibility service
     * passes every key event through unmatched — otherwise pressing the combo
     * being captured would fire whatever it's currently bound to.
     */
    @Volatile
    var suspendMatching: Boolean = false

    fun activateContext(contextId: Long?) {
        _activeContextId.value = contextId
        prefs.edit().putLong(PREF_ACTIVE, contextId ?: -1L).apply()
    }

    suspend fun addContext(name: String, icon: String? = null): Long =
        dao.insertContext(KeyContextEntity(name = name, icon = icon))

    suspend fun updateContext(id: Long, name: String, icon: String?) {
        val old = dao.getContextIcon(id)
        if (old != icon) ContextIcons.delete(appContext, old)
        dao.updateContext(id, name, icon)
    }

    /**
     * Deletes a context. Its own bindings either migrate to global or are
     * deleted; bindings elsewhere that activate it are always removed.
     */
    suspend fun deleteContext(id: Long, migrateBindingsToGlobal: Boolean) {
        ContextIcons.delete(appContext, dao.getContextIcon(id))
        if (migrateBindingsToGlobal) {
            dao.migrateContextBindingsToGlobal(id)
            dao.deleteBindingsTargetingContext(id)
        } else {
            dao.deleteBindingsReferencingContext(id)
        }
        dao.deleteContext(id)
        if (_activeContextId.value == id) activateContext(null)
    }

    suspend fun addBinding(binding: KeyBindingEntity) = dao.insertBinding(binding)

    suspend fun deleteBinding(id: Long) = dao.deleteBinding(id)

    companion object {
        private const val PREF_ACTIVE = "active_context_id"

        const val META_MASK = KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON or
            KeyEvent.META_SHIFT_ON or KeyEvent.META_META_ON

        fun normalizeMeta(metaState: Int): Int = metaState and META_MASK

        fun comboLabel(keyCode: Int, metaMask: Int): String = buildString {
            if (metaMask and KeyEvent.META_CTRL_ON != 0) append("Ctrl+")
            if (metaMask and KeyEvent.META_ALT_ON != 0) append("Alt+")
            if (metaMask and KeyEvent.META_SHIFT_ON != 0) append("Shift+")
            if (metaMask and KeyEvent.META_META_ON != 0) append("Meta+")
            append(
                KeyEvent.keyCodeToString(keyCode)
                    .removePrefix("KEYCODE_")
                    .replace('_', ' ')
            )
        }

        @Volatile
        private var instance: KeyShortcutRepository? = null

        fun get(context: Context): KeyShortcutRepository =
            instance ?: synchronized(this) {
                instance ?: KeyShortcutRepository(context).also { instance = it }
            }
    }
}
