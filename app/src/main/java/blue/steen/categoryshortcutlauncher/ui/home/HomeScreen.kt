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
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.steen.categoryshortcutlauncher.data.IconPacks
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

/** Emoji choices for a region's strip icon. */
private val regionIconChoices = listOf(
    "🎮", "🎵", "🎬", "🛠️", "⚙️", "💬", "🛒", "💼",
    "🌐", "⭐", "❤️", "🏠", "📚", "✈️", "🚗", "💰",
    "🧪", "🎨", "🎧", "⚡", "🔒", "👤", "🌙", "🐢"
)

@Composable
fun LauncherTheme(content: @Composable () -> Unit) {
    // Light translucent chrome over the wallpaper.
    MaterialTheme(colorScheme = lightColorScheme(), content = content)
}

/**
 * The homescreen: a strip of section tabs on one edge (configurable), the
 * selected section's icons filling the remaining area directly over the
 * wallpaper, and the search bar at the bottom.
 */
@Composable
fun HomeScreen(viewModel: HomeViewModel, menuActions: HomeMenuActions) {
    LauncherTheme {
        val firstIconFocus = remember { FocusRequester() }
        val edge by viewModel.stripEdge.collectAsState()
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            if (edge == "top") RegionStrip(viewModel, horizontal = true)
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (edge == "left") RegionStrip(viewModel, horizontal = false)
                IconArea(
                    viewModel = viewModel,
                    firstIconFocus = firstIconFocus,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                if (edge == "right") RegionStrip(viewModel, horizontal = false)
            }
            if (edge == "bottom") RegionStrip(viewModel, horizontal = true)
            SearchBar(viewModel, menuActions, firstIconFocus)
        }
    }
}

@Composable
private fun cardColor(): Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)

@Composable
private fun cardBorder(): BorderStroke =
    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

/** The region actually shown in the icon area: the selection, else the first. */
private fun effectiveRegion(
    regions: List<HomeViewModel.RegionUi>,
    selectedId: Long?
): HomeViewModel.RegionUi? =
    regions.firstOrNull { it.region.id == selectedId } ?: regions.firstOrNull()

/**
 * The section tabs: every populated region as an icon + title chip. Tapping
 * selects; long-pressing opens the region's menu (rename, icon, reorder,
 * delete); dropping a dragged app on a chip moves it into that region.
 */
