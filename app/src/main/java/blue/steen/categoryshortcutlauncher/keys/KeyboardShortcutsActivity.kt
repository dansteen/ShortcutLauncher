package blue.steen.categoryshortcutlauncher.keys

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manage keyboard-shortcut contexts and bindings. */
class KeyboardShortcutsActivity : ComponentActivity() {

    private data class AppRow(val label: String, val pkg: String, val cls: String)

    /** Editor target: which context the binding lives in, and (when editing) the binding. */
    private data class EditorTarget(val contextId: Long?, val existing: KeyBindingEntity?)

    private data class ActionDef(
        val type: String,
        val title: String,
        val icon: ImageVector,
        val needsConfig: Boolean
    )

    private data class ActionSection(val title: String, val actions: List<ActionDef>)

    private val actionSections = listOf(
        ActionSection(
            "Apps", listOf(
                ActionDef(KeyActionType.LAUNCH, "Launch app", Icons.Filled.Apps, true),
                ActionDef(KeyActionType.APP_SHORTCUT, "Launch app shortcut", Icons.Filled.AppShortcut, true),
                ActionDef(KeyActionType.CONSOLE, "Open console", Icons.Filled.Terminal, false)
            )
        ),
        ActionSection(
            "Contexts", listOf(
                ActionDef(KeyActionType.CONTEXT, "Activate context", Icons.Filled.Category, true)
            )
        ),
        ActionSection(
            "Automation & web", listOf(
                ActionDef(KeyActionType.TASKER, "Execute Tasker task", Icons.Filled.Bolt, true),
                ActionDef(KeyActionType.OPEN_URL, "Open URL", Icons.Filled.Link, true)
            )
        ),
        ActionSection(
            "Navigation", listOf(
                ActionDef(KeyActionType.HOME, "Go home", Icons.Filled.Home, false),
                ActionDef(KeyActionType.BACK, "Go back", Icons.AutoMirrored.Filled.ArrowBack, false),
                ActionDef(KeyActionType.RECENTS, "Open recents", Icons.Filled.ViewCarousel, false),
                ActionDef(KeyActionType.LAST_APP, "Go to last app", Icons.Filled.SwapHoriz, false)
            )
        ),
        ActionSection(
            "Volume", listOf(
                ActionDef(KeyActionType.VOLUME_UP, "Volume up", Icons.AutoMirrored.Filled.VolumeUp, false),
                ActionDef(KeyActionType.VOLUME_DOWN, "Volume down", Icons.AutoMirrored.Filled.VolumeDown, false),
                ActionDef(KeyActionType.TOGGLE_MUTE, "Toggle mute", Icons.AutoMirrored.Filled.VolumeOff, false),
                ActionDef(KeyActionType.TOGGLE_MIC, "Toggle mic mute", Icons.Filled.MicOff, false)
            )
        ),
        ActionSection(
            "Assistant", listOf(
                ActionDef(KeyActionType.ASSISTANT, "Device assistant", Icons.Filled.Assistant, false),
                ActionDef(KeyActionType.VOICE_ASSISTANT, "Voice assistant", Icons.Filled.KeyboardVoice, false)
            )
        ),
        ActionSection(
            "Text & keyboard", listOf(
                ActionDef(KeyActionType.KEY_ENTER, "Keyboard enter/send", Icons.Filled.KeyboardReturn, false),
                ActionDef(KeyActionType.COPY, "Copy", Icons.Filled.ContentCopy, false),
                ActionDef(KeyActionType.CUT, "Cut", Icons.Filled.ContentCut, false),
                ActionDef(KeyActionType.PASTE, "Paste", Icons.Filled.ContentPaste, false),
                ActionDef(KeyActionType.SELECT_ALL, "Select all text", Icons.Filled.SelectAll, false)
            )
        )
    )

