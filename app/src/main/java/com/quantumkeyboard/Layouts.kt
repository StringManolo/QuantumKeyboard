package com.quantumkeyboard

import android.view.KeyEvent

/**
 * The whole keyboard is this table.
 *
 * 10 keys, 5 outputs each: [tap, flick left, flick up, flick right, flick down].
 *
 * Keys 0-3  left block  (0 top-outer, 1 top-inner, 2 bottom-outer, 3 bottom-inner)
 * Keys 4-7  right block (4 top-inner, 5 top-outer, 6 bottom-inner, 7 bottom-outer)
 * Key  8    space (bottom center)      Key 9  backspace (top center)
 *
 * Layers: 0 letters, 1 digits/symbols, 2 PC keys (flick up on T).
 * Dragging sideways on the space key (>= 80 dp) swaps to the Hacker-style layout.
 * On the S key, flick up = recent words list, flick down = most used words list.
 *
 * Letters were placed by simulated annealing over English bigrams: vowels under
 * the right thumb, consonants under the left, so most letter pairs are typed by
 * alternating thumbs (which overlap in time).
 */
object Layouts {
  const val KEY_COUNT = 10
  const val KEY_SPACE = 8
  const val KEY_BACKSPACE = 9

  const val TAP = 0
  const val LEFT = 1
  const val UP = 2
  const val RIGHT = 3
  const val DOWN = 4

  const val LAYER_LETTERS = 0
  const val LAYER_SYMBOLS = 1
  const val LAYER_PC = 2

  const val MOD_CTRL = 1
  const val MOD_ALT = 2

  private fun t(s: String): Out = Out.Text(s)

  private fun k(code: Int, label: String, meta: Int = 0): Out = Out.Key(code, label, meta)

  private fun row(a: Out?, b: Out?, c: Out?, d: Out?, e: Out?): Array<Out?> = arrayOf(a, b, c, d, e)

  private val letters: Array<Array<Out?>> = arrayOf(
    row(t("r"), t("f"), t("x"), t("m"), t("w")),
    row(t("s"), t("p"), Out.ListMode(false), t("v"), Out.ListMode(true)),
    row(t("t"), t("c"), Out.SetLayer(LAYER_PC), t("j"), t("q")),
    row(t("n"), t("l"), t("k"), t("b"), t("d")),
    row(t("i"), t("/"), t("\""), t("y"), t("&")),
    row(t("o"), t("u"), t("z"), t("+"), t("g")),
    row(t("e"), t("!"), t("-"), t(":"), t(";")),
    row(t("a"), t("("), t("@"), t(")"), t("h")),
    row(t(" "), t(","), Out.Enter, t("."), Out.SetLayer(LAYER_SYMBOLS)),
    row(Out.Backspace, Out.DeleteWord, Out.Shift, t("'"), t("?"))
  )

  private val symbols: Array<Array<Out?>> = arrayOf(
    row(t("1"), t("@"), t("#"), t("\$"), t("%")),
    row(t("2"), t("&"), t("*"), t("-"), t("+")),
    row(t("3"), t("="), t("("), t(")"), t("_")),
    row(t("4"), t("["), t("]"), t("{"), t("0")),
    row(t("5"), t("/"), t("\\"), t("|"), t("~")),
    row(t("6"), t("^"), t("`"), t("\""), t("'")),
    row(t("7"), t(":"), t(";"), t("!"), t("?")),
    row(t("8"), t("}"), t("<"), t(">"), t("9")),
    row(t(" "), t(","), Out.Enter, t("."), Out.SetLayer(LAYER_LETTERS)),
    row(Out.Backspace, Out.DeleteWord, Out.Shift, t("'"), t("?"))
  )

  // PC keys. Arrows sit on the best key and use the flick direction itself.
  private val pc: Array<Array<Out?>> = arrayOf(
    row(k(KeyEvent.KEYCODE_F1, "F1"), k(KeyEvent.KEYCODE_F2, "F2"), k(KeyEvent.KEYCODE_F3, "F3"),
      k(KeyEvent.KEYCODE_F4, "F4"), k(KeyEvent.KEYCODE_F5, "F5")),
    row(k(KeyEvent.KEYCODE_F6, "F6"), k(KeyEvent.KEYCODE_F7, "F7"), k(KeyEvent.KEYCODE_F8, "F8"),
      k(KeyEvent.KEYCODE_F9, "F9"), k(KeyEvent.KEYCODE_F10, "F10")),
    row(Out.SetLayer(LAYER_LETTERS), null, null, null, null),
    row(Out.Mod(MOD_CTRL, "Ctrl"), Out.Mod(MOD_ALT, "Alt"), Out.Shift, null, null),
    row(k(KeyEvent.KEYCODE_TAB, "Tab"), k(KeyEvent.KEYCODE_ESCAPE, "Esc"),
      k(KeyEvent.KEYCODE_TAB, "⇧Tab", KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON),
      k(KeyEvent.KEYCODE_INSERT, "Ins"), null),
    row(k(KeyEvent.KEYCODE_F11, "F11"), k(KeyEvent.KEYCODE_F12, "F12"), null, null, null),
    row(Out.Enter, k(KeyEvent.KEYCODE_DPAD_LEFT, "←"), k(KeyEvent.KEYCODE_DPAD_UP, "↑"),
      k(KeyEvent.KEYCODE_DPAD_RIGHT, "→"), k(KeyEvent.KEYCODE_DPAD_DOWN, "↓")),
    row(k(KeyEvent.KEYCODE_FORWARD_DEL, "Del"), k(KeyEvent.KEYCODE_MOVE_HOME, "Home"),
      k(KeyEvent.KEYCODE_PAGE_UP, "PgUp"), k(KeyEvent.KEYCODE_MOVE_END, "End"),
      k(KeyEvent.KEYCODE_PAGE_DOWN, "PgDn")),
    row(t(" "), t(","), Out.Enter, t("."), Out.SetLayer(LAYER_LETTERS)),
    row(Out.Backspace, Out.DeleteWord, Out.Shift, t("'"), t("?"))
  )

  private fun table(layer: Int): Array<Array<Out?>> = when (layer) {
    LAYER_SYMBOLS -> symbols
    LAYER_PC -> pc
    else -> letters
  }

  /** Output shown on the keycap, or null when that direction is unused. */
  fun peek(layer: Int, key: Int, dir: Int): Out? = table(layer)[key][dir]

  /** Output for a gesture; an unused direction falls back to the key's tap. */
  fun resolve(layer: Int, key: Int, dir: Int): Out {
    val r = table(layer)[key]
    return r[dir] ?: r[TAP] ?: Out.Backspace
  }
}
