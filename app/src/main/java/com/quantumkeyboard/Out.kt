package com.quantumkeyboard

/** Everything a gesture can produce. */
sealed class Out {
  class Text(val s: String) : Out()
  class Word(val s: String) : Out()   // a whole word picked from the history list
  object Backspace : Out()
  object DeleteWord : Out()
  object Enter : Out()
  object Shift : Out()
  object Layer : Out()
}
