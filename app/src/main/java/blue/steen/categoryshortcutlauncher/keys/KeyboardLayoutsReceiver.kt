package blue.steen.categoryshortcutlauncher.keys

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Advertises the physical-keyboard layouts in res/xml/keyboard_layouts.xml
 * (e.g. "Caps Lock as Escape"). The system reads them from this receiver's
 * meta-data when populating Settings > Physical keyboard; the broadcast
 * itself needs no handling.
 */
class KeyboardLayoutsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
