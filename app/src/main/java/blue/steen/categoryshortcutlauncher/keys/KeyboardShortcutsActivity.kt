package blue.steen.categoryshortcutlauncher.keys

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import blue.steen.categoryshortcutlauncher.ui.home.LauncherTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manage keyboard-shortcut contexts and bindings. */
class KeyboardShortcutsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = KeyShortcutRepository.get(this)
        setContent {
            LauncherTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Screen(repo)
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
    private fun Screen(repo: KeyShortcutRepository) {
        val scope = rememberCoroutineScope()
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val bindings by repo.observeBindings().collectAsState(emptyList())
        val activeId by repo.activeContextId.collectAsState()

        // null = the Global pseudo-context
        var selectedContext by remember { mutableStateOf<Long?>(null) }
        var addContextDialog by remember { mutableStateOf(false) }
        var addBindingDialog by remember { mutableStateOf(false) }

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Text("Keyboard shortcuts", style = MaterialTheme.typography.titleLarge)

            if (!serviceEnabled()) {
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Bindings" + (selectedContext?.let { id ->
                        contexts.firstOrNull { it.id == id }?.let { " in ${it.name}" } ?: ""
                    } ?: " (global)"),
                    style = MaterialTheme.typography.titleMedium
                )
                Row {
                    if (selectedContext != null) {
                        TextButton(onClick = {
                            repo.activateContext(selectedContext)
                        }) { Text("Set active") }
                    } else if (activeId != null) {
                        TextButton(onClick = { repo.activateContext(null) }) { Text("Deactivate context") }
                    }
                    Button(onClick = { addBindingDialog = true }) { Text("Add binding") }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(
                    bindings.filter { it.contextId == selectedContext },
                    key = { it.id }
                ) { binding ->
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

        if (addContextDialog) {
            var name by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { addContextDialog = false },
                title = { Text("New context") },
                text = {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true)
                },
                confirmButton = {
                    TextButton(onClick = {
                        addContextDialog = false
                        if (name.isNotBlank()) scope.launch { repo.addContext(name.trim()) }
                    }) { Text("Create") }
                },
                dismissButton = {
                    TextButton(onClick = { addContextDialog = false }) { Text("Cancel") }
                }
            )
        }

        if (addBindingDialog) {
            AddBindingDialog(
                repo = repo,
                contexts = contexts,
                contextId = selectedContext,
                onDismiss = { addBindingDialog = false }
            )
        }
    }

    @Composable
    private fun AddBindingDialog(
        repo: KeyShortcutRepository,
        contexts: List<KeyContextEntity>,
        contextId: Long?,
        onDismiss: () -> Unit
    ) {
        val scope = rememberCoroutineScope()
        var capturedKey by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        var launchAction by remember { mutableStateOf(true) }
        val focusRequester = remember { FocusRequester() }

        val apps by produceState(emptyList<Triple<String, String, String>>()) {
            value = withContext(Dispatchers.IO) {
                LauncherDatabase.get(this@KeyboardShortcutsActivity).launcherDao().getItems()
                    .filter { it.kind == ItemKind.APP }
                    .sortedBy { it.label.lowercase() }
                    .map { Triple(it.label, it.packageName, it.className) }
            }
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Add binding") },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            text = {
                Column {
                    val captured = capturedKey
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .focusRequester(focusRequester)
                            .focusable()
                            .clickable { focusRequester.requestFocus() }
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
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            captured?.let { KeyShortcutRepository.comboLabel(it.first, it.second) }
                                ?: "Tap here, then press the key combo",
                            color = if (captured == null) MaterialTheme.colorScheme.outline
                            else MaterialTheme.colorScheme.primary
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = launchAction, onClick = { launchAction = true })
                        Text("Launch app", modifier = Modifier.clickable { launchAction = true })
                        RadioButton(selected = !launchAction, onClick = { launchAction = false })
                        Text("Activate context", modifier = Modifier.clickable { launchAction = false })
                    }

                    LazyColumn(modifier = Modifier.height(280.dp)) {
                        if (launchAction) {
                            items(apps, key = { it.second + "/" + it.third }) { (label, pkg, cls) ->
                                Text(
                                    label,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = capturedKey != null) {
                                            val key = capturedKey ?: return@clickable
                                            scope.launch {
                                                repo.addBinding(
                                                    KeyBindingEntity(
                                                        contextId = contextId,
                                                        keyCode = key.first,
                                                        metaMask = key.second,
                                                        actionType = KeyActionType.LAUNCH,
                                                        targetPackage = pkg,
                                                        targetClass = cls,
                                                        targetContextId = null,
                                                        label = label
                                                    )
                                                )
                                            }
                                            onDismiss()
                                        }
                                        .padding(vertical = 10.dp)
                                )
                            }
                        } else {
                            items(contexts, key = { it.id }) { target ->
                                Text(
                                    target.name,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = capturedKey != null) {
                                            val key = capturedKey ?: return@clickable
                                            scope.launch {
                                                repo.addBinding(
                                                    KeyBindingEntity(
                                                        contextId = contextId,
                                                        keyCode = key.first,
                                                        metaMask = key.second,
                                                        actionType = KeyActionType.CONTEXT,
                                                        targetPackage = null,
                                                        targetClass = null,
                                                        targetContextId = target.id,
                                                        label = target.name
                                                    )
                                                )
                                            }
                                            onDismiss()
                                        }
                                        .padding(vertical = 10.dp)
                                )
                            }
                        }
                    }
                }
            }
        )
    }
}
