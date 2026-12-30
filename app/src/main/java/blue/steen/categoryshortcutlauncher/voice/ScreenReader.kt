package blue.steen.categoryshortcutlauncher.voice

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** One readable node of the screen, already reduced to what the model is shown. */
data class NodeLine(
    val id: Int,
    val depth: Int,
    val role: String,
    val text: String = "",
    val description: String = "",
    val hint: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollForward: Boolean = false,
    val scrollBackward: Boolean = false,
    val checked: Boolean? = null,
    val focused: Boolean = false,
    val offscreen: Boolean = false,
    /** Rows x columns when the node is a table or list that reports its size. */
    val rows: Int = -1,
    val columns: Int = -1,
    /** Position inside a table or list, when the app reports it. */
    val row: Int = -1,
    val column: Int = -1,
    /** For a list or table only partly in view: the first and last rows that are (from 0). */
    val shownFrom: Int = -1,
    val shownTo: Int = -1
)

/** Everything readable on screen at one moment, plus the live nodes to act on. */
class ScreenSnapshot(
    val appPackage: String,
    val text: String,
    val lines: List<NodeLine>,
    private val nodes: Map<Int, AccessibilityNodeInfo>,
    private val bounds: Map<Int, Rect>,
    /** Windows read, and overlay windows (talk button, speech window, outline) left out. */
    val windowsRead: Int = 0,
    val windowsSkipped: Int = 0
) {
    fun node(id: Int): AccessibilityNodeInfo? = nodes[id]
    fun idOf(node: AccessibilityNodeInfo): Int? = nodes.entries.firstOrNull { it.value == node }?.key

    /** The first thing with words inside node [id] that is on screen now: a marker for where it is scrolled to. */
    fun firstVisibleTextIn(id: Int): String? {
        val start = lines.indexOfFirst { it.id == id }
        if (start < 0) return null
        val depth = lines[start].depth
        for (i in start + 1 until lines.size) {
            val line = lines[i]
            if (line.depth <= depth) break
            if (!line.offscreen) {
                line.text.takeIf { it.isNotBlank() }?.let { return it }
                line.description.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return null
    }
    fun boundsOf(id: Int): Rect? = bounds[id]
    fun line(id: Int): NodeLine? = lines.firstOrNull { it.id == id }
}

object ScreenFormat {

    private const val MAX_TEXT = 300

    private fun clean(value: String): String {
        val flat = value.replace('\n', ' ').replace('"', '\'').trim()
        return if (flat.length > MAX_TEXT) flat.take(MAX_TEXT) + "…" else flat
    }

    fun line(n: NodeLine): String = buildString {
        repeat(n.depth.coerceAtMost(12)) { append("  ") }
        append('[').append(n.id).append("] ").append(n.role)
        if (n.text.isNotBlank()) append(" \"").append(clean(n.text)).append('"')
        if (n.description.isNotBlank() && n.description != n.text) {
            append(" (").append(clean(n.description)).append(')')
        }
        if (n.hint.isNotBlank()) append(" hint:\"").append(clean(n.hint)).append('"')
        if (n.rows >= 0 || n.columns >= 0) {
            append(" size:").append(if (n.rows >= 0) n.rows.toString() else "?")
            append('x').append(if (n.columns >= 0) n.columns.toString() else "?")
        }
        // Rows missing from one end only count as "more" when the list can also scroll that way.
        val above = n.shownFrom > 0 && n.scrollBackward
        val below = n.shownFrom >= 0 && n.rows > 0 && n.shownTo < n.rows - 1 && n.scrollForward
        if (above || below) {
            append(" showing only rows ").append(n.shownFrom + 1).append('-').append(n.shownTo + 1)
            append(if (above && below) " (more above and below)" else if (above) " (more above)" else " (more below)")
        }
        if (n.row >= 0) append(" r").append(n.row + 1)
        if (n.column >= 0) append(" c").append(n.column + 1)
        if (n.clickable) append(" clickable")
        if (n.editable) append(" editable")
        if (n.scrollForward && n.scrollBackward) append(" scrollable(both ways)")
        else if (n.scrollForward) append(" scrollable(more forward)")
        else if (n.scrollBackward) append(" scrollable(more backward)")
        when (n.checked) {
            true -> append(" checked")
            false -> append(" unchecked")
            null -> Unit
        }
        if (n.focused) append(" focused")
        if (n.offscreen) append(" offscreen")
    }

    /**
     * Marks each list or table that is only partly in view with the rows that
     * are, worked out from the row numbers its visible items report. Without
     * this a scrolled list reads as if it started at its first visible row.
     */
    fun withShownRows(lines: List<NodeLine>): List<NodeLine> {
        val out = lines.toMutableList()
        for (i in lines.indices) {
            val list = lines[i]
            if (list.rows <= 0) continue
            var from = Int.MAX_VALUE
            var to = -1
            var nested = Int.MAX_VALUE
            for (j in i + 1 until lines.size) {
                val item = lines[j]
                if (item.depth <= list.depth) break
                // Rows of a list inside this one are counted for that list, not this one.
                if (item.depth <= nested) nested = Int.MAX_VALUE
                if (nested != Int.MAX_VALUE) continue
                if (item.rows >= 0 || item.columns >= 0) {
                    nested = item.depth
                    continue
                }
                if (item.row >= 0 && !item.offscreen) {
                    from = minOf(from, item.row)
                    to = maxOf(to, item.row)
                }
            }
            if (to >= 0) out[i] = list.copy(shownFrom = from, shownTo = to)
        }
        return out
    }

    fun format(appLabel: String, lines: List<NodeLine>, truncated: Boolean): String = buildString {
        append("App: ").append(appLabel).append('\n')
        if (lines.isEmpty()) append("(nothing readable on this screen)\n")
        lines.forEach { append(line(it)).append('\n') }
        if (truncated) append("(more content was readable than is shown here)\n")
    }
}

/** Reads the whole readable tree of the foreground app, not just what is on screen. */
object ScreenReader {

    private const val MAX_NODES = 1500

    /**
     * Whether a window is content to operate on. Only ordinary app windows
     * count, which includes the launcher's own home screen. Our talk button,
     * speech window and outline are accessibility overlays, a different
     * window type, so they never show up in what is read.
     */
    internal fun isAppContent(windowType: Int, rootPackage: String?): Boolean =
        windowType == AccessibilityWindowInfo.TYPE_APPLICATION && rootPackage != null

    /** The root of every app window on screen, topmost first. */
    fun roots(service: AccessibilityService): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            service.windows.sortedByDescending { it.layer }.forEach { window ->
                val root = window.root
                if (isAppContent(window.type, root?.packageName?.toString())) roots += root!!
            }
        }
        if (roots.isEmpty()) service.rootInActiveWindow?.let { roots += it }
        return roots
    }

    fun capture(service: AccessibilityService): ScreenSnapshot {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        var skipped = 0
        runCatching {
            service.windows
                .sortedByDescending { it.layer }
                .forEach { window ->
                    val root = window.root
                    val pkg = root?.packageName?.toString()
                    // Our own overlays sit on top of the app; they must never be read as part of it.
                    if (isAppContent(window.type, pkg)) roots += root!!
                    else if (window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) skipped++
                }
        }
        if (roots.isEmpty()) {
            service.rootInActiveWindow?.let { roots += it }
        }
        val lines = mutableListOf<NodeLine>()
        val nodes = HashMap<Int, AccessibilityNodeInfo>()
        val bounds = HashMap<Int, Rect>()
        var truncated = false

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (lines.size >= MAX_NODES) {
                truncated = true
                return
            }
            val text = if (node.isPassword) "" else node.text?.toString().orEmpty()
            val description = node.contentDescription?.toString().orEmpty()
            val hint = node.hintText?.toString().orEmpty()
            val actions = node.actionList
            val forward = actions.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
            val backward = actions.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }
            val collection = node.collectionInfo
            val item = node.collectionItemInfo
            val keep = text.isNotBlank() || description.isNotBlank() || hint.isNotBlank() ||
                node.isClickable || node.isEditable || node.isScrollable ||
                forward || backward || node.isCheckable || collection != null
            var childDepth = depth
            if (keep) {
                val id = lines.size + 1
                val rect = Rect().also { node.getBoundsInScreen(it) }
                lines += NodeLine(
                    id = id,
                    depth = depth,
                    role = node.className?.toString()?.substringAfterLast('.').orEmpty().ifBlank { "View" },
                    text = text,
                    description = description,
                    hint = hint,
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollForward = forward,
                    scrollBackward = backward,
                    checked = if (node.isCheckable) node.isChecked else null,
                    focused = node.isFocused,
                    offscreen = !node.isVisibleToUser,
                    rows = collection?.rowCount ?: -1,
                    columns = collection?.columnCount ?: -1,
                    row = item?.rowIndex ?: -1,
                    column = item?.columnIndex ?: -1
                )
                nodes[id] = node
                bounds[id] = rect
                childDepth = depth + 1
            }
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                visit(child, childDepth)
            }
        }

        roots.forEach { visit(it, 0) }
        val pkg = roots.firstOrNull()?.packageName?.toString().orEmpty()
        val label = runCatching {
            val pm = service.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.ifBlank { "unknown" })
        val marked = ScreenFormat.withShownRows(lines)
        return ScreenSnapshot(
            pkg, ScreenFormat.format(label, marked, truncated), marked, nodes, bounds,
            windowsRead = roots.size, windowsSkipped = skipped
        )
    }
}
