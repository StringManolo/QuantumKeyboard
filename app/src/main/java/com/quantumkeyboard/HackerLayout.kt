package com.quantumkeyboard

import android.view.KeyEvent

/** One key of the Hacker-style layout. Weight = relative width inside its row. */
class HKey(
  val label: String,
  val weight: Float,
  val out: Out,
  val repeat: Boolean = false,   // auto-repeats while held (arrows, backspace)
  val isSpace: Boolean = false   // fires on release; a sideways drag swaps keyboards instead
)

/**
 * A classic 5-row PC keyboard (in the spirit of Hacker's Keyboard):
 * three pages (letters, symbols, Fn/nav), same bottom row with Ctrl, Alt,
 * page key, space, arrows and Enter.
 */
object HackerLayout {
  const val PAGES = 3

  private const val CTRL = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON

  private fun ch(s: String): HKey = HKey(s, 1f, Out.Text(s))

  private fun chars(s: String): Array<HKey> = Array(s.length) { ch(s[it].toString()) }

  private fun key(code: Int, label: String, w: Float = 1f, rep: Boolean = false): HKey =
    HKey(label, w, Out.Key(code, label, 0), rep)

  private fun chord(code: Int, label: String): HKey = HKey(label, 1f, Out.Key(code, label, CTRL))

  private val shift = HKey("⇧", 1.4f, Out.Shift)
  private val bksp = HKey("⌫", 1.5f, Out.Backspace, true)

  private fun bottom(pageLabel: String): Array<HKey> = arrayOf(
    HKey("Ctrl", 1f, Out.Mod(Layouts.MOD_CTRL, "Ctrl")),
    HKey("Alt", 1f, Out.Mod(Layouts.MOD_ALT, "Alt")),
    HKey(pageLabel, 1.2f, Out.NextPage),
    HKey("space", 2.6f, Out.Text(" "), false, true),
    key(KeyEvent.KEYCODE_DPAD_LEFT, "←", 1f, true),
    key(KeyEvent.KEYCODE_DPAD_DOWN, "↓", 1f, true),
    key(KeyEvent.KEYCODE_DPAD_UP, "↑", 1f, true),
    key(KeyEvent.KEYCODE_DPAD_RIGHT, "→", 1f, true),
    HKey("↵", 1.4f, Out.Enter)
  )

  private val abc: Array<Array<HKey>> = arrayOf(
    chars("1234567890"),
    chars("qwertyuiop"),
    chars("asdfghjkl") + bksp,
    arrayOf(shift) + chars("zxcvbnm,."),
    bottom("?123")
  )

  private val sym: Array<Array<HKey>> = arrayOf(
    chars("!@#\$%^&*()"),
    chars("-_=+[]{}\\|"),
    chars(";:'\",./?`") + bksp,
    arrayOf(
      shift, ch("~"), ch("<"), ch(">"),
      key(KeyEvent.KEYCODE_TAB, "Tab", 1.3f),
      key(KeyEvent.KEYCODE_ESCAPE, "Esc", 1.3f),
      key(KeyEvent.KEYCODE_FORWARD_DEL, "Del", 1.3f, true)
    ),
    bottom("Fn")
  )

  private val fn: Array<Array<HKey>> = arrayOf(
    arrayOf(
      key(KeyEvent.KEYCODE_F1, "F1"), key(KeyEvent.KEYCODE_F2, "F2"), key(KeyEvent.KEYCODE_F3, "F3"),
      key(KeyEvent.KEYCODE_F4, "F4"), key(KeyEvent.KEYCODE_F5, "F5"), key(KeyEvent.KEYCODE_F6, "F6"),
      key(KeyEvent.KEYCODE_F7, "F7"), key(KeyEvent.KEYCODE_F8, "F8"), key(KeyEvent.KEYCODE_F9, "F9"),
      key(KeyEvent.KEYCODE_F10, "F10")
    ),
    arrayOf(
      key(KeyEvent.KEYCODE_F11, "F11"), key(KeyEvent.KEYCODE_F12, "F12"),
      key(KeyEvent.KEYCODE_ESCAPE, "Esc"), key(KeyEvent.KEYCODE_TAB, "Tab"),
      key(KeyEvent.KEYCODE_INSERT, "Ins"), key(KeyEvent.KEYCODE_FORWARD_DEL, "Del", 1f, true),
      key(KeyEvent.KEYCODE_MOVE_HOME, "Home"), key(KeyEvent.KEYCODE_MOVE_END, "End"),
      key(KeyEvent.KEYCODE_PAGE_UP, "PgUp", 1f, true), key(KeyEvent.KEYCODE_PAGE_DOWN, "PgDn", 1f, true)
    ),
    arrayOf(
      chord(KeyEvent.KEYCODE_A, "^A"), chord(KeyEvent.KEYCODE_C, "^C"), chord(KeyEvent.KEYCODE_V, "^V"),
      chord(KeyEvent.KEYCODE_X, "^X"), chord(KeyEvent.KEYCODE_Z, "^Z"), chord(KeyEvent.KEYCODE_Y, "^Y"),
      chord(KeyEvent.KEYCODE_S, "^S"), chord(KeyEvent.KEYCODE_F, "^F"), chord(KeyEvent.KEYCODE_D, "^D"),
      bksp
    ),
    arrayOf(
      shift,
      chord(KeyEvent.KEYCODE_L, "^L"), chord(KeyEvent.KEYCODE_R, "^R"), chord(KeyEvent.KEYCODE_U, "^U"),
      chord(KeyEvent.KEYCODE_K, "^K"), chord(KeyEvent.KEYCODE_E, "^E"), chord(KeyEvent.KEYCODE_W, "^W"),
      chord(KeyEvent.KEYCODE_B, "^B")
    ),
    bottom("abc")
  )

  fun page(p: Int): Array<Array<HKey>> = when (p) {
    1 -> sym
    2 -> fn
    else -> abc
  }
}
