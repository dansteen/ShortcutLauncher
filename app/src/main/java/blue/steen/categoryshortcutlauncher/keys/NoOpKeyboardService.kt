package blue.steen.categoryshortcutlauncher.keys

import android.inputmethodservice.InputMethodService

/**
 * An input method that shows nothing at all. With a physical keyboard
 * attached, the system otherwise still surfaces the soft keyboard's
 * toolbar strip whenever a text field gains focus; while this IME is
 * active there is simply nothing to show. Hardware keys pass through
 * untouched. [KeyShortcutService] can make it the default automatically
 * while a physical keyboard is connected (and restore the previous IME
 * on disconnect) when that option is enabled.
 */
class NoOpKeyboardService : InputMethodService() {

    /** Never show an input view — that's the whole point. */
    override fun onEvaluateInputViewShown(): Boolean = false

    override fun onEvaluateFullscreenMode(): Boolean = false
}
