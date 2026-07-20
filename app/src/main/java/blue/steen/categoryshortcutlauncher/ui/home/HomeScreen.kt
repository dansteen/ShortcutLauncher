package blue.steen.categoryshortcutlauncher.ui.home

import android.content.ClipData
import android.content.ClipDescription
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import blue.steen.categoryshortcutlauncher.data.ItemEntity
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.RegionEntity
import blue.steen.categoryshortcutlauncher.data.RegionKind

/** Extra top-level actions provided by the host activity. */
data class HomeMenuActions(
    val onChangeLauncher: () -> Unit,
    val onKeyboardShortcuts: () -> Unit,
    val onConsole: () -> Unit,
    val onSetWallpaper: () -> Unit
)

private const val ROW_UNITS = 6
private const val CLIP_ITEM = "launcher-item"
private const val CLIP_REGION = "launcher-region"

@Composable
fun LauncherTheme(content: @Composable () -> Unit) {
    // Light translucent cards over the wallpaper.
    MaterialTheme(colorScheme = lightColorScheme(), content = content)
}

@Composable
fun HomeScreen(viewModel: HomeViewModel, menuActions: HomeMenuActions) {
    LauncherTheme {
        // Transparent root: the system wallpaper shows through between cards.
        val firstIconFocus = remember { FocusRequester() }
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                TopBar(viewModel, menuActions, firstIconFocus)
                RegionList(viewModel, firstIconFocus)
            }
        }
    }
}

@Composable
private fun cardColor(): Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)

@Composable
private fun cardBorder(): BorderStroke =
    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

@Composable
private fun TopBar(
    viewModel: HomeViewModel,
    menuActions: HomeMenuActions,
    firstIconFocus: FocusRequester
) {
    val query by viewModel.query.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var newRegionDialog by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusTick by viewModel.searchFocusRequests.collectAsState()

    LaunchedEffect(focusTick) {
        if (focusTick > 0) focusRequester.requestFocus()
    }

    // Mirror the query into a TextFieldValue so externally-set text (type-ahead,
    // Clear, launch-reset) always leaves the cursor at the end. Synced in an
    // effect, not mid-composition, so the field's text and layout never diverge
    // within a frame (diverging triggered a text-focus crash).
    var fieldValue by remember { mutableStateOf(TextFieldValue(query)) }
    LaunchedEffect(query) {
        if (fieldValue.text != query) {
            fieldValue = TextFieldValue(query, selection = TextRange(query.length))
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardColor(),
        border = cardBorder(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = fieldValue,
                onValueChange = { newValue ->
                    fieldValue = newValue
                    viewModel.setQuery(newValue.text)
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { viewModel.searchFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        // Tab jumps focus straight to the first visible icon
                        // instead of inserting a tab character.
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Tab) {
                            try {
                                firstIconFocus.requestFocus()
                            } catch (e: IllegalStateException) {
                                // No icons visible (empty filter result) — swallow.
                            }
                            true
                        } else {
                            false
                        }
                    },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text("Filter apps") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent
                ),
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        TextButton(
                            onClick = { viewModel.setQuery("") },
                            modifier = Modifier.focusProperties { canFocus = false }
                        ) { Text("Clear") }
                    }
                } else null
            )
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.focusProperties { canFocus = false }
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Menu")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Console") },
                        onClick = { menuOpen = false; menuActions.onConsole() }
                    )
                    DropdownMenuItem(
                        text = { Text("New region") },
                        onClick = { menuOpen = false; newRegionDialog = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Optimize layout") },
                        onClick = { menuOpen = false; viewModel.repackLayout() }
                    )
                    DropdownMenuItem(
                        text = { Text("Set wallpaper") },
                        onClick = { menuOpen = false; menuActions.onSetWallpaper() }
                    )
                    DropdownMenuItem(
                        text = { Text("Keyboard shortcuts") },
                        onClick = { menuOpen = false; menuActions.onKeyboardShortcuts() }
                    )
                    DropdownMenuItem(
                        text = { Text("Change default launcher") },
                        onClick = { menuOpen = false; menuActions.onChangeLauncher() }
                    )
                }
            }
        }
    }

    if (newRegionDialog) {
        TextInputDialog(
            title = "New region",
            confirmLabel = "Create",
            onDismiss = { newRegionDialog = false },
            onConfirm = { name ->
                newRegionDialog = false
                if (name.isNotBlank()) viewModel.createRegion(name.trim())
            }
        )
    }
}

