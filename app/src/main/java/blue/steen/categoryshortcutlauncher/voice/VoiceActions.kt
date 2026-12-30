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
            "type" -> type(decision, screen)
            "press_enter" -> pressEnter(decision, screen)
            "scroll" -> scroll(decision, screen)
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
            if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "ok"
        }
        // Not clickable through accessibility: touch its center instead.
        if (!inView) return "failed: it is out of view and could not be brought into view; scroll to it"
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
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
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
            delay(350)
            val focused = runCatching { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            field = when {
                focused != null && focused.isEditable -> focused
                node.refresh() && node.isEditable -> node
                else -> return "ok: tapped the field, which opened a different screen; type into the field shown there"
            }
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
        return if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "ok"
        else "failed: the field did not accept text"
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
