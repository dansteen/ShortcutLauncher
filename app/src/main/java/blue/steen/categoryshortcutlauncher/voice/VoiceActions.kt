package blue.steen.categoryshortcutlauncher.voice

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay

/** Code-level limits on what a step may touch, independent of what the model was told. */
object VoiceGuard {

    private val sendWords = Regex("^(send|post|submit|publish|tweet)\\b.*", RegexOption.IGNORE_CASE)
    private val composeWords =
        Regex("message|reply|compose|comment|chat|body|write", RegexOption.IGNORE_CASE)
    private val searchWords = Regex("search|find|url|address", RegexOption.IGNORE_CASE)

    /** A control whose own label says it sends, posts, submits or publishes. */
    fun isSendControl(vararg labels: String): Boolean =
        labels.any { sendWords.matches(it.trim()) }

    /**
     * A text field where the keyboard's action key may send what was typed.
     * Anything that names itself a search or address field is fine.
     */
    fun enterMaySend(vararg labels: String): Boolean {
        val all = labels.joinToString(" ")
        if (searchWords.containsMatchIn(all)) return false
        return composeWords.containsMatchIn(all)
    }

    /**
     * Where to touch inside [target]: its center, unless [avoid] (our talk
     * button) is on top of that spot, in which case another spot inside the
     * target. Null when the button covers every candidate.
     */
    fun tapPoint(target: Rect, avoid: Rect?): Pair<Float, Float>? = tapPoint(target, listOfNotNull(avoid))

    /** The same, steering clear of several things at once (the talk button, the keyboard). */
    fun tapPoint(target: Rect, avoid: List<Rect>): Pair<Float, Float>? {
        val candidates = listOf(
            0.5f to 0.5f, 0.2f to 0.5f, 0.8f to 0.5f, 0.5f to 0.2f, 0.5f to 0.8f,
            0.2f to 0.2f, 0.8f to 0.2f, 0.2f to 0.8f, 0.8f to 0.8f
        )
        return candidates
            .map { (fx, fy) -> target.left + target.width() * fx to target.top + target.height() * fy }
            .firstOrNull { (x, y) -> avoid.none { it.contains(x.toInt(), y.toInt()) } }
    }

    /**
     * The text a field should hold after typing [wanted] into it: in place of
     * what is there, or before or after it. Multi-line text (a message body
     * with a signature) gets a blank line between the two; a single line, a space.
     */
    fun compose(existing: String, wanted: String, where: String): String {
        if (existing.isBlank() || where == "replace") return wanted
        val gap = if (existing.contains('\n')) "\n\n" else " "
        return when (where) {
            "start" -> wanted + gap + existing.trimStart()
            else -> if (existing.endsWith(" ") || existing.endsWith("\n")) existing + wanted else "$existing $wanted"
        }
    }

    /**
     * Names worth telling the speech recogniser to expect: apps opened by
     * voice before, then the default apps, then the rest, within the
     * recogniser's small budget.
     */
    fun keyterms(
        names: List<String>,
        used: List<String>,
        defaults: Collection<String>,
        apps: List<String>,
        max: Int = 40
    ): List<String> =
        (names.take(NAME_TERMS) + used.filter { it in apps } + defaults + apps)
            .map { it.trim() }
            .filter { it.length in 2..30 && it.split(' ').size <= 3 }
            .distinctBy { it.lowercase() }
            .take(max)

    /**
     * Adds one screenful of rows to the rows read so far. Consecutive
     * screenfuls of a scrolling list overlap, so the longest run that ends
     * [all] and begins [page] is counted once. Returns how many rows were new.
     */
    fun mergeRows(all: MutableList<String>, page: List<String>): Int {
        var overlap = 0
        for (k in minOf(all.size, page.size) downTo 1) {
            if (all.subList(all.size - k, all.size) == page.subList(0, k)) {
                overlap = k
                break
            }
        }
        val fresh = page.subList(overlap, page.size)
        all += fresh
        return fresh.size
    }

    /** How many of the expected words may be names; the rest are apps. */
    const val NAME_TERMS = 25