    private val allActionDefs get() = actionSections.flatMap { it.actions }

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
                    val target = editor
                    if (target == null) {
                        ListScreen(
                            repo = repo,
                            onAdd = { contextId -> editor = EditorTarget(contextId, null) },
                            onEdit = { binding -> editor = EditorTarget(binding.contextId, binding) }
                        )
                    } else {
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
        onAdd: (Long?) -> Unit,
        onEdit: (KeyBindingEntity) -> Unit
    ) {
        val scope = rememberCoroutineScope()
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val bindings by repo.observeBindings().collectAsState(emptyList())
        val gestures by repo.observeGestures().collectAsState(emptyList())
        val activeId by repo.activeContextId.collectAsState()
        val enabled = rememberServiceEnabled()
        val gestureStrokes = remember(gestures) { gestures.associate { it.id to it.stroke } }

        var selectedContext by remember { mutableStateOf<Long?>(null) }
        var gestureLibrary by remember { mutableStateOf(false) }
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
                    onClick = { selectedContext = null },
                    label = { Text(if (activeId == null) "Global (active)" else "Global") }
                )
                contexts.forEach { context ->
                    FilterChip(
                        selected = selectedContext == context.id,
                        onClick = { selectedContext = context.id },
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
                    style = MaterialTheme.typography.titleMedium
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
                    TextButton(onClick = { gestureLibrary = true }) { Text("Gestures") }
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(0.4f)
                        ) {
                            gestureStrokes[binding.gestureId]?.let {
                                GestureThumbnail(it, size = 26.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                binding.keyCode?.let {
                                    KeyShortcutRepository.comboLabel(it, binding.metaMask ?: 0)
                                } ?: if (binding.gestureId != null) "Gesture" else "No trigger",
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                        Text(
                            (if (binding.actionType == KeyActionType.CONTEXT) "Activate " else "") + binding.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.weight(0.5f)
                        )
                        IconButton(onClick = { scope.launch { repo.deleteBinding(binding.id) } }) {
                            Icon(Icons.Filled.Close, contentDescription = "Delete binding")
                        }
                    }
                }
            }
        }

        if (gestureLibrary) {
            GestureLibraryDialog(
                repo = repo,
                gestures = gestures,
                bindings = bindings,
                onClose = { gestureLibrary = false }
            )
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
            val activators = bindings.count { it.targetContextId == context.id }
            fun delete(migrate: Boolean) {
                confirmDeleteContext = null
                scope.launch {
                    repo.deleteContext(context.id, migrateBindingsToGlobal = migrate)
                    if (selectedContext == context.id) selectedContext = null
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
        var actionType by remember { mutableStateOf(existing?.actionType ?: "") }
        var selectedApp by remember {
            mutableStateOf(
                existing?.takeIf { it.actionType == KeyActionType.LAUNCH }?.let {
                    AppRow(it.label, it.targetPackage ?: "", it.targetClass ?: "")
                }
            )
        }
        var selectedContextId by remember { mutableStateOf(existing?.targetContextId) }
        // App shortcut selection: (package, shortcutId, display label)
        var selectedShortcut by remember {
            mutableStateOf(
                existing?.takeIf { it.actionType == KeyActionType.APP_SHORTCUT }?.let {
                    Triple(it.targetPackage ?: "", it.argument ?: "", it.label)
                }
            )
        }
        var taskerTask by remember {
            mutableStateOf(existing?.takeIf { it.actionType == KeyActionType.TASKER }?.argument ?: "")
        }
        var urlText by remember {
            mutableStateOf(existing?.takeIf { it.actionType == KeyActionType.OPEN_URL }?.argument ?: "")
        }
        var editorContextId by remember { mutableStateOf(target.contextId) }
        var detecting by remember { mutableStateOf(false) }

        var appDialog by remember { mutableStateOf(false) }
        var contextDialog by remember { mutableStateOf(false) }
        var taskerDialog by remember { mutableStateOf(false) }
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
                    selectedShortcut = Triple(pkg, shortcutId, display)
                    actionType = KeyActionType.APP_SHORTCUT
                } else if (intentUri != null) {
                    // Configurable shortcut: stored as an intent URI (empty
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
                    selectedShortcut = Triple("", intentUri, display)
                    actionType = KeyActionType.APP_SHORTCUT
                }
            }
        }

        val apps by produceState(emptyList<AppRow>()) {
            value = withContext(Dispatchers.IO) {
                LauncherDatabase.get(this@KeyboardShortcutsActivity).launcherDao().getItems()
                    .filter { it.kind == ItemKind.APP }
                    .sortedBy { it.label.lowercase() }
                    .map { AppRow(it.label, it.packageName, it.className) }
            }
        }

        fun configuredSubtitle(type: String): String? = when (type) {
            KeyActionType.LAUNCH -> selectedApp?.label
            KeyActionType.APP_SHORTCUT -> selectedShortcut?.third
            KeyActionType.CONTEXT -> contexts.firstOrNull { it.id == selectedContextId }?.name
            KeyActionType.TASKER -> taskerTask.takeIf { it.isNotBlank() }
            KeyActionType.OPEN_URL -> urlText.takeIf { it.isNotBlank() }
            else -> null
        }

