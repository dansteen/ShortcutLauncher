package blue.steen.categoryshortcutlauncher.ui.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.ArcSlotDisplay
import blue.steen.categoryshortcutlauncher.keys.ArcSlotPickerDialog
import blue.steen.categoryshortcutlauncher.keys.ContextLabel
import blue.steen.categoryshortcutlauncher.keys.GestureThumbnail
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity
import blue.steen.categoryshortcutlauncher.keys.KeyShortcutRepository
import blue.steen.categoryshortcutlauncher.keys.arcSlotText
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import kotlinx.coroutines.launch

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
                    ArcListScreen()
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
    private fun ArcListScreen() {
        val repo = remember { KeyShortcutRepository.get(this) }
        val scope = rememberCoroutineScope()
        val arcs by repo.observeArcs().collectAsState(emptyList())
        val items by repo.observeArcItems().collectAsState(emptyList())
        val bindings by repo.observeBindings().collectAsState(emptyList())
        val contexts by repo.observeContexts().collectAsState(emptyList())
        // Straight off the repo flow: the service also writes this config
        // (saving a long-press-dragged icon position), so a local snapshot
        // would clobber its updates on the next slider move.
        val config by repo.arcArea.collectAsState()
        var newArcDialog by remember { mutableStateOf(false) }
        var openArcId by remember { mutableStateOf<Long?>(null) }
        var editSlot by remember { mutableStateOf<Int?>(null) }
        var renaming by remember { mutableStateOf(false) }

        fun update(new: KeyShortcutRepository.ArcAreaConfig) {
            repo.setArcArea(new)
        }

        // One scrollable list: on a phone the config alone can fill the
        // screen, so the whole page scrolls rather than pinning the arc
        // library into whatever height is left.
        LazyColumn(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            item(key = "config") {
                Column {
                    Text("Launch arcs", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Drag from an edge handle and slide toward an item to launch " +
                            "it. Paths stay put, so you can flick them from memory.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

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

                    // ------------------------------------------ activation edges
                    Text(
                        "Activation edges",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                    Text(
                        "The handles you drag in from. Position, length and " +
                            "thickness shape these edge handles — each arc's own " +
                            "size and start distance are set on the arc below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Hide edges while a physical keyboard is connected",
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = config.edgesHideWithKeyboard,
                            onCheckedChange = {
                                update(config.copy(edgesHideWithKeyboard = it))
                            }
                        )
                    }
                    SliderGrid(
                        specs = listOf(
                            SliderSpec(
                                "Position — ${config.positionPercent}%",
                                config.positionPercent.toFloat(), 0f..100f
                            ) { update(config.copy(positionPercent = it.toInt())) },
                            SliderSpec(
                                "Length — ${config.lengthDp} dp",
                                config.lengthDp.toFloat(), 60f..480f
                            ) { update(config.copy(lengthDp = it.toInt())) },
                            SliderSpec(
                                "Thickness — ${config.thicknessDp} dp",
                                config.thicknessDp.toFloat(), 6f..48f
                            ) { update(config.copy(thicknessDp = it.toInt())) }
                        ),
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    // ------------------------------------------- floating icon
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Floating icon")
                            Text(
                                "A button anywhere on screen — drag from it to " +
                                    "open the arc, no edge needed. Long-press " +
                                    "the icon to move it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Switch(
                            checked = config.floatingIcon,
                            onCheckedChange = { update(config.copy(floatingIcon = it)) }
                        )
                    }
                    if (config.floatingIcon) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "Hide icon while a physical keyboard is connected",
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = config.floatHideWithKeyboard,
                                onCheckedChange = {
                                    update(config.copy(floatHideWithKeyboard = it))
                                }
                            )
                        }
                        SliderGrid(
                            specs = listOf(
                                SliderSpec(
                                    "Icon opacity — ${config.floatAlphaPercent}%",
                                    config.floatAlphaPercent.toFloat(), 10f..100f
                                ) { update(config.copy(floatAlphaPercent = it.toInt())) },
                                SliderSpec(
                                    "Icon size — ${config.floatSizeDp} dp",
                                    config.floatSizeDp.toFloat(), 36f..96f
                                ) { update(config.copy(floatSizeDp = it.toInt())) }
                            )
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    ) {
                        Text("Vibrate on hover", modifier = Modifier.weight(1f))
                        Switch(
                            checked = config.vibrate,
                            onCheckedChange = { update(config.copy(vibrate = it)) }
                        )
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
                }
            }

            if (arcs.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No arcs yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 16.dp)
                    )
                }
            } else {
                items(arcs, key = { it.id }) { a ->
                    val count = items.count { it.arcId == a.id }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openArcId = a.id }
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
                                    repo.setArcArea(repo.arcArea.value.copy(rootArcId = id))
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

        // Tapping an arc opens the compass popup; tapping a slot stacks the
        // slot config dialog on top, so closing it lands back on the compass.
        val openArc = arcs.firstOrNull { it.id == openArcId }
        if (openArc != null) {
            val slotDisplays = remember(items, bindings, arcs, contexts, openArc.id) {
                items.filter { it.arcId == openArc.id }.associate { item ->
                    val childName = item.childArcId?.let { id ->
                        arcs.firstOrNull { it.id == id }?.name
                    }
                    val binding = item.bindingId?.let { id ->
                        bindings.firstOrNull { it.id == id }
                    }
                    item.slot to ArcSlotDisplay(
                        label = item.label.ifBlank {
                            binding?.label ?: childName ?: ""
                        },
                        binding = binding,
                        icon = binding?.icon ?: binding?.targetContextId?.let { id ->
                            contexts.firstOrNull { it.id == id }?.icon
                        },
                        childArcName = childName
                    )
                }
            }
            // Size and start distance are this arc's own; the compass above
            // redraws at the real dimensions as the sliders move.
            var arcRadius by remember(openArc.id) { mutableStateOf(openArc.radiusDp) }
            var arcStart by remember(openArc.id) { mutableStateOf(openArc.startDistanceDp) }
            fun persistGeometry() {
                val r = arcRadius
                val s = arcStart
                lifecycleScope.launch { repo.setArcGeometry(openArc.id, r, s) }
            }
            ArcSlotPickerDialog(
                title = openArc.name,
                slots = slotDisplays,
                onSlot = { editSlot = it },
                onDismiss = { openArcId = null; editSlot = null },
                titleAction = {
                    IconButton(onClick = { renaming = true }) {
                        Icon(Icons.Filled.Edit, contentDescription = "Rename arc")
                    }
                },
                radiusDp = arcRadius,
                startDistanceDp = arcStart,
                bottomContent = {
                    SliderGrid(
                        specs = listOf(
                            SliderSpec(
                                "Arc size — $arcRadius dp",
                                arcRadius.toFloat(), 100f..260f
                            ) { arcRadius = it.toInt(); persistGeometry() },
                            SliderSpec(
                                "Start distance — $arcStart dp",
                                arcStart.toFloat(), 0f..240f
                            ) { arcStart = it.toInt(); persistGeometry() }
                        ),
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            )

            editSlot?.let { slot ->
                SlotShortcutDialog(
                    repo = repo,
                    arcId = openArc.id,
                    arcName = openArc.name,
                    slot = slot,
                    existing = items.firstOrNull { it.arcId == openArc.id && it.slot == slot },
                    arcs = arcs.filter { it.id != openArc.id },
                    onDone = { editSlot = null }
                )
            }

            if (renaming) {
                var name by remember(openArc) { mutableStateOf(openArc.name) }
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
                                lifecycleScope.launch { repo.renameArc(openArc.id, name.trim()) }
                                renaming = false
                            }
                        ) { Text("Save") }
                    },
                    dismissButton = {
                        TextButton(onClick = { renaming = false }) { Text("Cancel") }
                    }
                )
            }
        }
    }

    /**
     * Configures one slot: which shortcut it runs and/or which sub-arc it
     * opens. With a sub-arc the shortcut fires on entry (no lift) and the
     * arc recenters; without one it fires on finger lift.
     */
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun SlotShortcutDialog(
        repo: KeyShortcutRepository,
        arcId: Long,
        arcName: String,
        slot: Int,
        existing: ArcItemEntity?,
        arcs: List<ArcEntity>,
        onDone: () -> Unit
    ) {
        val bindings by repo.observeBindings().collectAsState(emptyList())
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val gestures by repo.observeGestures().collectAsState(emptyList())
        val gestureStrokes = remember(gestures) { gestures.associate { it.id to it.stroke } }

        var bindingId by remember { mutableStateOf(existing?.bindingId) }
        var childArcId by remember { mutableStateOf(existing?.childArcId) }
        var label by remember { mutableStateOf(existing?.label ?: "") }
        var query by remember { mutableStateOf("") }
        val searchFocus = remember { FocusRequester() }

        val selected = bindings.firstOrNull { it.id == bindingId }
        // Shortcuts grouped under their context (Global first) as collapsible
        // sections in one list; searching expands everything that matches.
        var expandedGroups by remember { mutableStateOf<Set<Long?>>(emptySet()) }
        var expansionSeeded by remember { mutableStateOf(false) }
        LaunchedEffect(bindings) {
            // Once shortcuts load, start with the current pick's group open.
            if (!expansionSeeded && bindings.isNotEmpty()) {
                expansionSeeded = true
                existing?.bindingId?.let { id ->
                    bindings.firstOrNull { it.id == id }
                        ?.let { expandedGroups = setOf(it.contextId) }
                }
            }
        }
        val grouped = remember(bindings, contexts, query) {
            val q = query.trim()
            val matching = bindings
                .filter { it.label.contains(q, ignoreCase = true) }
                .sortedBy { it.label.lowercase() }
            (listOf<KeyContextEntity?>(null) + contexts)
                .map { ctx -> ctx to matching.filter { it.contextId == ctx?.id } }
                .filter { it.second.isNotEmpty() }
        }
        val searching = query.isNotBlank()
        val effectiveLabel = label.ifBlank {
            selected?.label ?: arcs.firstOrNull { it.id == childArcId }?.name ?: ""
        }
        // A slot needs somewhere to go: a shortcut, a sub-arc, or both.
        val canSave = bindingId != null || childArcId != null

        // Picking a shortcut is the common case: persist and close in one
        // tap. Save stays for sub-arc/label-only edits.
        fun saveWith(chosenBindingId: Long?) {
            val chosenChild = childArcId
            val override = label.trim()
            lifecycleScope.launch {
                repo.putArcItem(
                    ArcItemEntity(
                        id = existing?.id ?: 0,
                        arcId = arcId,
                        slot = slot,
                        bindingId = chosenBindingId,
                        label = override,
                        childArcId = chosenChild
                    )
                )
            }
            onDone()
        }

        AlertDialog(
            onDismissRequest = onDone,
            title = { Text(arcSlotText(arcName, slot)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Sub-arc", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "If set, sliding here opens the sub-arc (and runs the " +
                            "shortcut immediately, if one is set). Otherwise " +
                            "the shortcut runs on finger lift.",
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

                    // Left empty, the pill label follows the shortcut (or the
                    // sub-arc's name) — shown here as the placeholder.
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        singleLine = true,
                        label = { Text("Label") },
                        placeholder = {
                            Text(effectiveLabel.ifBlank { "Auto from the shortcut" })
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Shortcut", style = MaterialTheme.typography.titleSmall)
                        Spacer(modifier = Modifier.weight(1f))
                        if (bindingId != null) {
                            TextButton(onClick = { bindingId = null }) { Text("Clear") }
                        }
                    }
                    if (bindings.isEmpty()) {
                        Text(
                            "No shortcuts yet — create them under Settings → " +
                                "Shortcuts, then pick one here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            placeholder = { Text("Search shortcuts") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp)
                                .focusRequester(searchFocus)
                        )
                        LaunchedEffect(Unit) { searchFocus.requestFocus() }
                        // The dialog's fixed content above eats ~420dp; give
                        // the list the rest so the buttons stay on-screen on
                        // a phone.
                        val listHeight = (LocalConfiguration.current.screenHeightDp.dp - 420.dp)
                            .coerceIn(160.dp, 300.dp)
                        // A standard list box: visible bounds so it reads as
                        // scrollable, sticky full-width section headers with a
                        // trailing chevron, indented rows beneath.
                        LazyColumn(
                            modifier = Modifier
                                .height(listHeight)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(8.dp)
                                )
                        ) {
                            grouped.forEach { (ctx, group) ->
                                val isExpanded = searching || expandedGroups.contains(ctx?.id)
                                stickyHeader(key = "ctx-${ctx?.id ?: 0L}") {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .clickable {
                                                expandedGroups = if (expandedGroups.contains(ctx?.id)) {
                                                    expandedGroups - ctx?.id
                                                } else {
                                                    expandedGroups + ctx?.id
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        ContextLabel(
                                            ctx?.icon,
                                            ctx?.name ?: "Global",
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            "${group.size}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                        Icon(
                                            Icons.Filled.ArrowDropDown,
                                            contentDescription =
                                                if (isExpanded) "Collapse" else "Expand",
                                            modifier = Modifier.rotate(
                                                if (isExpanded) 180f else 0f
                                            )
                                        )
                                    }
                                }
                                if (isExpanded) {
                                    items(group, key = { it.id }) { b ->
                                        val isSelected = b.id == bindingId
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                // One tap picks the shortcut,
                                                // saves the slot, and closes.
                                                .clickable { saveWith(b.id) }
                                                .background(
                                                    if (isSelected) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        Color.Transparent
                                                    }
                                                )
                                                .padding(
                                                    start = 16.dp,
                                                    end = 12.dp,
                                                    top = 8.dp,
                                                    bottom = 8.dp
                                                )
                                        ) {
                                            gestureStrokes[b.gestureId]?.let {
                                                GestureThumbnail(it, size = 24.dp)
                                                Spacer(modifier = Modifier.width(8.dp))
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                ContextLabel(
                                                    b.icon,
                                                    b.label,
                                                    style = MaterialTheme.typography.bodyLarge
                                                )
                                                b.keyCode?.let {
                                                    Text(
                                                        KeyShortcutRepository.comboLabel(
                                                            it, b.metaMask ?: 0
                                                        ),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.outline
                                                    )
                                                }
                                            }
                                        }
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.surfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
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
                        onClick = { saveWith(bindingId) }
                    ) { Text("Save") }
                }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } }
        )
    }

}
