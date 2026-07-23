package blue.steen.categoryshortcutlauncher.keys

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Tiny polyline preview of a stored (normalized) gesture. */
@Composable
fun GestureThumbnail(gesture: String, size: Dp) {
    val points = remember(gesture) { GestureGlyphs.deserialize(gesture) }
    if (points.size < 2) return
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier = Modifier.size(size)) {
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val span = maxOf(maxX - minX, maxY - minY, 1f)
        val scale = (this.size.minDimension * 0.9f) / span
        val offsetX = (this.size.width - (maxX - minX) * scale) / 2f
        val offsetY = (this.size.height - (maxY - minY) * scale) / 2f
        val path = Path()
        points.forEachIndexed { i, p ->
            val x = (p.x - minX) * scale + offsetX
            val y = (p.y - minY) * scale + offsetY
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path,
            color = color,
            style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Create or edit a library gesture. Recording uses the REAL runtime path:
 * while this dialog is open the service is in capture mode, so a stroke
 * drawn from an edge handle (full screen, exactly like firing) lands here
 * as the new template instead of being matched. The card is pinned to the
 * top of the screen to stay out of the drawing area, ignores outside taps
 * (a stroke can wander anywhere), and has a Test mode that scores strokes
 * against the captured glyph.
 */
@Composable
fun GestureEditorDialog(
    repo: KeyShortcutRepository,
    title: String,
    initialName: String,
    initialStroke: String?,
    /** Shortcut + context-name pairs for the attach section; null hides it. */
    shortcuts: List<Pair<KeyBindingEntity, String?>>? = null,
    initiallyAttached: Set<Long> = emptySet(),
    onSave: (String, String, Set<Long>) -> Unit,
    onCancel: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var stroke by remember { mutableStateOf(initialStroke) }
    var testing by remember { mutableStateOf(false) }
    var testScore by remember { mutableStateOf<Float?>(null) }
    var attached by remember { mutableStateOf(initiallyAttached) }

    DisposableEffect(Unit) {
        repo.setGestureCapture(true)
        onDispose { repo.setGestureCapture(false) }
    }
    LaunchedEffect(Unit) {
        repo.capturedStrokes.collect { captured ->
            if (testing) {
                stroke?.let { template ->
                    testScore = GestureGlyphs.compareStrokes(
                        captured, template, repo.gestureArea.value.matchMirrored
                    )
                }
            } else {
                stroke = captured
                testScore = null
            }
        }
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize().padding(top = 20.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth(0.92f)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Draw from an edge handle — the whole screen is the " +
                            "canvas. This card stays out of the way at the top.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("Name") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.padding(top = 10.dp)
                    ) {
                        SegmentedButton(
                            selected = !testing,
                            onClick = { testing = false },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) { Text("Draw") }
                        SegmentedButton(
                            selected = testing,
                            onClick = {
                                if (stroke != null) {
                                    testing = true
                                    testScore = null
                                }
                            },
                            enabled = stroke != null,
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) { Text("Test") }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 10.dp)
                    ) {
                        val current = stroke
                        if (current != null) {
                            GestureThumbnail(current, size = 72.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        if (!testing) {
                            Text(
                                if (current == null) {
                                    "Waiting for a stroke…"
                                } else {
                                    "Glyph captured — draw again to replace it"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (current == null) {
                                    MaterialTheme.colorScheme.outline
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                        } else {
                            val score = testScore
                            when {
                                score == null -> Text(
                                    "Draw from a handle to test this glyph",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.outline
                                )
                                score >= GestureGlyphs.MATCH_THRESHOLD -> Text(
                                    "Matched — ${(score * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                else -> Text(
                                    "No match — ${(score * 100).toInt()}%. " +
                                        "Switch to Draw to re-record.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                    if (shortcuts != null) {
                        Text(
                            "Applied to shortcuts",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)
                        )
                        if (shortcuts.isEmpty()) {
                            Text(
                                "No shortcuts exist yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        } else {
                            LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                                items(shortcuts, key = { it.first.id }) { (binding, contextName) ->
                                    val checked = binding.id in attached
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                attached = if (checked) {
                                                    attached - binding.id
                                                } else {
                                                    attached + binding.id
                                                }
                                            }
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { on ->
                                                attached = if (on) {
                                                    attached + binding.id
                                                } else {
                                                    attached - binding.id
                                                }
                                            }
                                        )
                                        Text(
                                            binding.label +
                                                (contextName?.let { " ($it)" } ?: ""),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    ) {
                        TextButton(onClick = onCancel) { Text("Cancel") }
                        TextButton(
                            enabled = name.isNotBlank() && stroke != null,
                            onClick = { stroke?.let { onSave(name.trim(), it, attached) } }
                        ) { Text("Save") }
                    }
                }
            }
        }
    }
}

/** Pick a library gesture for a shortcut (or jump to creating one). */
@Composable
fun GesturePickDialog(
    gestures: List<GestureEntity>,
    onPick: (Long) -> Unit,
    onNew: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Which gesture?") },
        text = {
            Column {
                if (gestures.isEmpty()) {
                    Text("No gestures yet — create the first one.")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(gestures, key = { it.id }) { g ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(g.id) }
                                    .padding(vertical = 10.dp)
                            ) {
                                GestureThumbnail(g.stroke, size = 36.dp)
                                Spacer(modifier = Modifier.width(16.dp))
                                Text(g.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onNew) { Text("New gesture…") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