    /**
     * Names reported at the end of an instruction, tidied before they are
     * kept: short, a few words at most, and not just an app's name.
     */
    fun cleanNames(reported: List<*>?, apps: List<String>): List<String> =
        reported.orEmpty()
            .mapNotNull { (it as? String)?.replace('\n', ' ')?.trim() }
            .filter { it.length in 2..40 && it.split(' ').size <= 4 }
            .filter { name -> apps.none { it.equals(name, ignoreCase = true) } }
            .distinctBy { it.lowercase() }
            .take(8)

    /**
     * What the model says it learned about apps, tidied: each an app and one
     * short sentence. App names are matched to the installed ones where they can be.
     */
    fun cleanAppNotes(reported: List<*>?, apps: List<String>): List<Pair<String, String>> =
        reported.orEmpty().mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val said = (map["app"] as? String)?.replace('\n', ' ')?.replace('\t', ' ')?.trim().orEmpty()
            val note = (map["note"] as? String)?.replace('\n', ' ')?.replace('\t', ' ')?.trim().orEmpty()
            if (said.length !in 2..40 || note.length < 8) return@mapNotNull null
            val app = apps.firstOrNull { it.equals(said, ignoreCase = true) } ?: said
            app to note.take(APP_NOTE_CHARS)
        }.distinct().take(4)

    /** Adds [fresh] notes ahead of [existing], keeping the newest few for each app and overall. */
    fun mergeAppNotes(
        existing: List<Pair<String, String>>,
        fresh: List<Pair<String, String>>,
        perApp: Int = 6,
        total: Int = 60
    ): List<Pair<String, String>> {
        val seen = mutableMapOf<String, Int>()
        return (fresh + existing)
            .distinctBy { it.first.lowercase() to it.second.lowercase() }
            .filter { (app, _) ->
                val n = (seen[app.lowercase()] ?: 0) + 1
                seen[app.lowercase()] = n
                n <= perApp
            }
            .take(total)
    }

    const val APP_NOTE_CHARS = 240

    /** A list of names as typed into settings: one per line, or separated by commas. */
    fun parseNames(text: String): List<String> =
        text.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    private fun words(text: String): String =
        " " + text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.joinToString(" ") + " "

    /**
     * The installed app whose name best matches what was asked for. Apart
     * from the start of a name ("click" for ClickUp), only whole words
     * count, so "email" is not found inside "Voicemail".
     */
    fun <T> bestApp(wanted: String, apps: List<T>, label: (T) -> String): T? {
        val want = wanted.trim().lowercase()
        if (want.isEmpty()) return null
        val wantWords = words(want)
        if (wantWords.isBlank()) return null
        return apps.firstOrNull { label(it).lowercase() == want }
            ?: apps.filter { label(it).lowercase().startsWith(want) }.minByOrNull { label(it).length }
            ?: apps.filter { words(label(it)).contains(wantWords) }.minByOrNull { label(it).length }
            ?: apps.filter { label(it).length >= 3 && wantWords.contains(words(label(it))) }
                .maxByOrNull { label(it).length }
    }
}

/**
 * Decides when an app has finished reacting to a step, from repeated reads
 * of the screen: done once two reads in a row match and differ from the
 * screen before the step; a screen that never changes is given up on sooner.
 */
class ScreenSettle(private val before: String) {
    private var previous: String? = null

    /** True when waiting should stop. */
    fun observe(text: String, elapsedMs: Long): Boolean {
        val stable = text == previous
        previous = text
        return when {
            elapsedMs >= MAX_MS -> true
            !stable -> false
            text != before -> true
            else -> elapsedMs >= UNCHANGED_MS
        }
    }

    companion object {
        const val FIRST_MS = 120L
        const val POLL_MS = 200L
        const val UNCHANGED_MS = 600L
        const val MAX_MS = 1500L
    }
}

/** Carries out one chosen step against the live screen and reports what happened in a few words. */
class VoiceActions(private val service: AccessibilityService) {

    /** Where the talk button is, so a touch is never aimed at it. */
    var avoid: () -> Rect? = { null }

    /** Where the on-screen keyboard is, if it is up. */
    private fun keyboardRect(): Rect? = runCatching {
        service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { window -> Rect().also { window.getBoundsInScreen(it) } }
            ?.takeUnless { it.isEmpty }
    }.getOrNull()

