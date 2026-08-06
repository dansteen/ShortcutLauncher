package blue.steen.categoryshortcutlauncher.keys

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Process

/**
 * Icons for APP_SHORTCUT actions: the deep shortcut's own icon when the
 * system will give it to us (requires being the default launcher), else
 * the owning app's icon — callers badge that fallback with the shortcut's
 * name.
 */
object ShortcutIcons {

    data class Resolved(val icon: Bitmap?, val label: String?)

    /**
     * The (package, shortcutId?) an APP_SHORTCUT action points at. Deep
     * shortcuts carry both; intent-URI shortcuts only reveal a package
     * (parsed out of the stored URI), so their id is null.
     */
    fun targetOf(action: BindingActionEntity): Pair<String, String?>? {
        action.targetPackage?.let { return it to action.argument }
        val uri = action.argument ?: return null
        return try {
            val intent = Intent.parseUri(uri, 0)
            val pkg = intent.`package` ?: intent.component?.packageName ?: return null
            pkg to null
        } catch (e: Exception) {
            null
        }
    }

    /** The deep shortcut's own icon and label, when the system allows it. */
    fun resolve(context: Context, pkg: String, shortcutId: String?): Resolved {
        if (shortcutId == null) return Resolved(null, null)
        return try {
            val launcherApps =
                context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            if (!launcherApps.hasShortcutHostPermission()) return Resolved(null, null)
            val query = LauncherApps.ShortcutQuery()
                .setPackage(pkg)
                .setShortcutIds(listOf(shortcutId))
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                )
            val info = launcherApps.getShortcuts(query, Process.myUserHandle())
                ?.firstOrNull() ?: return Resolved(null, null)
            val icon = launcherApps.getShortcutIconDrawable(
                info, context.resources.displayMetrics.densityDpi
            )?.let(::toBitmap)
            Resolved(icon, info.shortLabel?.toString())
        } catch (e: Exception) {
            // Not the default launcher (or the shortcut vanished).
            Resolved(null, null)
        }
    }

    /** The owning app's icon, for the badge fallback. */
    fun appIcon(context: Context, pkg: String): Bitmap? = try {
        toBitmap(context.packageManager.getApplicationIcon(pkg))
    } catch (e: Exception) {
        null
    }

    /**
     * The shortcut's display name for the fallback badge: the stored
     * action label is "App: Shortcut", so everything after the first
     * colon is the shortcut's own name.
     */
    fun badgeName(action: BindingActionEntity): String? {
        val label = action.label.substringAfter(": ", "").trim()
        return label.ifBlank { null }
    }

    private fun toBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val width = drawable.intrinsicWidth.coerceIn(1, 512)
        val height = drawable.intrinsicHeight.coerceIn(1, 512)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(canvas)
        return bitmap
    }
}
