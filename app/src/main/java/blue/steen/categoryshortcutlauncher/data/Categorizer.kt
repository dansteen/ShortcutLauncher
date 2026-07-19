package blue.steen.categoryshortcutlauncher.data

import android.content.pm.ApplicationInfo

/**
 * First-guess category assignment: the developer-declared ApplicationInfo.category
 * when present, cheap keyword heuristics otherwise, OTHER as the fallback.
 * Only consulted for items the user has never manually placed.
 */
object Categorizer {

    const val KEY_GAME = "GAME"
    const val KEY_AUDIO = "AUDIO"
    const val KEY_VIDEO = "VIDEO"
    const val KEY_IMAGE = "IMAGE"
    const val KEY_SOCIAL = "SOCIAL"
    const val KEY_NEWS = "NEWS"
    const val KEY_MAPS = "MAPS"
    const val KEY_PRODUCTIVITY = "PRODUCTIVITY"
    const val KEY_ACCESSIBILITY = "ACCESSIBILITY"
    const val KEY_OTHER = "OTHER"
    const val KEY_HIDDEN = "HIDDEN"

    private val declaredCategories = mapOf(
        ApplicationInfo.CATEGORY_GAME to KEY_GAME,
        ApplicationInfo.CATEGORY_AUDIO to KEY_AUDIO,
        ApplicationInfo.CATEGORY_VIDEO to KEY_VIDEO,
        ApplicationInfo.CATEGORY_IMAGE to KEY_IMAGE,
        ApplicationInfo.CATEGORY_SOCIAL to KEY_SOCIAL,
        ApplicationInfo.CATEGORY_NEWS to KEY_NEWS,
        ApplicationInfo.CATEGORY_MAPS to KEY_MAPS,
        ApplicationInfo.CATEGORY_PRODUCTIVITY to KEY_PRODUCTIVITY,
        ApplicationInfo.CATEGORY_ACCESSIBILITY to KEY_ACCESSIBILITY
    )

    private val heuristics: List<Pair<List<String>, String>> = listOf(
        listOf("game", "arcade", "puzzle") to KEY_GAME,
        listOf("music", "audio", "podcast", "radio", "player.fm") to KEY_AUDIO,
        listOf("video", "tube", "movie", "cinema", " tv", ".tv", "stream") to KEY_VIDEO,
        listOf("photo", "camera", "gallery", "image", "scan") to KEY_IMAGE,
        listOf("chat", "messag", "social", "mail", "talk", "meet", "dating") to KEY_SOCIAL,
        listOf("news", "magazin", "rss") to KEY_NEWS,
        listOf("map", "navigat", "gps", "transit", "travel") to KEY_MAPS,
        listOf("office", "docs", "sheet", "note", "calendar", "task", "calc", "keyboard") to KEY_PRODUCTIVITY
    )

    private val labels = mapOf(
        KEY_GAME to "Games",
        KEY_AUDIO to "Audio",
        KEY_VIDEO to "Video",
        KEY_IMAGE to "Photos",
        KEY_SOCIAL to "Social",
        KEY_NEWS to "News",
        KEY_MAPS to "Maps",
        KEY_PRODUCTIVITY to "Productivity",
        KEY_ACCESSIBILITY to "Accessibility",
        KEY_OTHER to "Other",
        KEY_HIDDEN to "Hidden"
    )

    private val defaultOrder = mapOf(
        KEY_GAME to 10,
        KEY_SOCIAL to 20,
        KEY_AUDIO to 30,
        KEY_VIDEO to 40,
        KEY_IMAGE to 50,
        KEY_NEWS to 60,
        KEY_MAPS to 70,
        KEY_PRODUCTIVITY to 80,
        KEY_ACCESSIBILITY to 90,
        KEY_OTHER to 1000
    )

    fun categoryKeyFor(app: ApplicationInfo, label: String?): String {
        declaredCategories[app.category]?.let { return it }
        if (app.flags and ApplicationInfo.FLAG_IS_GAME != 0) return KEY_GAME
        val haystack = (app.packageName + " " + (label ?: "")).lowercase()
        for ((keywords, key) in heuristics) {
            if (keywords.any { haystack.contains(it) }) return key
        }
        return KEY_OTHER
    }

    fun labelFor(key: String): String = labels[key] ?: key

    fun defaultSortOrderFor(key: String): Int = defaultOrder[key] ?: 500
}
