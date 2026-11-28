package com.quantumkeyboard

/**
 * The whole keyboard is this table.
 *
 * 10 keys, 5 outputs each: [tap, flick left, flick up, flick right, flick down].
 *
 * Keys 0-3  left block  (0 top-outer, 1 top-inner, 2 bottom-outer, 3 bottom-inner)
 * Keys 4-7  right block (4 top-inner, 5 top-outer, 6 bottom-inner, 7 bottom-outer)
 * Key  8    space (bottom center)      Key 9  backspace (top center)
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

  private fun t(s: String): Out = Out.Text(s)

  private fun row(a: Out?, b: Out?, c: Out?, d: Out?, e: Out?): Array<Out?> = arrayOf(a, b, c, d, e)

  private val letters: Array<Array<Out?>> = arrayOf(
    row(t("r"), t("f"), t("x"), t("m"), t("w")),
    row(t("s"), t("p"), null, t("v"), null),
    row(t("t"), t("c"), null, t("j"), t("q")),
    row(t("n"), t("l"), t("k"), t("b"), t("d")),
    row(t("i"), t("/"), t("\""), t("y"), t("&")),
    row(t("o"), t("u"), t("z"), t("+"), t("g")),
    row(t("e"), t("!"), t("-"), t(":"), t(";")),
    row(t("a"), t("("), t("@"), t(")"), t("h")),
    row(t(" "), t(","), Out.Enter, t("."), Out.Layer),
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
    row(t(" "), t(","), Out.Enter, t("."), Out.Layer),
    row(Out.Backspace, Out.DeleteWord, Out.Shift, t("'"), t("?"))
  )

  private fun table(layer: Int): Array<Array<Out?>> = if (layer == 0) letters else symbols

  /** Output shown on the keycap, or null when that direction is unused. */
  fun peek(layer: Int, key: Int, dir: Int): Out? = table(layer)[key][dir]

  /** Output for a gesture; an unused direction falls back to the key's tap. */
  fun resolve(layer: Int, key: Int, dir: Int): Out {
    val r = table(layer)[key]
    return r[dir] ?: r[TAP] ?: Out.Backspace
  }
}
