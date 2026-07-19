package blue.steen.categoryshortcutlauncher.data

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Persists an incoming CONFIRM_PIN_SHORTCUT request as a homescreen item, in
 * addition to the original Tasker flow (which converts it to an intent URI).
 * Call before the request is accepted so the ShortcutInfo is still valid.
 */
object PinPersist {

    @JvmStatic
    fun persistPin(context: Context, intent: Intent?) {
        val extra = intent?.getParcelableExtra<android.os.Parcelable>(LauncherApps.EXTRA_PIN_ITEM_REQUEST)
        val request = extra as? LauncherApps.PinItemRequest ?: return
        if (request.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) return
        val info = request.shortcutInfo ?: return
        val label = info.shortLabel?.toString() ?: info.longLabel?.toString() ?: info.`package`
        // Fast single-row insert; the receiver activity finishes immediately after.
        runBlocking(Dispatchers.IO) {
            LauncherRepository.get(context).addPinnedShortcut(info.`package`, info.id, label)
        }
    }
}
