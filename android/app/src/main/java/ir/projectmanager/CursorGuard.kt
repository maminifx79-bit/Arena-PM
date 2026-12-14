package ir.projectmanager

import android.view.KeyEvent
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalView
import androidx.core.view.doOnPreDraw
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent

// Legacy Compose TextFieldKeyInput can use the new selection with the old
// paragraph layout when a printing key and DPAD arrive in a single frame.
// Keep the edit, discard only an unsafe same-frame cursor move. Do not
// enqueue replacement keys: the editor or the selection may change again.
internal class CursorGuard {
    private var editing = false
    fun reset() { editing = false }
    val pending get() = editing
    fun consume(code: Int, inserts: Boolean): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN -> return editing
            else -> if (inserts) editing = true
        }
        return false
    }
}

internal fun Modifier.guardCursor() = composed {
    val guard = remember { CursorGuard() }
    val view = LocalView.current
    this.onFocusChanged { if (!it.hasFocus) guard.reset() }
        .onPreviewKeyEvent { key ->
            val event = key.nativeKeyEvent
            if (event.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
            val pending = guard.pending
            val consumed = guard.consume(event.keyCode,
                event.unicodeChar != 0 || event.keyCode == KeyEvent.KEYCODE_PASTE ||
                    event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_V)
            if (!pending && guard.pending) {
                view.doOnPreDraw { guard.reset() }
                view.postInvalidateOnAnimation()
            }
            consumed
        }
}