        val canSave = (combo != null || gestureId != null) && actionType.isNotEmpty() &&
            (allActionDefs.first { it.type == actionType }.needsConfig.not() ||
                configuredSubtitle(actionType) != null)

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDone) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(
                    if (existing == null) "Add shortcut" else "Edit shortcut",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    enabled = canSave,
                    onClick = {
                        val key = combo
                        val app = selectedApp
                        val shortcut = selectedShortcut
                        val ctx = selectedContextId
                        val title = allActionDefs.first { it.type == actionType }.title
                        scope.launch {
                            repo.addBinding(
                                KeyBindingEntity(
                                    id = existing?.id ?: 0,
                                    contextId = editorContextId,
                                    keyCode = key?.first,
                                    metaMask = key?.second,
                                    gestureId = gestureId,
                                    actionType = actionType,
                                    targetPackage = when (actionType) {
                                        KeyActionType.LAUNCH -> app?.pkg
                                        KeyActionType.APP_SHORTCUT -> shortcut?.first?.ifEmpty { null }
                                        else -> null
                                    },
                                    targetClass = if (actionType == KeyActionType.LAUNCH) app?.cls else null,
                                    targetContextId = if (actionType == KeyActionType.CONTEXT) ctx else null,
                                    argument = when (actionType) {
                                        KeyActionType.APP_SHORTCUT -> shortcut?.second
                                        KeyActionType.TASKER -> taskerTask.trim()
                                        KeyActionType.OPEN_URL -> urlText.trim()
                                        else -> null
                                    },
                                    label = when (actionType) {
                                        KeyActionType.LAUNCH -> app?.label.orEmpty()
                                        KeyActionType.CONTEXT ->
                                            contexts.firstOrNull { it.id == ctx }?.name.orEmpty()
                                        KeyActionType.APP_SHORTCUT -> shortcut?.third.orEmpty()
                                        KeyActionType.TASKER -> "Tasker: ${taskerTask.trim()}"
                                        KeyActionType.OPEN_URL -> urlText.trim()
                                        else -> title
                                    }
                                )
                            )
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
                OutlinedButton(onClick = { detecting = true }) { Text("Detect keys") }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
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
                OutlinedButton(onClick = { choosingGesture = true }) { Text("Choose gesture") }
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

            // The action catalog IS the body: sections of icon rows; tapping a
            // parameterized action opens its config dialog.
            LazyColumn(modifier = Modifier.weight(1f)) {
                actionSections.forEach { section ->
                    item(key = "section:" + section.title) {
                        Text(
                            section.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                        )
                    }
                    items(section.actions, key = { it.type }) { def ->
                        val selected = actionType == def.type
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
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
                                        else -> actionType = def.type
                                    }
                                }
                                .then(
                                    if (selected) Modifier.background(
                                        MaterialTheme.colorScheme.primaryContainer,
                                        RoundedCornerShape(8.dp)
                                    ) else Modifier
                                )
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                def.icon,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
                                Text(def.title, style = MaterialTheme.typography.bodyLarge)
                                val subtitle = if (selected) configuredSubtitle(def.type) else null
                                if (subtitle != null) {
                                    Text(
                                        subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (selected) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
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
                title = "New gesture",
                initialName = "",
                initialStroke = null,
                onSave = { name, stroke ->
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
                    selectedApp = app
                    actionType = KeyActionType.LAUNCH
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
                                            selectedContextId = ctx.id
                                            actionType = KeyActionType.CONTEXT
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

        if (taskerDialog) {
            TaskerTaskDialog(
                initial = taskerTask,
                onPick = { task ->
                    taskerTask = task
                    actionType = KeyActionType.TASKER
                    taskerDialog = false
                },
                onCancel = { taskerDialog = false }
            )
        }

        argumentDialogFor?.let { _ ->
            var text by remember { mutableStateOf(urlText) }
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
                            urlText = text
                            actionType = KeyActionType.OPEN_URL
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

    /** Lists Tasker's tasks via its content provider; falls back to freeform. */
    private fun queryTaskerTasks(): List<String> = try {
        contentResolver.query(
            android.net.Uri.parse("content://net.dinglisch.android.tasker/tasks"),
            null, null, null, null
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndex("name")
            if (nameColumn == -1) return@use emptyList()
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(nameColumn))
                }
            }
        } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    @Composable
    private fun TaskerTaskDialog(
        initial: String,
        onPick: (String) -> Unit,
        onCancel: () -> Unit
    ) {
        val tasks by produceState<List<String>?>(null) {
            value = withContext(Dispatchers.IO) { queryTaskerTasks().sorted() }
        }
        var query by remember { mutableStateOf("") }
        var freeform by remember { mutableStateOf(initial) }

        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text("Execute which Tasker task?") },
            text = {
                val loaded = tasks
                when {
                    loaded == null -> Text("Loading Tasker tasks…")
                    loaded.isEmpty() -> Column {
                        Text(
                            "Couldn't list Tasker tasks — is Tasker installed with " +
                                "\"Allow External Access\" enabled (Preferences > Misc)? " +
                                "You can still type the task name:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        OutlinedTextField(
                            value = freeform,
                            onValueChange = { freeform = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            placeholder = { Text("Task name") }
                        )
                    }
                    else -> Column {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            placeholder = { Text("Search tasks") }
                        )
                        val filtered = loaded.filter { it.contains(query.trim(), ignoreCase = true) }
                        LazyColumn(modifier = Modifier.height(360.dp).padding(top = 8.dp)) {
                            items(filtered, key = { it }) { task ->
                                Text(
                                    task,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onPick(task) }
                                        .padding(vertical = 12.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (tasks?.isEmpty() == true) {
                    TextButton(
                        enabled = freeform.isNotBlank(),
                        onClick = { onPick(freeform.trim()) }
                    ) { Text("OK") }
                }
            },
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
        )
    }

    /** A context's icon (emoji or custom image) followed by its name. */
    @Composable
    private fun ContextLabel(
        icon: String?,
        text: String,
        style: TextStyle = LocalTextStyle.current
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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
                        modifier = Modifier.size(20.dp).clip(RoundedCornerShape(4.dp))
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(text, style = style)
            } else {
                Text(listOfNotNull(icon, text).joinToString(" "), style = style)
            }
        }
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
    private fun AppPickDialog(
        apps: List<AppRow>,
        onPick: (AppRow) -> Unit,
        onCancel: () -> Unit
    ) {
        var query by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text("Launch which app?") },
            text = {
                Column {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        placeholder = { Text("Search apps") }
                    )
                    val filtered = apps.filter { it.label.contains(query.trim(), ignoreCase = true) }
                    LazyColumn(modifier = Modifier.height(400.dp).padding(top = 8.dp)) {
                        items(filtered, key = { it.pkg + "/" + it.cls }) { app ->
                            AppPickRow(app = app, selected = false, onClick = { onPick(app) })
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
        )
    }

    /** Create or edit a library gesture: a name plus a drawn glyph. */
    @Composable
    private fun GestureEditorDialog(
        title: String,
        initialName: String,
        initialStroke: String?,
        onSave: (String, String) -> Unit,
        onCancel: () -> Unit
    ) {
        var name by remember { mutableStateOf(initialName) }
        val points = remember { mutableStateListOf<Offset>() }
        var drawn by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text(title) },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        placeholder = { Text("Name (e.g. \"C loop\")") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Draw the glyph in one stroke. Distinct shapes (letters, " +
                            "loops, angles) match most reliably.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    val strokeColor = MaterialTheme.colorScheme.primary
                    Box {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(300.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(16.dp)
                                )
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            points.clear()
                                            drawn = false
                                            points.add(start)
                                        },
                                        onDrag = { change, _ -> points.add(change.position) },
                                        onDragEnd = { drawn = true }
                                    )
                                }
                        ) {
                            if (points.size > 1) {
                                val path = Path().apply {
                                    moveTo(points[0].x, points[0].y)
                                    for (i in 1 until points.size) {
                                        lineTo(points[i].x, points[i].y)
                                    }
                                }
                                drawPath(
                                    path,
                                    color = strokeColor,
                                    style = Stroke(
                                        width = 10f,
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }
                        }
                        // Editing without redrawing keeps the stored glyph.
                        if (points.isEmpty() && initialStroke != null) {
                            Box(modifier = Modifier.padding(16.dp)) {
                                GestureThumbnail(initialStroke, size = 72.dp)
                            }
                        }
                    }
                    if (points.isNotEmpty()) {
                        TextButton(onClick = { points.clear(); drawn = false }) { Text("Clear") }
                    }
                }
            },
            confirmButton = {
                val hasStroke = (drawn && points.size >= 8) || initialStroke != null
                TextButton(
                    enabled = hasStroke && name.isNotBlank(),
                    onClick = {
                        val stroke = if (drawn && points.size >= 8) {
                            GestureGlyphs.serialize(
                                GestureGlyphs.normalize(
                                    points.map { GestureGlyphs.Point(it.x, it.y) }
                                )
                            )
                        } else {
                            initialStroke
                        }
                        if (stroke.isNullOrEmpty()) onCancel() else onSave(name.trim(), stroke)
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
        )
    }

    /** Pick a library gesture for a shortcut (or jump to creating one). */
    @Composable
    private fun GesturePickDialog(
        gestures: List<GestureEntity>,
        onPick: (Long) -> Unit,
        onNew: () -> Unit,
        onCancel: () -> Unit
    ) {
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text("Which gesture?") },
            text = {
                Column {
                    if (gestures.isEmpty()) {
                        Text("No gestures yet — create the first one.")
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                            items(gestures, key = { it.id }) { g ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onPick(g.id) }
                                        .padding(vertical = 10.dp)
                                ) {
                                    GestureThumbnail(g.stroke, size = 36.dp)
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Text(g.name, style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onNew) { Text("New gesture…") } },
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
        )
    }

    /** Manage the gesture library: create, rename/redraw, delete. */
    @Composable
    private fun GestureLibraryDialog(
        repo: KeyShortcutRepository,
        gestures: List<GestureEntity>,
        bindings: List<KeyBindingEntity>,
        onClose: () -> Unit
    ) {
        val scope = rememberCoroutineScope()
        var editing by remember { mutableStateOf<GestureEntity?>(null) }
        var creating by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = onClose,
            title = { Text("Gestures") },
            text = {
                Column {
                    Text(
                        "Reusable glyphs. Apply one to any shortcut — the same " +
                            "glyph can do different things per context.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    if (gestures.isEmpty()) {
                        Text("No gestures yet.")
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                            items(gestures, key = { it.id }) { g ->
                                val uses = bindings.count { it.gestureId == g.id }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { editing = g }
                                        .padding(vertical = 8.dp)
                                ) {
                                    GestureThumbnail(g.stroke, size = 36.dp)
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(g.name, style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            if (uses == 1) "Used by 1 shortcut"
                                            else "Used by $uses shortcuts",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                    IconButton(onClick = {
                                        scope.launch { repo.deleteGesture(g.id) }
                                    }) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "Delete gesture"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { creating = true }) { Text("New gesture…") } },
            dismissButton = { TextButton(onClick = onClose) { Text("Done") } }
        )

        if (creating) {
            GestureEditorDialog(
                title = "New gesture",
                initialName = "",
                initialStroke = null,
                onSave = { name, stroke ->
                    creating = false
                    scope.launch { repo.addGesture(name, stroke) }
                },
                onCancel = { creating = false }
            )
        }

        editing?.let { g ->
            GestureEditorDialog(
                title = "Edit gesture",
                initialName = g.name,
                initialStroke = g.stroke,
                onSave = { name, stroke ->
                    editing = null
                    scope.launch { repo.updateGesture(g.id, name, stroke) }
                },
                onCancel = { editing = null }
            )
        }
    }

    /** Tiny polyline preview of a stored (normalized) gesture. */
    @Composable
    private fun GestureThumbnail(gesture: String, size: Dp) {
        val points = remember(gesture) { GestureGlyphs.deserialize(gesture) }
        if (points.size < 2) return
        val color = MaterialTheme.colorScheme.primary
        Canvas(modifier = Modifier.size(size)) {
            val minX = points.minOf { it.x }
            val maxX = points.maxOf { it.x }
            val minY = points.minOf { it.y }
            val maxY = points.maxOf { it.y }
            val span = maxOf(maxX - minX, maxY - minY, 1f)
            val scale = (this.size.minDimension * 0.9f) / span
            val offsetX = (this.size.width - (maxX - minX) * scale) / 2f
            val offsetY = (this.size.height - (maxY - minY) * scale) / 2f
            val path = Path()
            points.forEachIndexed { i, p ->
                val x = (p.x - minX) * scale + offsetX
                val y = (p.y - minY) * scale + offsetY
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path,
                color = color,
                style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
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

    @Composable
    private fun AppPickRow(app: AppRow, selected: Boolean, onClick: () -> Unit) {
        val icon by produceState<ImageBitmap?>(null, app.pkg, app.cls) {
            value = withContext(Dispatchers.IO) {
                LauncherRepository.get(this@KeyboardShortcutsActivity).inventory.appIcon(app.pkg, app.cls)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .then(
                    if (selected) Modifier.background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(8.dp)
                    ) else Modifier
                )
                .padding(vertical = 8.dp, horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val bmp = icon
            if (bmp != null) {
                Image(bitmap = bmp, contentDescription = null, modifier = Modifier.size(40.dp))
            } else {
                Box(modifier = Modifier.size(40.dp))
            }
            Text(
                app.label,
                modifier = Modifier.padding(start = 16.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
