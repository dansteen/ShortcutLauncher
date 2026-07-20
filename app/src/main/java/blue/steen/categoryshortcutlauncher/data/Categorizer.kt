package blue.steen.categoryshortcutlauncher.data

import android.content.pm.ApplicationInfo
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Category assignment for newly seen apps. Priority:
 *  1. Name-matched regions (MirageID / Fabri / Workday)
 *  2. Automation keywords (Tasker ecosystem — Play just calls these TOOLS)
 *  3. The app's Play Store category (network lookup, cached by virtue of
 *     items only being categorized once)
 *  4. Developer-declared ApplicationInfo.category
 *  5. A light keyword fallback (sideloaded apps never resolve via Play)
 *  6. OTHER
 * Existing placements are never touched — this only runs for new items.
 */
object Categorizer {

    const val KEY_GAMES = "GAMES"
    const val KEY_MEDIA = "MEDIA"
    const val KEY_TOOLS = "TOOLS"
    const val KEY_AUTOMATION = "AUTOMATION"
    const val KEY_COMMUNICATION = "COMMUNICATION"
    const val KEY_SHOPPING = "SHOPPING"
    const val KEY_BUSINESS = "BUSINESS"
    const val KEY_WEB = "WEB"
    const val KEY_MIRAGEID = "MIRAGEID"
    const val KEY_FABRI = "FABRI"
    const val KEY_WORKDAY = "WORKDAY"
    const val KEY_OTHER = "OTHER"
    const val KEY_HIDDEN = "HIDDEN"

    private val nameRegions: List<Pair<List<String>, String>> = listOf(
        listOf("mirageid") to KEY_MIRAGEID,
        listOf("fabri") to KEY_FABRI,
        listOf("workday") to KEY_WORKDAY
    )

    private val automationKeywords = listOf(
        "tasker", "autoinput", "autonotification", "autovoice", "autotools",
        "automat", "macro", "keymapper", "key mapper", "shizuku", "ifttt"
    )

    /** Play Store applicationCategory -> region key. */
    private val playCategoryMap = mapOf(
        "MUSIC_AND_AUDIO" to KEY_MEDIA,
        "VIDEO_PLAYERS" to KEY_MEDIA,
        "ENTERTAINMENT" to KEY_MEDIA,
        "PHOTOGRAPHY" to KEY_MEDIA,
        "COMICS" to KEY_MEDIA,
        "SPORTS" to KEY_MEDIA,
        "BOOKS_AND_REFERENCE" to KEY_MEDIA,
        "COMMUNICATION" to KEY_COMMUNICATION,
        "SOCIAL" to KEY_COMMUNICATION,
        "DATING" to KEY_COMMUNICATION,
        "SHOPPING" to KEY_SHOPPING,
        "FOOD_AND_DRINK" to KEY_SHOPPING,
        "TOOLS" to KEY_TOOLS,
        "PERSONALIZATION" to KEY_TOOLS,
        "MAPS_AND_NAVIGATION" to KEY_TOOLS,
        "WEATHER" to KEY_TOOLS,
        "LIBRARIES_AND_DEMO" to KEY_TOOLS,
        "BUSINESS" to KEY_BUSINESS,
        "FINANCE" to KEY_BUSINESS,
        "PRODUCTIVITY" to KEY_BUSINESS,
        "NEWS_AND_MAGAZINES" to KEY_WEB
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

    private val fallbackHeuristics: List<Pair<List<String>, String>> = listOf(
        listOf("browser", "chrome", "firefox", "brave", "opera", "duckduck", "edge", "web") to KEY_WEB,
        listOf("game", "arcade", "puzzle", "dungeon", "emulat", "winlator") to KEY_GAMES,
        listOf("chat", "messag", "mail", "talk", "meet", "social", "phone", "dialer", "contact", "sms") to KEY_COMMUNICATION,
        listOf("music", "audio", "podcast", "video", "tube", "movie", "stream", "photo", "camera", "gallery", "player") to KEY_MEDIA,
        listOf("shop", "store", "market", "cart") to KEY_SHOPPING,
        listOf(
            "settings", "tool", "file", "manager", "calculat", "keyboard", "launcher",
            "vpn", "scan", "clock", "terminal", "console", "backup", "map", "print"
        ) to KEY_TOOLS,
        listOf("office", "docs", "note", "calendar", "bank", "financ", "invoice", "payroll") to KEY_BUSINESS
    )

    private val labels = mapOf(
        KEY_GAMES to "Games",
        KEY_MEDIA to "Media",
        KEY_TOOLS to "Tools & Settings",
        KEY_AUTOMATION to "Automation",
        KEY_COMMUNICATION to "Communication",
        KEY_SHOPPING to "Shopping",
        KEY_BUSINESS to "Business",
        KEY_WEB to "Web",
        KEY_MIRAGEID to "MirageID",
        KEY_FABRI to "Fabri",
        KEY_WORKDAY to "Workday",
        KEY_OTHER to "Other",
        KEY_HIDDEN to "Hidden"
    )

    private val defaultOrder = mapOf(
        KEY_GAMES to 10,
        KEY_MEDIA to 20,
        KEY_TOOLS to 30,
        KEY_AUTOMATION to 40,
        KEY_COMMUNICATION to 50,
        KEY_SHOPPING to 60,
        KEY_BUSINESS to 70,
        KEY_WEB to 80,
        KEY_MIRAGEID to 90,
        KEY_FABRI to 100,
        KEY_WORKDAY to 110,
        KEY_OTHER to 1000
    )

    /** Blocking (network); call from a background dispatcher. */
    fun categoryKeyFor(app: ApplicationInfo, label: String?): String {
        val haystack = (app.packageName + " " + (label ?: "")).lowercase()

        for ((keywords, key) in nameRegions) {
            if (keywords.any { haystack.contains(it) }) return key
        }
        if (automationKeywords.any { haystack.contains(it) }) return KEY_AUTOMATION

        fetchPlayCategory(app.packageName)?.let { play ->
            if (play.startsWith("GAME")) return KEY_GAMES
            playCategoryMap[play]?.let { return it }
        }

        declaredCategories[app.category]?.let { return it }
        if (app.flags and ApplicationInfo.FLAG_IS_GAME != 0) return KEY_GAMES

        for ((keywords, key) in fallbackHeuristics) {
            if (keywords.any { haystack.contains(it) }) return key
        }
        return KEY_OTHER
    }

    /** The app's Play Store listing category, or null if unlisted/offline. */
    private fun fetchPlayCategory(packageName: String): String? = try {
        val url = URL("https://play.google.com/store/apps/details?id=$packageName&hl=en&gl=US")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 6000
        connection.readTimeout = 6000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
        try {
            if (connection.responseCode != 200) {
                null
            } else {
                val body = connection.inputStream.bufferedReader().readText()
                Regex("\"applicationCategory\"\\s*:\\s*\"([A-Z_]+)\"")
                    .find(body)?.groupValues?.get(1)
                    .also { Log.d(TAG, "Play category for $packageName: $it") }
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        Log.d(TAG, "Play lookup failed for $packageName: $e")
        null
    }

    fun labelFor(key: String): String = labels[key] ?: key

    fun defaultSortOrderFor(key: String): Int = defaultOrder[key] ?: 500

    private const val TAG = "Categorizer"
}
