package com.quantumkeyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.SparseArray
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The entire keyboard UI + input logic. Two layouts share this view:
 *
 * 1. Flick layout (default). One gesture = one character, and the gesture is a
 *    *direction*, not a position. Keys are huge, flicks commit the instant the
 *    thumb leaves the dead zone, every finger is tracked independently, and
 *    characters are emitted in touch-DOWN order so both thumbs can overlap.
 *    Flick up / down on S opens a recent / most used word list.
 * 2. Hacker-style layout: classic 5-row PC keyboard (letters, symbols, Fn/nav).
 *
 * Dragging sideways on the space key (>= 80 dp) swaps between the two layouts.
 */
class QuantumKeyboardView(context: Context, private val listener: Listener) : View(context) {

  interface Listener {
    fun onOutput(output: Out)
    fun wordList(frequent: Boolean): List<String>
  }

  companion object {
    private const val FLICK_DP = 18f          // distance that turns a touch into a flick
    private const val HOLD_MS = 150L          // unmoved touch held this long = tap, committed now
    private const val REPEAT_DELAY_MS = 350L  // auto-repeat start (from touch down)
    private const val REPEAT_MS = 45L         // auto-repeat interval
    private const val SLOP_DP = 10f           // list: movement beyond this is a scroll, not a tap
    private const val SWAP_DP = 80f           // sideways drag on space that swaps keyboards
    private const val HACKER_ROW_DP = 48f     // Hacker layout: 5 rows of this height
  }

  private inner class Touch(val id: Int, val key: Int, val x0: Float, val y0: Float) {
    var ly = y0
    var output: Out? = null
    var repeating = false
    val hold = Runnable { onHold(this@Touch) }
    val repeat: Runnable = object : Runnable {
      override fun run() {
        if (!repeating) return
        listener.onOutput(Out.Backspace)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        ui.postDelayed(this, REPEAT_MS)
      }
    }
  }

  private class HCell(val key: HKey, val rect: RectF)

  private inner class HTouch(val id: Int, val cell: HCell, val x0: Float) {
    var swapped = false
    val rep: Runnable = object : Runnable {
      override fun run() {
        if (hTouches.get(id) !== this@HTouch) return
        hFire(cell.key.out)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        ui.postDelayed(this, REPEAT_MS)
      }
    }
  }

  private val density = resources.displayMetrics.density
  private val flickPx = FLICK_DP * density
  private val slopPx = SLOP_DP * density
  private val swapPx = SWAP_DP * density
  private val radius = 10f * density
  private val ui = Handler(Looper.getMainLooper())

  private val rects = Array(Layouts.KEY_COUNT) { RectF() }
  private val tmp = RectF()
  private val pressed = IntArray(Layouts.KEY_COUNT)
  private val touches = SparseArray<Touch>()
  private val order = ArrayList<Touch>()   // touch-down order; emission happens strictly in this order

  // Hacker-style layout
  private var hacker = false
  private var hPage = 0
  private val hCells = ArrayList<HCell>()
  private val hTouches = SparseArray<HTouch>()

  // word list mode
  private var listMode = false
  private var listFrequent = false
  private var words: List<String> = emptyList()
  private var listOffset = 0f              // px; 0 = newest/most used at the bottom, grows as you reveal older ones
  private var lPointer = -1
  private var lDownY = 0f
  private var lLastY = 0f
  private var lMoved = false
  private var lNoSelect = false
  private var vt: VelocityTracker? = null
  private var flingV = 0f                  // px per second
  private val flingStep: Runnable = object : Runnable {
    override fun run() {
      if (!listMode) return
      val before = listOffset
      scrollBy(flingV * 0.016f)
      flingV *= 0.94f
      if (abs(flingV) > 40f && listOffset != before) ui.postDelayed(this, 16L) else flingV = 0f
    }
  }

