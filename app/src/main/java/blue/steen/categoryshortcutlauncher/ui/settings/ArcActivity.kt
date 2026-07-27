package blue.steen.categoryshortcutlauncher.ui.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.ArcOverlayController
import blue.steen.categoryshortcutlauncher.keys.KeyActionType
import blue.steen.categoryshortcutlauncher.keys.KeyShortcutRepository
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Launch-arc configuration: the edge activation strips on top, then the arc
 * library. Tapping an arc opens its slot editor. Slots are the eight compass
 * directions; the layout is deliberately compass-shaped so the editor
 * mirrors the runtime radial menu.
 */
class ArcActivity : ComponentActivity() {

    private data class AppRow(val label: String, val pkg: String, val cls: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var editingArc by remember { mutableStateOf<Long?>(null) }
                    val arc = editingArc
                    if (arc == null) {
                        ArcListScreen(onEdit = { editingArc = it.id })
                    } else {
                        ArcSlotEditor(arcId = arc, onDone = { editingArc = null })
                    }
                }
            }
        }
    }

    @Composable
    private fun ArcListScreen(onEdit: (ArcEntity) -> Unit) {
        val repo = remember { KeyShortcutRepository.get(this) }
        val scope = rememberCoroutineScope()
        val arcs by repo.observeArcs().collectAsState(emptyList())
        val items by repo.observeArcItems().collectAsState(emptyList())
        var config by remember { mutableStateOf(repo.arcArea.value) }
        var newArcDialog by remember { mutableStateOf(false) }

        fun update(new: KeyShortcutRepository.ArcAreaConfig) {
            config = new
            repo.setArcArea(new)
        }

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)
        ) {
            Text("Launch arcs", style = MaterialTheme.typography.titleLarge)
            Text(
                "Drag from an edge handle and slide toward an item to launch " +
                    "it. Paths stay put, so you can flick them from memory.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Right edge")
                Switch(
                    checked = config.rightEdge,
                    onCheckedChange = { update(config.copy(rightEdge = it)) }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Left edge")
                Switch(
                    checked = config.leftEdge,
                    onCheckedChange = { update(config.copy(leftEdge = it)) }
                )
            }

            // Which arc the edge strips open.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                Text("Opens arc:", modifier = Modifier.padding(end = 8.dp))
                var menu by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { menu = true }) {
                        Text(arcs.firstOrNull { it.id == config.rootArcId }?.name ?: "None")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("None") },
                            onClick = { menu = false; update(config.copy(rootArcId = null)) }
                        )
                        arcs.forEach { a ->
                            DropdownMenuItem(
                                text = { Text(a.name) },
                                onClick = { menu = false; update(config.copy(rootArcId = a.id)) }
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Position — ${config.positionPercent}%",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = config.positionPercent.toFloat(),
                        onValueChange = { update(config.copy(positionPercent = it.toInt())) },
                        valueRange = 0f..100f
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Length — ${config.lengthDp} dp",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = config.lengthDp.toFloat(),
                        onValueChange = { update(config.copy(lengthDp = it.toInt())) },
                        valueRange = 60f..480f
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Thickness — ${config.thicknessDp} dp",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = config.thicknessDp.toFloat(),
                        onValueChange = { update(config.copy(thicknessDp = it.toInt())) },
                        valueRange = 6f..48f
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Arcs", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { newArcDialog = true }) { Text("New arc") }
            }

            if (arcs.isEmpty()) {
                Text(
                    "No arcs yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 16.dp)
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f).padding(top = 8.dp)) {
                    items(arcs, key = { it.id }) { a ->
                        val count = items.count { it.arcId == a.id }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onEdit(a) }
                                .padding(vertical = 10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(a.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    if (count == 1) "1 item" else "$count items",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            IconButton(onClick = { scope.launch { repo.deleteArc(a.id) } }) {
                                Icon(Icons.Filled.Close, contentDescription = "Delete arc")
                            }
                        }
                    }
                }
            }
        }

        if (newArcDialog) {
            var name by remember { mutableStateOf("Arc ${arcs.size + 1}") }
            AlertDialog(
                onDismissRequest = { newArcDialog = false },
                title = { Text("New arc") },
                text = {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("Name") }
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = name.isNotBlank(),
                        onClick = {
                            newArcDialog = false
                            scope.launch { repo.addArc(name.trim()) }
                        }
                    ) { Text("Create") }
                },
                dismissButton = {
                    TextButton(onClick = { newArcDialog = false }) { Text("Cancel") }
                }
            )
        }
    }

    @Composable
    private fun ArcSlotEditor(arcId: Long, onDone: () -> Unit) {
        val repo = remember { KeyShortcutRepository.get(this) }
        val scope = rememberCoroutineScope()
        val arcs by repo.observeArcs().collectAsState(emptyList())
        val allItems by repo.observeArcItems().collectAsState(emptyList())
        val arc = arcs.firstOrNull { it.id == arcId }
        val itemsBySlot = remember(allItems, arcId) {
            allItems.filter { it.arcId == arcId }.associateBy { it.slot }
        }
        var editSlot by remember { mutableStateOf<Int?>(null) }

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDone) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(
                    arc?.name ?: "Arc",
                    style = MaterialTheme.typography.titleLarge
                )
            }
            Text(
                "Tap a compass slot to set what it launches. Slots keep their " +
                    "direction so paths are memorable.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            // Compass grid: N top, going clockwise; center is empty. Width
            // is capped so the square cells keep the whole compass on screen.
            val grid = listOf(
                listOf(7, 0, 1),
                listOf(6, -1, 2),
                listOf(5, 4, 3)
            )
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                grid.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { slot ->
                            if (slot == -1) {
                                Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                            } else {
                                SlotCell(
                                    slot = slot,
                                    item = itemsBySlot[slot],
                                    arcName = { id -> arcs.firstOrNull { it.id == id }?.name },
                                    modifier = Modifier.weight(1f),
                                    onClick = { editSlot = slot }
                                )
                            }
                        }
                    }
                }
            }
        }

        editSlot?.let { slot ->
            SlotActionDialog(
                repo = repo,
                arcId = arcId,
                slot = slot,
                existing = itemsBySlot[slot],
                arcs = arcs.filter { it.id != arcId },
                onDone = { editSlot = null }
            )
        }
    }

    @Composable
    private fun SlotCell(
        slot: Int,
        item: ArcItemEntity?,
        arcName: (Long) -> String?,
        modifier: Modifier,
        onClick: () -> Unit
    ) {
        Column(
            modifier = modifier
                .aspectRatio(1f)
                .clickable(onClick = onClick)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(12.dp)
                )
                .background(
                    if (item != null) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface,
                    RoundedCornerShape(12.dp)
                )
                .padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                ArcOverlayController.SLOT_NAMES[slot],
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
            if (item != null) {
                Text(
                    item.label,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis
                )
                item.childArcId?.let { id ->
                    Text(
                        "→ ${arcName(id) ?: "arc"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = "Add",
                    tint = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
    }

    /**
     * Configures one slot: pick an app to launch and/or a child arc. (v1
     * covers the common cases — launch an app, open a sub-arc, or both;
     * the full action catalog can follow.)
     */
    @Composable
    private fun SlotActionDialog(
        repo: KeyShortcutRepository,
        arcId: Long,
        slot: Int,
        existing: ArcItemEntity?,
        arcs: List<ArcEntity>,
        onDone: () -> Unit
    ) {
        val scope = rememberCoroutineScope()
        var appPick by remember { mutableStateOf(false) }
        var app by remember {
            mutableStateOf(
                existing?.takeIf { it.actionType == KeyActionType.LAUNCH }?.let {
                    AppRow(it.label, it.targetPackage ?: "", it.targetClass ?: "")
                }
            )
        }
        var childArcId by remember { mutableStateOf(existing?.childArcId) }
        var label by remember { mutableStateOf(existing?.label ?: "") }

        val effectiveLabel = when {
            label.isNotBlank() -> label
            app != null -> app!!.label
            childArcId != null -> arcs.firstOrNull { it.id == childArcId }?.name ?: "Arc"
            else -> ""
        }
        val canSave = app != null || childArcId != null

        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("Slot ${ArcOverlayController.SLOT_NAMES[slot]}") },
            text = {
                Column {
                    Text("Launch app", style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { appPick = true }) {
                        Text(app?.label ?: "Choose app…")
                    }
                    if (app != null) {
                        TextButton(onClick = { app = null }) { Text("Clear app") }
                    }

                    Spacer(modifier = Modifier.padding(top = 4.dp))
                    Text("Sub-arc", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "If set, sliding here opens the sub-arc (and runs the " +
                            "app immediately, if one is set). Otherwise the app " +
                            "runs on finger lift.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { menu = true }) {
                            Text(arcs.firstOrNull { it.id == childArcId }?.name ?: "None")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("None") },
                                onClick = { menu = false; childArcId = null }
                            )
                            arcs.forEach { a ->
                                DropdownMenuItem(
                                    text = { Text(a.name) },
                                    onClick = { menu = false; childArcId = a.id }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        singleLine = true,
                        label = { Text("Label (optional)") },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    )
                }
            },
            confirmButton = {
                Row {
                    if (existing != null) {
                        TextButton(onClick = {
                            onDone()
                            scope.launch { repo.removeArcItem(arcId, slot) }
                        }) { Text("Remove") }
                    }
                    TextButton(
                        enabled = canSave,
                        onClick = {
                            val selectedApp = app
                            onDone()
                            scope.launch {
                                repo.putArcItem(
                                    ArcItemEntity(
                                        id = existing?.id ?: 0,
                                        arcId = arcId,
                                        slot = slot,
                                        actionType = if (selectedApp != null) {
                                            KeyActionType.LAUNCH
                                        } else {
                                            null
                                        },
                                        targetPackage = selectedApp?.pkg,
                                        targetClass = selectedApp?.cls,
                                        targetContextId = null,
                                        label = effectiveLabel,
                                        childArcId = childArcId
                                    )
                                )
                            }
                        }
                    ) { Text("Save") }
                }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } }
        )

        if (appPick) {
            AppPickDialog(
                onPick = { picked ->
                    app = picked
                    if (label.isBlank()) label = picked.label
                    appPick = false
                },
                onCancel = { appPick = false }
            )
        }
    }

    @Composable
    private fun AppPickDialog(onPick: (AppRow) -> Unit, onCancel: () -> Unit) {
        val apps by androidx.compose.runtime.produceState(emptyList<AppRow>()) {
            value = withContext(Dispatchers.IO) {
                LauncherDatabase.get(this@ArcActivity).launcherDao().getItems()
                    .filter { it.kind == ItemKind.APP }
                    .sortedBy { it.label.lowercase() }
                    .map { AppRow(it.label, it.packageName, it.className) }
            }
        }
        var query by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text("Launch which app?") },
            text = {
                Column {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        label = { Text("Search") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    val filtered = apps.filter { it.label.contains(query.trim(), ignoreCase = true) }
                    LazyColumn(modifier = Modifier.padding(top = 8.dp).size(width = 320.dp, height = 360.dp)) {
                        items(filtered, key = { it.pkg + "/" + it.cls }) { row ->
                            Text(
                                row.label,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(row) }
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
}
