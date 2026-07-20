package blue.steen.categoryshortcutlauncher.fire

import android.app.Activity
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Parcelable
import android.widget.Toast
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Handles CONFIRM_PIN_SHORTCUT ("Add to home screen" from other apps):
 * accepts the pin request and persists the shortcut as a homescreen item
 * beside its source app, marked new. Pinned shortcuts are ordinary items
 * from then on — launched, moved, hidden, and removed like apps.
 */
class PinShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val request = intent
            ?.getParcelableExtra<Parcelable>(LauncherApps.EXTRA_PIN_ITEM_REQUEST)
            as? LauncherApps.PinItemRequest
        val info = request
            ?.takeIf { it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT && it.isValid }
            ?.shortcutInfo

        if (request != null && info != null) {
            request.accept()
            val label = info.shortLabel?.toString() ?: info.longLabel?.toString() ?: info.`package`
            // Fast single-row insert; this activity finishes immediately after.
            runBlocking(Dispatchers.IO) {
                LauncherRepository.get(this@PinShortcutActivity)
                    .addPinnedShortcut(info.`package`, info.id, label)
            }
            Toast.makeText(this, "\"$label\" pinned", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
