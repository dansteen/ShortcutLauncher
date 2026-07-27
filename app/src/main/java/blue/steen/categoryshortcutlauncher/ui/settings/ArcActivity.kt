package blue.steen.categoryshortcutlauncher.ui.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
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
        var renaming by remember { mutableStateOf(false) }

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
                IconButton(onClick = { renaming = true }) {
                    Icon(Icons.Filled.Edit, contentDescription = "Rename arc")
                }
            }
            Text(
                "Tap a slot to set what it launches. The arc opens toward the " +
                    "screen; slots keep their direction so paths are memorable. " +
                    "Opening from the opposite edge mirrors them automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            HalfArcEditor(
                itemsBySlot = itemsBySlot,
                arcName = { id -> arcs.firstOrNull { it.id == id }?.name },
                onSlot = { editSlot = it },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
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

        if (renaming) {
            var name by remember(arc) { mutableStateOf(arc?.name ?: "") }
            AlertDialog(
                onDismissRequest = { renaming = false },
                title = { Text("Rename arc") },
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
                            lifecycleScope.launch { repo.renameArc(arcId, name.trim()) }
                            renaming = false
                        }
                    ) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } }
            )
        }
    }

    /**
     * The definable (west) half of the arc, laid out as an actual arc: the
     * five reachable slots — N, NW, W, SW, S — sit at their true compass
     * angles around a pivot on the right, mirroring the runtime menu. The
     * east half is intentionally omitted (unreachable when dragging in from
     * the right edge; the left edge mirrors these).
     */
    @Composable
    private fun HalfArcEditor(
        itemsBySlot: Map<Int, ArcItemEntity>,
        arcName: (Long) -> String?,
        onSlot: (Int) -> Unit,
        modifier: Modifier = Modifier
    ) {
        val slots = intArrayOf(0, 7, 6, 5, 4) // N, NW, W, SW, S
        val widthDp = 380.dp
        val heightDp = 384.dp
        val cell = 96.dp
        val pivotX = 300.dp
        val pivotY = heightDp / 2
        val radius = 140.dp
        val arcColor = MaterialTheme.colorScheme.outlineVariant
        val density = LocalDensity.current

        Box(modifier = modifier.width(widthDp).height(heightDp)) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val r = with(density) { radius.toPx() }
                val cx = with(density) { pivotX.toPx() }
                val cy = with(density) { pivotY.toPx() }
                // West semicircle: S (down, 90°) sweeping 180° through W to N.
                drawArc(
                    color = arcColor,
                    startAngle = 90f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2, r * 2),
                    style = Stroke(width = with(density) { 2.dp.toPx() })
                )
                drawCircle(arcColor, radius = with(density) { 5.dp.toPx() }, center = Offset(cx, cy))
            }
            slots.forEach { slot ->
                val dx = ArcOverlayController.SLOT_DX[slot]
                val dy = ArcOverlayController.SLOT_DY[slot]
                Box(
                    modifier = Modifier
                        .offset(
                            x = pivotX + radius * dx - cell / 2,
                            y = pivotY + radius * dy - cell / 2
                        )
                        .size(cell)
                ) {
                    ArcSlotCell(
                        slot = slot,
                        item = itemsBySlot[slot],
                        arcName = arcName,
                        onClick = { onSlot(slot) }
                    )
                }
            }
        }
    }

    @Composable
    private fun ArcSlotCell(
        slot: Int,
        item: ArcItemEntity?,
        arcName: (Long) -> String?,
        onClick: () -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant,
                    CircleShape
                )
                .background(
                    if (item != null) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface,
                    CircleShape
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
                    style = MaterialTheme.typography.labelMedium,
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
                            // Persist on the activity scope: onDone() disposes
                            // this dialog, which would cancel a dialog-scoped
                            // launch mid-write (the "set it twice" bug).
                            lifecycleScope.launch { repo.removeArcItem(arcId, slot) }
                            onDone()
                        }) { Text("Remove") }
                    }
                    TextButton(
                        enabled = canSave,
                        onClick = {
                            val selectedApp = app
                            lifecycleScope.launch {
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
                            onDone()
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
