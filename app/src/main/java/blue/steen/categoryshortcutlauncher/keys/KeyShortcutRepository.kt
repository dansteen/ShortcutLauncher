package blue.steen.categoryshortcutlauncher.keys

import android.content.Context
import android.view.KeyEvent
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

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

    init {
        // Arc size / start distance moved from global prefs to per-arc
        // columns: carry existing tuning onto every arc once, then drop
        // the old prefs.
        if (prefs.contains(PREF_ARC_RADIUS) || prefs.contains(PREF_ARC_START_DISTANCE)) {
            val radius = prefs.getInt(PREF_ARC_RADIUS, 150)
            val start = prefs.getInt(PREF_ARC_START_DISTANCE, 0)
            CoroutineScope(Dispatchers.IO).launch {
                dao.setAllArcGeometry(radius, start)
                prefs.edit()
                    .remove(PREF_ARC_RADIUS)
                    .remove(PREF_ARC_START_DISTANCE)
                    .apply()
            }
        }
    }

    fun observeContexts(): Flow<List<KeyContextEntity>> = dao.observeContexts()
    fun observeBindings(): Flow<List<KeyBindingEntity>> = dao.observeBindings()

    /** (keyCode, normalized meta) -> binding, for the currently active context. */
    val effectiveBindings: Flow<Map<Pair<Int, Int>, KeyBindingEntity>> =
        combine(dao.observeBindings(), _activeContextId) { bindings, active ->
            val resolved = HashMap<Pair<Int, Int>, KeyBindingEntity>()
            bindings.filter { it.contextId == null && it.keyCode != null }
                .forEach { resolved[it.keyCode!! to (it.metaMask ?: 0)] = it }
            bindings.filter { it.contextId != null && it.contextId == active && it.keyCode != null }
                .forEach { resolved[it.keyCode!! to (it.metaMask ?: 0)] = it }
            resolved
        }

    /**
     * Capture mode: while true (a gesture editor is open), the service does
     * not match strokes drawn from the edge handles — it normalizes and
     * emits them here instead, so recording happens with exactly the
     * runtime geometry (full screen, started from a real handle).
     */
    private val _gestureCaptureActive = MutableStateFlow(false)
    val gestureCaptureActive: Boolean get() = _gestureCaptureActive.value

    fun setGestureCapture(active: Boolean) {
        _gestureCaptureActive.value = active
    }

    private val _capturedStrokes = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val capturedStrokes: SharedFlow<String> = _capturedStrokes.asSharedFlow()

    fun offerCapturedStroke(stroke: String) {
        _capturedStrokes.tryEmit(stroke)
    }

    fun observeGestures(): Flow<List<GestureEntity>> = dao.observeGestures()

    suspend fun addGesture(name: String, stroke: String): Long =
        dao.insertGesture(GestureEntity(name = name, stroke = stroke))

    suspend fun updateGesture(id: Long, name: String, stroke: String) =
        dao.updateGesture(id, name, stroke)

    suspend fun deleteGesture(id: Long) {
        dao.clearGestureReferences(id)
        dao.deleteGesture(id)
    }

    suspend fun setShortcutGesture(bindingId: Long, gestureId: Long?) =
        dao.setBindingGesture(bindingId, gestureId)

    // ------------------------------------------------------------ launch arcs

    fun observeArcs(): Flow<List<ArcEntity>> = dao.observeArcs()
    fun observeArcItems(): Flow<List<ArcItemEntity>> = dao.observeArcItems()

    suspend fun addArc(name: String): Long = dao.insertArc(ArcEntity(name = name))

    suspend fun renameArc(id: Long, name: String) = dao.renameArc(id, name)

    suspend fun deleteArc(id: Long) {
        dao.deleteArcItems(id)
        dao.clearChildArcReferences(id)
        // Shortcuts whose action shows this arc go too — and their own arc
        // memberships elsewhere must not dangle.
        dao.deleteLeafItemsForBindingsShowingArc(id.toString())
        dao.detachBindingsShowingArc(id.toString())
        dao.deleteBindingsShowingArc(id.toString())
        dao.deleteArc(id)
        if (_arcArea.value.rootArcId == id) {
            setArcArea(_arcArea.value.copy(rootArcId = null))
        }
    }

    suspend fun putArcItem(item: ArcItemEntity) {
        // One item per (arc, slot): replace whatever was there.
        dao.deleteArcItemAt(item.arcId, item.slot)
        dao.insertArcItem(item)
    }

    suspend fun removeArcItem(arcId: Long, slot: Int) = dao.deleteArcItemAt(arcId, slot)

    /**
     * Puts a shortcut into an arc slot from the shortcut editor. An existing
     * item at the slot keeps its sub-arc and label override — only the
     * shortcut reference changes hands.
     */
    suspend fun placeBindingInArc(arcId: Long, slot: Int, bindingId: Long) {
        val existing = dao.getArcItemAt(arcId, slot)
        putArcItem(
            ArcItemEntity(
                arcId = arcId,
                slot = slot,
                bindingId = bindingId,
                label = existing?.label ?: "",
                childArcId = existing?.childArcId
            )
        )
    }

    /** Removes one arc membership: leaf slots vanish, containers stay put. */
    suspend fun removeBindingFromArcSlot(arcId: Long, slot: Int, bindingId: Long) {
        dao.deleteSlotForBinding(arcId, slot, bindingId)
        dao.detachBindingFromSlot(arcId, slot, bindingId)
    }

    /**
     * One arc slot resolved against its shortcut, ready for the overlay and
     * editors: [label] already falls back from the override to the
     * shortcut's label to the sub-arc's name, and [icon] from the
     * shortcut's own icon to its target context's icon (emoji or
     * "file:<name>", see [ContextIcons]).
     */
    data class ArcSlotView(
        val id: Long,
        val arcId: Long,
        val slot: Int,
        val label: String,
        val icon: String?,
        val binding: KeyBindingEntity?,
        val childArcId: Long?
    )

    val arcSlots: Flow<Map<Long, List<ArcSlotView>>> =
        combine(
            dao.observeArcItems(), dao.observeBindings(), dao.observeArcs(),
            dao.observeContexts()
        ) { items, bindings, arcs, contexts ->
            val bindingsById = bindings.associateBy { it.id }
            val arcNames = arcs.associate { it.id to it.name }
            val contextIcons = contexts.associate { it.id to it.icon }
            items.map { item ->
                val binding = item.bindingId?.let { bindingsById[it] }
                ArcSlotView(
                    id = item.id,
                    arcId = item.arcId,
                    slot = item.slot,
                    label = item.label.ifBlank {
                        binding?.label ?: item.childArcId?.let { arcNames[it] } ?: ""
                    },
                    icon = binding?.icon
                        ?: binding?.takeIf { it.actionType == KeyActionType.CONTEXT }
                            ?.targetContextId?.let { contextIcons[it] },
                    binding = binding,
                    childArcId = item.childArcId
                )
            }.groupBy { it.arcId }
        }

    /** Per-arc geometry: size and (for edge opens) start distance. */
    suspend fun setArcGeometry(id: Long, radiusDp: Int, startDistanceDp: Int) =
        dao.setArcGeometry(id, radiusDp, startDistanceDp)

    /**
     * How launch arcs are activated: the edge strips' placement, the
     * optional floating icon, and shared behavior toggles. Arc size and
     * start distance live on each arc ([ArcEntity]), not here.
     */
    data class ArcAreaConfig(
        val leftEdge: Boolean,
        val rightEdge: Boolean,
        /** Strip center as a percentage of screen height. */
        val positionPercent: Int,
        val lengthDp: Int,
        val thicknessDp: Int,
        /** Arc opened by the edge strips / floating icon; null disables them. */
        val rootArcId: Long?,
        /** Short haptic tick whenever the highlighted pill changes. */
        val vibrate: Boolean,
        /** Remove the edge strips while a physical keyboard is connected. */
        val edgesHideWithKeyboard: Boolean,
        /** A draggable-from floating button as an alternative to the edges. */
        val floatingIcon: Boolean,
        /** Remove the floating icon while a physical keyboard is connected. */
        val floatHideWithKeyboard: Boolean,
        /** Floating icon position, as percentages of the screen. */
        val floatXPercent: Int,
        val floatYPercent: Int,
        /** Floating icon opacity (percent) and diameter (dp). */
        val floatAlphaPercent: Int,
        val floatSizeDp: Int
    )

    private val _arcArea = MutableStateFlow(loadArcArea())
    val arcArea: StateFlow<ArcAreaConfig> = _arcArea

    private fun loadArcArea() = ArcAreaConfig(
        leftEdge = prefs.getBoolean(PREF_ARC_LEFT, false),
        rightEdge = prefs.getBoolean(PREF_ARC_RIGHT, true),
        positionPercent = prefs.getInt(PREF_ARC_POSITION, 30),
        lengthDp = prefs.getInt(PREF_ARC_LENGTH, 140),
        thicknessDp = prefs.getInt(PREF_ARC_THICKNESS, 10),
        rootArcId = prefs.getLong(PREF_ARC_ROOT, -1L).takeIf { it >= 0 },
        vibrate = prefs.getBoolean(PREF_ARC_VIBRATE, true),
        edgesHideWithKeyboard = prefs.getBoolean(PREF_ARC_EDGES_HIDE_KB, false),
        floatingIcon = prefs.getBoolean(PREF_ARC_FLOAT, false),
        floatHideWithKeyboard = prefs.getBoolean(PREF_ARC_FLOAT_HIDE_KB, false),
        floatXPercent = prefs.getInt(PREF_ARC_FLOAT_X, 85),
        floatYPercent = prefs.getInt(PREF_ARC_FLOAT_Y, 75),
        floatAlphaPercent = prefs.getInt(PREF_ARC_FLOAT_ALPHA, 50),
        floatSizeDp = prefs.getInt(PREF_ARC_FLOAT_SIZE, 52)
    )

    fun setArcArea(config: ArcAreaConfig) {
        prefs.edit()
            .putBoolean(PREF_ARC_LEFT, config.leftEdge)
            .putBoolean(PREF_ARC_RIGHT, config.rightEdge)
            .putInt(PREF_ARC_POSITION, config.positionPercent)
            .putInt(PREF_ARC_LENGTH, config.lengthDp)
            .putInt(PREF_ARC_THICKNESS, config.thicknessDp)
            .putLong(PREF_ARC_ROOT, config.rootArcId ?: -1L)
            .putBoolean(PREF_ARC_VIBRATE, config.vibrate)
            .putBoolean(PREF_ARC_EDGES_HIDE_KB, config.edgesHideWithKeyboard)
            .putBoolean(PREF_ARC_FLOAT, config.floatingIcon)
            .putBoolean(PREF_ARC_FLOAT_HIDE_KB, config.floatHideWithKeyboard)
            .putInt(PREF_ARC_FLOAT_X, config.floatXPercent)
            .putInt(PREF_ARC_FLOAT_Y, config.floatYPercent)
            .putInt(PREF_ARC_FLOAT_ALPHA, config.floatAlphaPercent)
            .putInt(PREF_ARC_FLOAT_SIZE, config.floatSizeDp)
            .apply()
        _arcArea.value = config
    }

    /**
     * Shortcuts with a gesture trigger that are in scope right now (each
     * paired with its library stroke): global ones plus the active
     * context's. Context-scoped candidates sort first so near-tie matches
     * prefer the active context.
     */
    val effectiveGestures: Flow<List<Pair<KeyBindingEntity, String>>> =
        combine(
            dao.observeBindings(), dao.observeGestures(), _activeContextId
        ) { bindings, gestures, active ->
            val strokesById = gestures.associate { it.id to it.stroke }
            bindings.filter {
                it.gestureId != null && (it.contextId == null || it.contextId == active)
            }.mapNotNull { binding ->
                strokesById[binding.gestureId]?.let { binding to it }
            }.sortedBy { it.first.contextId == null }
        }

    /**
     * While > 0 the accessibility service stops filtering key events
     * entirely (it clears FLAG_REQUEST_FILTER_KEY_EVENTS), so physical keys
     * go straight to the focused window. Held by the Detect-keys modal: the
     * combo being captured must not fire whatever it's currently bound to.
     * (The console briefly held this too while chasing duplicated startup
     * keystrokes — the culprit turned out to be OTHER key-filtering a11y
     * services, since retired, and the hold made combos dead for seconds
     * after the console closed.)
     */
    private val _keyFilterBypass = MutableStateFlow(0)
    val keyFilterBypass: StateFlow<Int> = _keyFilterBypass

    fun acquireKeyFilterBypass() {
        _keyFilterBypass.value += 1
    }

    fun releaseKeyFilterBypass() {
        _keyFilterBypass.value = (_keyFilterBypass.value - 1).coerceAtLeast(0)
    }

    /** Placement of the gesture draw handles the service overlays on screen edges. */
    data class GestureAreaConfig(
        val leftEdge: Boolean,
        val rightEdge: Boolean,
        /** Strip center as a percentage of screen height. */
        val positionPercent: Int,
        val lengthDp: Int,
        val thicknessDp: Int,
        /** Also match the horizontal mirror of each glyph (left-hand friendly). */
        val matchMirrored: Boolean,
        /** Remove the handles while a physical keyboard is connected. */
        val hideWithKeyboard: Boolean
    )

    private val _gestureArea = MutableStateFlow(loadGestureArea())
    val gestureArea: StateFlow<GestureAreaConfig> = _gestureArea

    private fun loadGestureArea() = GestureAreaConfig(
        leftEdge = prefs.getBoolean(PREF_GESTURE_LEFT, false),
        rightEdge = prefs.getBoolean(PREF_GESTURE_RIGHT, true),
        positionPercent = prefs.getInt(PREF_GESTURE_POSITION, 50),
        lengthDp = prefs.getInt(PREF_GESTURE_LENGTH, 140),
        thicknessDp = prefs.getInt(PREF_GESTURE_THICKNESS, 10),
        matchMirrored = prefs.getBoolean(PREF_GESTURE_MIRRORED, true),
        hideWithKeyboard = prefs.getBoolean(PREF_GESTURE_HIDE_KB, false)
    )

    fun setGestureArea(config: GestureAreaConfig) {
        prefs.edit()
            .putBoolean(PREF_GESTURE_LEFT, config.leftEdge)
            .putBoolean(PREF_GESTURE_RIGHT, config.rightEdge)
            .putInt(PREF_GESTURE_POSITION, config.positionPercent)
            .putInt(PREF_GESTURE_LENGTH, config.lengthDp)
            .putInt(PREF_GESTURE_THICKNESS, config.thicknessDp)
            .putBoolean(PREF_GESTURE_MIRRORED, config.matchMirrored)
            .putBoolean(PREF_GESTURE_HIDE_KB, config.hideWithKeyboard)
            .apply()
        _gestureArea.value = config
    }

    // --------------------------------------------------------- no-op keyboard

    /**
     * Auto-switch to the no-op IME while a physical keyboard is connected
     * (and back afterwards). Needs WRITE_SECURE_SETTINGS, granted via adb.
     */
    private val _noopImeAutoSwitch =
        MutableStateFlow(prefs.getBoolean(PREF_NOOP_IME_AUTO, false))
    val noopImeAutoSwitch: StateFlow<Boolean> = _noopImeAutoSwitch

    fun setNoopImeAutoSwitch(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_NOOP_IME_AUTO, enabled).apply()
        _noopImeAutoSwitch.value = enabled
    }

    /** The IME that was default before we took over, to restore on unplug. */
    fun savePreviousIme(id: String?) {
        prefs.edit().putString(PREF_NOOP_IME_PREVIOUS, id).apply()
    }

    fun previousIme(): String? = prefs.getString(PREF_NOOP_IME_PREVIOUS, null)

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

    suspend fun addBinding(binding: KeyBindingEntity): Long {
        // A replaced custom image icon loses its backing file.
        if (binding.id != 0L) {
            val old = dao.getBindingIcon(binding.id)
            if (old != binding.icon) ContextIcons.delete(appContext, old)
        }
        return dao.insertBinding(binding)
    }

    suspend fun deleteBinding(id: Long) {
        ContextIcons.delete(appContext, dao.getBindingIcon(id))
        dao.deleteLeafItemsForBinding(id)
        dao.detachBindingFromContainers(id)
        dao.deleteBinding(id)
    }

    companion object {
        private const val PREF_ACTIVE = "active_context_id"
        private const val PREF_GESTURE_LEFT = "gesture_area_left"
        private const val PREF_GESTURE_RIGHT = "gesture_area_right"
        private const val PREF_GESTURE_POSITION = "gesture_area_position"
        private const val PREF_GESTURE_LENGTH = "gesture_area_length"
        private const val PREF_GESTURE_THICKNESS = "gesture_area_thickness"
        private const val PREF_GESTURE_MIRRORED = "gesture_match_mirrored"
        private const val PREF_ARC_LEFT = "arc_area_left"
        private const val PREF_ARC_RIGHT = "arc_area_right"
        private const val PREF_ARC_POSITION = "arc_area_position"
        private const val PREF_ARC_LENGTH = "arc_area_length"
        private const val PREF_ARC_THICKNESS = "arc_area_thickness"
        private const val PREF_ARC_ROOT = "arc_area_root_arc"
        private const val PREF_ARC_RADIUS = "arc_area_radius"
        private const val PREF_ARC_START_DISTANCE = "arc_area_start_distance"
        private const val PREF_ARC_VIBRATE = "arc_vibrate"
        private const val PREF_ARC_FLOAT = "arc_float_icon"
        private const val PREF_ARC_FLOAT_X = "arc_float_x"
        private const val PREF_ARC_FLOAT_Y = "arc_float_y"
        private const val PREF_ARC_FLOAT_ALPHA = "arc_float_alpha"
        private const val PREF_ARC_FLOAT_SIZE = "arc_float_size"
        private const val PREF_ARC_EDGES_HIDE_KB = "arc_edges_hide_hw_kb"
        private const val PREF_ARC_FLOAT_HIDE_KB = "arc_float_hide_hw_kb"
        private const val PREF_GESTURE_HIDE_KB = "gesture_hide_hw_kb"
        private const val PREF_NOOP_IME_AUTO = "noop_ime_auto_switch"
        private const val PREF_NOOP_IME_PREVIOUS = "noop_ime_previous"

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
