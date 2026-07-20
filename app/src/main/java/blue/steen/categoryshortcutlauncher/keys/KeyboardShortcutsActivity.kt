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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.RadioButton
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
import blue.steen.categoryshortcutlauncher.data.ItemKind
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
        val activeId by repo.activeContextId.collectAsState()
        val enabled = rememberServiceEnabled()

        var selectedContext by remember { mutableStateOf<Long?>(null) }
        var addContextDialog by remember { mutableStateOf(false) }
        var showContextInfo by remember { mutableStateOf(false) }
        var confirmDeleteContext by remember { mutableStateOf<KeyContextEntity?>(null) }

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Text("Keyboard shortcuts", style = MaterialTheme.typography.titleLarge)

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
                            Text(if (activeId == context.id) "${context.name} (active)" else context.name)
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
                    "Bindings" + (selectedContext?.let { id ->
                        contexts.firstOrNull { it.id == id }?.let { " in ${it.name}" } ?: ""
                    } ?: " (global)"),
                    style = MaterialTheme.typography.titleMedium
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selectedContext != null) {
                        TextButton(onClick = { repo.activateContext(selectedContext) }) { Text("Set active") }
                    } else if (activeId != null) {
                        TextButton(onClick = { repo.activateContext(null) }) { Text("Deactivate") }
                    }
                    Button(onClick = { onAdd(selectedContext) }) { Text("Add binding") }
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
                        Text(
                            KeyShortcutRepository.comboLabel(binding.keyCode, binding.metaMask),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(0.4f)
                        )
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
            var name by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { addContextDialog = false },
                title = { Text("New context") },
                text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
                confirmButton = {
                    TextButton(onClick = {
                        addContextDialog = false
                        if (name.isNotBlank()) scope.launch { repo.addContext(name.trim()) }
                    }) { Text("Create") }
                },
                dismissButton = { TextButton(onClick = { addContextDialog = false }) { Text("Cancel") } }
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
            AlertDialog(
                onDismissRequest = { confirmDeleteContext = null },
                title = { Text("Delete context \"${context.name}\"?") },
                text = {
                    Text(
                        buildString {
                            append("It contains $ownBindings binding(s). ")
                            append("Choose what happens to them.")
                            if (activators > 0) {
                                append(
                                    "\n\n$activators binding(s) elsewhere that activate this " +
                                        "context will be removed either way."
                                )
                            }
                        }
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

    @Composable
    private fun BindingEditorScreen(
        repo: KeyShortcutRepository,
        target: EditorTarget,
        onDone: () -> Unit
    ) {
        val scope = rememberCoroutineScope()
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val existing = target.existing

        var combo by remember {
            mutableStateOf(existing?.let { it.keyCode to it.metaMask })
        }
        var launchAction by remember {
            mutableStateOf(existing?.actionType != KeyActionType.CONTEXT)
        }
        var selectedApp by remember {
            mutableStateOf(
                existing?.takeIf { it.actionType == KeyActionType.LAUNCH }?.let {
                    AppRow(it.label, it.targetPackage ?: "", it.targetClass ?: "")
                }
            )
        }
        var selectedContextId by remember { mutableStateOf(existing?.targetContextId) }
        var detecting by remember { mutableStateOf(false) }
        var appQuery by remember { mutableStateOf("") }
        // Which context the binding LIVES in (null = global) — editable, so
        // bindings can be moved in and out of contexts.
        var editorContextId by remember { mutableStateOf(target.contextId) }

        val apps by produceState(emptyList<AppRow>()) {
            value = withContext(Dispatchers.IO) {
                LauncherDatabase.get(this@KeyboardShortcutsActivity).launcherDao().getItems()
                    .filter { it.kind == ItemKind.APP }
                    .sortedBy { it.label.lowercase() }
                    .map { AppRow(it.label, it.packageName, it.className) }
            }
        }

        val canSave = combo != null &&
            (if (launchAction) selectedApp != null else selectedContextId != null)

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDone) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(
                    if (existing == null) "Add binding" else "Edit binding",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    enabled = canSave,
                    onClick = {
                        val key = combo ?: return@Button
                        val app = selectedApp
                        val ctx = selectedContextId
                        scope.launch {
                            repo.addBinding(
                                KeyBindingEntity(
                                    id = existing?.id ?: 0,
                                    contextId = editorContextId,
                                    keyCode = key.first,
                                    metaMask = key.second,
                                    actionType = if (launchAction) KeyActionType.LAUNCH else KeyActionType.CONTEXT,
                                    targetPackage = if (launchAction) app?.pkg else null,
                                    targetClass = if (launchAction) app?.cls else null,
                                    targetContextId = if (launchAction) null else ctx,
                                    label = if (launchAction) app?.label.orEmpty()
                                    else contexts.firstOrNull { it.id == ctx }?.name.orEmpty()
                                )
                            )
                        }
                        onDone()
                    }
                ) { Text("Save") }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    combo?.let { "Combo: " + KeyShortcutRepository.comboLabel(it.first, it.second) }
                        ?: "No key combo set",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (combo == null) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { detecting = true }) { Text("Detect keys") }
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
                        label = { Text(context.name) }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = launchAction, onClick = { launchAction = true })
                Text("Launch app", modifier = Modifier.clickable { launchAction = true })
                Spacer(modifier = Modifier.size(16.dp))
                RadioButton(selected = !launchAction, onClick = { launchAction = false })
                Text("Activate context", modifier = Modifier.clickable { launchAction = false })
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            if (launchAction) {
                OutlinedTextField(
                    value = appQuery,
                    onValueChange = { appQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    placeholder = { Text("Search apps") }
                )
                val filtered = apps.filter { it.label.contains(appQuery.trim(), ignoreCase = true) }
                LazyColumn(modifier = Modifier.fillMaxSize().padding(top = 8.dp)) {
                    items(filtered, key = { it.pkg + "/" + it.cls }) { app ->
                        AppPickRow(
                            app = app,
                            selected = selectedApp?.let { it.pkg == app.pkg && it.cls == app.cls } == true,
                            onClick = { selectedApp = app }
                        )
                    }
                }
            } else {
                if (contexts.isEmpty()) {
                    Text(
                        "Create a context first (+ Context on the previous screen).",
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(contexts, key = { it.id }) { ctx ->
                        val selected = selectedContextId == ctx.id
                        Text(
                            ctx.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedContextId = ctx.id }
                                .then(
                                    if (selected) Modifier.background(
                                        MaterialTheme.colorScheme.primaryContainer,
                                        RoundedCornerShape(8.dp)
                                    ) else Modifier
                                )
                                .padding(vertical = 12.dp, horizontal = 8.dp)
                        )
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
    }

    @Composable
    private fun DetectKeysDialog(onDetected: (Int, Int) -> Unit, onCancel: () -> Unit) {
        val captureFocus = remember { FocusRequester() }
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
