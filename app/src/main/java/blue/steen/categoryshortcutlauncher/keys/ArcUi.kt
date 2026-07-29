package blue.steen.categoryshortcutlauncher.keys

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Arrow glyphs for the compass slots (0=N .. 7=NW). */
val SLOT_ARROWS = arrayOf("↑", "↗", "→", "↘", "↓", "↙", "←", "↖")

/**
 * [prefix] followed by the slot's direction arrow, with the arrow bold and
 * enlarged — the direction is the primary information wherever it appears.
 */
fun arcSlotText(prefix: String, slot: Int): AnnotatedString = buildAnnotatedString {
    append(prefix)
    append(" ")
    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 1.5.em)) {
        append(SLOT_ARROWS[slot])
    }
}

/**
 * What one slot shows in the compass picker. The cell renders an icon:
 * [icon] (the shortcut's own emoji/image, or its target context's) wins,
 * else the first of [actions] resolves one (app icon for launches, the
 * catalog glyph otherwise); [label] is the fallback when no icon applies
 * (and the content description).
 */
data class ArcSlotDisplay(
    val label: String,
    val actions: List<BindingActionEntity> = emptyList(),
    val icon: String? = null
)

/**
 * The definable (west) half of an arc, laid out as an actual arc: the five
 * reachable slots — N, NW, W, SW, S — sit at their true compass angles
 * around a pivot on the right, mirroring the runtime menu. The east half is
 * intentionally omitted (unreachable when dragging in from the right edge;
 * the left edge mirrors these).
 *
 * Drawn at the arc's real dimensions — [radiusDp] is the configured arc
 * size, and [startDistanceDp] places a line east of the pivot showing
 * where the screen edge sits — so adjusting either shows the true result.
 * Shrinks uniformly only when the dialog is narrower than the real size.
 */
@Composable
fun ArcSlotCompass(
    slots: Map<Int, ArcSlotDisplay>,
    onSlot: (Int) -> Unit,
    modifier: Modifier = Modifier,
    radiusDp: Int = 150,
    startDistanceDp: Int = 0
) {
    val order = intArrayOf(0, 7, 6, 5, 4) // N, NW, W, SW, S
    BoxWithConstraints(modifier = modifier) {
        // Runtime pill diameter (2 × 38dp), so the preview is the real thing.
        val cellBase = 76.dp
        val margin = 4.dp
        val naturalWidth = radiusDp.dp + cellBase + margin * 2 + startDistanceDp.dp
        val naturalHeight = radiusDp.dp * 2 + cellBase + margin * 2
        val scale = if (maxWidth < naturalWidth) maxWidth / naturalWidth else 1f
        val widthDp = naturalWidth * scale
        val heightDp = naturalHeight * scale
        val cell = cellBase * scale
        val radius = radiusDp.dp * scale
        val startDistance = startDistanceDp.dp * scale
        val pivotX = margin * scale + cell / 2 + radius
        val pivotY = heightDp / 2
        val iconSize = 30.dp * scale
        val arcColor = MaterialTheme.colorScheme.outlineVariant
        val density = LocalDensity.current

        Box(modifier = Modifier.width(widthDp).height(heightDp)) {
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
                if (startDistanceDp > 0) {
                    // Where the screen edge sits relative to the center.
                    val ex = cx + with(density) { startDistance.toPx() }
                    drawLine(
                        color = arcColor,
                        start = Offset(ex, 0f),
                        end = Offset(ex, size.height),
                        strokeWidth = with(density) { 3.dp.toPx() }
                    )
                }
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
                        iconSize = iconSize,
                        onClick = { onSlot(slot) }
                    )
                }
            }
        }
    }
}

/**
 * One compass slot, drawn as the pill will actually appear at runtime:
 * white pill, icon above the label, a second ring on containers. Empty
 * slots are a ghost outline with a + so they read as "assignable".
 */
