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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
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
 * All eight compass slots of an arc, laid out as the arc actually appears
 * at runtime: pills at their true angles around the center, over the tinted
 * activation wedges the runtime draws for occupied directions. Shown
 * unmirrored (a right-edge / right-half opening); opening from the left
 * mirrors the whole thing left-right.
 *
 * Drawn at the arc's real dimensions — [radiusDp] is the configured arc
 * size, and [startDistanceDp] places a line east of the center showing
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
    BoxWithConstraints(modifier = modifier) {
        // Runtime pill diameter (2 × 38dp), so the preview is the real thing.
        val cellBase = 76.dp
        val margin = 4.dp
        val westExtent = radiusDp.dp + cellBase / 2 + margin
        val eastExtent = maxOf(radiusDp.dp + cellBase / 2, startDistanceDp.dp) + margin
        val naturalWidth = westExtent + eastExtent
        val naturalHeight = radiusDp.dp * 2 + cellBase + margin * 2
        val scale = if (maxWidth < naturalWidth) maxWidth / naturalWidth else 1f
        val widthDp = naturalWidth * scale
        val heightDp = naturalHeight * scale
        val cell = cellBase * scale
        val radius = radiusDp.dp * scale
        val startDistance = startDistanceDp.dp * scale
        val pivotX = westExtent * scale
        val pivotY = heightDp / 2
        val iconSize = 30.dp * scale
        val edgeColor = MaterialTheme.colorScheme.outlineVariant
        val density = LocalDensity.current

        Box(modifier = Modifier.width(widthDp).height(heightDp)) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val cx = with(density) { pivotX.toPx() }
                val cy = with(density) { pivotY.toPx() }
                // The runtime's activation area, verbatim: a tinted 45°
                // wedge from the dead zone to the pills' inner edge for
                // each occupied direction, dividers between neighbors,
                // and the center dot (ArcOverlayController.ArcView).
                val inner = with(density) { (22.dp * scale).toPx() }
                val outer = with(density) { ((radiusDp - 38).dp * scale).toPx() }
                if (outer > inner) {
                    val outerRect = Rect(cx - outer, cy - outer, cx + outer, cy + outer)
                    val innerRect = Rect(cx - inner, cy - inner, cx + inner, cy + inner)
                    val edges = HashSet<Int>()
                    slots.keys.filter { it in 0..7 }.forEach { slot ->
                        val startAngle = slot * 45f - 112.5f
                        val wedge = Path().apply {
                            arcTo(outerRect, startAngle, 45f, forceMoveTo = true)
                            arcTo(innerRect, startAngle + 45f, -45f, forceMoveTo = false)
                            close()
                        }
                        drawPath(wedge, Color(0x306750A4))
                        edges.add(slot * 45 - 113)
                        edges.add(slot * 45 - 68)
                    }
                    edges.forEach { edge ->
                        val radians = Math.toRadians(edge + 0.5)
                        val cos = Math.cos(radians).toFloat()
                        val sin = Math.sin(radians).toFloat()
                        drawLine(
                            color = Color(0x906750A4),
                            start = Offset(cx + inner * cos, cy + inner * sin),
                            end = Offset(cx + outer * cos, cy + outer * sin),
                            strokeWidth = with(density) { (1.5.dp * scale).toPx() }
                        )
                    }
                }
                drawCircle(
                    Color(0x906750A4),
                    radius = with(density) { (7.dp * scale).toPx() },
                    center = Offset(cx, cy)
                )
                if (startDistanceDp > 0) {
                    // Where the screen edge sits relative to the center.
                    val ex = cx + with(density) { startDistance.toPx() }
                    drawLine(
                        color = edgeColor,
                        start = Offset(ex, 0f),
                        end = Offset(ex, size.height),
                        strokeWidth = with(density) { 3.dp.toPx() }
                    )
                }
            }
            (0..7).forEach { slot ->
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
        first?.actionType == KeyActionType.APP_SHORTCUT &&
            ShortcutIcons.targetOf(first) != null -> {
            val target = ShortcutIcons.targetOf(first)!!
            val bmp by produceState<ImageBitmap?>(
                null, first.targetPackage, first.argument
            ) {
                value = withContext(Dispatchers.IO) {
                    (ShortcutIcons.resolve(context, target.first, target.second).icon
                        ?: ShortcutIcons.appIcon(context, target.first))
                        ?.asImageBitmap()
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
