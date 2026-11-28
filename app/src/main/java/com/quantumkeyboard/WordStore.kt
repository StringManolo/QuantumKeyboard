package com.quantumkeyboard

import android.content.Context
import android.content.SharedPreferences

/**
 * Local-only word history: most recent words and usage counts.
 * Stored in private app preferences; never leaves the device.
 */
class WordStore private constructor(context: Context) {

  companion object {
    private const val MAX_RECENT = 200
    private const val MAX_WORDS = 3000
    private const val MAX_LIST = 200

    @Volatile
    private var instance: WordStore? = null

    fun get(context: Context): WordStore {
      val existing = instance
      if (existing != null) return existing
      synchronized(this) {
        val again = instance
        if (again != null) return again
        val created = WordStore(context.applicationContext)
        instance = created
        return created
      }
    }
  }

  private val prefs: SharedPreferences = context.getSharedPreferences("words", Context.MODE_PRIVATE)
  private val counts = HashMap<String, Int>()
  private val recent = ArrayList<String>()   // index 0 = newest
  private var dirty = false

  init {
    load()
  }

  @Synchronized
  fun add(word: String) {
    counts[word] = (counts[word] ?: 0) + 1
    recent.remove(word)
    recent.add(0, word)
    if (recent.size > MAX_RECENT) recent.removeAt(recent.size - 1)
    if (counts.size > MAX_WORDS) prune()
    dirty = true
  }

  /** Newest first. */
  @Synchronized
  fun recentList(): List<String> = ArrayList(recent)

  /** Most used first (ties: the more recent one first). */
  @Synchronized
  fun frequentList(): List<String> {
    val keys = ArrayList(counts.keys)
    keys.sortWith(Comparator { a, b ->
      val ca = counts[a] ?: 0
      val cb = counts[b] ?: 0
      if (ca != cb) {
        cb - ca
      } else {
        val ia = recent.indexOf(a).let { if (it < 0) Int.MAX_VALUE else it }
        val ib = recent.indexOf(b).let { if (it < 0) Int.MAX_VALUE else it }
        ia.compareTo(ib)
      }
    })
    return if (keys.size > MAX_LIST) ArrayList(keys.subList(0, MAX_LIST)) else keys
  }

  @Synchronized
  fun clear() {
    counts.clear()
    recent.clear()
    dirty = true
    save()
  }

  @Synchronized
  fun save() {
    if (!dirty) return
    dirty = false
    val sb = StringBuilder()
    for ((w, c) in counts) sb.append(w).append('\t').append(c).append('\n')
    prefs.edit()
      .putString("counts", sb.toString())
      .putString("recent", recent.joinToString("\n"))
      .apply()
  }

  private fun prune() {
    val keys = counts.entries.sortedBy { it.value }.map { it.key }
    var excess = counts.size - MAX_WORDS * 9 / 10
    for (k in keys) {
      if (excess <= 0) break
      if (!recent.contains(k)) {
        counts.remove(k)
        excess--
      }
    }
  }

  private fun load() {
    val c = prefs.getString("counts", null)
    if (c != null) {
      for (line in c.split('\n')) {
        val tab = line.indexOf('\t')
        if (tab <= 0) continue
        val n = line.substring(tab + 1).toIntOrNull() ?: continue
        counts[line.substring(0, tab)] = n
      }
    }
    val r = prefs.getString("recent", null)
    if (r != null) {
      for (w in r.split('\n')) if (w.isNotEmpty()) recent.add(w)
    }
  }
}
