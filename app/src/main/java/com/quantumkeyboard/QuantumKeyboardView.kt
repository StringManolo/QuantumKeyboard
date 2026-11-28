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
import android.view.View
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The entire keyboard UI + input logic.
 *
 * Concept: one gesture = one character, and the gesture is a *direction*, not a
 * position. Keys are huge (Fitts' law cost ~ 0), flicks commit the instant the
 * thumb leaves the dead zone (no waiting for lift), every finger is tracked
 * independently, and characters are emitted in touch-DOWN order, so both thumbs
 * can overlap freely without ever reordering letters.
 *
 * Word history: two fingers that land close together and move apart (reverse
 * pinch) open a word list. Spread on the left half = most used words, on the
 * right half = recent words. The further you spread, the further you scroll;
 * lifting a finger types the highlighted word.
 */
class QuantumKeyboardView(context: Context, private val listener: Listener) : View(context) {

  interface Listener {
    fun onOutput(output: Out)
    fun wordList(frequent: Boolean): List<String>
  }

  companion object {
    private const val FLICK_DP = 18f          // distance that turns a touch into a flick
    private const val HOLD_MS = 150L          // unmoved touch held this long = tap, committed now
    private const val REPEAT_DELAY_MS = 350L  // backspace auto-repeat start (from touch down)
    private const val REPEAT_MS = 45L         // backspace auto-repeat interval

    private const val PAIR_MS = 100L          // 2nd finger must land within this of the 1st ...
    private const val PAIR_DIST_DP = 90f      // ... and this close, to be a possible reverse pinch
    private const val PAIR_WINDOW_MS = 350L   // how long a possible pinch may wait before acting as normal taps
    private const val SPREAD_START_DP = 36f   // fingers moving this much apart = reverse pinch
    private const val SPREAD_STEP_DP = 26f    // extra spread per list item
  }

  private inner class Touch(val id: Int, val key: Int, val x0: Float, val y0: Float, val t0: Long) {
    var lx = x0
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

  private val density = resources.displayMetrics.density
  private val flickPx = FLICK_DP * density
  private val pairDistPx = PAIR_DIST_DP * density
  private val spreadStartPx = SPREAD_START_DP * density
  private val spreadStepPx = SPREAD_STEP_DP * density
  private val radius = 10f * density
  private val ui = Handler(Looper.getMainLooper())

  private val rects = Array(Layouts.KEY_COUNT) { RectF() }
  private val tmp = RectF()
  private val pressed = IntArray(Layouts.KEY_COUNT)
  private val touches = SparseArray<Touch>()
  private val order = ArrayList<Touch>()   // touch-down order; emission happens strictly in this order

  // possible reverse pinch (two close fingers whose meaning is not decided yet)
  private var pairA: Touch? = null
  private var pairB: Touch? = null
  private var pairInit = 0f
  private val pairExpire = Runnable { endPair() }

  // word list (reverse pinch active)
  private var spread = false
  private var spreadA: Touch? = null
  private var spreadB: Touch? = null
  private var spreadInit = 0f
  private var spreadFrequent = false
  private var words: List<String> = emptyList()
  private var sel = -1

  var layer: Int = 0
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  var shifted: Boolean = false
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  private val bgPaint = Paint().apply { color = 0xFF0E1014.toInt() }
  private val overlayPaint = Paint().apply { color = 0xF2090B0E.toInt() }
  private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1B1F27.toInt() }
  private val keyDownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E3A4A.toInt() }
  private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF245A63.toInt() }
  private val tapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = 0xFFE8EAED.toInt()
    textAlign = Paint.Align.CENTER
  }
  private val flickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = 0xFF7F8BA0.toInt()
    textAlign = Paint.Align.CENTER
  }

  // ---------------------------------------------------------------- layout

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val screenH = resources.displayMetrics.heightPixels
    val minH = (150 * density).toInt()
    val maxH = (260 * density).toInt()
    val h = (screenH * 0.30f).toInt().coerceIn(minH, maxH)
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
  }

  // ---------------------------------------------------------------- drawing

  override fun onDraw(canvas: Canvas) {
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
    val gap = 2f * density
    for (k in rects.indices) {
      val r = rects[k]
      tmp.set(r.left + gap, r.top + gap, r.right - gap, r.bottom - gap)
      canvas.drawRoundRect(tmp, radius, radius, if (pressed[k] > 0) keyDownPaint else keyPaint)
      drawLabels(canvas, k, tmp)
    }
    if (spread) drawSpread(canvas)
  }

  private fun drawLabels(canvas: Canvas, key: Int, r: RectF) {
    val w = r.width()
    val h = r.height()
    val unit = if (w < h) w else h
    val cx = r.centerX()
    val cy = r.centerY()

    val tapLabel = label(Layouts.resolve(layer, key, Layouts.TAP))
    tapPaint.textSize = unit * (if (tapLabel.length > 1) 0.22f else 0.36f)
    canvas.drawText(tapLabel, cx, cy - (tapPaint.ascent() + tapPaint.descent()) / 2f, tapPaint)

    flickPaint.textSize = unit * 0.20f
    val fy = (flickPaint.ascent() + flickPaint.descent()) / 2f
    for (d in 1..4) {
      val o = Layouts.peek(layer, key, d) ?: continue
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
      canvas.drawText(label(o), x, y - fy, flickPaint)
    }
  }

  /** Word list overlay: item 0 sits at the bottom, the highlight climbs as you spread. */
  private fun drawSpread(canvas: Canvas) {
    val w = width.toFloat()
    val h = height.toFloat()
    canvas.drawRect(0f, 0f, w, h, overlayPaint)
    val rowH = h / 5f

    flickPaint.textSize = rowH * 0.42f
    val hy = rowH / 2f - (flickPaint.ascent() + flickPaint.descent()) / 2f
    canvas.drawText(if (spreadFrequent) "most used" else "recent", w / 2f, hy, flickPaint)

    tapPaint.textSize = rowH * 0.55f
    val ty = (tapPaint.ascent() + tapPaint.descent()) / 2f
    if (words.isEmpty()) {
      canvas.drawText("no words yet", w / 2f, h - 2.5f * rowH - ty, tapPaint)
      return
    }
    val start = if (sel > 3) sel - 3 else 0
    for (k in 0 until 4) {
      val idx = start + k
      if (idx >= words.size) break
      val cy = h - (k + 0.5f) * rowH
      if (idx == sel) {
        tmp.set(w * 0.1f, cy - rowH * 0.45f, w * 0.9f, cy + rowH * 0.45f)
        canvas.drawRoundRect(tmp, radius, radius, selPaint)
      }
      canvas.drawText(words[idx], w / 2f, cy - ty, tapPaint)
    }
  }

  private fun label(o: Out): String = when (o) {
    is Out.Text -> when {
      o.s == " " -> "space"
      shifted && o.s.length == 1 && o.s[0].isLetter() -> o.s.uppercase()
      else -> o.s
    }
    is Out.Word -> o.s
    Out.Backspace -> "⌫"
    Out.DeleteWord -> "⌫"
    Out.Enter -> "↵"
    Out.Shift -> "⇧"
    Out.Layer -> if (layer == 0) "123" else "abc"
  }

  // ---------------------------------------------------------------- touch

  override fun onTouchEvent(e: MotionEvent): Boolean {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
        val i = e.actionIndex
        down(e.getPointerId(i), e.getX(i), e.getY(i), e.eventTime)
      }
      MotionEvent.ACTION_MOVE -> {
        for (i in 0 until e.pointerCount) move(e.getPointerId(i), e.getX(i), e.getY(i))
        if (spread) updateSpread() else checkPair()
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
        val i = e.actionIndex
        val id = e.getPointerId(i)
        val a = spreadA
        val b = spreadB
        if (spread && ((a != null && a.id == id) || (b != null && b.id == id))) {
          endSpread()
        } else {
          val t = touches.get(id)
          if (t != null) release(t, e.getX(i), e.getY(i))
        }
      }
      MotionEvent.ACTION_CANCEL -> cancelAll()
    }
    return true
  }

  private fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = ax - bx
    val dy = ay - by
    return sqrt(dx * dx + dy * dy)
  }

  private fun hit(x: Float, y: Float): Int {
    val cx = x.coerceIn(0f, width - 1f)
    val cy = y.coerceIn(0f, height - 1f)
    for (i in rects.indices) if (rects[i].contains(cx, cy)) return i
    return 0
  }

  private fun down(id: Int, x: Float, y: Float, time: Long) {
    if (spread) return
    val stale = touches.get(id)
    if (stale != null) release(stale, x, y)
    val key = hit(x, y)
    val t = Touch(id, key, x, y, time)
    touches.put(id, t)
    order.add(t)
    pressed[key]++

    var paired = false
    if (pairA == null) {
      for (i in 0 until touches.size()) {
        val o = touches.valueAt(i)
        if (o === t || o.output != null) continue
        if (time - o.t0 <= PAIR_MS && dist(o.x0, o.y0, x, y) <= pairDistPx) {
          startPair(o, t)
          paired = true
          break
        }
      }
    }
    if (!paired) ui.postDelayed(t.hold, HOLD_MS)
    invalidate()
  }

  private fun move(id: Int, x: Float, y: Float) {
    if (spread) {
      val a = spreadA
      val b = spreadB
      if (a != null && a.id == id) {
        a.lx = x
        a.ly = y
      } else if (b != null && b.id == id) {
        b.lx = x
        b.ly = y
      }
      return
    }
    val t = touches.get(id) ?: return
    t.lx = x
    t.ly = y
    if (t.output != null) return
    if (t === pairA || t === pairB) return   // might be a reverse pinch: decide later
    val dx = x - t.x0
    val dy = y - t.y0
    if (dx * dx + dy * dy >= flickPx * flickPx) resolve(t, dirOf(dx, dy))   // commit NOW, no need to wait for lift
  }

  private fun release(t: Touch, x: Float, y: Float) {
    var other: Touch? = null
    if (t === pairA || t === pairB) {
      other = if (t === pairA) pairB else pairA
      pairA = null
      pairB = null
      ui.removeCallbacks(pairExpire)
    }
    touches.remove(t.id)
    ui.removeCallbacks(t.hold)
    t.repeating = false
    ui.removeCallbacks(t.repeat)
    if (pressed[t.key] > 0) pressed[t.key]--
    if (t.output == null) {
      val dx = x - t.x0
      val dy = y - t.y0
      resolve(t, if (dx * dx + dy * dy >= flickPx * flickPx) dirOf(dx, dy) else Layouts.TAP)
    }
    if (other != null) settle(other)
    invalidate()
  }

  private fun onHold(t: Touch) {
    if (t.output != null || touches.get(t.id) !== t) return
    resolve(t, Layouts.TAP)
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

  /** Decide what this touch means, then emit everything that is now ready, in touch-down order. */
  private fun resolve(t: Touch, dir: Int) {
    ui.removeCallbacks(t.hold)
    t.output = Layouts.resolve(layer, t.key, dir)
    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    flush()
  }

  private fun flush() {
    while (order.isNotEmpty()) {
      val t = order[0]
      val o = t.output ?: return   // an earlier finger is still undecided: later ones wait for it
      order.removeAt(0)
      listener.onOutput(o)
    }
  }

  // ---------------------------------------------------------------- reverse pinch

  private fun startPair(a: Touch, b: Touch) {
    pairA = a
    pairB = b
    pairInit = dist(a.x0, a.y0, b.x0, b.y0)
    ui.removeCallbacks(a.hold)
    ui.postDelayed(pairExpire, PAIR_WINDOW_MS)
  }

  /** No pinch happened in time: both fingers go back to being normal keys. */
  private fun endPair() {
    val a = pairA
    val b = pairB
    pairA = null
    pairB = null
    ui.removeCallbacks(pairExpire)
    if (a != null) settle(a)
    if (b != null) settle(b)
  }

  /** Put a finger that was waiting in a possible pinch back on the normal flick/tap path. */
  private fun settle(t: Touch) {
    if (t.output != null || touches.get(t.id) !== t) return
    val dx = t.lx - t.x0
    val dy = t.ly - t.y0
    if (dx * dx + dy * dy >= flickPx * flickPx) resolve(t, dirOf(dx, dy)) else ui.postDelayed(t.hold, HOLD_MS)
  }

  private fun checkPair() {
    val a = pairA ?: return
    val b = pairB ?: return
    if (dist(a.lx, a.ly, b.lx, b.ly) - pairInit >= spreadStartPx) beginSpread(a, b)
  }

  private fun beginSpread(a: Touch, b: Touch) {
    pairA = null
    pairB = null
    ui.removeCallbacks(pairExpire)
    ui.removeCallbacks(a.hold)
    ui.removeCallbacks(b.hold)
    touches.remove(a.id)
    touches.remove(b.id)
    order.remove(a)    // these two fingers never type anything
    order.remove(b)
    if (pressed[a.key] > 0) pressed[a.key]--
    if (pressed[b.key] > 0) pressed[b.key]--

    spread = true
    spreadA = a
    spreadB = b
    spreadInit = pairInit
    spreadFrequent = (a.x0 + b.x0) / 2f < width / 2f   // left half = most used, right half = recent
    words = listener.wordList(spreadFrequent)
    sel = if (words.isEmpty()) -1 else 0
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    flush()
    invalidate()
  }

  private fun updateSpread() {
    val a = spreadA ?: return
    val b = spreadB ?: return
    val p = dist(a.lx, a.ly, b.lx, b.ly) - spreadInit
    val ns = if (words.isEmpty() || p < spreadStartPx * 0.5f) {
      -1   // fingers came back together: cancel
    } else {
      val n = ((p - spreadStartPx) / spreadStepPx).coerceAtLeast(0f)
      (n + n * n / 12f).toInt().coerceAtMost(words.size - 1)   // slightly accelerating scroll
    }
    if (ns != sel) {
      sel = ns
      performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
      invalidate()
    }
  }

  private fun endSpread() {
    val w = if (sel >= 0 && sel < words.size) words[sel] else null
    spread = false
    spreadA = null
    spreadB = null
    words = emptyList()
    sel = -1
    invalidate()
    if (w != null) listener.onOutput(Out.Word(w))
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
    pairA = null
    pairB = null
    ui.removeCallbacks(pairExpire)
    spread = false
    spreadA = null
    spreadB = null
    words = emptyList()
    sel = -1
    invalidate()
  }

  override fun onDetachedFromWindow() {
    cancelAll()
    super.onDetachedFromWindow()
  }
}
