package com.quantumkeyboard

/** Everything a gesture can produce. */
sealed class Out {
  class Text(val s: String) : Out()
  object Backspace : Out()
  object DeleteWord : Out()
  object Enter : Out()
  object Shift : Out()
  object Layer : Out()
}
