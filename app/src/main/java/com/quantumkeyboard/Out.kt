package com.quantumkeyboard

/** Everything a gesture can produce. */
sealed class Out {
  class Text(val s: String) : Out()
  class Word(val s: String) : Out()                                  // a whole word picked from the history list
  class Key(val code: Int, val label: String, val meta: Int) : Out() // a raw PC-style key event (arrows, Tab, F1...)
  class Mod(val bit: Int, val label: String) : Out()                 // sticky one-shot modifier (Ctrl / Alt / Shift)
  class SetLayer(val layer: Int) : Out()
  class ListMode(val frequent: Boolean) : Out()                      // open the word list (handled by the view)
  object Backspace : Out()
  object DeleteWord : Out()
  object Enter : Out()
  object Shift : Out()
}