  var layer: Int = 0
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  /** Letters are shown uppercase (one-shot shift, auto-caps or caps lock). */
  var shifted: Boolean = false
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  var capsLock: Boolean = false
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  /** Active modifiers (Layouts.MOD_*): armed for the next key or locked. */
  var mods: Int = 0
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  /** Subset of [mods] that is locked (double tap). */
  var locks: Int = 0
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  private val colText = 0xFFE8EAED.toInt()
  private val colSub = 0xFF7F8BA0.toInt()
  private val colAccent = 0xFF4DD0E1.toInt()
  private val colLock = 0xFFFFB74D.toInt()

  private val bgPaint = Paint().apply { color = 0xFF0E1014.toInt() }
  private val overlayPaint = Paint().apply { color = 0xF2090B0E.toInt() }
  private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1B1F27.toInt() }
  private val keyDownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E3A4A.toInt() }
  private val tapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = colText
    textAlign = Paint.Align.CENTER
  }
  private val flickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = colSub
    textAlign = Paint.Align.CENTER
  }

  /** Called by the service when a new text field gets focus. */
  fun closeList() {
    if (listMode) exitList()
  }

  // ---------------------------------------------------------------- layout

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val h = if (hacker) {
      (5 * HACKER_ROW_DP * density).toInt()
    } else {
      val screenH = resources.displayMetrics.heightPixels
      val minH = (150 * density).toInt()
      val maxH = (260 * density).toInt()
      (screenH * 0.30f).toInt().coerceIn(minH, maxH)
    }
    setMeasuredDimension(w, h)
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    val fw = w.toFloat()
    val fh = h.toFloat()
    val cols = floatArrayOf(0.205f, 0.205f, 0.18f, 0.205f, 0.205f)
    val xs = FloatArray(6)
    for (i in 0 until 5) xs[i + 1] = xs[i] + cols[i] * fw
    xs[5] = fw
    val mid = fh / 2f
    rects[0].set(xs[0], 0f, xs[1], mid)
    rects[1].set(xs[1], 0f, xs[2], mid)
    rects[2].set(xs[0], mid, xs[1], fh)
    rects[3].set(xs[1], mid, xs[2], fh)
    rects[4].set(xs[3], 0f, xs[4], mid)
    rects[5].set(xs[4], 0f, xs[5], mid)
    rects[6].set(xs[3], mid, xs[4], fh)
    rects[7].set(xs[4], mid, xs[5], fh)
    val split = fh * 0.4f
    rects[Layouts.KEY_BACKSPACE].set(xs[2], 0f, xs[3], split)
    rects[Layouts.KEY_SPACE].set(xs[2], split, xs[3], fh)
    rebuildHacker()
  }

  private fun rebuildHacker() {
    hCells.clear()
    if (width <= 0 || height <= 0) return
    val rows = HackerLayout.page(hPage)
    val rowH = height / rows.size.toFloat()
    for (r in rows.indices) {
      var total = 0f
      for (k in rows[r]) total += k.weight
      var x = 0f
      for (k in rows[r]) {
        val kw = width * k.weight / total
        hCells.add(HCell(k, RectF(x, r * rowH, x + kw, (r + 1) * rowH)))
        x += kw
      }
    }
  }

  // ---------------------------------------------------------------- drawing

  /** Text color for a key output, highlighting armed / locked modifiers and shift. */
  private fun colorFor(o: Out, base: Int): Int {
    if (o is Out.Mod) {
      if ((locks and o.bit) != 0) return colLock
      if ((mods and o.bit) != 0) return colAccent
    }
    if (o === Out.Shift) {
      if (capsLock) return colLock
      if (shifted) return colAccent
    }
    return base
  }

  override fun onDraw(canvas: Canvas) {
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
    if (hacker) {
      drawHacker(canvas)
      return
    }
    val gap = 2f * density
    for (k in rects.indices) {
      val r = rects[k]
      tmp.set(r.left + gap, r.top + gap, r.right - gap, r.bottom - gap)
      canvas.drawRoundRect(tmp, radius, radius, if (pressed[k] > 0) keyDownPaint else keyPaint)
      drawLabels(canvas, k, tmp)
    }
    if (listMode) drawList(canvas)
  }

  private fun drawLabels(canvas: Canvas, key: Int, r: RectF) {
    val w = r.width()
    val h = r.height()
    val unit = if (w < h) w else h
    val cx = r.centerX()
    val cy = r.centerY()

    val tapOut = Layouts.resolve(layer, key, Layouts.TAP)
    val tapLabel = label(tapOut)
    tapPaint.color = colorFor(tapOut, colText)
    tapPaint.textSize = unit * (if (tapLabel.length > 1) 0.22f else 0.36f)
    canvas.drawText(tapLabel, cx, cy - (tapPaint.ascent() + tapPaint.descent()) / 2f, tapPaint)

    for (d in 1..4) {
      val o = Layouts.peek(layer, key, d) ?: continue
      val s = label(o)
      flickPaint.color = colorFor(o, colSub)
      flickPaint.textSize = unit * (if (s.length > 2) 0.15f else 0.20f)
      val fy = (flickPaint.ascent() + flickPaint.descent()) / 2f
      val x = when (d) {
        Layouts.LEFT -> r.left + w * 0.17f
        Layouts.RIGHT -> r.right - w * 0.17f
        else -> cx
      }
      val y = when (d) {
        Layouts.UP -> r.top + h * 0.20f
        Layouts.DOWN -> r.bottom - h * 0.14f
        else -> cy
      }
      canvas.drawText(s, x, y - fy, flickPaint)
    }
  }

  private fun isHDown(k: HKey): Boolean {
    for (i in 0 until hTouches.size()) if (hTouches.valueAt(i).cell.key === k) return true
    return false
  }

  private fun drawHacker(canvas: Canvas) {
    val gap = 2f * density
    for (c in hCells) {
      val k = c.key
      tmp.set(c.rect.left + gap, c.rect.top + gap, c.rect.right - gap, c.rect.bottom - gap)
      canvas.drawRoundRect(tmp, radius * 0.7f, radius * 0.7f, if (isHDown(k)) keyDownPaint else keyPaint)
      val o = k.out
      val text = if (o is Out.Text) label(o) else k.label
      tapPaint.color = colorFor(o, colText)
      val base = min(tmp.width(), tmp.height()) * 0.45f
      tapPaint.textSize = base * (if (text.length > 1) 0.62f else 1f)
      canvas.drawText(text, tmp.centerX(), tmp.centerY() - (tapPaint.ascent() + tapPaint.descent()) / 2f, tapPaint)
    }
  }

  /** Word list overlay: item 0 sits at the bottom, older / less used ones above it. */
  private fun drawList(canvas: Canvas) {
    val w = width.toFloat()
    val h = height.toFloat()
    canvas.drawRect(0f, 0f, w, h, overlayPaint)
    val rowH = h / 5f

    flickPaint.color = colSub
    flickPaint.textSize = rowH * 0.34f
    val hy = rowH / 2f - (flickPaint.ascent() + flickPaint.descent()) / 2f
    canvas.drawText((if (listFrequent) "most used" else "recent") + "  ·  tap here to close", w / 2f, hy, flickPaint)

    tapPaint.color = colText
    tapPaint.textSize = rowH * 0.5f
    val ty = (tapPaint.ascent() + tapPaint.descent()) / 2f
    if (words.isEmpty()) {
      canvas.drawText("no words yet", w / 2f, h - 2f * rowH - ty, tapPaint)
      return
    }
    canvas.save()
    canvas.clipRect(0f, rowH, w, h)
    for (i in words.indices) {
      val cy = h - (i + 0.5f) * rowH + listOffset
      if (cy + rowH / 2f < rowH || cy - rowH / 2f > h) continue
      tmp.set(w * 0.06f, cy - rowH * 0.46f, w * 0.94f, cy + rowH * 0.46f)
      canvas.drawRoundRect(tmp, radius, radius, keyPaint)
      canvas.drawText(words[i], w / 2f, cy - ty, tapPaint)
    }
    canvas.restore()
  }

  private fun label(o: Out): String = when (o) {
    is Out.Text -> when {
      o.s == " " -> "space"
      (shifted || capsLock) && o.s.length == 1 && o.s[0].isLetter() -> o.s.uppercase()
      else -> o.s
    }
    is Out.Word -> o.s
    is Out.Key -> o.label
    is Out.Mod -> o.label
    is Out.SetLayer -> when (o.layer) {
      Layouts.LAYER_LETTERS -> "abc"
      Layouts.LAYER_SYMBOLS -> "123"
      else -> "PC"
    }
    is Out.ListMode -> if (o.frequent) "top" else "new"
    Out.SwapKeyboard -> ""
    Out.NextPage -> ""
    Out.Backspace -> "⌫"
    Out.DeleteWord -> "⌫"
    Out.Enter -> "↵"
    Out.Shift -> "⇧"
  }

  // ---------------------------------------------------------------- touch

  override fun onTouchEvent(e: MotionEvent): Boolean {
    if (hacker) return hackerTouch(e)
    if (listMode) return listTouch(e)
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
        val i = e.actionIndex
        down(e.getPointerId(i), e.getX(i), e.getY(i))
      }
      MotionEvent.ACTION_MOVE -> {
        for (i in 0 until e.pointerCount) move(e.getPointerId(i), e.getX(i), e.getY(i))
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
        val i = e.actionIndex
        val t = touches.get(e.getPointerId(i))
        if (t != null) release(t, e.getX(i), e.getY(i))
      }
      MotionEvent.ACTION_CANCEL -> cancelAll()
    }
    return true
  }

  private fun hit(x: Float, y: Float): Int {
    val cx = x.coerceIn(0f, width - 1f)
    val cy = y.coerceIn(0f, height - 1f)
    for (i in rects.indices) if (rects[i].contains(cx, cy)) return i
    return 0
  }

  private fun down(id: Int, x: Float, y: Float) {
    val stale = touches.get(id)
    if (stale != null) release(stale, x, y)
    val key = hit(x, y)
    val t = Touch(id, key, x, y)
    touches.put(id, t)
    order.add(t)
    pressed[key]++
    ui.postDelayed(t.hold, HOLD_MS)
    invalidate()
  }

  private fun move(id: Int, x: Float, y: Float) {
    val t = touches.get(id) ?: return
    t.ly = y
    if (t.output != null) return
    val dx = x - t.x0
    val dy = y - t.y0
    if (dx * dx + dy * dy < flickPx * flickPx) return
    val dir = dirOf(dx, dy)
    if (t.key == Layouts.KEY_SPACE && (dir == Layouts.LEFT || dir == Layouts.RIGHT)) {
      // could be a swap drag: wait for release (comma / period) or for enough distance (swap)
      ui.removeCallbacks(t.hold)
      if (abs(dx) >= swapPx) finish(t, Out.SwapKeyboard)
      return
    }
    finish(t, Layouts.resolve(layer, t.key, dir))   // commit NOW, no need to wait for lift
  }

  private fun gestureOut(t: Touch, dx: Float, dy: Float): Out {
    if (dx * dx + dy * dy < flickPx * flickPx) return Layouts.resolve(layer, t.key, Layouts.TAP)
    val dir = dirOf(dx, dy)
    if (t.key == Layouts.KEY_SPACE && (dir == Layouts.LEFT || dir == Layouts.RIGHT) && abs(dx) >= swapPx) {
      return Out.SwapKeyboard
    }
    return Layouts.resolve(layer, t.key, dir)
  }

  private fun release(t: Touch, x: Float, y: Float) {
    touches.remove(t.id)
    ui.removeCallbacks(t.hold)
    t.repeating = false
    ui.removeCallbacks(t.repeat)
    if (pressed[t.key] > 0) pressed[t.key]--
    if (t.output == null) finish(t, gestureOut(t, x - t.x0, y - t.y0))
    invalidate()
  }

  private fun onHold(t: Touch) {
    if (t.output != null || touches.get(t.id) !== t) return
    finish(t, Layouts.resolve(layer, t.key, Layouts.TAP))
    if (t.output === Out.Backspace) {
      t.repeating = true
      ui.postDelayed(t.repeat, REPEAT_DELAY_MS - HOLD_MS)
    }
  }

  private fun dirOf(dx: Float, dy: Float): Int =
    if (abs(dx) >= abs(dy)) {
      if (dx < 0f) Layouts.LEFT else Layouts.RIGHT
    } else {
      if (dy < 0f) Layouts.UP else Layouts.DOWN
    }

  /** Fix what this touch means, then emit everything that is now ready, in touch-down order. */
  private fun finish(t: Touch, o: Out) {
    ui.removeCallbacks(t.hold)
    t.output = o
    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    flush()
  }

  private fun flush() {
    while (order.isNotEmpty()) {
      val t = order[0]
      val o = t.output ?: return   // an earlier finger is still undecided: later ones wait for it
      order.removeAt(0)
      when {
        o is Out.ListMode -> enterList(o.frequent, t)
        o === Out.SwapKeyboard -> toggleHacker()
        else -> listener.onOutput(o)
      }
    }
  }

  private fun cancelAll() {
    for (i in 0 until touches.size()) {
      val t = touches.valueAt(i)
      ui.removeCallbacks(t.hold)
      t.repeating = false
      ui.removeCallbacks(t.repeat)
    }
    touches.clear()
    order.clear()
    pressed.fill(0)
    if (listMode) exitList()
    invalidate()
  }

  override fun onDetachedFromWindow() {
    cancelAll()
    hDropTouches()
    super.onDetachedFromWindow()
  }

  // ---------------------------------------------------------------- swapping layouts

  private fun toggleHacker() {
    cancelAll()
    hDropTouches()
    hacker = !hacker
    hPage = 0
    rebuildHacker()
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    requestLayout()
    invalidate()
  }

  // ---------------------------------------------------------------- Hacker-style layout

  private fun hHit(x: Float, y: Float): HCell? {
    val cx = x.coerceIn(0f, width - 1f)
    val cy = y.coerceIn(0f, height - 1f)
    for (c in hCells) if (c.rect.contains(cx, cy)) return c
    return null
  }

  private fun hFire(o: Out) {
    if (o === Out.NextPage) {
      hPage = (hPage + 1) % HackerLayout.PAGES
      rebuildHacker()
      invalidate()
    } else {
      listener.onOutput(o)
    }
  }

  private fun hDropTouches() {
    for (i in 0 until hTouches.size()) ui.removeCallbacks(hTouches.valueAt(i).rep)
    hTouches.clear()
  }

  /** Classic key model: keys fire on press (lowest latency); space fires on release so a sideways drag can swap. */
  private fun hackerTouch(e: MotionEvent): Boolean {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
        val i = e.actionIndex
        val x = e.getX(i)
        val cell = hHit(x, e.getY(i))
        if (cell != null) {
          val t = HTouch(e.getPointerId(i), cell, x)
          hTouches.put(t.id, t)
          performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
          if (!cell.key.isSpace) {
            hFire(cell.key.out)
            if (cell.key.repeat) ui.postDelayed(t.rep, REPEAT_DELAY_MS)
          }
          invalidate()
        }
      }
      MotionEvent.ACTION_MOVE -> {
        for (i in 0 until e.pointerCount) {
          val t = hTouches.get(e.getPointerId(i)) ?: continue
          if (t.cell.key.isSpace && !t.swapped && abs(e.getX(i) - t.x0) >= swapPx) {
            t.swapped = true
            toggleHacker()
            return true
          }
        }
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
        val id = e.getPointerId(e.actionIndex)
        val t = hTouches.get(id)
        if (t != null) {
          hTouches.remove(id)
          ui.removeCallbacks(t.rep)
          if (t.cell.key.isSpace && !t.swapped) hFire(t.cell.key.out)
          invalidate()
        }
      }
      MotionEvent.ACTION_CANCEL -> {
        hDropTouches()
        invalidate()
      }
    }
    return true
  }

  // ---------------------------------------------------------------- word list

  private fun enterList(frequent: Boolean, entering: Touch) {
    // every other finger is dropped: while the list is open it owns the whole keyboard
    for (i in 0 until touches.size()) {
      val t = touches.valueAt(i)
      ui.removeCallbacks(t.hold)
      t.repeating = false
      ui.removeCallbacks(t.repeat)
    }
    touches.clear()
    order.clear()
    pressed.fill(0)

    listMode = true
    listFrequent = frequent
    words = listener.wordList(frequent)
    listOffset = 0f
    flingV = 0f
    ui.removeCallbacks(flingStep)
    lPointer = entering.id            // the flicking finger may keep dragging to scroll
    lDownY = entering.ly
    lLastY = entering.ly
    lMoved = true                     // ...but lifting it never selects a word
    lNoSelect = true
    vt?.recycle()
    vt = VelocityTracker.obtain()
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    invalidate()
  }

  private fun exitList() {
    listMode = false
    words = emptyList()
    listOffset = 0f
    flingV = 0f
    ui.removeCallbacks(flingStep)
    vt?.recycle()
    vt = null
    invalidate()
  }

  private fun maxOffset(): Float {
    val rowH = height / 5f
    return max(0f, (words.size - 4) * rowH)
  }

  private fun scrollBy(dy: Float) {
    listOffset = (listOffset + dy).coerceIn(0f, maxOffset())
    invalidate()
  }

  private fun pick(y: Float) {
    val rowH = height / 5f
    if (y < rowH) {          // header: close without choosing
      exitList()
      return
    }
    val i = ((height - y + listOffset) / rowH).toInt()
    if (i >= 0 && i < words.size) {
      val w = words[i]
      exitList()
      listener.onOutput(Out.Word(w))
    }
  }

  private fun listTouch(e: MotionEvent): Boolean {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        ui.removeCallbacks(flingStep)
        flingV = 0f
        lPointer = e.getPointerId(0)
        lDownY = e.getY(0)
        lLastY = lDownY
        lMoved = false
        lNoSelect = false
        vt?.recycle()
        vt = VelocityTracker.obtain()
        vt?.addMovement(e)
      }
      MotionEvent.ACTION_MOVE -> {
        val i = e.findPointerIndex(lPointer)
        if (i >= 0) {
          val y = e.getY(i)
          vt?.addMovement(e)
          if (!lMoved && abs(y - lDownY) > slopPx) lMoved = true
          if (lMoved) scrollBy(y - lLastY)   // content follows the finger
          lLastY = y
        }
      }
      MotionEvent.ACTION_UP -> {
        var vy = 0f
        val v = vt
        if (v != null) {
          v.addMovement(e)
          v.computeCurrentVelocity(1000)
          vy = v.yVelocity
          v.recycle()
        }
        vt = null
        if (lMoved) {
          if (abs(vy) > 300f) {
            flingV = vy
            ui.postDelayed(flingStep, 16L)
          }
        } else if (!lNoSelect) {
          pick(e.getY(e.actionIndex))
        }
      }
      MotionEvent.ACTION_CANCEL -> {
        vt?.recycle()
        vt = null
      }
    }
    return true
  }
}
