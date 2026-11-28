package com.quantumkeyboard

/** Everything a gesture can produce. */
sealed class Out {
  class Text(val s: String) : Out()
  class Word(val s: String) : Out()                                  // a whole word picked from the history list
  class Key(val code: Int, val label: String, val meta: Int) : Out() // a raw PC-style key event (arrows, Tab, F1...)
  class Mod(val bit: Int, val label: String) : Out()                 // Ctrl / Alt: tap = next key only, double tap = lock
  class SetLayer(val layer: Int) : Out()
  class ListMode(val frequent: Boolean) : Out()                      // open the word list (handled by the view)
  object SwapKeyboard : Out()                                        // flick layout <-> Hacker-style layout (view)
  object NextPage : Out()                                            // Hacker layout: abc -> symbols -> Fn (view)
  object Backspace : Out()
  object DeleteWord : Out()
  object Enter : Out()
  object Shift : Out()                                               // tap = next letter, double tap = caps lock
}
