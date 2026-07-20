package blue.steen.categoryshortcutlauncher.data

import android.content.pm.ApplicationInfo

/**
 * First-guess category assignment: the developer-declared ApplicationInfo.category
 * when present, cheap keyword heuristics otherwise, OTHER as the fallback.
 * Only consulted for items the user has never manually placed.
 */
object Categorizer {

    const val KEY_GAMES = "GAMES"
    const val KEY_MEDIA = "MEDIA"
    const val KEY_TOOLS = "TOOLS"
    const val KEY_COMMUNICATION = "COMMUNICATION"
    const val KEY_SHOPPING = "SHOPPING"
    const val KEY_BUSINESS = "BUSINESS"
    const val KEY_WEB = "WEB"
    const val KEY_OTHER = "OTHER"
    const val KEY_HIDDEN = "HIDDEN"

    /** Category keys from the pre-2 scheme, migrated away on upgrade. */
    val LEGACY_KEYS = setOf(
        "GAME", "AUDIO", "VIDEO", "IMAGE", "SOCIAL", "NEWS", "MAPS", "PRODUCTIVITY", "ACCESSIBILITY"
    )

    private val declaredCategories = mapOf(
        ApplicationInfo.CATEGORY_GAME to KEY_GAMES,
        ApplicationInfo.CATEGORY_AUDIO to KEY_MEDIA,
        ApplicationInfo.CATEGORY_VIDEO to KEY_MEDIA,
        ApplicationInfo.CATEGORY_IMAGE to KEY_MEDIA,
        ApplicationInfo.CATEGORY_SOCIAL to KEY_COMMUNICATION,
        ApplicationInfo.CATEGORY_NEWS to KEY_WEB,
        ApplicationInfo.CATEGORY_MAPS to KEY_TOOLS,
        ApplicationInfo.CATEGORY_PRODUCTIVITY to KEY_BUSINESS,
        ApplicationInfo.CATEGORY_ACCESSIBILITY to KEY_TOOLS
    )

    // First match wins; more specific buckets come first.
    private val heuristics: List<Pair<List<String>, String>> = listOf(
        listOf("browser", "chrome", "firefox", "brave", "opera", "duckduck", "edge", "internet", "web") to KEY_WEB,
        listOf("game", "arcade", "puzzle", "dungeon", "chess") to KEY_GAMES,
        listOf(
            "chat", "messag", "mail", "talk", "meet", "social", "phone", "dialer",
            "contact", "sms", "conference", "video call"
        ) to KEY_COMMUNICATION,
        listOf(
            "music", "audio", "podcast", "radio", "video", "tube", "movie", "cinema",
            "stream", "photo", "camera", "gallery", "image", "player", " tv", ".tv"
        ) to KEY_MEDIA,
        listOf("shop", "store", "market", "amazon", "cart", "deal", "coupon") to KEY_SHOPPING,
        listOf(
            "office", "docs", "sheet", "slide", "note", "calendar", "task", "project",
            "bank", "financ", "invoice", "payroll", "crm", "work"
        ) to KEY_BUSINESS,
        listOf(
            "settings", "tool", "file", "manager", "calculat", "keyboard", "launcher",
            "vpn", "scan", "clock", "alarm", "terminal", "backup", "clean", "map", "navigat", "gps"
        ) to KEY_TOOLS
    )

    private val labels = mapOf(
        KEY_GAMES to "Games",
        KEY_MEDIA to "Media",
        KEY_TOOLS to "Tools & Settings",
        KEY_COMMUNICATION to "Communication",
        KEY_SHOPPING to "Shopping",
        KEY_BUSINESS to "Business",
        KEY_WEB to "Web",
        KEY_OTHER to "Other",
        KEY_HIDDEN to "Hidden"
    )

    private val defaultOrder = mapOf(
        KEY_GAMES to 10,
        KEY_MEDIA to 20,
        KEY_TOOLS to 30,
        KEY_COMMUNICATION to 40,
        KEY_SHOPPING to 50,
        KEY_BUSINESS to 60,
        KEY_WEB to 70,
        KEY_OTHER to 1000
    )

    fun categoryKeyFor(app: ApplicationInfo, label: String?): String {
        declaredCategories[app.category]?.let { return it }
        if (app.flags and ApplicationInfo.FLAG_IS_GAME != 0) return KEY_GAMES
        val haystack = (app.packageName + " " + (label ?: "")).lowercase()
        for ((keywords, key) in heuristics) {
            if (keywords.any { haystack.contains(it) }) return key
        }
        return KEY_OTHER
    }

    fun labelFor(key: String): String = labels[key] ?: key

    fun defaultSortOrderFor(key: String): Int = defaultOrder[key] ?: 500
}
