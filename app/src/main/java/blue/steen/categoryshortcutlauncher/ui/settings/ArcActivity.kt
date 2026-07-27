package blue.steen.categoryshortcutlauncher.ui.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.ArrowDropDown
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
import androidx.compose.material3.OutlinedButton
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
import blue.steen.categoryshortcutlauncher.fire.FireShortcutActivity
import blue.steen.categoryshortcutlauncher.keys.ActionCatalog
import blue.steen.categoryshortcutlauncher.keys.ActionCatalogList
import blue.steen.categoryshortcutlauncher.keys.AppPickDialog
import blue.steen.categoryshortcutlauncher.keys.AppRow
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.ArcOverlayController
import blue.steen.categoryshortcutlauncher.keys.ArcPickDialog
import blue.steen.categoryshortcutlauncher.keys.ContextPickDialog
import blue.steen.categoryshortcutlauncher.keys.KeyActionType
import blue.steen.categoryshortcutlauncher.keys.KeyShortcutRepository
import blue.steen.categoryshortcutlauncher.keys.TaskerTaskDialog
import blue.steen.categoryshortcutlauncher.keys.TextArgumentDialog
import blue.steen.categoryshortcutlauncher.keys.rememberInstalledApps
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
                        // System back leaves the slot editor for the arc list,
                        // rather than closing the whole screen.
                        BackHandler { editingArc = null }
                        ArcSlotEditor(arcId = arc, onDone = { editingArc = null })
                    }
                }
            }
        }
    }

    /** An obviously-tappable dropdown anchor (outlined, with a caret). */
    @Composable
    private fun PickerButton(text: String, onClick: () -> Unit) {
        OutlinedButton(onClick = onClick) {
            Text(text)
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = null,
                modifier = Modifier.padding(start = 4.dp)
            )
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

            // Which arc the edge strips open. With none set there are no
            // strips at all, so say so loudly — a silent "None" reads as a
            // vanished feature.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                Text("Opens arc:", modifier = Modifier.padding(end = 8.dp))
                var menu by remember { mutableStateOf(false) }
                Box {
                    PickerButton(
                        text = arcs.firstOrNull { it.id == config.rootArcId }?.name ?: "None",
                        onClick = { menu = true }
                    )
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
            if (config.rootArcId == null) {
                Text(
                    if (arcs.isEmpty()) {
                        "No arc set — create one below, then pick it here to " +
                            "get the edge handles."
                    } else {
                        "No arc set — the edge handles are hidden until you " +
                            "pick one above."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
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
                            lifecycleScope.launch {
                                val id = repo.addArc(name.trim())
                                // First arc becomes what the edge handles open,
                                // so a new arc is never dead on arrival.
                                if (repo.arcArea.value.rootArcId == null) {
                                    val updated = repo.arcArea.value.copy(rootArcId = id)
                                    repo.setArcArea(updated)
                                    config = updated
                                }
                            }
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
     * Configures one slot: any action from the shared catalog and/or a child
     * arc. With a child arc the action fires on entry (no lift) and the arc
     * recenters; without one it fires on finger lift.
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
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val apps = rememberInstalledApps()

        var actionType by remember { mutableStateOf(existing?.actionType) }
        var app by remember {
            mutableStateOf(
                existing?.takeIf { it.actionType == KeyActionType.LAUNCH }?.let {
                    AppRow(it.label, it.targetPackage ?: "", it.targetClass ?: "")
                }
            )
        }
        // App shortcut: (package, shortcut id or intent URI, display label).
        var shortcut by remember {
            mutableStateOf(
                existing?.takeIf { it.actionType == KeyActionType.APP_SHORTCUT }?.let {
                    Triple(it.targetPackage ?: "", it.argument ?: "", it.label)
                }
            )
        }
        var contextId by remember { mutableStateOf(existing?.targetContextId) }
        var taskerTask by remember {
            mutableStateOf(existing?.takeIf { it.actionType == KeyActionType.TASKER }?.argument ?: "")
        }
        var urlText by remember {
            mutableStateOf(existing?.takeIf { it.actionType == KeyActionType.OPEN_URL }?.argument ?: "")
        }
        var showArcId by remember {
            mutableStateOf(
                existing?.takeIf { it.actionType == KeyActionType.SHOW_ARC }?.argument?.toLongOrNull()
            )
        }
        var childArcId by remember { mutableStateOf(existing?.childArcId) }
        var label by remember { mutableStateOf(existing?.label ?: "") }

        var appDialog by remember { mutableStateOf(false) }
        var contextDialog by remember { mutableStateOf(false) }
        var taskerDialog by remember { mutableStateOf(false) }
        var urlDialog by remember { mutableStateOf(false) }
        var showArcDialog by remember { mutableStateOf(false) }

        // Reuses the same picker exposed to other apps; its result carries
        // either package + shortcut id, or a configured shortcut's intent URI.
        val shortcutPicker = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                @Suppress("DEPRECATION")
                val fireIntent = data.getParcelableExtra<Intent>(Intent.EXTRA_SHORTCUT_INTENT)
                val pkg = fireIntent?.getStringExtra(FireShortcutActivity.EXTRA_PACKAGE)
                val shortcutId = fireIntent?.getStringExtra(FireShortcutActivity.EXTRA_SHORTCUT_ID)
                val intentUri = fireIntent?.getStringExtra(
                    FireShortcutActivity.EXTRA_SHORTCUT_INTENT_URI
                )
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
                    shortcut = Triple(
                        pkg, shortcutId,
                        listOfNotNull(appLabelOf(pkg), name ?: shortcutId).joinToString(": ")
                    )
                    actionType = KeyActionType.APP_SHORTCUT
                    label = shortcut?.third.orEmpty()
                } else if (intentUri != null) {
                    val targetPkg = try {
                        val parsed = Intent.parseUri(intentUri, 0)
                        parsed.`package` ?: parsed.component?.packageName
                    } catch (e: Exception) {
                        null
                    }
                    shortcut = Triple(
                        "", intentUri,
                        listOfNotNull(appLabelOf(targetPkg), name ?: "Shortcut").joinToString(": ")
                    )
                    actionType = KeyActionType.APP_SHORTCUT
                    label = shortcut?.third.orEmpty()
                }
            }
        }

        fun configuredSubtitle(type: String): String? = when (type) {
            KeyActionType.LAUNCH -> app?.label
            KeyActionType.APP_SHORTCUT -> shortcut?.third
            KeyActionType.CONTEXT -> contexts.firstOrNull { it.id == contextId }?.name
            KeyActionType.TASKER -> taskerTask.takeIf { it.isNotBlank() }
            KeyActionType.OPEN_URL -> urlText.takeIf { it.isNotBlank() }
            KeyActionType.SHOW_ARC -> arcs.firstOrNull { it.id == showArcId }?.name
            else -> null
        }

        val actionConfigured = actionType?.let { type ->
            ActionCatalog.defFor(type)?.needsConfig?.not() == true || configuredSubtitle(type) != null
        } ?: false

        val derivedLabel = when (actionType) {
            KeyActionType.LAUNCH -> app?.label
            KeyActionType.APP_SHORTCUT -> shortcut?.third
            KeyActionType.CONTEXT -> contexts.firstOrNull { it.id == contextId }?.name
            KeyActionType.TASKER -> taskerTask.takeIf { it.isNotBlank() }
            KeyActionType.OPEN_URL -> urlText.takeIf { it.isNotBlank() }
            KeyActionType.SHOW_ARC -> arcs.firstOrNull { it.id == showArcId }?.name
            null -> null
            else -> ActionCatalog.titleFor(actionType)
        }
        val effectiveLabel = when {
            label.isNotBlank() -> label
            derivedLabel != null -> derivedLabel
            childArcId != null -> arcs.firstOrNull { it.id == childArcId }?.name ?: "Arc"
            else -> ""
        }
        // A slot needs somewhere to go: an action, a sub-arc, or both.
        val canSave = actionConfigured || childArcId != null

        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("Slot ${ArcOverlayController.SLOT_NAMES[slot]}") },
            text = {
                Column(modifier = Modifier.width(420.dp)) {
                    Text("Sub-arc", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "If set, sliding here opens the sub-arc (and runs the " +
                            "action immediately, if one is set). Otherwise the " +
                            "action runs on finger lift.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    var menu by remember { mutableStateOf(false) }
                    Box(modifier = Modifier.padding(top = 4.dp)) {
                        PickerButton(
                            text = arcs.firstOrNull { it.id == childArcId }?.name
                                ?: "None — choose a sub-arc",
                            onClick = { menu = true }
                        )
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

                    // Left empty, the label follows whatever the slot points
                    // at (app, context, action name, sub-arc) — shown here as
                    // the placeholder so it's clear what will be used.
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        singleLine = true,
                        label = { Text("Label") },
                        placeholder = {
                            Text(effectiveLabel.ifBlank { "Auto from the action" })
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Action", style = MaterialTheme.typography.titleSmall)
                        Spacer(modifier = Modifier.weight(1f))
                        if (actionType != null) {
                            TextButton(onClick = { actionType = null }) { Text("Clear") }
                        }
                    }
                    ActionCatalogList(
                        selectedType = actionType,
                        subtitleFor = { configuredSubtitle(it) },
                        onPick = { def ->
                            when (def.type) {
                                KeyActionType.LAUNCH -> appDialog = true
                                KeyActionType.APP_SHORTCUT -> shortcutPicker.launch(
                                    Intent(
                                        this@ArcActivity,
                                        blue.steen.categoryshortcutlauncher.fire.PickShortcutActivity::class.java
                                    )
                                )
                                KeyActionType.CONTEXT -> contextDialog = true
                                KeyActionType.TASKER -> taskerDialog = true
                                KeyActionType.OPEN_URL -> urlDialog = true
                                KeyActionType.SHOW_ARC -> showArcDialog = true
                                // Picking a new target re-derives the label.
                                else -> {
                                    actionType = def.type
                                    label = def.title
                                }
                            }
                        },
                        modifier = Modifier.height(320.dp)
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
                            val type = actionType?.takeIf { actionConfigured }
                            val selectedApp = app
                            val selectedShortcut = shortcut
                            lifecycleScope.launch {
                                repo.putArcItem(
                                    ArcItemEntity(
                                        id = existing?.id ?: 0,
                                        arcId = arcId,
                                        slot = slot,
                                        actionType = type,
                                        targetPackage = when (type) {
                                            KeyActionType.LAUNCH -> selectedApp?.pkg
                                            KeyActionType.APP_SHORTCUT ->
                                                selectedShortcut?.first?.ifEmpty { null }
                                            else -> null
                                        },
                                        targetClass = if (type == KeyActionType.LAUNCH) {
                                            selectedApp?.cls
                                        } else {
                                            null
                                        },
                                        targetContextId = if (type == KeyActionType.CONTEXT) {
                                            contextId
                                        } else {
                                            null
                                        },
                                        argument = when (type) {
                                            KeyActionType.APP_SHORTCUT -> selectedShortcut?.second
                                            KeyActionType.TASKER -> taskerTask.trim()
                                            KeyActionType.OPEN_URL -> urlText.trim()
                                            KeyActionType.SHOW_ARC -> showArcId?.toString()
                                            else -> null
                                        },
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

        if (appDialog) {
            AppPickDialog(
                apps = apps,
                onPick = { picked ->
                    app = picked
                    actionType = KeyActionType.LAUNCH
                    label = picked.label
                    appDialog = false
                },
                onCancel = { appDialog = false }
            )
        }

        if (contextDialog) {
            ContextPickDialog(
                contexts = contexts,
                onPick = { ctx ->
                    contextId = ctx.id
                    actionType = KeyActionType.CONTEXT
                    label = ctx.name
                    contextDialog = false
                },
                onCancel = { contextDialog = false }
            )
        }

        if (taskerDialog) {
            TaskerTaskDialog(
                initial = taskerTask,
                onPick = { task ->
                    taskerTask = task
                    actionType = KeyActionType.TASKER
                    label = task
                    taskerDialog = false
                },
                onCancel = { taskerDialog = false }
            )
        }

        if (urlDialog) {
            TextArgumentDialog(
                title = "URL",
                initial = urlText,
                placeholder = "https://example.com",
                onOk = { value ->
                    urlText = value
                    actionType = KeyActionType.OPEN_URL
                    label = value
                    urlDialog = false
                },
                onCancel = { urlDialog = false }
            )
        }

        if (showArcDialog) {
            ArcPickDialog(
                arcs = arcs,
                onPick = { a ->
                    showArcId = a.id
                    actionType = KeyActionType.SHOW_ARC
                    label = a.name
                    showArcDialog = false
                },
                onCancel = { showArcDialog = false }
            )
        }
    }

}
