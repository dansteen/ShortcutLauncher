package blue.steen.categoryshortcutlauncher.keys

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AppShortcut
import androidx.compose.material.icons.filled.Apps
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A launchable app, as offered by [AppPickDialog]. */
data class AppRow(val label: String, val pkg: String, val cls: String)

data class ActionDef(
    val type: String,
    val title: String,
    val icon: ImageVector,
    val needsConfig: Boolean
)

data class ActionSection(val title: String, val actions: List<ActionDef>)

/**
 * The one catalog of actions a trigger can run — shared by keyboard/gesture
 * shortcuts and launch-arc slots so both offer exactly the same repertoire.
 */
object ActionCatalog {

    val sections = listOf(
        ActionSection(
            "Apps", listOf(
                ActionDef(KeyActionType.LAUNCH, "Launch app", Icons.Filled.Apps, true),
                ActionDef(KeyActionType.APP_SHORTCUT, "Launch app shortcut", Icons.Filled.AppShortcut, true),
                ActionDef(KeyActionType.CONSOLE, "Open console", Icons.Filled.Terminal, false),
                ActionDef(KeyActionType.SHOW_ARC, "Show launch arc", Icons.Filled.BubbleChart, true)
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

    val all: List<ActionDef> = sections.flatMap { it.actions }

    fun defFor(type: String?): ActionDef? = all.firstOrNull { it.type == type }

    fun titleFor(type: String?): String = defFor(type)?.title ?: ""
}

/** One catalog row: icon, title, and (when selected) what it's configured with. */
@Composable
fun ActionRow(
    def: ActionDef,
    selected: Boolean,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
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
            if (selected && subtitle != null) {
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

/** The whole catalog as a scrolling sectioned list. */
@Composable
fun ActionCatalogList(
    selectedType: String?,
    subtitleFor: (String) -> String?,
    onPick: (ActionDef) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier = modifier) {
        ActionCatalog.sections.forEach { section ->
            item(key = "section:" + section.title) {
                Text(
                    section.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                )
            }
            items(section.actions, key = { it.type }) { def ->
                ActionRow(
                    def = def,
                    selected = selectedType == def.type,
                    subtitle = subtitleFor(def.type),
                    onClick = { onPick(def) }
                )
            }
        }
    }
}

/** Every launchable app the launcher knows about, label-sorted. */
@Composable
fun rememberInstalledApps(): List<AppRow> {
    val context = LocalContext.current
    val apps by produceState(emptyList<AppRow>()) {
        value = withContext(Dispatchers.IO) {
            LauncherDatabase.get(context).launcherDao().getItems()
                .filter { it.kind == ItemKind.APP }
                .sortedBy { it.label.lowercase() }
                .map { AppRow(it.label, it.packageName, it.className) }
        }
    }
    return apps
}

@Composable
fun AppPickRow(app: AppRow, selected: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, app.pkg, app.cls) {
        value = withContext(Dispatchers.IO) {
            LauncherRepository.get(context).inventory.appIcon(app.pkg, app.cls)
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

@Composable
fun AppPickDialog(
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

/** Lists Tasker's tasks via its content provider; falls back to freeform. */
private fun queryTaskerTasks(context: android.content.Context): List<String> = try {
    context.contentResolver.query(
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
fun TaskerTaskDialog(
    initial: String,
    onPick: (String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val tasks by produceState<List<String>?>(null) {
        value = withContext(Dispatchers.IO) { queryTaskerTasks(context).sorted() }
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
fun ContextLabel(
    icon: String?,
    text: String,
    style: TextStyle = LocalTextStyle.current,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        if (ContextIcons.isFile(icon)) {
            val bmp by produceState<ImageBitmap?>(null, icon) {
                value = withContext(Dispatchers.IO) {
                    ContextIcons.bitmapFor(context, icon!!)?.asImageBitmap()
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

/** Picks the context an "Activate context" action switches to. */
@Composable
fun ContextPickDialog(
    contexts: List<KeyContextEntity>,
    onPick: (KeyContextEntity) -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Activate which context?") },
        text = {
            if (contexts.isEmpty()) {
                Text("Create a context first (Shortcuts > + Context).")
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                    items(contexts, key = { it.id }) { ctx ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(ctx) }
                                .padding(vertical = 12.dp)
                        ) {
                            ContextLabel(
                                icon = ctx.icon,
                                text = ctx.name,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

/** Picks which launch arc a "Show launch arc" action opens. */
@Composable
fun ArcPickDialog(
    arcs: List<ArcEntity>,
    onPick: (ArcEntity) -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Show which arc?") },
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
                                .clickable { onPick(a) }
                                .padding(vertical = 12.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

/** Single free-text argument (currently the URL action). */
@Composable
fun TextArgumentDialog(
    title: String,
    initial: String,
    placeholder: String,
    onOk: (String) -> Unit,
    onCancel: () -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text(placeholder) }
            )
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onOk(text.trim()) }
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