private data class PackedRow(val entries: List<Pair<HomeViewModel.RegionUi, Int>>)

/**
 * Greedy first-fit shelf packing over the regions' FROZEN widths (stored in
 * the DB; only "Optimize layout" changes them, so moving icons around never
 * reshuffles rows). The Hidden region never gets pulled forward and always
 * lands in its own final row. Row weights stretch entries to full width.
 */
private fun packRows(regions: List<HomeViewModel.RegionUi>): List<PackedRow> {
    val visible = regions.filter { it.region.kind != RegionKind.HIDDEN }.toMutableList()
    val hidden = regions.filter { it.region.kind == RegionKind.HIDDEN }
    val rows = mutableListOf<PackedRow>()
    while (visible.isNotEmpty()) {
        var space = ROW_UNITS
        val row = mutableListOf<Pair<HomeViewModel.RegionUi, Int>>()
        var i = 0
        while (i < visible.size && space > 0) {
            val units = visible[i].region.widthUnits.coerceIn(2, 4)
            if (units <= space) {
                row.add(visible.removeAt(i) to units)
                space -= units
            } else {
                i++
            }
        }
        rows.add(PackedRow(row))
    }
    hidden.forEach { rows.add(PackedRow(listOf(it to ROW_UNITS))) }
    return rows
}

