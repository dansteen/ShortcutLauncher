package blue.steen.categoryshortcutlauncher.keys

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AppShortcut
import androidx.compose.material.icons.filled.Assistant
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BubbleChart
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardReturn
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.ui.graphics.vector.ImageVector
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.fire.FireShortcutActivity
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manage keyboard-shortcut contexts and bindings. */
class KeyboardShortcutsActivity : ComponentActivity() {

    /** Editor target: which context the binding lives in, and (when editing) the binding. */
    private data class EditorTarget(val contextId: Long?, val existing: KeyBindingEntity?)

    /** Emoji choices for a context's activation-flash icon. */
    private val contextIconChoices = listOf(
        "💼", "🏢", "🏠", "🎮", "🌐", "👤", "⚡", "🎵",
        "🛠️", "⚙️", "⭐", "❤️", "🔒", "💰", "📚", "🎬",
        "✈️", "🚗", "🧪", "💬", "🎨", "🎧", "🌙", "🐢"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = KeyShortcutRepository.get(this)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var editor by remember { mutableStateOf<EditorTarget?>(null) }
                    // Hoisted so leaving for the editor and coming back keeps
                    // the same context selected on the list screen.
                    var selectedContext by remember { mutableStateOf<Long?>(null) }
                    val target = editor
                    if (target == null) {
                        ListScreen(
                            repo = repo,
                            selectedContext = selectedContext,
                            onSelectContext = { selectedContext = it },
                            onAdd = { contextId -> editor = EditorTarget(contextId, null) },
                            onEdit = { binding -> editor = EditorTarget(binding.contextId, binding) }
                        )
                    } else {
                        // System back leaves the editor for the shortcuts
                        // list, rather than closing the whole screen.
                        BackHandler { editor = null }
                        BindingEditorScreen(repo = repo, target = target, onDone = { editor = null })
                    }
                }
            }
        }
    }

    private fun serviceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains(packageName)
    }

    @Composable
    private fun rememberServiceEnabled(): Boolean {
        // Re-check whenever the screen resumes (e.g. returning from settings).
        var tick by remember { mutableIntStateOf(0) }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) tick++
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        return remember(tick) { serviceEnabled() }
    }

    @Composable
    private fun ListScreen(
        repo: KeyShortcutRepository,
        selectedContext: Long?,
        onSelectContext: (Long?) -> Unit,
        onAdd: (Long?) -> Unit,
        onEdit: (KeyBindingEntity) -> Unit
    ) {
        val scope = rememberCoroutineScope()
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val bindings by repo.observeBindings().collectAsState(emptyList())
        val gestures by repo.observeGestures().collectAsState(emptyList())
        val arcSlotViews by repo.arcSlots.collectAsState(emptyMap())
        val actionsByBinding by repo.bindingActions.collectAsState(emptyMap())
        val allArcs by repo.observeArcs().collectAsState(emptyList())
        val activeId by repo.activeContextId.collectAsState()
        val enabled = rememberServiceEnabled()
        val gestureStrokes = remember(gestures) { gestures.associate { it.id to it.stroke } }
        val arcNames = remember(allArcs) { allArcs.associate { it.id to it.name } }

        var addContextDialog by remember { mutableStateOf(false) }
        var editContext by remember { mutableStateOf<KeyContextEntity?>(null) }
        var showContextInfo by remember { mutableStateOf(false) }
        var confirmDeleteContext by remember { mutableStateOf<KeyContextEntity?>(null) }

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Text("Shortcuts", style = MaterialTheme.typography.titleLarge)

            if (!enabled) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Enable the accessibility service so shortcuts work everywhere",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }) { Text("Enable") }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text("Contexts", style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { showContextInfo = true }) {
                    Icon(Icons.Filled.Info, contentDescription = "About contexts")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = selectedContext == null,
                    onClick = { onSelectContext(null) },
                    label = { Text(if (activeId == null) "Global (active)" else "Global") }
                )
                contexts.forEach { context ->
                    FilterChip(
                        selected = selectedContext == context.id,
                        onClick = { onSelectContext(context.id) },
                        label = {
                            val name =
                                if (activeId == context.id) "${context.name} (active)" else context.name
                            ContextLabel(context.icon, name)
                        },
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Delete context",
                                modifier = Modifier.clickable { confirmDeleteContext = context }
                            )
                        }
                    )
                }
                TextButton(onClick = { addContextDialog = true }) { Text("+ Context") }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Shortcuts" + (selectedContext?.let { id ->
                        contexts.firstOrNull { it.id == id }?.let { " in ${it.name}" } ?: ""
                    } ?: " (global)"),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selectedContext != null) {
                        TextButton(onClick = {
                            editContext = contexts.firstOrNull { it.id == selectedContext }
                        }) { Text("Edit") }
                        TextButton(onClick = { repo.activateContext(selectedContext) }) { Text("Set active") }
                    } else if (activeId != null) {
                        TextButton(onClick = { repo.activateContext(null) }) { Text("Deactivate") }
                    }
                    Button(onClick = { onAdd(selectedContext) }) { Text("Add shortcut") }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(bindings.filter { it.contextId == selectedContext }, key = { it.id }) { binding ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onEdit(binding) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Columns: the action list first (every shortcut has
                        // at least one action), then a cell per trigger —
                        // key combo, gesture, arc — each present only when
                        // the shortcut has that trigger.
                        val inArcs = arcSlotViews.values.flatten()
                            .filter { view -> view.binding?.id == binding.id }
                        val acts = actionsByBinding[binding.id].orEmpty()
                        Column(modifier = Modifier.weight(0.4f)) {
                            if (acts.isEmpty()) {
                                ContextLabel(
                                    binding.icon,
                                    binding.label,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            } else {
                                acts.forEachIndexed { index, action ->
                                    val text = action.label.ifBlank {
                                        ActionCatalog.titleFor(action.actionType)
                                    }
                                    if (index == 0) {
                                        ContextLabel(
                                            binding.icon,
                                            text,
                                            style = MaterialTheme.typography.bodyLarge
                                        )
                                    } else {
                                        Text(
                                            text,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        binding.keyCode?.let { keyCode ->
                            Text(
                                KeyShortcutRepository.comboLabel(keyCode, binding.metaMask ?: 0),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(0.25f).padding(start = 8.dp)
                            )
                        }
                        gestureStrokes[binding.gestureId]?.let { stroke ->
                            Box(modifier = Modifier.weight(0.12f).padding(start = 8.dp)) {
                                GestureThumbnail(stroke, size = 26.dp)
                            }
                        }
                        if (inArcs.isNotEmpty()) {
                            Column(modifier = Modifier.weight(0.3f).padding(start = 8.dp)) {
                                inArcs.forEach { item ->
                                    Text(
                                        arcSlotText("◠ ${arcNames[item.arcId] ?: "Arc"}", item.slot),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { scope.launch { repo.deleteBinding(binding.id) } }) {
                            Icon(Icons.Filled.Close, contentDescription = "Delete binding")
                        }
                    }
                }
            }
        }

        if (showContextInfo) {
            AlertDialog(
                onDismissRequest = { showContextInfo = false },
                confirmButton = { TextButton(onClick = { showContextInfo = false }) { Text("Got it") } },
                title = { Text("How contexts work") },
                text = {
                    Text(
                        "A context is a named set of key bindings. Only one context is active at " +
                            "a time (or none). Global bindings always work; a binding inside the " +
                            "active context overrides a global binding on the same key combo, so the " +
                            "same key can do different things per context.\n\n" +
                            "Switch contexts by binding a key combo to the \"Activate context\" " +
                            "action — for example make Ctrl+Alt+1 activate \"Work\" and Ctrl+Alt+2 " +
                            "activate \"Games\". The active context persists until you change it."
                    )
                }
            )
        }

        if (addContextDialog) {
            ContextDialog(
                title = "New context",
                initialName = "",
                initialIcon = null,
                confirmLabel = "Create",
                onSave = { name, icon ->
                    addContextDialog = false
                    scope.launch { repo.addContext(name, icon) }
                },
                onCancel = { addContextDialog = false }
            )
        }

        editContext?.let { context ->
            ContextDialog(
                title = "Edit context",
                initialName = context.name,
                initialIcon = context.icon,
                confirmLabel = "Save",
                onSave = { name, icon ->
                    editContext = null
                    scope.launch { repo.updateContext(context.id, name, icon) }
                },
                onCancel = { editContext = null }
            )
        }

        confirmDeleteContext?.let { context ->
            val ownBindings = bindings.count { it.contextId == context.id }
            val activators = actionsByBinding.values.count { list ->
                list.any {
                    it.actionType == KeyActionType.CONTEXT &&
                        it.targetContextId == context.id
                }
            }
            fun delete(migrate: Boolean) {
                confirmDeleteContext = null
                if (selectedContext == context.id) onSelectContext(null)
                scope.launch {
                    repo.deleteContext(context.id, migrateBindingsToGlobal = migrate)
                }
            }
            val activatorNote =
                "$activators binding(s) elsewhere that activate this context will be removed."
            if (ownBindings == 0) {
                AlertDialog(
                    onDismissRequest = { confirmDeleteContext = null },
                    title = { Text("Delete context \"${context.name}\"?") },
                    text = {
                        Text(
                            "It has no bindings." + if (activators > 0) "\n\n$activatorNote" else ""
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { delete(migrate = false) }) { Text("Delete") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDeleteContext = null }) { Text("Cancel") }
                    }
                )
            } else {
                AlertDialog(
                    onDismissRequest = { confirmDeleteContext = null },
                    title = { Text("Delete context \"${context.name}\"?") },
                    text = {
                        Text(
                            "It contains $ownBindings binding(s). Choose what happens to them." +
                                if (activators > 0) "\n\n$activatorNote" else ""
                        )
                    },
                    confirmButton = {
                        Column(horizontalAlignment = Alignment.End) {
                            TextButton(onClick = { delete(migrate = true) }) { Text("Move bindings to Global") }
                            TextButton(onClick = { delete(migrate = false) }) { Text("Delete bindings") }
                            TextButton(onClick = { confirmDeleteContext = null }) { Text("Cancel") }
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun BindingEditorScreen(
        repo: KeyShortcutRepository,
        target: EditorTarget,
        onDone: () -> Unit
    ) {
        val scope = rememberCoroutineScope()
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val existing = target.existing

        val gestures by repo.observeGestures().collectAsState(emptyList())
        var combo by remember {
            mutableStateOf(existing?.keyCode?.let { it to (existing.metaMask ?: 0) })
        }
        var gestureId by remember { mutableStateOf(existing?.gestureId) }
        var choosingGesture by remember { mutableStateOf(false) }
        var creatingGesture by remember { mutableStateOf(false) }

        // Optional icon (emoji or imported image) shown wherever the
        // shortcut appears visually — arc pills, compass cells, lists.
        var iconSpec by remember { mutableStateOf(existing?.icon) }
        var iconDialog by remember { mutableStateOf(false) }
        val iconCommitted = remember { mutableStateOf(false) }
        fun discardTransientIcon(candidate: String?) {
            // An image imported in this editor only becomes owned on save.
            if (ContextIcons.isFile(candidate) && candidate != existing?.icon) {
                ContextIcons.delete(this@KeyboardShortcutsActivity, candidate)
            }
        }
        DisposableEffect(Unit) {
            onDispose { if (!iconCommitted.value) discardTransientIcon(iconSpec) }
        }
        // The ordered actions this shortcut runs; catalog taps append. Each
        // entry is a draft BindingActionEntity (bindingId/position set on
        // save).
        var actions by remember { mutableStateOf(listOf<BindingActionEntity>()) }
        LaunchedEffect(existing?.id) {
            if (existing != null) {
                actions = repo.bindingActions.first()[existing.id].orEmpty()
            }
        }
        val arcs by repo.observeArcs().collectAsState(emptyList())
        val editorArcSlots by repo.arcSlots.collectAsState(emptyMap())
        var editorContextId by remember { mutableStateOf(target.contextId) }
        var detecting by remember { mutableStateOf(false) }

        // Arc memberships are a trigger too, but they live arc-side
        // (arc_items), so they're edited as a local (arcId, slot) list and
        // diffed against the DB snapshot on save.
        var originalArcRefs by remember { mutableStateOf(listOf<Pair<Long, Int>>()) }
        var arcRefs by remember { mutableStateOf(listOf<Pair<Long, Int>>()) }
        var addingToArc by remember { mutableStateOf(false) }
        LaunchedEffect(existing?.id) {
            if (existing != null) {
                val refs = repo.arcSlots.first().values.flatten()
                    .filter { view -> view.binding?.id == existing.id }
                    .map { it.arcId to it.slot }
                originalArcRefs = refs
                arcRefs = refs
            }
        }

        var appDialog by remember { mutableStateOf(false) }
        var contextDialog by remember { mutableStateOf(false) }
        var taskerDialog by remember { mutableStateOf(false) }
        var arcDialog by remember { mutableStateOf(false) }
        var argumentDialogFor by remember { mutableStateOf<String?>(null) }

        // App-shortcut picking reuses the same picker exposed to external apps
        // (PickShortcutActivity); its CREATE_SHORTCUT-style result embeds the
        // fire intent whose extras carry the package + shortcut id.
        val shortcutPicker = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                @Suppress("DEPRECATION")
                val fireIntent = data.getParcelableExtra<Intent>(Intent.EXTRA_SHORTCUT_INTENT)
                val pkg = fireIntent?.getStringExtra(FireShortcutActivity.EXTRA_PACKAGE)
                val shortcutId = fireIntent?.getStringExtra(FireShortcutActivity.EXTRA_SHORTCUT_ID)
                val intentUri = fireIntent?.getStringExtra(FireShortcutActivity.EXTRA_SHORTCUT_INTENT_URI)
                val name = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME) ?: shortcutId
                fun appLabelOf(packageName: String?): String? = packageName?.let {
                    try {
                        packageManager.getApplicationLabel(
                            packageManager.getApplicationInfo(it, 0)
                        ).toString()
                    } catch (e: Exception) {
                        null
                    }
                }
                if (pkg != null && shortcutId != null) {
                    val display = listOfNotNull(appLabelOf(pkg), name ?: shortcutId).joinToString(": ")
                    actions = actions + BindingActionEntity(
                        bindingId = 0,
                        position = actions.size,
                        actionType = KeyActionType.APP_SHORTCUT,
                        targetPackage = pkg,
                        argument = shortcutId,
                        label = display
                    )
                } else if (intentUri != null) {
                    // Configurable shortcut: stored as an intent URI (no
                    // package marks the variant). Resolve the target app label
                    // from the parsed intent when possible.
                    val targetPkg = try {
                        val parsed = Intent.parseUri(intentUri, 0)
                        parsed.`package` ?: parsed.component?.packageName
                    } catch (e: Exception) {
                        null
                    }
                    val display = listOfNotNull(appLabelOf(targetPkg), name ?: "Shortcut")
                        .joinToString(": ")
                    actions = actions + BindingActionEntity(
                        bindingId = 0,
                        position = actions.size,
                        actionType = KeyActionType.APP_SHORTCUT,
                        argument = intentUri,
                        label = display
                    )
                }
            }
        }

        val apps = rememberInstalledApps()

        // At least one action; triggers are optional — a triggerless
        // shortcut is a building block, wired into arcs (or given keys)
        // later.
        val canSave = actions.isNotEmpty()

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDone) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(
                    if (existing == null) "Add shortcut" else "Edit shortcut",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.width(20.dp))
                Button(
                    enabled = canSave,
                    onClick = {
                        val key = combo
                        val chosenActions = actions
                        val removedArcRefs = originalArcRefs - arcRefs.toSet()
                        val addedArcRefs = arcRefs - originalArcRefs.toSet()
                        iconCommitted.value = true
                        // The shortcut's label follows its first action, with
                        // a count when there are more.
                        val first = chosenActions.first()
                        val autoLabel = first.label
                            .ifBlank { ActionCatalog.titleFor(first.actionType) } +
                            if (chosenActions.size > 1) " +${chosenActions.size - 1}" else ""
                        // Persist on the activity scope: onDone() disposes this
                        // screen, which would cancel a screen-scoped launch
                        // mid-write.
                        lifecycleScope.launch {
                            val savedId = repo.addBinding(
                                KeyBindingEntity(
                                    id = existing?.id ?: 0,
                                    contextId = editorContextId,
                                    keyCode = key?.first,
                                    metaMask = key?.second,
                                    gestureId = gestureId,
                                    icon = iconSpec,
                                    label = autoLabel
                                ),
                                chosenActions
                            )
                            val id = existing?.id ?: savedId
                            removedArcRefs.forEach { (arcId, slot) ->
                                repo.removeBindingFromArcSlot(arcId, slot, id)
                            }
                            addedArcRefs.forEach { (arcId, slot) ->
                                repo.placeBindingInArc(arcId, slot, id)
                            }
                        }
                        onDone()
                    }
                ) { Text("Save") }
            }

            // Triggers: a shortcut fires from a key combo, a drawn gesture
            // (from the edge handle, in any app), or both.
            Text(
                "Triggers",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = { detecting = true }) { Text("Detect keys") }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    combo?.let { "Keys: " + KeyShortcutRepository.comboLabel(it.first, it.second) }
                        ?: "No key combo",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (combo == null) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                if (combo != null) {
                    TextButton(onClick = { combo = null }) { Text("Clear") }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = { choosingGesture = true }) { Text("Choose gesture") }
                Spacer(modifier = Modifier.width(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    val selectedGesture = gestures.firstOrNull { it.id == gestureId }
                    if (selectedGesture != null) {
                        GestureThumbnail(selectedGesture.stroke, size = 32.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "Gesture: ${selectedGesture.name}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            "No gesture — drawn from an edge handle to fire",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
                if (gestureId != null) {
                    TextButton(onClick = { gestureId = null }) { Text("Clear") }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = { addingToArc = true }) { Text("Add to arc") }
                Spacer(modifier = Modifier.width(12.dp))
                if (arcRefs.isEmpty()) {
                    Text(
                        "Not in any arc",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState())
                    ) {
                        arcRefs.forEach { ref ->
                            val (refArcId, refSlot) = ref
                            Text(
                                arcSlotText(
                                    "◠ ${arcs.firstOrNull { it.id == refArcId }?.name ?: "Arc"}",
                                    refSlot
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            IconButton(onClick = { arcRefs = arcRefs - ref }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Remove from arc",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = { iconDialog = true }) { Text("Choose icon") }
                Spacer(modifier = Modifier.width(12.dp))
                if (iconSpec != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        ContextLabel(
                            iconSpec,
                            "Shown on arc pills and in lists",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    TextButton(onClick = {
                        discardTransientIcon(iconSpec)
                        iconSpec = null
                    }) { Text("Clear") }
                } else {
                    Text(
                        "No icon — arcs use the app or context icon",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Where the binding lives: global or inside a context.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("In:", style = MaterialTheme.typography.titleSmall)
                FilterChip(
                    selected = editorContextId == null,
                    onClick = { editorContextId = null },
                    label = { Text("Global") }
                )
                contexts.forEach { context ->
                    FilterChip(
                        selected = editorContextId == context.id,
                        onClick = { editorContextId = context.id },
                        label = { ContextLabel(context.icon, context.name) }
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // What this shortcut runs, in order. Catalog taps below append.
            Text(
                "Actions — run in order",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            if (actions.isEmpty()) {
                Text(
                    "No actions yet — add them from the catalog below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                actions.forEachIndexed { index, action ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                        ActionCatalog.defFor(action.actionType)?.icon?.let { vector ->
                            Icon(
                                vector,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 10.dp).size(20.dp)
                            )
                        }
                        Text(
                            action.label.ifBlank {
                                ActionCatalog.titleFor(action.actionType)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 10.dp)
                        )
                        IconButton(onClick = {
                            actions = actions.filterIndexed { i, _ -> i != index }
                        }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Remove action",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // The action catalog: tapping a parameterized action opens its
            // config dialog, everything else appends immediately.
            ActionCatalogList(
                onPick = { def ->
                    when (def.type) {
                        KeyActionType.LAUNCH -> appDialog = true
                        KeyActionType.APP_SHORTCUT -> shortcutPicker.launch(
                            Intent(
                                this@KeyboardShortcutsActivity,
                                blue.steen.categoryshortcutlauncher.fire.PickShortcutActivity::class.java
                            )
                        )
                        KeyActionType.CONTEXT -> contextDialog = true
                        KeyActionType.TASKER -> taskerDialog = true
                        KeyActionType.OPEN_URL -> argumentDialogFor = def.type
                        KeyActionType.SHOW_ARC -> arcDialog = true
                        else -> actions = actions + BindingActionEntity(
                            bindingId = 0,
                            position = actions.size,
                            actionType = def.type,
                            label = def.title
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }

        if (detecting) {
            DetectKeysDialog(
                onDetected = { keyCode, metaMask ->
                    combo = keyCode to metaMask
                    detecting = false
                },
                onCancel = { detecting = false }
            )
        }

        if (iconDialog) {
            IconPickDialog(
                current = iconSpec,
                onPick = { picked ->
                    discardTransientIcon(iconSpec)
                    iconSpec = picked
                    iconDialog = false
                },
                onCancel = { iconDialog = false }
            )
        }

        if (addingToArc) {
            var chosenArc by remember { mutableStateOf<ArcEntity?>(null) }
            val arcForSlots = chosenArc
            if (arcForSlots == null) {
                AlertDialog(
                    onDismissRequest = { addingToArc = false },
                    title = { Text("Add to which arc?") },
                    text = {
                        if (arcs.isEmpty()) {
                            Text("Create an arc first (Launch arcs in settings).")
                        } else {
                            LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                                items(arcs, key = { it.id }) { a ->
                                    Text(
                                        a.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { chosenArc = a }
                                            .padding(vertical = 12.dp)
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { addingToArc = false }) { Text("Cancel") }
                    }
                )
            } else {
                // Same compass popup as the arc editor, occupants shown in
                // place — picking a taken slot replaces what's there.
                val slotDisplays = remember(editorArcSlots, arcRefs, arcForSlots.id) {
                    val map = HashMap<Int, ArcSlotDisplay>()
                    editorArcSlots[arcForSlots.id].orEmpty().forEach { view ->
                        map[view.slot] = ArcSlotDisplay(
                            label = view.label,
                            actions = view.actions,
                            icon = view.icon
                        )
                    }
                    arcRefs.filter { it.first == arcForSlots.id }.forEach { (_, s) ->
                        map[s] = ArcSlotDisplay("This shortcut")
                    }
                    map
                }
                ArcSlotPickerDialog(
                    title = "Which slot in ${arcForSlots.name}?",
                    slots = slotDisplays,
                    onSlot = { slot ->
                        val ref = arcForSlots.id to slot
                        if (!arcRefs.contains(ref)) arcRefs = arcRefs + ref
                        addingToArc = false
                    },
                    onDismiss = { addingToArc = false },
                    radiusDp = arcForSlots.radiusDp,
                    startDistanceDp = arcForSlots.startDistanceDp
                )
            }
        }

        if (choosingGesture) {
            GesturePickDialog(
                gestures = gestures,
                onPick = { id ->
                    gestureId = id
                    choosingGesture = false
                },
                onNew = {
                    choosingGesture = false
                    creatingGesture = true
                },
                onCancel = { choosingGesture = false }
            )
        }

        if (creatingGesture) {
            GestureEditorDialog(
                repo = repo,
                title = "New gesture",
                initialName = "Gesture ${gestures.size + 1}",
                initialStroke = null,
                onSave = { name, stroke, _ ->
                    creatingGesture = false
                    scope.launch { gestureId = repo.addGesture(name, stroke) }
                },
                onCancel = { creatingGesture = false }
            )
        }

        if (appDialog) {
            AppPickDialog(
                apps = apps,
                onPick = { app ->
                    actions = actions + BindingActionEntity(
                        bindingId = 0,
                        position = actions.size,
                        actionType = KeyActionType.LAUNCH,
                        targetPackage = app.pkg,
                        targetClass = app.cls,
                        label = app.label
                    )
                    appDialog = false
                },
                onCancel = { appDialog = false }
            )
        }

        if (contextDialog) {
            AlertDialog(
                onDismissRequest = { contextDialog = false },
                title = { Text("Activate which context?") },
                text = {
                    if (contexts.isEmpty()) {
                        Text("Create a context first (+ Context on the previous screen).")
                    } else {
                        LazyColumn(modifier = Modifier.height(300.dp)) {
                            items(contexts, key = { it.id }) { ctx ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            actions = actions + BindingActionEntity(
                                                bindingId = 0,
                                                position = actions.size,
                                                actionType = KeyActionType.CONTEXT,
                                                targetContextId = ctx.id,
                                                label = ctx.name
                                            )
                                            contextDialog = false
                                        }
                                        .padding(vertical = 12.dp)
                                ) {
                                    ContextLabel(
                                        ctx.icon,
                                        ctx.name,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { contextDialog = false }) { Text("Cancel") }
                }
            )
        }

        if (arcDialog) {
            AlertDialog(
                onDismissRequest = { arcDialog = false },
                title = { Text("Show which arc?") },
                text = {
                    if (arcs.isEmpty()) {
                        Text("Create an arc first (Launch arcs in settings).")
                    } else {
                        LazyColumn(modifier = Modifier.height(300.dp)) {
                            items(arcs, key = { it.id }) { a ->
                                Text(
                                    a.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            actions = actions + BindingActionEntity(
                                                bindingId = 0,
                                                position = actions.size,
                                                actionType = KeyActionType.SHOW_ARC,
                                                argument = a.id.toString(),
                                                label = "Arc: ${a.name}"
                                            )
                                            arcDialog = false
                                        }
                                        .padding(vertical = 12.dp)
                                )
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { arcDialog = false }) { Text("Cancel") }
                }
            )
        }

        if (taskerDialog) {
            TaskerTaskDialog(
                initial = "",
                onPick = { task ->
                    actions = actions + BindingActionEntity(
                        bindingId = 0,
                        position = actions.size,
                        actionType = KeyActionType.TASKER,
                        argument = task,
                        label = "Tasker: $task"
                    )
                    taskerDialog = false
                },
                onCancel = { taskerDialog = false }
            )
        }

        argumentDialogFor?.let { _ ->
            var text by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { argumentDialogFor = null },
                title = { Text("URL") },
                text = {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        placeholder = { Text("https://example.com") }
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = text.isNotBlank(),
                        onClick = {
                            actions = actions + BindingActionEntity(
                                bindingId = 0,
                                position = actions.size,
                                actionType = KeyActionType.OPEN_URL,
                                argument = text.trim(),
                                label = text.trim()
                            )
                            argumentDialogFor = null
                        }
                    ) { Text("OK") }
                },
                dismissButton = {
                    TextButton(onClick = { argumentDialogFor = null }) { Text("Cancel") }
                }
            )
        }
    }

    /**
     * Pick a shortcut's icon: an emoji from the shared set or an imported
     * image. One tap picks and closes; the caller owns transient-file
     * cleanup for replaced imports.
     */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun IconPickDialog(
        current: String?,
        onPick: (String?) -> Unit,
        onCancel: () -> Unit
    ) {
        val scope = rememberCoroutineScope()
        val imagePicker = rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri != null) scope.launch {
                val imported = withContext(Dispatchers.IO) {
                    ContextIcons.import(this@KeyboardShortcutsActivity, uri)
                }
                if (imported != null) onPick(imported)
            }
        }
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text("Shortcut icon") },
            text = {
                Column {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        contextIconChoices.forEach { choice ->
                            Text(
                                choice,
                                style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier
                                    .background(
                                        if (current == choice) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { onPick(choice) }
                                    .padding(6.dp)
                            )
                        }
                    }
                    Row(modifier = Modifier.padding(top = 8.dp)) {
                        TextButton(onClick = {
                            imagePicker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        }) { Text("Choose image…") }
                        if (current != null) {
                            TextButton(onClick = { onPick(null) }) { Text("Remove icon") }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
        )
    }

    /** Create/edit a context: name plus an optional emoji icon for the activation flash. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ContextDialog(
        title: String,
        initialName: String,
        initialIcon: String?,
        confirmLabel: String,
        onSave: (String, String?) -> Unit,
        onCancel: () -> Unit
    ) {
        var name by remember { mutableStateOf(initialName) }
        var icon by remember { mutableStateOf(initialIcon) }
        val scope = rememberCoroutineScope()

        // An image imported during this dialog only becomes owned once saved;
        // discard it when it's replaced or the dialog is abandoned. The
        // previously saved icon (initialIcon) is never touched here — the
        // repository cleans it up if the save replaces it.
        fun discardTransient(candidate: String?) {
            if (ContextIcons.isFile(candidate) && candidate != initialIcon) {
                ContextIcons.delete(this@KeyboardShortcutsActivity, candidate)
            }
        }

        val imagePicker = rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri != null) scope.launch {
                val imported = withContext(Dispatchers.IO) {
                    ContextIcons.import(this@KeyboardShortcutsActivity, uri)
                }
                if (imported != null) {
                    discardTransient(icon)
                    icon = imported
                }
            }
        }

        AlertDialog(
            onDismissRequest = { discardTransient(icon); onCancel() },
            title = { Text(title) },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        placeholder = { Text("Name") }
                    )
                    Text(
                        "Icon — flashed on screen when the context activates",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        contextIconChoices.forEach { choice ->
                            Text(
                                choice,
                                style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier
                                    .background(
                                        if (icon == choice) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surface,
                                        RoundedCornerShape(8.dp)
                                    )
                                    // Tapping the selected icon again clears it.
                                    .clickable {
                                        discardTransient(icon)
                                        icon = if (icon == choice) null else choice
                                    }
                                    .padding(6.dp)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        if (ContextIcons.isFile(icon)) {
                            val bmp by produceState<ImageBitmap?>(null, icon) {
                                value = withContext(Dispatchers.IO) {
                                    ContextIcons.bitmapFor(this@KeyboardShortcutsActivity, icon!!)
                                        ?.asImageBitmap()
                                }
                            }
                            bmp?.let {
                                Image(
                                    bitmap = it,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        TextButton(onClick = {
                            imagePicker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        }) {
                            Text(
                                if (ContextIcons.isFile(icon)) "Change image…"
                                else "Choose image…"
                            )
                        }
                        if (ContextIcons.isFile(icon)) {
                            TextButton(onClick = {
                                discardTransient(icon)
                                icon = null
                            }) { Text("Remove") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = { onSave(name.trim(), icon) }
                ) { Text(confirmLabel) }
            },
            dismissButton = {
                TextButton(onClick = { discardTransient(icon); onCancel() }) { Text("Cancel") }
            }
        )
    }

    @Composable
    private fun DetectKeysDialog(onDetected: (Int, Int) -> Unit, onCancel: () -> Unit) {
        val captureFocus = remember { FocusRequester() }
        // While this modal is open the accessibility service stops filtering
        // keys entirely: the combo being captured may be bound in the active
        // context (or globally) and would otherwise fire that action instead
        // of being detected — and unfiltered keys reach this dialog directly.
        val repo = remember { KeyShortcutRepository.get(this@KeyboardShortcutsActivity) }
        DisposableEffect(Unit) {
            repo.acquireKeyFilterBypass()
            onDispose { repo.releaseKeyFilterBypass() }
        }
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text("Detect keys") },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(12.dp)
                        )
                        // Handlers must precede the focus target in the chain,
                        // or the focused node never routes key events to them.
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                val native = event.nativeKeyEvent
                                if (!android.view.KeyEvent.isModifierKey(native.keyCode)) {
                                    onDetected(
                                        native.keyCode,
                                        KeyShortcutRepository.normalizeMeta(native.metaState)
                                    )
                                    return@onPreviewKeyEvent true
                                }
                            }
                            false
                        }
                        .focusRequester(captureFocus)
                        .focusable()
                        .clickable { captureFocus.requestFocus() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Press the key combo now",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // The dialog exists solely to capture — focus immediately.
                LaunchedEffect(Unit) { captureFocus.requestFocus() }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
        )
    }

}
