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

/**
 * The entire keyboard UI + input logic.
 *
 * Concept: one gesture = one character, and the gesture is a *direction*, not a
 * position. Keys are huge (Fitts' law cost ~ 0), flicks commit the instant the
 * thumb leaves the dead zone (no waiting for lift), every finger is tracked
 * independently, and characters are emitted in touch-DOWN order, so both thumbs
 * can overlap freely without ever reordering letters.
 *
 * Word list: flick up / down on the S key opens a scrollable list of recent /
 * most used words. It stays open until a word is tapped (or the header is tapped).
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
    private const val SLOP_DP = 10f           // list: movement beyond this is a scroll, not a tap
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

  private val density = resources.displayMetrics.density
  private val flickPx = FLICK_DP * density
  private val slopPx = SLOP_DP * density
  private val radius = 10f * density
  private val ui = Handler(Looper.getMainLooper())

  private val rects = Array(Layouts.KEY_COUNT) { RectF() }
  private val tmp = RectF()
  private val pressed = IntArray(Layouts.KEY_COUNT)
  private val touches = SparseArray<Touch>()
  private val order = ArrayList<Touch>()   // touch-down order; emission happens strictly in this order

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

  var shifted: Boolean = false
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  /** Active sticky modifiers (Layouts.MOD_*), drawn highlighted on their keys. */
  var mods: Int = 0
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }

  private val colText = 0xFFE8EAED.toInt()
  private val colSub = 0xFF7F8BA0.toInt()
  private val colAccent = 0xFF4DD0E1.toInt()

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
    if (listMode) drawList(canvas)
  }

  private fun modActive(o: Out): Boolean = o is Out.Mod && (mods and o.bit) != 0

  private fun drawLabels(canvas: Canvas, key: Int, r: RectF) {
    val w = r.width()
    val h = r.height()
    val unit = if (w < h) w else h
    val cx = r.centerX()
    val cy = r.centerY()

    val tapOut = Layouts.resolve(layer, key, Layouts.TAP)
    val tapLabel = label(tapOut)
    tapPaint.color = if (modActive(tapOut)) colAccent else colText
    tapPaint.textSize = unit * (if (tapLabel.length > 1) 0.22f else 0.36f)
    canvas.drawText(tapLabel, cx, cy - (tapPaint.ascent() + tapPaint.descent()) / 2f, tapPaint)

    for (d in 1..4) {
      val o = Layouts.peek(layer, key, d) ?: continue
      val s = label(o)
      flickPaint.color = if (modActive(o)) colAccent else colSub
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
      shifted && o.s.length == 1 && o.s[0].isLetter() -> o.s.uppercase()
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
    Out.Backspace -> "⌫"
    Out.DeleteWord -> "⌫"
    Out.Enter -> "↵"
    Out.Shift -> "⇧"
  }

  // ---------------------------------------------------------------- touch

  override fun onTouchEvent(e: MotionEvent): Boolean {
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
    if (dx * dx + dy * dy >= flickPx * flickPx) resolve(t, dirOf(dx, dy))   // commit NOW, no need to wait for lift
  }

  private fun release(t: Touch, x: Float, y: Float) {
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
      if (o is Out.ListMode) enterList(o.frequent, t) else listener.onOutput(o)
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
    super.onDetachedFromWindow()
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
