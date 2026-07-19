package blue.steen.categoryshortcutlauncher.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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

/** Extra top-level actions provided by the host activity (existing Java flows). */
data class HomeMenuActions(
    val onSearchShortcuts: () -> Unit,
    val onChangeLauncher: () -> Unit
)

@Composable
fun LauncherTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
fun HomeScreen(viewModel: HomeViewModel, menuActions: HomeMenuActions) {
    LauncherTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                TopBar(viewModel, menuActions)
                RegionList(viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(viewModel: HomeViewModel, menuActions: HomeMenuActions) {
    val query by viewModel.query.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var newRegionDialog by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = viewModel::setQuery,
            modifier = Modifier.weight(1f),
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text("Filter apps") },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    TextButton(onClick = { viewModel.setQuery("") }) { Text("Clear") }
                }
            } else null
        )
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Menu")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("New region") },
                    onClick = { menuOpen = false; newRegionDialog = true }
                )
                DropdownMenuItem(
                    text = { Text("Search shortcuts") },
                    onClick = { menuOpen = false; menuActions.onSearchShortcuts() }
                )
                DropdownMenuItem(
                    text = { Text("Change default launcher") },
                    onClick = { menuOpen = false; menuActions.onChangeLauncher() }
                )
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

@Composable
private fun RegionList(viewModel: HomeViewModel) {
    val regions by viewModel.regions.collectAsState()
    var menuItem by remember { mutableStateOf<ItemEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 24.dp)
    ) {
        items(items = regions, key = { it.region.id }) { regionUi ->
            RegionSection(
                regionUi = regionUi,
                viewModel = viewModel,
                onItemLongPress = { menuItem = it }
            )
        }
    }

    menuItem?.let { item ->
        ItemMenuDialog(item = item, viewModel = viewModel, onDismiss = { menuItem = null })
    }
}

/** Icon size shrinks as the region grows, but never below a comfortably tappable floor. */
private fun iconSizeFor(count: Int): Dp = when {
    count <= 6 -> 84.dp
    count <= 12 -> 72.dp
    count <= 24 -> 60.dp
    else -> 48.dp
}

@Composable
private fun RegionSection(
    regionUi: HomeViewModel.RegionUi,
    viewModel: HomeViewModel,
    onItemLongPress: (ItemEntity) -> Unit
) {
    val region = regionUi.region
    var headerMenu by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = region.label,
                style = MaterialTheme.typography.titleMedium,
                color = if (region.kind == RegionKind.HIDDEN)
                    MaterialTheme.colorScheme.outline
                else
                    MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = regionUi.items.size.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline
            )
            Box {
                IconButton(onClick = { headerMenu = true }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "Region menu",
                        tint = MaterialTheme.colorScheme.outline
                    )
                }
                DropdownMenu(expanded = headerMenu, onDismissRequest = { headerMenu = false }) {
                    if (region.kind != RegionKind.HIDDEN) {
                        DropdownMenuItem(
                            text = { Text("Move up") },
                            onClick = { headerMenu = false; viewModel.shiftRegion(region, up = true) }
                        )
                        DropdownMenuItem(
                            text = { Text("Move down") },
                            onClick = { headerMenu = false; viewModel.shiftRegion(region, up = false) }
                        )
                    }
                    if (viewModel.canRename(region)) {
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            onClick = { headerMenu = false; renameDialog = true }
                        )
                    }
                }
            }
        }
        IconGrid(regionUi.items, viewModel, onItemLongPress)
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
    viewModel: HomeViewModel,
    onItemLongPress: (ItemEntity) -> Unit
) {
    val iconSize = iconSizeFor(items.size)
    val cellWidth = iconSize + 20.dp
    val minCellWidth = if (cellWidth < 64.dp) 64.dp else cellWidth

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = (maxWidth / minCellWidth).toInt().coerceAtLeast(1)
        Column(modifier = Modifier.fillMaxWidth()) {
            items.chunked(columns).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start
                ) {
                    rowItems.forEach { item ->
                        Box(modifier = Modifier.weight(1f).padding(2.dp)) {
                            AppCell(item, iconSize, viewModel, onItemLongPress)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppCell(
    item: ItemEntity,
    iconSize: Dp,
    viewModel: HomeViewModel,
    onItemLongPress: (ItemEntity) -> Unit
) {
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.id, item.packageName) {
        value = viewModel.iconFor(item)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { viewModel.launch(item) },
                onLongClick = { onItemLongPress(item) }
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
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
        Text(
            text = item.label,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
        )
    }
}

@Composable
private fun ItemMenuDialog(item: ItemEntity, viewModel: HomeViewModel, onDismiss: () -> Unit) {
    val allRegions by viewModel.allRegions.collectAsState()
    var moveMode by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                if (!moveMode) {
                    DialogAction("Move to…") { moveMode = true }
                    if (allRegions.firstOrNull { it.id == item.regionId }?.kind != RegionKind.HIDDEN) {
                        DialogAction("Hide") { viewModel.hideItem(item); onDismiss() }
                    }
                    if (item.kind == ItemKind.SHORTCUT) {
                        DialogAction("Remove pinned shortcut") { viewModel.removeItem(item); onDismiss() }
                    }
                    if (item.kind == ItemKind.APP) {
                        DialogAction("App info") { viewModel.openAppInfo(item); onDismiss() }
                    }
                } else {
                    allRegions
                        .filter { it.id != item.regionId }
                        .forEach { region ->
                            DialogAction(region.label) {
                                viewModel.moveItem(item, region.id)
                                onDismiss()
                            }
                        }
                }
            }
        }
    )
}

@Composable
private fun DialogAction(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp)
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