@Composable
private fun RegionStrip(viewModel: HomeViewModel, horizontal: Boolean) {
    val regions by viewModel.regions.collectAsState()
    val selectedId by viewModel.selectedRegion.collectAsState()
    val shown = effectiveRegion(regions, selectedId)?.region?.id

    if (horizontal) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(regions, key = { it.region.id }) { regionUi ->
                RegionChip(regionUi, regionUi.region.id == shown, viewModel, horizontal)
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 88.dp)
                .padding(horizontal = 2.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(regions, key = { it.region.id }) { regionUi ->
                RegionChip(regionUi, regionUi.region.id == shown, viewModel, horizontal)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RegionChip(
    regionUi: HomeViewModel.RegionUi,
    selected: Boolean,
    viewModel: HomeViewModel,
    horizontal: Boolean
) {
    val region = regionUi.region
    var menu by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var iconDialog by remember { mutableStateOf(false) }
    var dropHighlight by remember { mutableStateOf(false) }
    val currentRegionId by rememberUpdatedState(region.id)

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
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropHighlight = false
                val clip = event.toAndroidDragEvent().clipData ?: return false
                if (clip.itemCount == 0 ||
                    clip.description.label?.toString() != CLIP_ITEM
                ) {
                    return false
                }
                val id = clip.getItemAt(0).text?.toString()?.toLongOrNull() ?: return false
                viewModel.moveItemById(id, currentRegionId)
                return true
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = when {
            dropHighlight -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
            selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
            else -> cardColor()
        },
        border = if (dropHighlight) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            cardBorder()
        },
        modifier = Modifier
            .then(if (horizontal) Modifier else Modifier.fillMaxWidth())
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event ->
                    event.mimeTypes().contains(ClipDescription.MIMETYPE_TEXT_PLAIN)
                },
                target = dropTarget
            )
    ) {
        Box {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .combinedClickable(
                        onClick = { viewModel.selectRegion(region.id) },
                        onLongClick = { menu = true }
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .then(if (horizontal) Modifier.widthIn(min = 56.dp) else Modifier.fillMaxWidth())
            ) {
                Box {
                    RegionIconGlyph(region.icon, imageSize = 26.dp, fontSize = 20.sp)
                    if (region.icon == null) {
                        // No icon set: a lettered dot keeps the strip scannable.
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .background(
                                    MaterialTheme.colorScheme.secondaryContainer,
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                region.label.take(1).uppercase(),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    if (regionUi.items.any { it.isNew }) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(8.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape)
                        )
                    }
                }
                Text(
                    region.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (region.kind == RegionKind.HIDDEN) {
                        MaterialTheme.colorScheme.outline
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (viewModel.canRename(region)) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = { menu = false; renameDialog = true }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Edit icon") },
                    onClick = { menu = false; iconDialog = true }
                )
                if (region.kind != RegionKind.HIDDEN) {
                    DropdownMenuItem(
                        text = { Text(if (horizontal) "Move left" else "Move up") },
                        onClick = { menu = false; viewModel.shiftRegion(region, up = true) }
                    )
                    DropdownMenuItem(
                        text = { Text(if (horizontal) "Move right" else "Move down") },
                        onClick = { menu = false; viewModel.shiftRegion(region, up = false) }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete region") },
                        onClick = { menu = false; viewModel.deleteRegion(region) }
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
 * The selected section's icons (or the search results), directly over the
 * wallpaper — no card behind them. The grid is anchored at the BOTTOM and
 * fills upward, so the first icons sit under the thumb. Dropping a dragged
 * icon back here opens its menu.
 */
@Composable
private fun IconArea(
    viewModel: HomeViewModel,
    firstIconFocus: FocusRequester,
    modifier: Modifier = Modifier
) {
    val regions by viewModel.regions.collectAsState()
    val selectedId by viewModel.selectedRegion.collectAsState()
    val results by viewModel.searchResults.collectAsState()
    val query by viewModel.query.collectAsState()
    val searching = query.isNotBlank()
    var menuItem by remember { mutableStateOf<ItemEntity?>(null) }
    val itemsById = remember(regions) {
        regions.flatMap { it.items }.associateBy { it.id }
    }
    // The target object is remembered once; it must read the live map, not
    // the (empty) one captured at first composition — the stale capture is
    // what silently killed the drop-for-menu.
    val currentItemsById by rememberUpdatedState(itemsById)

    val shown = effectiveRegion(regions, selectedId)
    val items = if (searching) results else shown?.items.orEmpty()

    val areaTarget = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val clip = event.toAndroidDragEvent().clipData ?: return false
                if (clip.itemCount == 0 ||
                    clip.description.label?.toString() != CLIP_ITEM
                ) {
                    return false
                }
                val id = clip.getItemAt(0).text?.toString()?.toLongOrNull() ?: return false
                // Released where it started: show the item's menu.
                currentItemsById[id]?.let { menuItem = it }
                return true
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier.dragAndDropTarget(
            shouldStartDragAndDrop = { event ->
                event.mimeTypes().contains(ClipDescription.MIMETYPE_TEXT_PLAIN)
            },
            target = areaTarget
        )
    ) {
        val iconSizeDp by viewModel.iconSizeDp.collectAsState()
        val iconSize = iconSizeDp.dp
        val cellWidth = iconSize + 20.dp
        val columns = ((maxWidth - 12.dp) / cellWidth).toInt().coerceAtLeast(1)
        val rows = remember(items, columns) { items.chunked(columns) }
        val firstItemId = items.firstOrNull()?.id
        val listState = rememberLazyListState()
        // A fresh section or query always starts at its beginning — a stale
        // offset from taller content would leave the results parked
        // outside the viewport (the "se"→"set" vanishing-results bug).
        LaunchedEffect(shown?.region?.id, query) { listState.scrollToItem(0) }
        LazyColumn(
            state = listState,
            // Bottom-up: the list anchors at the bottom edge and the first
            // row is the closest to the search bar.
            reverseLayout = true,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            if (searching && items.isEmpty()) {
                item(key = "no-match") {
                    Text(
                        "No apps match",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            items(rows.size, key = { it }) { rowIndex ->
                val rowItems = rows[rowIndex]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start
                ) {
                    rowItems.forEach { item ->
                        Box(modifier = Modifier.weight(1f).padding(2.dp)) {
                            AppCell(
                                item, iconSize, viewModel,
                                menuOpen = item.id == menuItem?.id,
                                onCloseMenu = { menuItem = null },
                                focusRequester = if (item.id == firstItemId) {
                                    firstIconFocus
                                } else {
                                    null
                                }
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
}

@Composable
private fun SearchBar(
    viewModel: HomeViewModel,
    menuActions: HomeMenuActions,
    firstIconFocus: FocusRequester
) {
    val query by viewModel.query.collectAsState()
    val stripEdge by viewModel.stripEdge.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var newRegionDialog by remember { mutableStateOf(false) }
    var stripDialog by remember { mutableStateOf(false) }
    var resizeDialog by remember { mutableStateOf(false) }
    var rotationDialog by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusTick by viewModel.searchFocusRequests.collectAsState()

    // Only a tick that arrives WHILE this screen is up focuses the field
    // (hardware type-ahead). The counter itself persists in the view model,
    // so acting on its absolute value re-focused the search box on every
    // return to the homescreen.
    var seenFocusTick by remember { mutableStateOf(focusTick) }
    LaunchedEffect(focusTick) {
        if (focusTick > seenFocusTick) focusRequester.requestFocus()
        seenFocusTick = focusTick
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
                        text = { Text("Section strip position") },
                        onClick = { menuOpen = false; stripDialog = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Resize icons") },
                        onClick = { menuOpen = false; resizeDialog = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Set wallpaper") },
                        onClick = { menuOpen = false; menuActions.onSetWallpaper() }
                    )
                    DropdownMenuItem(
                        text = { Text("Wallpaper rotation") },
                        onClick = { menuOpen = false; rotationDialog = true }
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

    if (rotationDialog) {
        WallpaperRotationDialog(
            viewModel = viewModel,
            onDismiss = { rotationDialog = false }
        )
    }

    if (resizeDialog) {
        val iconSizeDp by viewModel.iconSizeDp.collectAsState()
        AlertDialog(
            onDismissRequest = { resizeDialog = false },
            title = { Text("Icon size") },
            text = {
                Column {
                    Text(
                        "$iconSizeDp dp — the grid behind updates live",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = iconSizeDp.toFloat(),
                        onValueChange = { viewModel.setIconSizeDp(it.toInt()) },
                        valueRange = 36f..96f
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { resizeDialog = false }) { Text("Done") }
            }
        )
    }

    if (stripDialog) {
        AlertDialog(
            onDismissRequest = { stripDialog = false },
            title = { Text("Section strip position") },
            text = {
                Column {
                    listOf(
                        "left" to "Left",
                        "right" to "Right",
                        "top" to "Top",
                        "bottom" to "Bottom"
                    ).forEach { (value, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setStripEdge(value)
                                    stripDialog = false
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(
                                selected = stripEdge == value,
                                onClick = {
                                    viewModel.setStripEdge(value)
                                    stripDialog = false
                                }
                            )
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { stripDialog = false }) { Text("Close") }
            }
        )
    }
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
    var packDialog by remember { mutableStateOf(false) }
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
    if (packDialog) {
        IconPackDialog(
            onPick = { spec ->
                packDialog = false
                onPick(spec)
            },
            onCancel = { packDialog = false }
        )
        return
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
                FlowRow(modifier = Modifier.padding(top = 8.dp)) {
                    TextButton(onClick = {
                        imagePicker.launch(
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        )
                    }) { Text("Choose image…") }
                    TextButton(onClick = { packDialog = true }) { Text("From icon pack…") }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
@Suppress("DEPRECATION")
private fun AppCell(
    item: ItemEntity,
    iconSize: Dp,
    viewModel: HomeViewModel,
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
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = { viewModel.launch(currentItem) })
            // Long-press starts a drag; dropping back into the icon area
            // opens the item menu (see IconArea's drop target). Two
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
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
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
        // Icons sit directly on the wallpaper now, so labels are white
        // with a soft shadow (the classic launcher treatment).
        Text(
            text = item.label,
            fontSize = 11.sp,
            color = Color.White,
            style = TextStyle(
                shadow = Shadow(
                    color = Color(0xCC000000),
                    offset = Offset(0f, 1f),
                    blurRadius = 4f
                )
            ),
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

/**
 * Configure intermittent wallpapers from a public Pinterest board: paste
 * a board (or pin) link, choose how often, and the system wallpaper
 * rotates through the board's recent pins.
 */
@Composable
private fun WallpaperRotationDialog(
    viewModel: HomeViewModel,
    onDismiss: () -> Unit
) {
    val config by viewModel.wallpaperRotation.collectAsState()
    var url by remember { mutableStateOf(config.boardUrl) }
    var enabled by remember { mutableStateOf(config.enabled) }
    var interval by remember { mutableStateOf(config.intervalMinutes) }
    var applyToLock by remember { mutableStateOf(config.applyToLock) }
    var wifiOnly by remember { mutableStateOf(config.wifiOnly) }

    fun current() = config.copy(
        boardUrl = url.trim(),
        enabled = enabled,
        intervalMinutes = interval,
        applyToLock = applyToLock,
        wifiOnly = wifiOnly
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wallpaper rotation") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    singleLine = true,
                    label = { Text("Pinterest board or pin link") },
                    placeholder = { Text("pinterest.com/user/board") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (config.boardPath.isNotBlank()) {
                    Text(
                        "Board: ${config.boardPath} — rotates through its " +
                            "~25 most recent pins",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Text("Rotate automatically", modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                if (enabled) {
                    listOf(
                        60 to "Every hour",
                        180 to "Every 3 hours",
                        360 to "Every 6 hours",
                        1440 to "Once a day"
                    ).forEach { (minutes, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { interval = minutes }
                        ) {
                            RadioButton(
                                selected = interval == minutes,
                                onClick = { interval = minutes }
                            )
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                ) {
                    Text("Also set the lock screen", modifier = Modifier.weight(1f))
                    Switch(checked = applyToLock, onCheckedChange = { applyToLock = it })
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Wi-Fi only", modifier = Modifier.weight(1f))
                    Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                }
                TextButton(
                    enabled = url.isNotBlank(),
                    onClick = {
                        viewModel.saveWallpaperRotation(current())
                        viewModel.rotateWallpaperNow()
                    }
                ) { Text("Rotate now") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                viewModel.saveWallpaperRotation(current())
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/**
 * Browse locally installed icon packs: pick a pack, search its catalog,
 * tap an icon. The chosen drawable is copied into the app's own icon
 * store, so the pack can be uninstalled afterward without breaking it.
 */
@Composable
private fun IconPackDialog(
    onPick: (String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val packs by produceState(emptyList<IconPacks.Pack>()) {
        value = withContext(Dispatchers.IO) { IconPacks.installedPacks(context) }
    }
    var chosen by remember { mutableStateOf<IconPacks.Pack?>(null) }
    var names by remember { mutableStateOf<List<String>>(emptyList()) }
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(chosen) {
        names = chosen?.let {
            withContext(Dispatchers.IO) { IconPacks.iconNames(context, it.packageName) }
        }.orEmpty()
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(chosen?.label ?: "Icon packs") },
        text = {
            val pack = chosen
            if (pack == null) {
                if (packs.isEmpty()) {
                    Text(
                        "No icon packs installed. Icon packs from the Play " +
                            "Store (ADW/Nova-compatible) show up here."
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(packs, key = { it.packageName }) { p ->
                            Text(
                                p.label,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { chosen = p }
                                    .padding(vertical = 12.dp)
                            )
                        }
                    }
                }
            } else {
                Column {
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        singleLine = true,
                        placeholder = { Text("Search icons") },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
                    )
                    val shownNames = remember(names, filter) {
                        val q = filter.trim().replace(' ', '_')
                        if (q.isBlank()) names
                        else names.filter { it.contains(q, ignoreCase = true) }
                    }
                    Text(
                        "${shownNames.size} icons",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.outline
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(56.dp),
                        modifier = Modifier.fillMaxWidth().height(320.dp)
                    ) {
                        items(shownNames.size, key = { shownNames[it] }) { index ->
                            val name = shownNames[index]
                            val bmp by produceState<ImageBitmap?>(
                                null, name, pack.packageName
                            ) {
                                value = withContext(Dispatchers.IO) {
                                    IconPacks.loadIcon(context, pack.packageName, name)
                                        ?.asImageBitmap()
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    // A faint dark backing so white-line
                                    // packs stay visible on the dialog.
                                    .background(Color(0x40000000))
                                    .clickable {
                                        scope.launch {
                                            val spec = withContext(Dispatchers.IO) {
                                                IconPacks.loadIcon(
                                                    context, pack.packageName, name
                                                )?.let {
                                                    ContextIcons.importBitmap(context, it)
                                                }
                                            }
                                            if (spec != null) onPick(spec)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                bmp?.let {
                                    Image(
                                        bitmap = it,
                                        contentDescription = name,
                                        modifier = Modifier.size(44.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { if (chosen != null) chosen = null else onCancel() }) {
                Text(if (chosen != null) "Back" else "Cancel")
            }
        }
    )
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
