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
    fun keyterms(used: List<String>, defaults: Collection<String>, apps: List<String>, max: Int = 40): List<String> =
        (used.filter { it in apps } + defaults + apps)
            .map { it.trim() }
            .filter { it.length in 2..30 && it.split(' ').size <= 3 }
            .distinctBy { it.lowercase() }
            .take(max)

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

    fun run(decision: Decision, screen: ScreenSnapshot): String = try {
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

    private fun tap(decision: Decision, screen: ScreenSnapshot): String {
        val (node, line) = target(decision, screen) ?: return "failed: no such node on this screen"
        if (VoiceGuard.isSendControl(line.text, line.description)) {
            return "refused: sending is left to the user"
        }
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
        val rect = screen.boundsOf(line.id) ?: return "failed: could not tap it"
        if (rect.isEmpty || line.offscreen) return "failed: it is not on screen; scroll to it first"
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

    private fun type(decision: Decision, screen: ScreenSnapshot): String {
        val (node, line) = target(decision, screen) ?: return "failed: no such node on this screen"
        if (!node.isEditable) return "failed: that is not a text field"
        val wanted = decision.string("text").orEmpty()
        val existing = if (line.text == line.hint) "" else line.text
        val where = decision.string("where") ?: if (decision.args["append"] == true) "end" else "replace"
        val text = VoiceGuard.compose(existing, wanted, where)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "ok"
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
        val action = if (decision.string("direction") == "backward") {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        return if (node.performAction(action)) "ok" else "failed: it cannot scroll further that way"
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
