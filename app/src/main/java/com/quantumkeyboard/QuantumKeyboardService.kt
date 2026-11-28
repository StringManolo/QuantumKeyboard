package com.quantumkeyboard

import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

  companion object {
    private const val DOUBLE_TAP_MS = 400L
  }

  private var keyboard: QuantumKeyboardView? = null
  private val handler = Handler(Looper.getMainLooper())
  private val store by lazy { WordStore.get(this) }

  private var capNext = false      // next letter is uppercase (one-shot shift or auto-caps)
  private var userShift = false    // capNext was asked for by the user (counts as Shift for arrows etc.)
  private var capsLock = false     // caps lock (double tap on Shift)
  private var afterEnder = false   // last thing typed was . ? !
  private var lastShiftTap = 0L

  private var modMask = 0          // Ctrl / Alt active: armed for the next key, or locked
  private var lockMask = 0         // subset of modMask that is locked (double tap)
  private val lastModTap = LongArray(2)

  private val wordBuf = StringBuilder()   // letters typed since the last separator
  private var learning = true             // false in password fields / incognito editors

  private val requeryCaps = Runnable {
    capNext = queryCaps()
    userShift = false
    afterEnder = false
    pushState()
  }

  private val saveWords = Runnable { store.save() }

  override fun onCreateInputView(): View {
    val v = QuantumKeyboardView(this, this)
    keyboard = v
    pushState()
    return v
  }

  override fun onEvaluateFullscreenMode(): Boolean = false

  override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
    super.onStartInputView(info, restarting)
    handler.removeCallbacks(requeryCaps)
    val type = info?.inputType ?: 0
    val cls = type and InputType.TYPE_MASK_CLASS
    val variation = type and InputType.TYPE_MASK_VARIATION
    if (!restarting) {
      val numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
      keyboard?.closeList()
      keyboard?.layer = if (numeric) Layouts.LAYER_SYMBOLS else Layouts.LAYER_LETTERS
      wordBuf.setLength(0)
      modMask = 0
      lockMask = 0
      capsLock = false
    }
    val password =
      (cls == InputType.TYPE_CLASS_TEXT && (
        variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
          variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
          variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
        (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    val noLearning = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
    learning = !(password || noLearning)
    capNext = queryCaps()
    userShift = false
    afterEnder = false
    pushState()
  }

  override fun onFinishInput() {
    super.onFinishInput()
    wordBuf.setLength(0)
    handler.removeCallbacks(saveWords)
    store.save()
  }

  override fun onDestroy() {
    handler.removeCallbacksAndMessages(null)
    store.save()
    super.onDestroy()
  }

  override fun wordList(frequent: Boolean): List<String> =
    if (frequent) store.frequentList() else store.recentList()

  override fun onOutput(output: Out) {
    val ic = currentInputConnection ?: return
    handler.removeCallbacks(requeryCaps)
    when (output) {
      is Out.Text -> {
        val code = if (modMask != 0) keyCodeFor(output.s) else 0
        if (code != 0) {
          // Ctrl/Alt + letter: a real key event (Ctrl+C, Ctrl+Z, Alt+F...)
          sendKeyEv(code, 0)
          wordBuf.setLength(0)
        } else {
          var s = output.s
          if ((capNext || capsLock) && s.length == 1 && s[0].isLetter()) s = s.uppercase()
          ic.commitText(s, 1)
          track(output.s)
          trackWord(output.s)
          consumeMods()
        }
      }
      is Out.Word -> typeWord(ic, output.s)
      is Out.Key -> {
        sendKeyEv(output.code, output.meta)
        wordBuf.setLength(0)
      }
      is Out.Mod -> toggleMod(output.bit)
      is Out.SetLayer -> keyboard?.layer = output.layer
      Out.SwapKeyboard, Out.NextPage -> {
        // handled inside the view
      }
      is Out.ListMode -> {
        // handled inside the view
      }
      Out.Backspace -> {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        if (wordBuf.isNotEmpty()) wordBuf.setLength(wordBuf.length - 1)
        afterDelete()
      }
      Out.DeleteWord -> {
        deleteWord(ic)
        wordBuf.setLength(0)
        afterDelete()
      }
      Out.Enter -> {
        flushWord()
        if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        capNext = true
        userShift = false
        afterEnder = false
      }
      Out.Shift -> toggleShift()
    }
    if (!capNext) userShift = false
    pushState()
  }

  /** Shift: tap = next letter only, double tap = caps lock, tap again = off. */
  private fun toggleShift() {
    val now = SystemClock.uptimeMillis()
    val quick = now - lastShiftTap < DOUBLE_TAP_MS
    lastShiftTap = now
    if (capsLock) {
      capsLock = false
      capNext = false
      userShift = false
    } else if (quick) {
      capsLock = true
      capNext = false
      userShift = false
    } else {
      capNext = !capNext
      userShift = capNext
    }
  }

  /** Ctrl / Alt: tap = next key only, double tap = lock, tap again = off. */
  private fun toggleMod(bit: Int) {
    val now = SystemClock.uptimeMillis()
    val i = if (bit == Layouts.MOD_CTRL) 0 else 1
    val quick = now - lastModTap[i] < DOUBLE_TAP_MS
    lastModTap[i] = now
    if ((lockMask and bit) != 0) {
      lockMask = lockMask and bit.inv()
      modMask = modMask and bit.inv()
    } else if ((modMask and bit) != 0) {
      if (quick) lockMask = lockMask or bit else modMask = modMask and bit.inv()
    } else {
      modMask = modMask or bit
    }
  }

  /** One-shot modifiers are used up; locked ones stay. */
  private fun consumeMods() {
    modMask = lockMask
  }

  private fun pushState() {
    val k = keyboard ?: return
    k.shifted = capNext || capsLock
    k.capsLock = capsLock
    k.mods = modMask
    k.locks = lockMask
  }

  /** Key code for a character that can take part in a shortcut, or 0. */
  private fun keyCodeFor(s: String): Int {
    if (s.length != 1) return 0
    val c = s[0].lowercaseChar()
    return when {
      c in 'a'..'z' -> KeyEvent.KEYCODE_A + (c - 'a')
      c in '0'..'9' -> KeyEvent.KEYCODE_0 + (c - '0')
      c == ' ' -> KeyEvent.KEYCODE_SPACE
      else -> 0
    }
  }

  /** Send a real key press (down + up) with the active modifiers. */
  private fun sendKeyEv(code: Int, extraMeta: Int) {
    val ic = currentInputConnection ?: return
    var meta = extraMeta
    if ((modMask and Layouts.MOD_CTRL) != 0) meta = meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    if ((modMask and Layouts.MOD_ALT) != 0) meta = meta or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
    if (capsLock || userShift) meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
    val now = SystemClock.uptimeMillis()
    ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
    ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
    if (userShift) {
      userShift = false
      capNext = false
    }
    consumeMods()
  }

  /** Type a word picked from the history list (replaces the word being typed, if any), plus a space. */
  private fun typeWord(ic: InputConnection, word: String) {
    if (wordBuf.isNotEmpty()) {
      val n = wordBuf.length
      val before = ic.getTextBeforeCursor(n, 0)
      if (before != null && before.toString().lowercase() == wordBuf.toString()) {
        ic.deleteSurroundingText(n, 0)
      }
      wordBuf.setLength(0)
    }
    var s = word
    if (capsLock) {
      s = s.uppercase()
    } else if (capNext && s.isNotEmpty()) {
      s = s.substring(0, 1).uppercase() + s.substring(1)
    }
    ic.commitText(s + " ", 1)
    if (learning) {
      store.add(word)
      scheduleSave()
    }
    capNext = false
    userShift = false
    afterEnder = false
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

  /** Word history bookkeeping: letters build a word, anything else finishes it. */
  private fun trackWord(s: String) {
    if (s.length == 1 && (s[0].isLetter() || s[0] == '\'')) {
      if (wordBuf.length < 40) wordBuf.append(s.lowercase())
    } else {
      flushWord()
    }
  }

  private fun flushWord() {
    val w = wordBuf.toString().trim('\'')
    wordBuf.setLength(0)
    if (learning && (w.length >= 2 || w == "a" || w == "i")) {
      store.add(w)
      scheduleSave()
    }
  }

  private fun scheduleSave() {
    handler.removeCallbacks(saveWords)
    handler.postDelayed(saveWords, 3000L)
  }

  /** After deleting we no longer know the caps state; re-ask the editor once typing pauses. */
  private fun afterDelete() {
    capNext = false
    userShift = false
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