    // ------------------------------------------------- scrolls made while looking

    /** A list or page this session moved, and how to put it back. */
    private class Moved(
        val pkg: String,
        val viewId: String?,
        val className: String,
        val rows: Int,
        /** Something that was at the top of the view before it moved. */
        val anchor: String?,
        /** Scroll steps made: forward counts up, backward down. */
        var net: Int
    )

    private val moved = mutableListOf<Moved>()

    /** Set before a tap that should be a real touch, because a plain tap on the same thing did nothing. */
    var touchNext = false

    private companion object {
        /** How long a tapped field may take to be ready for typing. */
        const val FIELD_READY_MS = 1200L
        /** Reading a whole list stops at whichever of these comes first. */
        const val LIST_PAGES = 60
        const val LIST_ROWS = 1500
        const val LIST_CHARS = 60_000
        const val ROW_CHARS = 400
        /** How long one screenful may take to change after a scroll before it counts as the end. */
        const val PAGE_SETTLE_MS = 900L
    }

    val hasMoved: Boolean get() = moved.isNotEmpty()

    private fun matches(m: Moved, node: AccessibilityNodeInfo): Boolean =
        node.className?.toString().orEmpty() == m.className && node.viewIdResourceName == m.viewId

    private fun scrollParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var parent = node.parent
        var hops = 0
        while (parent != null && hops < 40) {
            if (parent.isScrollable) return parent
            parent = parent.parent
            hops++
        }
        return null
    }

    private fun remember(container: AccessibilityNodeInfo, screen: ScreenSnapshot, delta: Int) {
        val pkg = container.packageName?.toString().orEmpty()
        val known = moved.firstOrNull { it.pkg == pkg && matches(it, container) }
        if (known != null) {
            known.net += delta
            return
        }
        moved += Moved(
            pkg = pkg,
            viewId = container.viewIdResourceName,
            className = container.className?.toString().orEmpty(),
            rows = container.collectionInfo?.rowCount ?: -1,
            anchor = screen.idOf(container)?.let { screen.firstVisibleTextIn(it) },
            net = delta
        )
    }

    /** Where things are now is where the user wants them: nothing is put back. */
    fun keepScrolls() = moved.clear()

    private fun find(root: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue += root
        var seen = 0
        while (queue.isNotEmpty() && seen < 4000) {
            val node = queue.removeFirst()
            seen++
            if (test(node)) return node
            for (i in 0 until node.childCount) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue += it }
            }
        }
        return null
    }

    /**
     * Puts back every list or page that was scrolled only to look around, as
     * far as that can be done: each must still be on screen. Returns how many
     * were moved back.
     */
    suspend fun restoreScrolls(): Int {
        if (moved.isEmpty()) return 0
        val todo = moved.toList()
        moved.clear()
        var restored = 0
        val roots = runCatching { ScreenReader.roots(service) }.getOrDefault(emptyList())
        for (m in todo) {
            val container = roots.filter { it.packageName?.toString() == m.pkg }
                .firstNotNullOfOrNull { root -> find(root) { it.isScrollable && matches(m, it) } } ?: continue
            fun anchor() = m.anchor?.let { text ->
                find(container) { it != container && (it.text?.toString() == text || it.contentDescription?.toString() == text) }
            }
            var done = false
            // Undo the scroll steps one for one, when this is plainly still the same list.
            if (m.net != 0 && (container.collectionInfo?.rowCount ?: -1) == m.rows && anchor()?.isVisibleToUser != true) {
                val back = if (m.net > 0) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                for (i in 0 until minOf(kotlin.math.abs(m.net), 12)) {
                    if (!container.performAction(back)) break
                    done = true
                    delay(180)
                }
            }
            // Then make sure what used to be at the top is in view again.
            val mark = anchor()
            if (mark != null && !mark.isVisibleToUser) {
                if (mark.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)) done = true
            }
            if (done) restored++
        }
        return restored
    }

    /** Scrolls [node] into view the way a person would before touching it. */
    private suspend fun bringIntoView(node: AccessibilityNodeInfo, screen: ScreenSnapshot): Boolean {
        scrollParent(node)?.let { remember(it, screen, 0) }
        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        delay(350)
        node.refresh()
        return node.isVisibleToUser
    }

    suspend fun run(decision: Decision, screen: ScreenSnapshot): String = try {
        when (decision.tool) {
            "tap" -> tap(decision, screen)
            "long_press" -> longPress(decision, screen)
            "type" -> type(decision, screen)
            "press_enter" -> pressEnter(decision, screen)
            "scroll" -> scroll(decision, screen)
            "read_list" -> readList(decision, screen)
            "scroll_to" -> scrollTo(decision, screen)
            "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME)
            "open_app" -> openApp(decision.string("name").orEmpty())
            "copy" -> copy(decision.string("text").orEmpty())
            else -> "failed: unknown step ${decision.tool}"
        }
    } catch (e: Exception) {
        "failed: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun target(decision: Decision, screen: ScreenSnapshot): Pair<AccessibilityNodeInfo, NodeLine>? {
        val id = decision.int("id") ?: return null
        val node = screen.node(id) ?: return null
        val line = screen.line(id) ?: return null
        return node to line
    }

    private suspend fun tap(decision: Decision, screen: ScreenSnapshot): String {
        val (node, line) = target(decision, screen) ?: return "failed: no such node on this screen"
        if (VoiceGuard.isSendControl(line.text, line.description)) {
            return "refused: sending is left to the user"
        }
        // Something out of view is scrolled into view first, so the user sees what is tapped.
        val inView = if (line.offscreen) bringIntoView(node, screen) else true
        var clickable: AccessibilityNodeInfo? = node
        var hops = 0
        while (clickable != null && !clickable.isClickable && hops < 6) {
            clickable = clickable.parent
            hops++
        }
        if (clickable != null && clickable.isClickable) {
            val label = clickable.text?.toString().orEmpty()
            val description = clickable.contentDescription?.toString().orEmpty()
            if (VoiceGuard.isSendControl(label, description)) return "refused: sending is left to the user"
            // An app that accepted the last tap here and then did nothing gets a real touch this time.
            val touch = touchNext
            touchNext = false
            if (!touch && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "ok"
        }
        touchNext = false
        // Not clickable through accessibility: touch its center instead.
        if (!inView) return "failed: it is out of view and could not be brought into view; scroll to it"
        return touch(node, 60)
    }

    /** Press and hold, the way a finger selects a row or opens its menu. */
    private suspend fun longPress(decision: Decision, screen: ScreenSnapshot): String {
        val (node, line) = target(decision, screen) ?: return "failed: no such node on this screen"
        if (VoiceGuard.isSendControl(line.text, line.description)) return "refused: sending is left to the user"
        val inView = if (line.offscreen) bringIntoView(node, screen) else true
        var holdable: AccessibilityNodeInfo? = node
        var hops = 0
        while (holdable != null && !holdable.isLongClickable && hops < 6) {
            holdable = holdable.parent
            hops++
        }
        if (holdable != null && holdable.isLongClickable &&
            holdable.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
        ) return "ok"
        if (!inView) return "failed: it is out of view and could not be brought into view; scroll to it"
        return touch(node, 700)
    }

    /** A real touch on [node], held for [holdMs]. */
    private fun touch(node: AccessibilityNodeInfo, holdMs: Long): String {
        val rect = Rect().also { node.getBoundsInScreen(it) }
        if (rect.isEmpty) return "failed: could not tap it"
        // A simulated touch lands on whatever is on top, so never aim one at the keyboard or our button.
        val keyboard = keyboardRect()
        val point = VoiceGuard.tapPoint(rect, listOfNotNull(avoid(), keyboard))
            ?: return if (keyboard != null && Rect.intersects(keyboard, rect)) {
                "failed: the keyboard is covering it; type into a field directly instead of tapping it, or press back to close the keyboard"
            } else "failed: the talk button is covering it; the user needs to move the button"
        val path = Path().apply { moveTo(point.first, point.second) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, holdMs))
            .build()
        return if (service.dispatchGesture(gesture, null, null)) "ok (touched the screen there)" else "failed: could not tap it"
    }

    private suspend fun type(decision: Decision, screen: ScreenSnapshot): String {
        val (node, line) = target(decision, screen) ?: return "failed: no such node on this screen"
        if (!node.isEditable) return "failed: that is not a text field"
        val wanted = decision.string("text").orEmpty()
        // Type the way a person does: tap the field, then type into whatever field that opened.
        // Some search boxes only become real once tapped, and may reopen as a different field.
        var field = node
        if (!node.isFocused && node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            // The tap may open a new screen with its own field; give it as long as it needs, within reason.
            var ready: AccessibilityNodeInfo? = null
            var waited = 0L
            while (ready == null && waited < FIELD_READY_MS) {
                delay(100)
                waited += 100
                ready = focusedField()
                // A field that kept its place and took the focus is ready at once; a new one gets a moment to finish opening.
                if (ready != null && ready != node && waited < 300) ready = null
            }
            field = ready
                ?: if (node.refresh() && node.isEditable) node
                else return "ok: tapped the field, which opened a different screen; type into the field shown there"
        }
        val existing = when {
            field != node -> if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
            line.text == line.hint -> ""
            else -> line.text
        }
        val where = decision.string("where") ?: if (decision.args["append"] == true) "end" else "replace"
        val text = VoiceGuard.compose(existing, wanted, where)
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return "ok"
        // Not ready yet, or replaced while we looked: try once more on whichever field has the focus now.
        delay(300)
        val again = focusedField() ?: field.takeIf { it.refresh() && it.isEditable }
        return if (again != null && again.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "ok"
        else "failed: the field did not accept text"
    }

    private fun focusedField(): AccessibilityNodeInfo? =
        runCatching { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf { it.isEditable }

    // ------------------------------------------------------ whole lists at once

    /** One line per row of [list] as it stands now: the words in each of its children, in order. */
    private fun rowsOf(scrolled: AccessibilityNodeInfo): List<String> {
        // A scrolling frame around the real list (one child holding all the rows) is looked through.
        var list = scrolled
        var hops = 0
        while (list.childCount == 1 && hops < 4) {
            val only = runCatching { list.getChild(0) }.getOrNull() ?: break
            if (only.childCount < 2) break
            list = only
            hops++
        }
        val rows = mutableListOf<String>()
        for (i in 0 until list.childCount) {
            val child = runCatching { list.getChild(i) }.getOrNull() ?: continue
            val parts = mutableListOf<String>()
            fun gather(node: AccessibilityNodeInfo, depth: Int) {
                if (parts.size >= 40 || depth > 12) return
                val text = (if (node.isPassword) null else node.text?.toString())?.trim().orEmpty()
                val described = node.contentDescription?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) parts += text else if (described.isNotEmpty()) parts += described
                for (j in 0 until node.childCount) {
                    runCatching { node.getChild(j) }.getOrNull()?.let { gather(it, depth + 1) }
                }
            }
            gather(child, 0)
            val row = parts.distinct().joinToString(" | ").replace('\n', ' ')
            if (row.isNotBlank()) rows += if (row.length > ROW_CHARS) row.take(ROW_CHARS) + "…" else row
        }
        return rows
    }

    /**
     * Scrolls [list] one screenful and waits until its rows have changed and
     * then hold still. Returns the new rows, or null at the end of the list.
     */
    private suspend fun page(list: AccessibilityNodeInfo, forward: Boolean, before: List<String>): List<String>? {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (!list.performAction(action)) return null
        val started = SystemClock.elapsedRealtime()
        var last: List<String>? = null
        while (SystemClock.elapsedRealtime() - started < PAGE_SETTLE_MS) {
            delay(50)
            list.refresh()
            val now = rowsOf(list)
            // Changed, and the same on two reads running: the scroll has landed.
            if (now != before && now == last) return now
            last = now
        }
        return last?.takeIf { it != before }
    }

    /** Jumps [list] straight to a row, where the app supports that. */
    private suspend fun jumpTo(list: AccessibilityNodeInfo, row: Int): Boolean {
        val jump = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_TO_POSITION
        if (list.actionList.none { it.id == jump.id }) return false
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_ROW_INT, row)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_COLUMN_INT, 0)
        }
        if (!list.performAction(jump.id, args)) return false
        delay(120)
        list.refresh()
        return true
    }

    /** The row number of the first row of [list] in view, where the app reports one. */
    private fun firstRow(list: AccessibilityNodeInfo): Int {
        for (i in 0 until list.childCount) {
            val child = runCatching { list.getChild(i) }.getOrNull() ?: continue
            if (child.isVisibleToUser) return child.collectionItemInfo?.rowIndex ?: -1
        }
        return -1
    }

    /**
     * Pages through a whole list itself, far faster than a step per
     * screenful, and reports every row. The list is put back where it was,
     * unless the read had to stop early, in which case it stays where it stopped.
     */
    private suspend fun readList(decision: Decision, screen: ScreenSnapshot): String {
        val (list, _) = target(decision, screen) ?: return "failed: no such node on this screen"
        if (!list.isScrollable) return "failed: that does not scroll; everything in it is already on the CURRENT SCREEN"
        val reported = list.collectionInfo?.rowCount ?: -1
        if (reported > LIST_ROWS) {
            return "declined: this list reports $reported rows, too many to read through. " +
                "Use the app's own search, filter or sort to narrow it first"
        }
        // Back to the top first, counting the screenfuls so the list can be returned to where it was.
        var above = 0
        val startRow = firstRow(list)
        var rows = rowsOf(list)
        val jumped = startRow > 0 && jumpTo(list, 0)
        if (jumped) rows = rowsOf(list)
        else while (above < LIST_PAGES) {
            rows = page(list, forward = false, before = rows) ?: break
            above++
        }
        val all = rows.toMutableList()
        var pages = 0
        var chars = all.sumOf { it.length + 1 }
        var capped = false
        while (true) {
            if (pages >= LIST_PAGES || all.size >= LIST_ROWS || chars >= LIST_CHARS) {
                capped = true
                break
            }
            rows = page(list, forward = true, before = rows) ?: break
            pages++
            val fresh = VoiceGuard.mergeRows(all, rows)
            chars += all.takeLast(fresh).sumOf { it.length + 1 }
        }
        val pkg = list.packageName?.toString().orEmpty()
        if (capped) {
            moved.removeAll { it.pkg == pkg && matches(it, list) }
            return "ok: read the first ${all.size} rows and stopped there: THE LIST CONTINUES BELOW and the rest is unread. " +
                "It is left at that point. Anything you conclude covers these rows only. " +
                "Prefer the app's search to reading on.\n" + all.joinToString("\n")
        }
        // Put it back: as many screenfuls up as were read past where it started.
        if (startRow >= 0 && jumpTo(list, startRow)) {
            // Straight back to the row it started on.
        } else {
            var back = if (jumped) 0 else pages - above
            var at = rows
            while (back > 0) {
                at = page(list, forward = false, before = at) ?: break
                back--
            }
        }
        return "ok: read all ${all.size} rows, the whole list, and put it back where it was.\n" + all.joinToString("\n")
    }

    /**
     * Scrolls a list until something containing [text] is in view: on from
     * where it is, then from the top, so nothing is missed either way.
     */
    private suspend fun scrollTo(decision: Decision, screen: ScreenSnapshot): String {
        val (list, _) = target(decision, screen) ?: return "failed: no such node on this screen"
        val wanted = decision.string("text")?.trim().orEmpty()
        if (wanted.isEmpty()) return "failed: say what text to scroll to"
        fun hit() = find(list) { node ->
            node != list && (node.text?.toString()?.contains(wanted, ignoreCase = true) == true ||
                node.contentDescription?.toString()?.contains(wanted, ignoreCase = true) == true)
        }
        suspend fun show(node: AccessibilityNodeInfo): String {
            if (!node.isVisibleToUser) {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                delay(250)
            }
            // The user asked to be taken here, so it stays here.
            val pkg = list.packageName?.toString().orEmpty()
            moved.removeAll { it.pkg == pkg && matches(it, list) }
            return "ok: it is in view now"
        }
        hit()?.let { return show(it) }
        if (!list.isScrollable) return "failed: \"$wanted\" is not in it, and it does not scroll"
        remember(list, screen, 0)
        var pages = 0
        var at = rowsOf(list)
        while (pages < LIST_PAGES) {
            at = page(list, forward = true, before = at) ?: break
            pages++
            hit()?.let { return show(it) }
        }
        // Not below where we started: go up from there to the top.
        var up = 0
        while (up < LIST_PAGES * 2) {
            at = page(list, forward = false, before = at) ?: break
            up++
            hit()?.let { return show(it) }
        }
        return "failed: \"$wanted\" was not found anywhere in it (looked through ${pages + up} screenfuls). " +
            "It may be spelled differently; the app's search may match what the list does not show"
    }

    private fun pressEnter(decision: Decision, screen: ScreenSnapshot): String {
        val (node, line) = target(decision, screen) ?: return "failed: no such node on this screen"
        if (!node.isEditable) return "failed: that is not a text field"
        val viewId = node.viewIdResourceName.orEmpty().substringAfterLast('/')
        if (VoiceGuard.enterMaySend(line.hint, line.description, viewId)) {
            return "refused: pressing enter here could send; leave that to the user"
        }
        if (Build.VERSION.SDK_INT < 30) return "failed: not supported on this Android version; tap the search button instead"
        val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
        return if (node.performAction(action)) "ok" else "failed: the field ignored enter; tap the search button instead"
    }

    private fun scroll(decision: Decision, screen: ScreenSnapshot): String {
        val (node, _) = target(decision, screen) ?: return "failed: no such node on this screen"
        val backward = decision.string("direction") == "backward"
        val action = if (backward) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val stay = decision.args["stay"] == true
        // Remember where it was before it moves, unless moving it is the point.
        if (!stay) remember(node, screen, 0)
        if (!node.performAction(action)) return "failed: it cannot scroll further that way"
        val pkg = node.packageName?.toString().orEmpty()
        if (stay) moved.removeAll { it.pkg == pkg && matches(it, node) }
        else moved.firstOrNull { it.pkg == pkg && matches(it, node) }?.let { it.net += if (backward) -1 else 1 }
        return "ok"
    }

    private fun global(action: Int): String =
        if (service.performGlobalAction(action)) "ok" else "failed"

    /** Names of the apps that can be opened, as shown under their icons. */
    fun appNames(): List<String> {
        val pm = service.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(query, 0)
            .filter { it.activityInfo.packageName != service.packageName }
            .map { it.loadLabel(pm).toString().trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase() }
    }

    /**
     * The app the phone itself opens for each kind of task, by the name under
     * its icon. A kind with no single default set is left out.
     */
    fun defaultApps(): Map<String, String> {
        val pm = service.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val labels = HashMap<String, String>()
        pm.queryIntentActivities(query, 0).forEach {
            labels.putIfAbsent(it.activityInfo.packageName, it.loadLabel(pm).toString().trim())
        }
        val kinds = listOf(
            "web browser" to Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE),
            "email" to Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")),
            "text messages" to Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            "phone calls" to Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
            "maps" to Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))
        )
        val found = LinkedHashMap<String, String>()
        for ((kind, intent) in kinds) {
            val pkg = runCatching {
                pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            }.getOrNull() ?: continue
            // No single default set resolves to the system chooser, which is not an app with an icon.
            labels[pkg]?.takeIf { it.isNotEmpty() }?.let { found[kind] = it }
        }
        return found
    }

    private fun openApp(name: String): String {
        val pm = service.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(query, 0)
            .filter { it.activityInfo.packageName != service.packageName }
        val match = VoiceGuard.bestApp(name, apps) { it.loadLabel(pm).toString() }
            ?: return "failed: no installed app called \"$name\""
        val launch = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(match.activityInfo.packageName, match.activityInfo.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        service.startActivity(launch)
        return "ok: opened ${match.loadLabel(pm)}"
    }

    private fun copy(text: String): String {
        if (text.isEmpty()) return "failed: nothing to copy"
        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Voice control", text))
        return "ok: ${text.length} characters on the clipboard"
    }
}
