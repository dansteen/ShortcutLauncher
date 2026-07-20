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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = KeyShortcutRepository.get(this)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var addingIn by remember { mutableStateOf<AddTarget?>(null) }
                    val target = addingIn
                    if (target == null) {
                        ListScreen(repo, onAdd = { addingIn = it })
                    } else {
                        AddBindingScreen(
                            repo = repo,
                            target = target,
                            onDone = { addingIn = null }
                        )
                    }
                }
            }
        }
    }

    /** Which context the new binding belongs to (null = global). */
    private data class AddTarget(val contextId: Long?)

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
    private fun ListScreen(repo: KeyShortcutRepository, onAdd: (AddTarget) -> Unit) {
        val scope = rememberCoroutineScope()
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val bindings by repo.observeBindings().collectAsState(emptyList())
        val activeId by repo.activeContextId.collectAsState()
        val enabled = rememberServiceEnabled()

        var selectedContext by remember { mutableStateOf<Long?>(null) }
        var addContextDialog by remember { mutableStateOf(false) }
        var showContextInfo by remember { mutableStateOf(false) }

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
                                modifier = Modifier.clickable {
                                    scope.launch {
                                        repo.deleteContext(context.id)
                                        if (selectedContext == context.id) selectedContext = null
                                    }
                                }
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
                    Button(onClick = { onAdd(AddTarget(selectedContext)) }) { Text("Add binding") }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(bindings.filter { it.contextId == selectedContext }, key = { it.id }) { binding ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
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
    }

    @Composable
    private fun AddBindingScreen(repo: KeyShortcutRepository, target: AddTarget, onDone: () -> Unit) {
        val scope = rememberCoroutineScope()
        val contexts by repo.observeContexts().collectAsState(emptyList())
        var capturedKey by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        var launchAction by remember { mutableStateOf(true) }
        var appQuery by remember { mutableStateOf("") }
        val captureFocus = remember { FocusRequester() }

        val apps by produceState(emptyList<AppRow>()) {
            value = withContext(Dispatchers.IO) {
                LauncherDatabase.get(this@KeyboardShortcutsActivity).launcherDao().getItems()
                    .filter { it.kind == ItemKind.APP }
                    .sortedBy { it.label.lowercase() }
                    .map { AppRow(it.label, it.packageName, it.className) }
            }
        }

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDone) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Add binding", style = MaterialTheme.typography.titleLarge)
            }

            // Key capture: the box holds focus for the whole screen and grabs
            // the next non-modifier key press as the combo.
            val captured = capturedKey
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .height(64.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(12.dp)
                    )
                    // Key handlers must precede the focus target in the chain:
                    // events dispatch to the focused node and only traverse
                    // modifiers OUTSIDE it — a handler after focusable() is
                    // unreachable and the capture silently never fires.
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            val native = event.nativeKeyEvent
                            if (!android.view.KeyEvent.isModifierKey(native.keyCode)) {
                                capturedKey = native.keyCode to
                                    KeyShortcutRepository.normalizeMeta(native.metaState)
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
                    captured?.let { "Combo: " + KeyShortcutRepository.comboLabel(it.first, it.second) }
                        ?: "Press the key combo now",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (captured == null) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary
                )
            }
            // Grab focus so the very first keypress is captured with no tap.
            DisposableEffect(Unit) {
                captureFocus.requestFocus()
                onDispose { }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = launchAction, onClick = { launchAction = true })
                Text("Launch app", modifier = Modifier.clickable { launchAction = true })
                Spacer16()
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
                        AppPickRow(app, enabled = captured != null) {
                            val key = capturedKey ?: return@AppPickRow
                            scope.launch {
                                repo.addBinding(
                                    KeyBindingEntity(
                                        contextId = target.contextId,
                                        keyCode = key.first,
                                        metaMask = key.second,
                                        actionType = KeyActionType.LAUNCH,
                                        targetPackage = app.pkg,
                                        targetClass = app.cls,
                                        targetContextId = null,
                                        label = app.label
                                    )
                                )
                            }
                            onDone()
                        }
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
                        Text(
                            ctx.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (captured != null) Modifier.clickable {
                                        val key = capturedKey ?: return@clickable
                                        scope.launch {
                                            repo.addBinding(
                                                KeyBindingEntity(
                                                    contextId = target.contextId,
                                                    keyCode = key.first,
                                                    metaMask = key.second,
                                                    actionType = KeyActionType.CONTEXT,
                                                    targetPackage = null,
                                                    targetClass = null,
                                                    targetContextId = ctx.id,
                                                    label = ctx.name
                                                )
                                            )
                                        }
                                        onDone()
                                    } else Modifier
                                )
                                .padding(vertical = 12.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun AppPickRow(app: AppRow, enabled: Boolean, onClick: () -> Unit) {
        val icon by produceState<ImageBitmap?>(null, app.pkg, app.cls) {
            value = withContext(Dispatchers.IO) {
                LauncherRepository.get(this@KeyboardShortcutsActivity).inventory.appIcon(app.pkg, app.cls)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 8.dp),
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
                overflow = TextOverflow.Ellipsis,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.outline
            )
        }
    }

    @Composable
    private fun Spacer16() = Box(modifier = Modifier.size(16.dp))
}
