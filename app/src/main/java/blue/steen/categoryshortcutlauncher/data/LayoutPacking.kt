package blue.steen.categoryshortcutlauncher.data

/** Shared bin-packing width heuristic (sixths of a row) from item count. */
object LayoutPacking {
    fun unitsFor(count: Int): Int = when {
        count <= 4 -> 2
        count <= 12 -> 3
        else -> 4
    }
}
