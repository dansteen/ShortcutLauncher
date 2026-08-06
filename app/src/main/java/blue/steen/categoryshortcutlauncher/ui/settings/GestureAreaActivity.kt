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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.keys.GestureEditorDialog
import blue.steen.categoryshortcutlauncher.keys.GestureEntity
import blue.steen.categoryshortcutlauncher.keys.GestureThumbnail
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

            // Wraps on narrow (phone) screens instead of overflowing.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Right edge")
                    Switch(
                        checked = config.rightEdge,
                        onCheckedChange = { update(config.copy(rightEdge = it)) }
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Left edge")
                    Switch(
                        checked = config.leftEdge,
                        onCheckedChange = { update(config.copy(leftEdge = it)) }
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Match mirrored")
                    Switch(
                        checked = config.matchMirrored,
                        onCheckedChange = { update(config.copy(matchMirrored = it)) }
                    )
                }
            }
            if (!config.leftEdge && !config.rightEdge) {
                Text(
                    "Both edges off — gesture shortcuts are disabled.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                Text(
                    "Hide while a physical keyboard is connected",
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = config.hideWithKeyboard,
                    onCheckedChange = { update(config.copy(hideWithKeyboard = it)) }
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
}
