package com.phoneuse.ui.chat

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Restarts the window's input connection (v0.0.77, the owner: "아직도 입력창 보내고 안사라져").
 *
 * Emptying the draft and rebuilding the text field (`key(fieldEpoch)`) was not enough on a Samsung Korean keyboard:
 * the IME still holds the half-composed syllable of the last word, and when the rebuilt field takes focus it pushes
 * that composition back into the empty field. `InputMethodManager.restartInput` drops the IME's input connection and
 * its composing state for this window, so the new field starts with no syllable waiting to land in it.
 *
 * The returned function is safe to call from any send path: failures are ignored, and a device without an IME
 * simply does nothing.
 */
@Composable
internal fun rememberImeReset(): () -> Unit {
    val view = LocalView.current
    return remember(view) {
        {
            runCatching {
                val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.restartInput(view)
            }
        }
    }
}
