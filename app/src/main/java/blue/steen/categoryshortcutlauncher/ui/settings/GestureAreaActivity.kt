package blue.steen.categoryshortcutlauncher.ui.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.keys.GestureEditorDialog
import blue.steen.categoryshortcutlauncher.keys.GestureEntity
import blue.steen.categoryshortcutlauncher.keys.GestureThumbnail
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity
import blue.steen.categoryshortcutlauncher.keys.KeyShortcutRepository
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import kotlinx.coroutines.launch

/**
 * The gesture home: the draw-handle configuration on top (edges, position,
 * size, mirroring — applied live) and the gesture library below. Recording
 * happens through the real edge handles while the editor dialog is open,
 * so templates share runtime geometry.
 */
class GestureAreaActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    GestureAreaScreen()
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun GestureAreaScreen() {
        val repo = remember { KeyShortcutRepository.get(this) }
        val scope = rememberCoroutineScope()
        val gestures by repo.observeGestures().collectAsState(emptyList())
        val bindings by repo.observeBindings().collectAsState(emptyList())
        val contexts by repo.observeContexts().collectAsState(emptyList())
        val contextNames = remember(contexts) { contexts.associate { it.id to it.name } }
        val shortcutChoices = remember(bindings, contextNames) {
            bindings.sortedBy { it.label.lowercase() }
                .map { it to it.contextId?.let { id -> contextNames[id] } }
        }

        fun shortcutLabel(binding: blue.steen.categoryshortcutlauncher.keys.KeyBindingEntity) =
            binding.label + (binding.contextId?.let { id ->
                contextNames[id]?.let { " ($it)" }
            } ?: "")
        var config by remember { mutableStateOf(repo.gestureArea.value) }
        // Paint the live handles loud while this screen is up, so they can
        // be found and positioned against the real screen. Tied to
        // START/STOP, not composition: a home-press must un-highlight even
        // though the backgrounded activity keeps its composition.
        val highlightLifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(highlightLifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> repo.setGestureConfigHighlight(true)
                    Lifecycle.Event.ON_STOP -> repo.setGestureConfigHighlight(false)
                    else -> {}
                }
            }
            highlightLifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                highlightLifecycleOwner.lifecycle.removeObserver(observer)
                repo.setGestureConfigHighlight(false)
            }
        }
        var creating by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf<GestureEntity?>(null) }

        fun update(new: KeyShortcutRepository.GestureAreaConfig) {
            config = new
            repo.setGestureArea(new)
        }

        // One scrollable list: on a phone the config alone can fill the
        // screen, so the whole page scrolls rather than pinning the gesture
        // library into whatever height is left.
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            item(key = "config") {
                Column {
                    Text("Gesture area", style = MaterialTheme.typography.titleLarge)
            Text(
                "Drags starting on an edge handle draw a gesture. Changes " +
                    "apply immediately — watch the screen edges.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 8.dp)
            )

                    ToggleRow(
                        "Hide while a physical keyboard is connected",
                        config.hideWithKeyboard
                    ) { update(config.copy(hideWithKeyboard = it)) }
                    ToggleRow(
                        "Hide in fullscreen apps (video, games)",
                        config.hideInFullscreen
                    ) { update(config.copy(hideInFullscreen = it)) }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Trigger areas", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Each handle sits on an edge (Mirror puts it on both). Bind one to " +
                                    "contexts and it only recognizes those contexts' " +
                                    "gestures; unbound handles use the active context.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        TextButton(onClick = {
                            val last = config.triggers.lastOrNull()
                            update(config.copy(triggers = config.triggers + KeyShortcutRepository.GestureTrigger(
                                id = repo.newGestureTriggerId(),
                                side = if (last?.side == KeyShortcutRepository.GestureSide.RIGHT) {
                                    KeyShortcutRepository.GestureSide.LEFT
                                } else {
                                    KeyShortcutRepository.GestureSide.RIGHT
                                },
                                positionPercent = last?.positionPercent ?: 50,
                                lengthDp = last?.lengthDp ?: 140,
                                thicknessDp = last?.thicknessDp ?: 10,
                                contextIds = emptySet()
                            )))
                        }) { Text("Add area") }
                    }
                    if (config.triggers.isEmpty()) {
                        Text(
                            "No trigger areas — gesture shortcuts are disabled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            items(config.triggers, key = { "trigger-${it.id}" }) { trigger ->
                TriggerCard(
                    trigger = trigger,
                    index = config.triggers.indexOf(trigger),
                    contexts = contexts,
                    onChange = { changed ->
                        update(config.copy(triggers = config.triggers.map {
                            if (it.id == changed.id) changed else it
                        }))
                    },
                    onDelete = {
                        update(config.copy(triggers = config.triggers.filter { it.id != trigger.id }))
                    }
                )
            }

            item(key = "gestures-header") {
                Column {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Gestures", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Reusable glyphs — apply one to any shortcut; the same " +
                                    "glyph can do different things per context.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Button(onClick = { creating = true }) { Text("New gesture") }
                    }
                }
            }

            if (gestures.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No gestures yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 16.dp)
                    )
                }
            } else {
                items(gestures, key = { it.id }) { g ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { editing = g }
                            .padding(vertical = 8.dp)
                    ) {
                        GestureThumbnail(g.stroke, size = 40.dp)
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(g.name, style = MaterialTheme.typography.bodyLarge)
                            val users = bindings.filter { it.gestureId == g.id }
                            Text(
                                if (users.isEmpty()) "Not applied to any shortcut"
                                else users.joinToString { shortcutLabel(it) },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { scope.launch { repo.deleteGesture(g.id) } }) {
                            Icon(Icons.Filled.Close, contentDescription = "Delete gesture")
                        }
                    }
                }
            }
        }

        // Persist which shortcuts point at [gestureId]: attach the newly
        // checked, detach the unchecked.
        fun applyAttachments(gestureId: Long, attached: Set<Long>) {
            scope.launch {
                bindings.forEach { b ->
                    val shouldAttach = b.id in attached
                    if (shouldAttach && b.gestureId != gestureId) {
                        repo.setShortcutGesture(b.id, gestureId)
                    } else if (!shouldAttach && b.gestureId == gestureId) {
                        repo.setShortcutGesture(b.id, null)
                    }
                }
            }
        }

        if (creating) {
            GestureEditorDialog(
                repo = repo,
                title = "New gesture",
                initialName = "Gesture ${gestures.size + 1}",
                initialStroke = null,
                shortcuts = shortcutChoices,
                initiallyAttached = emptySet(),
                onSave = { name, stroke, attached ->
                    creating = false
                    scope.launch {
                        val id = repo.addGesture(name, stroke)
                        applyAttachments(id, attached)
                    }
                },
                onCancel = { creating = false }
            )
        }

        editing?.let { g ->
            GestureEditorDialog(
                repo = repo,
                title = "Edit gesture",
                initialName = g.name,
                initialStroke = g.stroke,
                shortcuts = shortcutChoices,
                initiallyAttached = bindings.filter { it.gestureId == g.id }
                    .map { it.id }.toSet(),
                onSave = { name, stroke, attached ->
                    editing = null
                    scope.launch {
                        repo.updateGesture(g.id, name, stroke)
                        applyAttachments(g.id, attached)
                    }
                },
                onCancel = { editing = null }
            )
        }
    }

    @Composable
    private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(label, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun TriggerCard(
        trigger: KeyShortcutRepository.GestureTrigger,
        index: Int,
        contexts: List<KeyContextEntity>,
        onChange: (KeyShortcutRepository.GestureTrigger) -> Unit,
        onDelete: () -> Unit
    ) {
        OutlinedCard(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Area ${index + 1}",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove area")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val sides = listOf(
                            KeyShortcutRepository.GestureSide.LEFT to "Left",
                            KeyShortcutRepository.GestureSide.RIGHT to "Right",
                            KeyShortcutRepository.GestureSide.MIRROR to "Mirror"
                        )
                        sides.forEachIndexed { i, (side, label) ->
                            SegmentedButton(
                                selected = trigger.side == side,
                                onClick = { onChange(trigger.copy(side = side)) },
                                shape = SegmentedButtonDefaults.itemShape(i, sides.size)
                            ) { Text(label) }
                        }
                    }
                }
                SliderGrid(
                    specs = listOf(
                        SliderSpec(
                            "Position — ${trigger.positionPercent}%",
                            trigger.positionPercent.toFloat(), 0f..100f
                        ) { onChange(trigger.copy(positionPercent = it.toInt())) },
                        SliderSpec(
                            "Length — ${trigger.lengthDp} dp",
                            trigger.lengthDp.toFloat(), 60f..480f
                        ) { onChange(trigger.copy(lengthDp = it.toInt())) },
                        SliderSpec(
                            "Thickness — ${trigger.thicknessDp} dp",
                            trigger.thicknessDp.toFloat(), 6f..48f
                        ) { onChange(trigger.copy(thicknessDp = it.toInt())) }
                    )
                )
                val unbound = trigger.contextIds.isEmpty() && !trigger.includeGlobal
                Text(
                    if (unbound) "Contexts — any (global + active)"
                    else "Contexts — only the selected",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = trigger.includeGlobal,
                        onClick = {
                            onChange(trigger.copy(includeGlobal = !trigger.includeGlobal))
                        },
                        label = { Text("Global") }
                    )
                    contexts.forEach { ctx ->
                            val selected = ctx.id in trigger.contextIds
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    onChange(trigger.copy(
                                        contextIds = if (selected) trigger.contextIds - ctx.id
                                        else trigger.contextIds + ctx.id
                                    ))
                                },
                            label = { Text(ctx.name) }
                        )
                    }
                }
            }
        }
    }
}
