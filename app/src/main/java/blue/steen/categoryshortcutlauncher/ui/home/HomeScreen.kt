package blue.steen.categoryshortcutlauncher.ui.home

import android.content.ClipData
import android.content.ClipDescription
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.steen.categoryshortcutlauncher.data.ItemEntity
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.RegionEntity
import blue.steen.categoryshortcutlauncher.data.RegionKind
import blue.steen.categoryshortcutlauncher.keys.ContextIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Extra top-level actions provided by the host activity. */
data class HomeMenuActions(
    val onChangeLauncher: () -> Unit,
    val onKeyboardShortcuts: () -> Unit,
    val onConsole: () -> Unit,
    val onSetWallpaper: () -> Unit
)

private const val CLIP_ITEM = "launcher-item"
private const val CLIP_REGION = "launcher-region"

/** Emoji choices for a region's collapsed-header icon. */
private val regionIconChoices = listOf(
    "🎮", "🎵", "🎬", "🛠️", "⚙️", "💬", "🛒", "💼",
    "🌐", "⭐", "❤️", "🏠", "📚", "✈️", "🚗", "💰",
    "🧪", "🎨", "🎧", "⚡", "🔒", "👤", "🌙", "🐢"
)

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
                RegionList(viewModel, firstIconFocus, modifier = Modifier.weight(1f))
                // Search lives at the bottom — thumb reach on a phone.
                SearchBar(viewModel, menuActions, firstIconFocus)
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
private fun SearchBar(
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
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 8.dp, vertical = 4.dp)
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
                placeholder = { Text("Search apps") },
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
                        text = { Text("Set wallpaper") },
                        onClick = { menuOpen = false; menuActions.onSetWallpaper() }
                    )
                    DropdownMenuItem(
                        text = { Text("Shortcuts") },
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

/**
 * The accordion of regions: every populated region is always on screen as a
 * compact header row; tapping one expands its icon grid into the remaining
 * space (collapsing any other), where it scrolls internally if it must.
 * Searching instead expands every region that has a match, in one
 * scrollable column, so results are always visible.
 */
@Composable
private fun RegionList(
    viewModel: HomeViewModel,
    firstIconFocus: FocusRequester,
    modifier: Modifier = Modifier
) {
    val regions by viewModel.regions.collectAsState()
    val expandedId by viewModel.expandedRegion.collectAsState()
    val query by viewModel.query.collectAsState()
    val searching = query.isNotBlank()
    var menuItem by remember { mutableStateOf<ItemEntity?>(null) }
    var draggedRegion by remember { mutableStateOf<Long?>(null) }
    val itemsById = remember(regions) { regions.flatMap { it.items }.associateBy { it.id } }

    val focusRegionId = if (searching) {
        regions.firstOrNull { it.items.isNotEmpty() }?.region?.id
    } else {
        expandedId
    }

    // The column scrolls only as a safety net — when every header fits (the
    // design goal) there is nothing to scroll. The expanded region's grid is
    // capped to roughly half the list height and scrolls internally, so
    // expanding never pushes the other regions far off screen (and never
    // collapses to zero when the headers already fill it).
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gridMaxHeight = maxHeight * 0.55f
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 4.dp)
        ) {
        regions.forEach { regionUi ->
            val expanded = searching || regionUi.region.id == expandedId
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                RegionSection(
                    regionUi = regionUi,
                    expanded = expanded,
                    // While searching the outer column scrolls the results;
                    // an uncapped grid inside it must not scroll itself.
                    gridMaxHeight = if (searching) null else gridMaxHeight,
                    viewModel = viewModel,
                    onToggle = { viewModel.toggleRegion(regionUi.region.id) },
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
                    onRegionDropped = { draggedId ->
                        if (draggedId != regionUi.region.id) {
                            viewModel.moveRegionBefore(draggedId, regionUi.region.id)
                        }
                    },
                    onRegionDragStart = { draggedRegion = it },
                    onDragEnded = { draggedRegion = null },
                    dimmed = regionUi.region.id == draggedRegion,
                    menuItemId = menuItem?.id,
                    onCloseMenu = { menuItem = null },
                    firstItemFocus = if (regionUi.region.id == focusRegionId) {
                        firstIconFocus
                    } else {
                        null
                    }
                )
            }
        }
        }
    }
}

/** Icon size shrinks as the region grows, but never below a comfortably tappable floor. */
private fun iconSizeFor(count: Int): Dp = when {
    count <= 6 -> 84.dp
    count <= 12 -> 72.dp
    count <= 24 -> 60.dp
    else -> 48.dp
}