@Composable
private fun RegionList(viewModel: HomeViewModel, firstIconFocus: FocusRequester) {
    val regions by viewModel.regions.collectAsState()
    var menuItem by remember { mutableStateOf<ItemEntity?>(null) }

    // Live region-drag preview: while a region drag hovers another region, the
    // list renders as if the move already happened, so regions visibly make
    // room. The drop then commits exactly what's on screen.
    var draggedRegion by remember { mutableStateOf<Long?>(null) }
    var previewTarget by remember { mutableStateOf<Long?>(null) }
    val displayedRegions = remember(regions, draggedRegion, previewTarget) {
        simulateRegionMove(regions, draggedRegion, previewTarget)
    }

    val rows = remember(displayedRegions) { packRows(displayedRegions) }
    val firstRegionId = rows.firstOrNull()?.entries?.firstOrNull()?.first?.region?.id
    val itemsById = remember(regions) { regions.flatMap { it.items }.associateBy { it.id } }

    // Every drag target reports the pointer's window position; a loop scrolls
    // the list while the pointer sits in the top/bottom zone.
    //
    // The region-drag hover target is computed from geometry (card bounds +
    // pointer), NOT from enter/exit events. Two reasons: (1) the preview
    // re-pack changes LazyColumn keys, recreating card DnD nodes mid-drag,
    // and the platform never routes events to nodes born after the drag
    // started; (2) during edge auto-scroll the finger is stationary, so no
    // new drag events arrive at all while cards move underneath it.
    val regionBounds = remember { mutableStateMapOf<Long, Rect>() }
    val listState = rememberLazyListState()
    var listTopPx by remember { mutableStateOf(0f) }
    var listHeightPx by remember { mutableStateOf(0) }
    var dragPointer by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(draggedRegion) {
        val dragged = draggedRegion ?: return@LaunchedEffect
        snapshotFlow {
            dragPointer?.let { p ->
                regionBounds.entries.firstOrNull { it.value.contains(p) }?.key
            }
        }.collect { hit ->
            // Sticky: hovering the dragged card itself (or a gutter gap)
            // keeps the current preview. Clearing it here is what caused the
            // old enter/exit oscillation — the preview shift puts the dragged
            // card under the finger, which then "exited" the target.
            if (hit != null && hit != dragged) previewTarget = hit
        }
    }

    LaunchedEffect(dragPointer != null) {
        while (dragPointer != null) {
            val y = (dragPointer?.y ?: break) - listTopPx
            val zone = 220f
            val delta = when {
                y < zone -> -32f
                listHeightPx > 0 && y > listHeightPx - zone -> 32f
                else -> 0f
            }
            if (delta != 0f) listState.scrollBy(delta)
            kotlinx.coroutines.delay(16)
        }
    }
    val gutterTarget = remember {
        object : DragAndDropTarget {
            override fun onMoved(event: DragAndDropEvent) {
                val e = event.toAndroidDragEvent()
                dragPointer = Offset(e.x, e.y)
            }

            override fun onEnded(event: DragAndDropEvent) {
                draggedRegion = null
                previewTarget = null
                dragPointer = null
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                // Fallback for region drops landing on a card whose DnD node
                // was recreated mid-drag — the platform skips such nodes, so
                // the drop falls through to this root target.
                val e = event.toAndroidDragEvent()
                val clip = e.clipData ?: return false
                if (clip.itemCount == 0 ||
                    clip.description.label?.toString() != CLIP_REGION
                ) {
                    return false
                }
                val draggedId =
                    clip.getItemAt(0).text?.toString()?.toLongOrNull() ?: return false
                val hit = regionBounds.entries
                    .firstOrNull { it.value.contains(Offset(e.x, e.y)) }?.key
                val target = if (hit == null || hit == draggedId) previewTarget else hit
                if (target != null) viewModel.moveRegionBefore(draggedId, target)
                return true
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                listTopPx = it.boundsInWindow().top
                listHeightPx = it.size.height
            }
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event ->
                    event.mimeTypes().contains(ClipDescription.MIMETYPE_TEXT_PLAIN)
                },
                target = gutterTarget
            ),
        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 24.dp)
    ) {
        items(
            items = rows,
            key = { row -> row.entries.joinToString("_") { it.first.region.id.toString() } }
        ) { row ->
            val rowUnits = row.entries.sumOf { it.second }
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                row.entries.forEach { (regionUi, units) ->
                    Box(
                        modifier = Modifier
                            .weight(units.toFloat())
                            .fillMaxHeight()
                            .padding(4.dp)
                            .onGloballyPositioned {
                                regionBounds[regionUi.region.id] = it.boundsInWindow()
                            }
                    ) {
                        DisposableEffect(regionUi.region.id) {
                            onDispose { regionBounds.remove(regionUi.region.id) }
                        }
                        RegionCard(
                            regionUi = regionUi,
                            widthFraction = units.toFloat() / rowUnits,
                            viewModel = viewModel,
                            onItemLongPress = { menuItem = it },
                            onItemDropped = { itemId ->
                                itemsById[itemId]?.let { dropped ->
                                    if (dropped.regionId == regionUi.region.id) {
                                        // Released where it started: show its menu.
                                        menuItem = dropped
                                    } else {
                                        viewModel.moveItem(dropped, regionUi.region.id)
                                    }
                                }
                            },
                            onRegionDropped = { draggedRegionId ->
                                // With the preview shift applied, the card under
                                // the finger may be the dragged region itself —
                                // commit against the previewed target instead.
                                val target = if (regionUi.region.id == draggedRegionId)
                                    previewTarget
                                else
                                    regionUi.region.id
                                if (target != null) viewModel.moveRegionBefore(draggedRegionId, target)
                            },
                            onRegionDragStart = { draggedRegion = it },
                            onDragEnded = {
                                draggedRegion = null
                                previewTarget = null
                                dragPointer = null
                            },
                            onDragMoved = { p -> dragPointer = p },
                            dimmed = regionUi.region.id == draggedRegion,
                            menuItemId = menuItem?.id,
                            onCloseMenu = { menuItem = null },
                            firstItemFocus = if (regionUi.region.id == firstRegionId) firstIconFocus else null
                        )
                    }
                }
            }
        }
    }
}

/** Renders `regions` as if `dragged` had been dropped on `target` (see moveRegionBefore). */
private fun simulateRegionMove(
    regions: List<HomeViewModel.RegionUi>,
    dragged: Long?,
    target: Long?
): List<HomeViewModel.RegionUi> {
    if (dragged == null || target == null || dragged == target) return regions
    val visible = regions.filter { it.region.kind != RegionKind.HIDDEN }.toMutableList()
    val hidden = regions.filter { it.region.kind == RegionKind.HIDDEN }
    val draggedIndex = visible.indexOfFirst { it.region.id == dragged }
    val targetIndex = visible.indexOfFirst { it.region.id == target }
    if (draggedIndex == -1 || targetIndex == -1) return regions
    val draggedUi = visible.removeAt(draggedIndex)
    visible.add(targetIndex.coerceAtMost(visible.size), draggedUi)
    return visible + hidden
}

