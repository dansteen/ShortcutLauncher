package blue.steen.categoryshortcutlauncher.keys

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Arrow glyphs for the compass slots (0=N .. 7=NW). */
val SLOT_ARROWS = arrayOf("↑", "↗", "→", "↘", "↓", "↙", "←", "↖")

/** What one slot shows in the compass picker. */
data class ArcSlotDisplay(
    val label: String,
    val childArcName: String? = null
)

/**
 * The definable (west) half of an arc, laid out as an actual arc: the five
 * reachable slots — N, NW, W, SW, S — sit at their true compass angles
 * around a pivot on the right, mirroring the runtime menu. The east half is
 * intentionally omitted (unreachable when dragging in from the right edge;
 * the left edge mirrors these).
 */
@Composable
fun ArcSlotCompass(
    slots: Map<Int, ArcSlotDisplay>,
    onSlot: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val order = intArrayOf(0, 7, 6, 5, 4) // N, NW, W, SW, S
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
        order.forEach { slot ->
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
                    display = slots[slot],
                    onClick = { onSlot(slot) }
                )
            }
        }
    }
}

@Composable
private fun ArcSlotCell(
    slot: Int,
    display: ArcSlotDisplay?,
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
                if (display != null) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface,
                CircleShape
            )
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            SLOT_ARROWS[slot],
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline
        )
        if (display != null) {
            Text(
                display.label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis
            )
            display.childArcName?.let { name ->
                Text(
                    "→ $name",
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
 * The compass as a popup: tap a slot to pick it. Used by the arc editor
 * (tap an arc in the list) and by the shortcut editor's add-to-arc flow,
 * so choosing a slot always looks like the arc it configures.
 */
@Composable
fun ArcSlotPickerDialog(
    title: String,
    slots: Map<Int, ArcSlotDisplay>,
    onSlot: (Int) -> Unit,
    onDismiss: () -> Unit,
    titleAction: (@Composable () -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title)
                titleAction?.invoke()
            }
        },
        text = { ArcSlotCompass(slots = slots, onSlot = onSlot) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
