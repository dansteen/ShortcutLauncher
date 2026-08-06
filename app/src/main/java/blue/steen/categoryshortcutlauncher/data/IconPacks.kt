package blue.steen.categoryshortcutlauncher.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import org.xmlpull.v1.XmlPullParser

/**
 * Read-only access to locally installed icon packs (ADW/Nova/Go-theme
 * style). A pack is just an APK whose resources hold the icons; the
 * conventional `drawable.xml` (else `appfilter.xml`) resource lists them.
 */
object IconPacks {

    /** The intent actions icon packs conventionally register for. */
    private val THEME_ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.gau.go.launcherex.theme",
        "org.adw.ActivityStarter.THEMES"
    )

    data class Pack(val packageName: String, val label: String)

    fun installedPacks(context: Context): List<Pack> {
        val pm = context.packageManager
        return THEME_ACTIONS
            .flatMap { action ->
                try {
                    pm.queryIntentActivities(Intent(action), 0)
                } catch (e: Exception) {
                    emptyList()
                }
            }
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .map { Pack(it.packageName, pm.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * Every drawable name the pack lists. `drawable.xml` enumerates the
     * pack's full catalog; `appfilter.xml` (per-app mappings) is the
     * fallback for packs that don't ship one.
     */
    fun iconNames(context: Context, packageName: String): List<String> {
        val res = try {
            context.packageManager.getResourcesForApplication(packageName)
        } catch (e: Exception) {
            return emptyList()
        }
        val names = LinkedHashSet<String>()
        for (xmlName in listOf("drawable", "appfilter")) {
            val id = res.getIdentifier(xmlName, "xml", packageName)
            if (id == 0) continue
            try {
                val parser = res.getXml(id)
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "item") {
                        val drawable = parser.getAttributeValue(null, "drawable")
                        if (!drawable.isNullOrBlank()) names.add(drawable)
                    }
                    event = parser.next()
                }
            } catch (e: Exception) {
                // Malformed pack XML: use whatever parsed so far.
            }
            if (names.isNotEmpty()) break
        }
        return names.toList()
    }

    /** Renders one of the pack's drawables to a bitmap, or null. */
    fun loadIcon(context: Context, packageName: String, drawableName: String): Bitmap? {
        return try {
            val res = context.packageManager.getResourcesForApplication(packageName)
            val id = res.getIdentifier(drawableName, "drawable", packageName)
            if (id == 0) return null
            val drawable = res.getDrawable(id, null) ?: return null
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                drawable.bitmap
            } else {
                val w = drawable.intrinsicWidth.coerceIn(1, 512)
                val h = drawable.intrinsicHeight.coerceIn(1, 512)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, w, h)
                drawable.draw(canvas)
                bitmap
            }
        } catch (e: Exception) {
            null
        }
    }
}
