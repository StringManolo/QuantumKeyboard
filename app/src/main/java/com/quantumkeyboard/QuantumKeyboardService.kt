package com.quantumkeyboard

import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/**
 * Glue between the view and the focused text field.
 * Deliberately has no dictionary, no autocorrect and no blocking round-trips
 * on the typing path: every character is a single async commitText().
 */
class QuantumKeyboardService : InputMethodService(), QuantumKeyboardView.Listener {

  private var keyboard: QuantumKeyboardView? = null
  private val handler = Handler(Looper.getMainLooper())

  private var capNext = false      // next letter is uppercase
  private var afterEnder = false   // last thing typed was . ? !

  private val requeryCaps = Runnable {
    capNext = queryCaps()
    afterEnder = false
    keyboard?.shifted = capNext
  }

  override fun onCreateInputView(): View {
    val v = QuantumKeyboardView(this, this)
    keyboard = v
    return v
  }

  override fun onEvaluateFullscreenMode(): Boolean = false

  override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
    super.onStartInputView(info, restarting)
    handler.removeCallbacks(requeryCaps)
    if (!restarting) {
      val cls = (info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
      val numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
      keyboard?.layer = if (numeric) 1 else 0
    }
    capNext = queryCaps()
    afterEnder = false
    keyboard?.shifted = capNext
  }

  override fun onDestroy() {
    handler.removeCallbacksAndMessages(null)
    super.onDestroy()
  }

  override fun onOutput(output: Out) {
    val ic = currentInputConnection ?: return
    handler.removeCallbacks(requeryCaps)
    when (output) {
      is Out.Text -> {
        var s = output.s
        if (capNext && s.length == 1 && s[0].isLetter()) s = s.uppercase()
        ic.commitText(s, 1)
        track(output.s)
      }
      Out.Backspace -> {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        afterDelete()
      }
      Out.DeleteWord -> {
        deleteWord(ic)
        afterDelete()
      }
      Out.Enter -> {
        if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        capNext = true
        afterEnder = false
      }
      Out.Shift -> capNext = !capNext
      Out.Layer -> {
        val k = keyboard
        if (k != null) k.layer = 1 - k.layer
      }
    }
    keyboard?.shifted = capNext
  }

  /** Local auto-capitalisation state machine (no IPC per keystroke). */
  private fun track(s: String) {
    when (s) {
      ".", "?", "!" -> {
        afterEnder = true
        capNext = false
      }
      " " -> {
        if (afterEnder) {
          capNext = true
          afterEnder = false
        }
      }
      else -> {
        capNext = false
        afterEnder = false
      }
    }
  }

  /** After deleting we no longer know the caps state; re-ask the editor once typing pauses. */
  private fun afterDelete() {
    capNext = false
    afterEnder = false
    handler.postDelayed(requeryCaps, 200L)
  }

  private fun deleteWord(ic: InputConnection) {
    val before = ic.getTextBeforeCursor(48, 0) ?: return
    if (before.isEmpty()) return
    var i = before.length
    while (i > 0 && before[i - 1].isWhitespace()) i--
    while (i > 0 && !before[i - 1].isWhitespace()) i--
    ic.deleteSurroundingText(before.length - i, 0)
  }

  private fun queryCaps(): Boolean {
    val ei = currentInputEditorInfo ?: return false
    if (ei.inputType == InputType.TYPE_NULL) return false
    val ic = currentInputConnection ?: return false
    return ic.getCursorCapsMode(ei.inputType) != 0
  }
}