/** Icon size shrinks as the region grows, but never below a comfortably tappable floor. */
private fun iconSizeFor(count: Int): Dp = when {
    count <= 6 -> 84.dp
    count <= 12 -> 72.dp
    count <= 24 -> 60.dp
    else -> 48.dp
}

@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION")
@Composable
private fun RegionCard(
    regionUi: HomeViewModel.RegionUi,
    widthFraction: Float,
    viewModel: HomeViewModel,
    onItemLongPress: (ItemEntity) -> Unit,
    onItemDropped: (Long) -> Unit = {},
    onRegionDropped: (Long) -> Unit = {},
    onRegionDragStart: (Long) -> Unit = {},
    onDragEnded: () -> Unit = {},
    onDragMoved: (Offset) -> Unit = {},
    dimmed: Boolean = false,
    menuItemId: Long? = null,
    onCloseMenu: () -> Unit = {},
    firstItemFocus: FocusRequester? = null
) {
    val region = regionUi.region
    var headerMenu by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var dropHighlight by remember { mutableStateOf(false) }
    // Region drags only start from the header strip; the whole card is the
    // drag source so the shadow keeps the region's full shape.
    var headerBottomPx by remember { mutableStateOf(0f) }
    var gridBottomPx by remember { mutableStateOf(Float.MAX_VALUE) }
    // Same recycled-composition hazard as AppCell: the gesture block must
    // read the region id through state, never capture it directly.
    val currentRegionId by rememberUpdatedState(region.id)

    val currentOnDropped by rememberUpdatedState(onItemDropped)
    val currentOnRegionDropped by rememberUpdatedState(onRegionDropped)
    val currentOnRegionDragStart by rememberUpdatedState(onRegionDragStart)
    val currentOnDragEnded by rememberUpdatedState(onDragEnded)
    val currentOnDragMoved by rememberUpdatedState(onDragMoved)

    fun DragAndDropEvent.isRegionDrag(): Boolean =
        toAndroidDragEvent().clipDescription?.label?.toString() == CLIP_REGION

    val dropTarget = remember(region.id) {
        object : DragAndDropTarget {
            // Region-drag hover is handled geometrically at the list level;
            // enter/exit here only drives the item-drop highlight.
            override fun onEntered(event: DragAndDropEvent) {
                if (!event.isRegionDrag()) dropHighlight = true
            }

            override fun onExited(event: DragAndDropEvent) {
                if (!event.isRegionDrag()) dropHighlight = false
            }

            override fun onMoved(event: DragAndDropEvent) {
                val e = event.toAndroidDragEvent()
                currentOnDragMoved(Offset(e.x, e.y))
            }

            override fun onEnded(event: DragAndDropEvent) {
                dropHighlight = false
                currentOnDragEnded()
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropHighlight = false
                val clip = event.toAndroidDragEvent().clipData ?: return false
                if (clip.itemCount == 0) return false
                val id = clip.getItemAt(0).text?.toString()?.toLongOrNull() ?: return false
                return when (clip.description.label?.toString()) {
                    CLIP_ITEM -> {
                        currentOnDropped(id)
                        true
                    }
                    CLIP_REGION -> {
                        currentOnRegionDropped(id)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (dropHighlight)
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
        else
            cardColor(),
        border = if (dropHighlight)
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        else
            cardBorder(),
        modifier = Modifier
            .fillMaxSize()
            .then(if (dimmed) Modifier.alpha(0.35f) else Modifier)
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event ->
                    event.mimeTypes().contains(ClipDescription.MIMETYPE_TEXT_PLAIN)
                },
                target = dropTarget
            )
            .then(
                if (region.kind != RegionKind.HIDDEN) {
                    Modifier.dragAndDropSource(
                        drawDragDecoration = {
                            drawRoundRect(
                                color = Color(0x66666666),
                                cornerRadius = CornerRadius(16.dp.toPx())
                            )
                        },
                        block = {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { offset ->
                                    // Header presses and presses on the empty
                                    // area below the icon grid drag the region;
                                    // icon long-presses are handled by the cells.
                                    if (offset.y <= headerBottomPx || offset.y >= gridBottomPx + 8f) {
                                        currentOnRegionDragStart(currentRegionId)
                                        startTransfer(
                                            DragAndDropTransferData(
                                                ClipData.newPlainText(CLIP_REGION, currentRegionId.toString())
                                            )
                                        )
                                    }
                                },
                                onDrag = { _, _ -> }
                            )
                        }
                    )
                } else {
                    Modifier
                }
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .onGloballyPositioned {
                        // Bounds are relative to the Column; add slack for the
                        // card's inner padding so the whole strip counts.
                        headerBottomPx = it.boundsInParent().bottom + 24f
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = region.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (region.kind == RegionKind.HIDDEN)
                        MaterialTheme.colorScheme.outline
                    else
                        MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (regionUi.items.any { it.isNew }) {
                    Box(
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .size(8.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = regionUi.items.size.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.outline
                )
                Box {
                    IconButton(
                        onClick = { headerMenu = true },
                        modifier = Modifier.focusProperties { canFocus = false }
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = "Region menu",
                            tint = MaterialTheme.colorScheme.outline
                        )
                    }
                    DropdownMenu(expanded = headerMenu, onDismissRequest = { headerMenu = false }) {
                        if (viewModel.canRename(region)) {
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                onClick = { headerMenu = false; renameDialog = true }
                            )
                        }
                        if (region.kind != RegionKind.HIDDEN) {
                            DropdownMenuItem(
                                text = { Text("Delete region") },
                                onClick = { headerMenu = false; viewModel.deleteRegion(region) }
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier.onGloballyPositioned {
                    gridBottomPx = it.boundsInParent().bottom
                }
            ) {
                IconGrid(
                    regionUi.items, widthFraction, viewModel, onItemLongPress,
                    menuItemId, onCloseMenu, firstItemFocus
                )
            }
        }
    }

    if (renameDialog) {
        TextInputDialog(
            title = "Rename region",
            confirmLabel = "Rename",
            initialValue = region.label,
            onDismiss = { renameDialog = false },
            onConfirm = { name ->
                renameDialog = false
                if (name.isNotBlank()) viewModel.renameRegion(region, name.trim())
            }
        )
    }
}

@Composable
private fun IconGrid(
    items: List<ItemEntity>,
    widthFraction: Float,
    viewModel: HomeViewModel,
    onItemLongPress: (ItemEntity) -> Unit,
    menuItemId: Long? = null,
    onCloseMenu: () -> Unit = {},
    firstItemFocus: FocusRequester? = null
) {
    val iconSize = iconSizeFor(items.size)
    val cellWidth = (iconSize + 20.dp).coerceAtLeast(64.dp)

    // Deterministic column count from the card's share of the screen width;
    // avoids subcompose layouts, which can't sit inside intrinsic-height rows.
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val cardWidth = (screenWidth - 16.dp) * widthFraction - 20.dp
    val columns = (cardWidth / cellWidth).toInt().coerceAtLeast(1)

    val firstItemId = items.firstOrNull()?.id
    Column(modifier = Modifier.fillMaxWidth()) {
        items.chunked(columns).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                rowItems.forEach { item ->
                    Box(modifier = Modifier.weight(1f).padding(2.dp)) {
                        AppCell(
                            item, iconSize, viewModel, onItemLongPress,
                            menuOpen = item.id == menuItemId,
                            onCloseMenu = onCloseMenu,
                            focusRequester = if (item.id == firstItemId) firstItemFocus else null
                        )
                    }
                }
                repeat(columns - rowItems.size) {
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
@Suppress("DEPRECATION")
private fun AppCell(
    item: ItemEntity,
    iconSize: Dp,
    viewModel: HomeViewModel,
    onItemLongPress: (ItemEntity) -> Unit,
    menuOpen: Boolean = false,
    onCloseMenu: () -> Unit = {},
    focusRequester: FocusRequester? = null
) {
    // Cache hit renders synchronously; the producer ALWAYS reloads on key
    // change — cells are reused positionally, and keeping a stale non-null
    // value made recycled cells wear the previous item's icon.
    val icon by produceState(
        viewModel.cachedIcon(item), item.id, item.packageName, item.shortcutId
    ) {
        value = viewModel.cachedIcon(item) ?: viewModel.iconFor(item)
    }

    // The drag-source gesture block is NOT restarted when a recycled cell
    // recomposes with a different item, so it must never capture `item`
    // directly — it would keep transferring the id of whatever app first
    // occupied this slot (dragging then acts on the wrong item entirely).
    val currentItem by rememberUpdatedState(item)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = { viewModel.launch(currentItem) })
            // Long-press starts a drag; dropping back into the same region
            // opens the item menu (see RegionList's onItemDropped). Two
            // deliberate choices here: the gesture-scope source API (the
            // transferData overload consumes plain taps, breaking click-to-
            // launch), and an explicit drag decoration (the default shadow
            // re-records the cell into an android.graphics.Picture on every
            // draw, rendering blank on the Tab S9 FE).
            .dragAndDropSource(
                drawDragDecoration = {
                    drawRoundRect(
                        color = Color(0x66666666),
                        cornerRadius = CornerRadius(16.dp.toPx())
                    )
                },
                block = {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            startTransfer(
                                DragAndDropTransferData(
                                    ClipData.newPlainText(CLIP_ITEM, currentItem.id.toString())
                                )
                            )
                        },
                        onDrag = { _, _ -> }
                    )
                }
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(iconSize)) {
            val bitmap = icon
            if (bitmap != null) {
                Image(bitmap = bitmap, contentDescription = item.label, modifier = Modifier.size(iconSize))
            } else {
                Box(
                    modifier = Modifier
                        .size(iconSize)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(iconSize / 4)
                        )
                )
            }
            if (item.isNew) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(12.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            }
        }
        Text(
            text = item.label,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
        )

        if (menuOpen) {
            ItemCellMenu(item = item, viewModel = viewModel, onDismiss = onCloseMenu)
        }
    }
}

/**
 * The item popup, anchored at the icon's cell (opened by dropping the icon
 * back where it started). Lists the app's static/dynamic shortcuts first,
 * then the management actions.
 */
@Composable
private fun ItemCellMenu(item: ItemEntity, viewModel: HomeViewModel, onDismiss: () -> Unit) {
    val allRegions by viewModel.allRegions.collectAsState()
    var moveMode by remember { mutableStateOf(false) }
    val shortcuts by produceState(emptyList<Pair<String, String>>(), item.id) {
        value = viewModel.shortcutsFor(item)
    }

    DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        if (!moveMode) {
            shortcuts.forEach { (shortcutId, shortcutLabel) ->
                DropdownMenuItem(
                    text = { Text(shortcutLabel) },
                    onClick = {
                        viewModel.launchShortcutOf(item, shortcutId)
                        onDismiss()
                    }
                )
            }
            if (shortcuts.isNotEmpty()) HorizontalDivider()
            DropdownMenuItem(text = { Text("Move to…") }, onClick = { moveMode = true })
            if (allRegions.firstOrNull { it.id == item.regionId }?.kind != RegionKind.HIDDEN) {
                DropdownMenuItem(
                    text = { Text("Hide") },
                    onClick = { viewModel.hideItem(item); onDismiss() }
                )
            }
            if (item.kind == ItemKind.SHORTCUT) {
                DropdownMenuItem(
                    text = { Text("Remove pinned shortcut") },
                    onClick = { viewModel.removeItem(item); onDismiss() }
                )
            }
            if (item.kind == ItemKind.APP) {
                DropdownMenuItem(
                    text = { Text("App info") },
                    onClick = { viewModel.openAppInfo(item); onDismiss() }
                )
            }
        } else {
            allRegions
                .filter { it.id != item.regionId }
                .forEach { region ->
                    DropdownMenuItem(
                        text = { Text(region.label) },
                        onClick = {
                            viewModel.moveItem(item, region.id)
                            onDismiss()
                        }
                    )
                }
        }
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    initialValue: String = ""
) {
    var text by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true)
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