@Composable
private fun ArcSlotCell(
    slot: Int,
    display: ArcSlotDisplay?,
    iconSize: Dp,
    onClick: () -> Unit
) {
    if (display == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Add,
                contentDescription = "Add to ${SLOT_ARROWS[slot]}",
                tint = MaterialTheme.colorScheme.outlineVariant
            )
        }
        return
    }
    // The runtime overlay's palette, verbatim (ArcOverlayController.ArcView).
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onClick)
            .background(Color(0xF7FFFFFF), CircleShape)
            .border(1.dp, Color(0x33000000), CircleShape)
    ) {
        if (display.actions.any { it.actionType == KeyActionType.SHOW_ARC }) {
            // Arc-opening shortcuts get a second ring: "there's more
            // behind this".
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(3.dp)
                    .border(2.dp, Color(0xC06750A4), CircleShape)
            )
        }
        Column(
            modifier = Modifier.matchParentSize().padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            ArcSlotIcon(display, iconSize, labelFallback = false)
            if (display.label.isNotBlank()) {
                Text(
                    display.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF1D1B20),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * The shortcut's icon: its own emoji/image (or its context's) first, the
 * real app icon for launches, the catalog glyph for other actions, the
 * label text as a last resort.
 */
@Composable
private fun ArcSlotIcon(
    display: ArcSlotDisplay,
    iconSize: Dp = 30.dp,
    labelFallback: Boolean = true
) {
    val first = display.actions.firstOrNull()
    val context = LocalContext.current
    val pkg = first?.targetPackage
    val cls = first?.targetClass
    when {
        display.icon != null -> {
            val spec = display.icon
            if (ContextIcons.isFile(spec)) {
                val bmp by produceState<ImageBitmap?>(null, spec) {
                    value = withContext(Dispatchers.IO) {
                        ContextIcons.bitmapFor(context, spec)?.asImageBitmap()
                    }
                }
                val icon = bmp
                if (icon != null) {
                    Image(
                        bitmap = icon,
                        contentDescription = display.label,
                        modifier = Modifier.size(iconSize).clip(CircleShape)
                    )
                } else if (labelFallback) {
                    ArcSlotFallbackLabel(display.label)
                }
            } else {
                Text(spec, style = MaterialTheme.typography.titleLarge)
            }
        }
        first?.actionType == KeyActionType.LAUNCH && pkg != null && cls != null -> {
            val bmp by produceState<ImageBitmap?>(null, pkg, cls) {
                value = withContext(Dispatchers.IO) {
                    try {
                        LauncherRepository.get(context).inventory.appIcon(pkg, cls)
                    } catch (e: Exception) {
                        null
                    }
                }
            }
            val icon = bmp
            if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = display.label,
                    modifier = Modifier.size(iconSize)
                )
            } else if (labelFallback) {
                ArcSlotFallbackLabel(display.label)
            }
        }
        first != null -> {
            val vector = ActionCatalog.defFor(first.actionType)?.icon
            if (vector != null) {
                Icon(
                    vector,
                    contentDescription = display.label,
                    modifier = Modifier.size(iconSize - 2.dp),
                    // Fixed dark: it sits on the pill's white, in any theme.
                    tint = Color(0xFF49454F)
                )
            } else if (labelFallback) {
                ArcSlotFallbackLabel(display.label)
            }
        }
        labelFallback && display.label.isNotBlank() ->
            ArcSlotFallbackLabel(display.label)
    }
}

@Composable
private fun ArcSlotFallbackLabel(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        textAlign = TextAlign.Center,
        overflow = TextOverflow.Ellipsis
    )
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
    titleAction: (@Composable () -> Unit)? = null,
    radiusDp: Int = 150,
    startDistanceDp: Int = 0,
    bottomContent: (@Composable () -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title)
                titleAction?.invoke()
            }
        },
        text = {
            Column {
                ArcSlotCompass(
                    slots = slots,
                    onSlot = onSlot,
                    radiusDp = radiusDp,
                    startDistanceDp = startDistanceDp
                )
                bottomContent?.invoke()
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
