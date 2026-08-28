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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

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
        // Every show-this-arc action goes; shortcuts that only did that go
        // entirely (with their own arc slots elsewhere), while shortcuts
        // with other actions besides just lose the arc step.
        dao.deleteActionsShowingArc(id.toString())
        dao.deleteItemsForActionlessBindings()
        dao.deleteActionlessBindings()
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
     * item at the slot keeps its label override — only the shortcut
     * reference changes hands.
     */
    suspend fun placeBindingInArc(arcId: Long, slot: Int, bindingId: Long) {
        val existing = dao.getArcItemAt(arcId, slot)
        putArcItem(
            ArcItemEntity(
                arcId = arcId,
                slot = slot,
                bindingId = bindingId,
                label = existing?.label ?: ""
            )
        )
    }

    /** Removes one arc membership. */
    suspend fun removeBindingFromArcSlot(arcId: Long, slot: Int, bindingId: Long) {
        dao.deleteSlotForBinding(arcId, slot, bindingId)
    }

    /**
     * One arc slot resolved against its shortcut and that shortcut's
     * actions (in firing order), ready for the overlay and editors:
     * [label] already falls back from the override to the shortcut's
     * label, and [icon] from the shortcut's own icon to the icon of the
     * context its first action activates (emoji or "file:<name>", see
     * [ContextIcons]).
     */
    data class ArcSlotView(
        val id: Long,
        val arcId: Long,
        val slot: Int,
        val label: String,
        val icon: String?,
        val binding: KeyBindingEntity?,
        val actions: List<BindingActionEntity>
    )

    val arcSlots: Flow<Map<Long, List<ArcSlotView>>> =
        combine(
            dao.observeArcItems(), dao.observeBindings(),
            dao.observeBindingActions(), dao.observeContexts()
        ) { items, bindings, allActions, contexts ->
            val bindingsById = bindings.associateBy { it.id }
            val actionsByBinding = allActions.groupBy { it.bindingId }
            val contextIcons = contexts.associate { it.id to it.icon }
            items.map { item ->
                val binding = item.bindingId?.let { bindingsById[it] }
                val actions = binding?.let { actionsByBinding[it.id] }.orEmpty()
                    .sortedBy { it.position }
                val first = actions.firstOrNull()
                ArcSlotView(
                    id = item.id,
                    arcId = item.arcId,
                    slot = item.slot,
                    label = item.label.ifBlank { binding?.label ?: "" },
                    icon = binding?.icon
                        ?: first?.takeIf { it.actionType == KeyActionType.CONTEXT }
                            ?.targetContextId?.let { contextIcons[it] },
                    binding = binding,
                    actions = actions
                )
            }.groupBy { it.arcId }
        }

    /** Every shortcut's actions, in firing order. */
    val bindingActions: Flow<Map<Long, List<BindingActionEntity>>> =
        dao.observeBindingActions().map { all ->
            all.groupBy { it.bindingId }
                .mapValues { (_, actions) -> actions.sortedBy { it.position } }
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
        /** Tick strength, percent of the vibrator's full amplitude. */
        val vibrateIntensityPercent: Int,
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
        vibrateIntensityPercent = prefs.getInt(PREF_ARC_VIBRATE_INTENSITY, 50),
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
            .putInt(PREF_ARC_VIBRATE_INTENSITY, config.vibrateIntensityPercent)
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
    /**
     * Every gesture-bearing shortcut with its stroke, context bindings
     * first. The service narrows this per trigger (bound contexts, or
     * global + the active context).
     */
    val gestureCandidates: Flow<List<Pair<KeyBindingEntity, String>>> =
        combine(dao.observeBindings(), dao.observeGestures()) { bindings, gestures ->
            val strokesById = gestures.associate { it.id to it.stroke }
            bindings.filter { it.gestureId != null }
                .mapNotNull { binding -> strokesById[binding.gestureId]?.let { binding to it } }
                .sortedBy { it.first.contextId == null }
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

    /**
     * One gesture draw handle on a screen edge. A trigger bound to
     * contexts recognizes only the gestures of those contexts (whatever
     * context is active); an unbound one uses the usual global + active
     * context set.
     */
    enum class GestureSide { LEFT, RIGHT, MIRROR }

    data class GestureTrigger(
        val id: Long,
        /** Which edge the handle sits on; MIRROR places it on both. */
        val side: GestureSide,
        /** Strip center as a percentage of screen height. */
        val positionPercent: Int,
        val lengthDp: Int,
        val thicknessDp: Int,
        val contextIds: Set<Long>,
        /** With bound contexts: also recognize global (no-context) gestures. */
        val includeGlobal: Boolean = false
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id)
            .put("side", side.name)
            .put("position", positionPercent)
            .put("length", lengthDp)
            .put("thickness", thicknessDp)
            .put("contexts", JSONArray(contextIds.toList()))
            .put("global", includeGlobal)

        companion object {
            fun fromJson(o: JSONObject) = GestureTrigger(
                id = o.getLong("id"),
                side = o.optString("side").let { name ->
                    GestureSide.entries.firstOrNull { it.name == name }
                        ?: if (o.optBoolean("left", false)) GestureSide.LEFT
                        else GestureSide.RIGHT
                },
                positionPercent = o.optInt("position", 50),
                lengthDp = o.optInt("length", 140),
                thicknessDp = o.optInt("thickness", 10),
                contextIds = o.optJSONArray("contexts")?.let { arr ->
                    (0 until arr.length()).map { arr.getLong(it) }.toSet()
                } ?: emptySet(),
                includeGlobal = o.optBoolean("global", false)
            )
        }
    }

    /** The gesture draw handles the service overlays on screen edges. */
    data class GestureAreaConfig(
        val triggers: List<GestureTrigger>,
        /** Always on since triggers grew sides: match each glyph's horizontal mirror too. */
        val matchMirrored: Boolean = true,
        /** Remove the handles while a physical keyboard is connected. */
        val hideWithKeyboard: Boolean,
        /** Remove the handles while the foreground app hides the status bar. */
        val hideInFullscreen: Boolean
    )

    private val _gestureArea = MutableStateFlow(loadGestureArea())
    val gestureArea: StateFlow<GestureAreaConfig> = _gestureArea

    private fun loadGestureArea(): GestureAreaConfig {
        val triggers = prefs.getString(PREF_GESTURE_TRIGGERS, null)?.let { text ->
            runCatching {
                val arr = JSONArray(text)
                (0 until arr.length()).map { GestureTrigger.fromJson(arr.getJSONObject(it)) }
            }.getOrNull()
        } ?: legacyTriggers()
        return GestureAreaConfig(
            triggers = triggers,
            hideWithKeyboard = prefs.getBoolean(PREF_GESTURE_HIDE_KB, false),
            hideInFullscreen = prefs.getBoolean(PREF_GESTURE_HIDE_FULLSCREEN, false)
        )
    }

    /** The single left/right area from before triggers were a list. */
    private fun legacyTriggers(): List<GestureTrigger> {
        val position = prefs.getInt(PREF_GESTURE_POSITION, 50)
        val length = prefs.getInt(PREF_GESTURE_LENGTH, 140)
        val thickness = prefs.getInt(PREF_GESTURE_THICKNESS, 10)
        val out = mutableListOf<GestureTrigger>()
        if (prefs.getBoolean(PREF_GESTURE_RIGHT, true)) {
            out += GestureTrigger(1L, GestureSide.RIGHT, position, length, thickness, emptySet())
        }
        if (prefs.getBoolean(PREF_GESTURE_LEFT, false)) {
            out += GestureTrigger(2L, GestureSide.LEFT, position, length, thickness, emptySet())
        }
        return out
    }

    fun setGestureArea(config: GestureAreaConfig) {
        prefs.edit()
            .putString(
                PREF_GESTURE_TRIGGERS,
                JSONArray(config.triggers.map { it.toJson() }).toString()
            )
            .putBoolean(PREF_GESTURE_HIDE_KB, config.hideWithKeyboard)
            .putBoolean(PREF_GESTURE_HIDE_FULLSCREEN, config.hideInFullscreen)
            .apply()
        _gestureArea.value = config
    }

    fun newGestureTriggerId(): Long =
        (_gestureArea.value.triggers.maxOfOrNull { it.id } ?: 0L) + 1L

    /**
     * True while the gesture-area config screen is frontmost: the service
     * paints the handles loud so they can be found and placed.
     */
    private val _gestureConfigHighlight = MutableStateFlow(false)
    val gestureConfigHighlight: StateFlow<Boolean> = _gestureConfigHighlight

    fun setGestureConfigHighlight(active: Boolean) {
        _gestureConfigHighlight.value = active
    }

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
        } else {
            dao.deleteBindingsInContext(id)
        }
        // Activate-this-context actions elsewhere go; shortcuts left with
        // no actions at all go entirely, and nothing dangles.
        dao.deleteActionsTargetingContext(id)
        dao.deleteOrphanActions()
        dao.deleteOrphanArcItems()
        dao.deleteItemsForActionlessBindings()
        dao.deleteActionlessBindings()
        dao.deleteContext(id)
        if (_activeContextId.value == id) activateContext(null)
        // Triggers bound to the context drop the binding (an emptied
        // trigger falls back to the global set).
        val area = _gestureArea.value
        if (area.triggers.any { id in it.contextIds }) {
            setGestureArea(area.copy(triggers = area.triggers.map { t ->
                t.copy(contextIds = t.contextIds - id)
            }))
        }
    }

    /** Saves a shortcut with its ordered actions (replacing any previous). */
    suspend fun addBinding(binding: KeyBindingEntity, actions: List<BindingActionEntity>): Long {
        // A replaced custom image icon loses its backing file.
        if (binding.id != 0L) {
            val old = dao.getBindingIcon(binding.id)
            if (old != binding.icon) ContextIcons.delete(appContext, old)
        }
        val id = dao.insertBinding(binding)
        val bindingId = if (binding.id != 0L) binding.id else id
        dao.deleteActionsForBinding(bindingId)
        actions.forEachIndexed { index, action ->
            dao.insertBindingAction(
                action.copy(id = 0, bindingId = bindingId, position = index)
            )
        }
        return id
    }

    suspend fun deleteBinding(id: Long) {
        ContextIcons.delete(appContext, dao.getBindingIcon(id))
        dao.deleteActionsForBinding(id)
        dao.deleteItemsForBinding(id)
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
        private const val PREF_GESTURE_TRIGGERS = "gesture_triggers"
        private const val PREF_GESTURE_HIDE_FULLSCREEN = "gesture_hide_fullscreen"
        private const val PREF_ARC_LEFT = "arc_area_left"
        private const val PREF_ARC_RIGHT = "arc_area_right"
        private const val PREF_ARC_POSITION = "arc_area_position"
        private const val PREF_ARC_LENGTH = "arc_area_length"
        private const val PREF_ARC_THICKNESS = "arc_area_thickness"
        private const val PREF_ARC_ROOT = "arc_area_root_arc"
        private const val PREF_ARC_RADIUS = "arc_area_radius"
        private const val PREF_ARC_START_DISTANCE = "arc_area_start_distance"
        private const val PREF_ARC_VIBRATE = "arc_vibrate"
        private const val PREF_ARC_VIBRATE_INTENSITY = "arc_vibrate_intensity"
        private const val PREF_ARC_FLOAT = "arc_float_icon"
        private const val PREF_ARC_FLOAT_X = "arc_float_x"
        private const val PREF_ARC_FLOAT_Y = "arc_float_y"
        private const val PREF_ARC_FLOAT_ALPHA = "arc_float_alpha"
        private const val PREF_ARC_FLOAT_SIZE = "arc_float_size"
        private const val PREF_ARC_EDGES_HIDE_KB = "arc_edges_hide_hw_kb"
        private const val PREF_ARC_FLOAT_HIDE_KB = "arc_float_hide_hw_kb"
        private const val PREF_GESTURE_HIDE_KB = "gesture_hide_hw_kb"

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