/** A region's icon: emoji drawn as text, "file:" images as bitmaps. */
@Composable
private fun RegionIconGlyph(icon: String?, imageSize: Dp, fontSize: TextUnit) {
    if (ContextIcons.isFile(icon)) {
        val context = LocalContext.current
        val bmp by produceState<ImageBitmap?>(null, icon) {
            value = withContext(Dispatchers.IO) {
                ContextIcons.bitmapFor(context, icon!!)?.asImageBitmap()
            }
        }
        bmp?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.size(imageSize).clip(RoundedCornerShape(6.dp))
            )
        }
    } else if (icon != null) {
        Text(icon, fontSize = fontSize)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION")
@Composable
private fun RegionSection(
    regionUi: HomeViewModel.RegionUi,
    expanded: Boolean,
    gridMaxHeight: Dp?,
    viewModel: HomeViewModel,
    onToggle: () -> Unit,
    onItemLongPress: (ItemEntity) -> Unit,
    onItemDropped: (Long) -> Unit,
    onRegionDropped: (Long) -> Unit,
    onRegionDragStart: (Long) -> Unit,
    onDragEnded: () -> Unit,
    dimmed: Boolean,
    menuItemId: Long?,
    onCloseMenu: () -> Unit,
    firstItemFocus: FocusRequester?
) {
    val region = regionUi.region
    var headerMenu by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var iconDialog by remember { mutableStateOf(false) }
    var dropHighlight by remember { mutableStateOf(false) }
    // Region drags only start from the header strip; the whole card is the
    // drag source so the shadow keeps the region's full shape.
    var headerBottomPx by remember { mutableStateOf(Float.MAX_VALUE) }
    // Same recycled-composition hazard as AppCell: the gesture block must
    // read the region id through state, never capture it directly.
    val currentRegionId by rememberUpdatedState(region.id)

    val currentOnDropped by rememberUpdatedState(onItemDropped)
    val currentOnRegionDropped by rememberUpdatedState(onRegionDropped)
    val currentOnRegionDragStart by rememberUpdatedState(onRegionDragStart)
    val currentOnDragEnded by rememberUpdatedState(onDragEnded)

    val dropTarget = remember(region.id) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                dropHighlight = true
            }

            override fun onExited(event: DragAndDropEvent) {
                dropHighlight = false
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
            .fillMaxWidth()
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
                                    // Only header presses drag the region;
                                    // icon long-presses are handled by cells.
                                    if (offset.y <= headerBottomPx) {
                                        currentOnRegionDragStart(currentRegionId)
                                        startTransfer(
                                            DragAndDropTransferData(
                                                ClipData.newPlainText(
                                                    CLIP_REGION,
                                                    currentRegionId.toString()
                                                )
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
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .onGloballyPositioned {
                        // Bounds are relative to the Column; add slack for the
                        // card's inner padding so the whole strip counts.
                        headerBottomPx = it.boundsInParent().bottom + 24f
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Collapsed rows lead with the region's icon; expanded ones
                // keep it small beside the title.
                if (region.icon != null) {
                    RegionIconGlyph(
                        icon = region.icon,
                        imageSize = if (expanded) 20.dp else 28.dp,
                        fontSize = if (expanded) 14.sp else 22.sp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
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
                Icon(
                    Icons.Filled.ArrowDropDown,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.rotate(if (expanded) 180f else 0f)
                )
                Box {
                    // Compact 36dp target (not the 48dp default): every
                    // region's header has to fit on screen at once.
                    IconButton(
                        onClick = { headerMenu = true },
                        modifier = Modifier
                            .size(36.dp)
                            .focusProperties { canFocus = false }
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
                        DropdownMenuItem(
                            text = { Text("Edit icon") },
                            onClick = { headerMenu = false; iconDialog = true }
                        )
                        if (region.kind != RegionKind.HIDDEN) {
                            DropdownMenuItem(
                                text = { Text("Delete region") },
                                onClick = { headerMenu = false; viewModel.deleteRegion(region) }
                            )
                        }
                    }
                }
            }
            if (expanded) {
                Box(
                    modifier = if (gridMaxHeight != null) {
                        Modifier
                            .heightIn(max = gridMaxHeight)
                            .verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    }
                ) {
                    IconGrid(
                        regionUi.items, viewModel, onItemLongPress,
                        menuItemId, onCloseMenu, firstItemFocus
                    )
                }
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

    if (iconDialog) {
        RegionIconDialog(
            current = region.icon,
            onPick = { picked ->
                iconDialog = false
                viewModel.setRegionIcon(region, picked)
            },
            onCancel = { iconDialog = false }
        )
    }
}

/**
 * Pick a region's icon: an emoji from the shared set or an imported image.
 * One tap picks, persists, and closes; a replaced image's file is cleaned
 * up by the repository.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegionIconDialog(
    current: String?,
    onPick: (String?) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) scope.launch {
            val imported = withContext(Dispatchers.IO) {
                ContextIcons.import(context, uri)
            }
            if (imported != null) onPick(imported)
        }
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Region icon") },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    regionIconChoices.forEach { choice ->
                        Text(
                            choice,
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier
                                .background(
                                    if (current == choice) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        Color.Transparent
                                    },
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { onPick(choice) }
                                .padding(6.dp)
                        )
                    }
                }
                Row(modifier = Modifier.padding(top = 8.dp)) {
                    TextButton(onClick = {
                        imagePicker.launch(
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        )
                    }) { Text("Choose image…") }
                    if (current != null) {
                        TextButton(onClick = { onPick(null) }) { Text("Remove icon") }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
private fun IconGrid(
    items: List<ItemEntity>,
    viewModel: HomeViewModel,
    onItemLongPress: (ItemEntity) -> Unit,
    menuItemId: Long? = null,
    onCloseMenu: () -> Unit = {},
    firstItemFocus: FocusRequester? = null
) {
    val iconSize = iconSizeFor(items.size)
    val cellWidth = (iconSize + 20.dp).coerceAtLeast(64.dp)

    // Deterministic column count from the screen width; avoids subcompose
    // layouts, which can't sit inside scrollable accordion sections.
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val cardWidth = screenWidth - 28.dp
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
