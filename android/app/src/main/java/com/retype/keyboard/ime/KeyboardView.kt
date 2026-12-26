package com.retype.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import com.retype.keyboard.core.KeyGeometry
import kotlin.math.abs
import kotlin.math.hypot

/** Draws the keys and turns touches into key presses, long presses, repeats and swipes. */
class KeyboardView(context: Context) : View(context) {
    interface Listener {
        fun onKeyDown(key: Key)
        fun onText(text: String)
        fun onKey(code: Int)
        /** [count] rises while delete is held, so the caller can speed up. */
        fun onDelete(count: Int)
        fun onCursor(steps: Int)
        fun onSwipe(path: FloatArray)
        fun onLongSpace()
    }

    enum class Shift { OFF, ON, LOCKED }

    var listener: Listener? = null
    lateinit var overlay: PopupOverlay
    var theme = Theme.DARK
        set(v) { field = v; invalidate() }
    var shift = Shift.OFF
        set(v) { if (field != v) { field = v; invalidate() } }
    var enterIcon = Icon.ENTER
        set(v) { if (field != v) { field = v; invalidate() } }
    var spaceLabel = ""
    var swipeEnabled = true
    var previewEnabled = true
    var rowHeight = 0f
    val showsLetters get() = page == Page.LETTERS

    private var page = Page.LETTERS
    private var rows: List<List<Key>> = emptyList()
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val medium = Typeface.create("sans-serif", Typeface.NORMAL)
    private val handler = Handler(Looper.getMainLooper())

    fun show(page: Page, numbers: Boolean, globe: Boolean) {
        cancelTouches()
        this.page = page
        rows = Layouts.rows(page, numbers, globe)
        place()
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (rowHeight * rows.size + 8 * density).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = place()

    private fun place() {
        if (width == 0 || rows.isEmpty()) return
        val side = 3 * density
        val w = width - 2 * side
        val unit = w / (if (page == Page.NUMBERS || page == Page.PHONE) 4f else 10f)
        var y = 3 * density
        for (row in rows) {
            var x = side + (w - row.map { it.weight }.sum() * unit) / 2
            for (k in row) {
                k.left = x
                k.right = x + k.weight * unit
                k.top = y
                k.bottom = y + rowHeight
                x = k.right
            }
            y += rowHeight
        }
    }

    // ---- Drawing --------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(theme.background)
        for (row in rows) for (k in row) drawKey(canvas, k)
        swiping?.let { drawTrail(canvas, it) }
    }

    private fun drawKey(canvas: Canvas, k: Key) {
        val gx = 2.8f * density
        val gy = 4.2f * density
        rect.set(k.left + gx, k.top + gy, k.right - gx, k.bottom - gy)
        val held = touches.any { it.key === k && !it.swipe }
        val flat = k.code == Key.EMOJI || k.code == Key.GLOBE
        paint.style = Paint.Style.FILL
        paint.color = when {
            k.code == Key.ENTER -> theme.accent
            held -> theme.keyPressed
            flat -> theme.background
            k.isSpecial || (page != Page.NUMBERS && page != Page.PHONE && (k.code == ','.code || k.code == '.'.code)) -> theme.special
            else -> theme.key
        }
        val r = if (k.code == Key.ENTER) rect.height() / 2 else 7 * density
        canvas.drawRoundRect(rect, r, r, paint)

        val cx = rect.centerX()
        val cy = rect.centerY()
        val icon = when (k.code) {
            Key.SHIFT -> when (shift) { Shift.OFF -> Icon.SHIFT; Shift.ON -> Icon.SHIFT_ON; Shift.LOCKED -> Icon.SHIFT_LOCK }
            Key.DELETE -> Icon.DELETE
            Key.ENTER -> enterIcon
            Key.EMOJI -> Icon.EMOJI
            Key.GLOBE -> Icon.GLOBE
            else -> null
        }
        if (icon != null) {
            val color = when {
                k.code == Key.ENTER -> theme.onAccent
                k.code == Key.SHIFT && shift == Shift.LOCKED -> theme.accent
                else -> theme.text
            }
            icon.draw(canvas, cx, cy, 23 * density, color, paint)
            return
        }
        paint.typeface = medium
        paint.textAlign = Paint.Align.CENTER
        if (k.code == Key.SPACE) {
            val label = when (page) { Page.LETTERS -> spaceLabel; Page.NUMBERS -> "Space"; else -> "" }
            if (label.isNotEmpty()) {
                paint.textSize = 13 * density
                paint.color = theme.dim
                canvas.drawText(label, cx, cy + paint.textSize * 0.35f, paint)
            }
            return
        }
        paint.color = theme.text
        paint.textSize = (if (k.isSpecial) 15f else if (k.isLetter) 22.5f else 21f) * density
        canvas.drawText(shown(k), cx, cy + paint.textSize * 0.35f, paint)
        if (k.hint.isNotEmpty()) {
            paint.textSize = 10 * density
            paint.color = theme.dim
            canvas.drawText(k.hint, rect.right - 6.5f * density, rect.top + 11.5f * density, paint)
        }
    }

    private fun shown(k: Key) = if (k.isLetter && shift != Shift.OFF) k.label.uppercase() else k.label

    private fun drawTrail(canvas: Canvas, t: Touch) {
        if (t.points.size < 4) return
        val path = Path()
        val from = maxOf(0, t.points.size / 2 - 40)
        path.moveTo(t.points[2 * from], t.points[2 * from + 1])
        for (i in from + 1 until t.points.size / 2) path.lineTo(t.points[2 * i], t.points[2 * i + 1])
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 6 * density
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = (theme.accent and 0xFFFFFF) or 0xB0000000.toInt()
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
    }

    // ---- Touch ----------------------------------------------------------------------------

    private inner class Touch(val id: Int, var key: Key, val x0: Float, val y0: Float) {
        val points = ArrayList<Float>()
        var swipe = false
        var consumed = false
        var repeats = 0
        var travelled = 0f
        var cursorAnchor = x0
        var cursorMode = false
        var popup = false
        val longPress = Runnable { onLongPress(this) }
        val repeat = object : Runnable {
            override fun run() {
                repeats++
                listener?.onDelete(repeats)
                handler.postDelayed(this, if (repeats > 22) 130L else 55L)
            }
        }

        fun stopTimers() {
            handler.removeCallbacks(longPress)
            handler.removeCallbacks(repeat)
        }
    }

    private val touches = ArrayList<Touch>()
    private val swiping get() = touches.firstOrNull { it.swipe }
    private var lastShiftTap = 0L

    /** Every point belongs to some key: gaps go to the nearest one. */
    private fun keyAt(x: Float, y: Float): Key? {
        if (rows.isEmpty()) return null
        val r = ((y - 3 * density) / rowHeight).toInt().coerceIn(0, rows.size - 1)
        return rows[r].minByOrNull { if (x < it.left) it.left - x else if (x > it.right) x - it.right else 0f }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val i = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                down(event.getPointerId(i), event.getX(i), event.getY(i), event.eventTime)
            MotionEvent.ACTION_MOVE -> for (p in 0 until event.pointerCount) {
                val t = touches.firstOrNull { it.id == event.getPointerId(p) } ?: continue
                if (t.swipe || t.points.isNotEmpty())
                    for (h in 0 until event.historySize) move(t, event.getHistoricalX(p, h), event.getHistoricalY(p, h))
                move(t, event.getX(p), event.getY(p))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                touches.firstOrNull { it.id == event.getPointerId(i) }?.let { up(it) }
            MotionEvent.ACTION_CANCEL -> cancelTouches()
        }
        return true
    }

    private fun down(id: Int, x: Float, y: Float, time: Long) {
        val key = keyAt(x, y) ?: return
        // Fast typists press the next key before lifting the last: finish the earlier one first.
        touches.toList().forEach { if (it.key.code != Key.SHIFT) up(it) }
        val t = Touch(id, key, x, y)
        touches.add(t)
        listener?.onKeyDown(key)
        when (key.code) {
            Key.SHIFT -> {
                val double = time - lastShiftTap < 320
                lastShiftTap = if (double) 0 else time
                shift = when {
                    double && shift != Shift.OFF -> Shift.LOCKED
                    double -> Shift.LOCKED
                    shift == Shift.OFF -> Shift.ON
                    else -> Shift.OFF
                }
                t.consumed = true
                listener?.onKey(Key.SHIFT)
            }
            Key.DELETE -> {
                t.consumed = true
                listener?.onDelete(0)
                handler.postDelayed(t.repeat, 380)
            }
            Key.SPACE -> handler.postDelayed(t.longPress, 520)
            else -> {
                if (key.more.isNotEmpty()) handler.postDelayed(t.longPress, 330)
                if (key.isLetter && swipeEnabled && touches.size == 1) { t.points.add(x); t.points.add(y) }
                if (previewEnabled && !key.isSpecial) overlay.preview(key, shown(key), this)
            }
        }
        invalidate()
    }

    private fun move(t: Touch, x: Float, y: Float) {
        if (t.popup) {
            overlay.slide(x)
            return
        }
        if (t.consumed) return
        if (t.key.code == Key.SPACE) {
            val step = 11 * density
            if (!t.cursorMode && abs(x - t.x0) > 18 * density) {
                t.cursorMode = true
                t.cursorAnchor = x
                handler.removeCallbacks(t.longPress)
            }
            if (t.cursorMode) {
                val steps = ((x - t.cursorAnchor) / step).toInt()
                if (steps != 0) {
                    listener?.onCursor(steps)
                    t.cursorAnchor += steps * step
                }
            }
            return
        }
        if (t.points.isNotEmpty()) {
            val n = t.points.size
            val d = hypot(x - t.points[n - 2], y - t.points[n - 1])
            if (d < 2 * density) return
            t.travelled += d
            t.points.add(x)
            t.points.add(y)
            val unit = t.key.right - t.key.left
            if (!t.swipe && hypot(x - t.x0, y - t.y0) > unit * 0.95f && keyAt(x, y) !== t.key) {
                t.swipe = true
                t.stopTimers()
                overlay.hide()
            }
            if (t.swipe) invalidate()
            return
        }
        val slop = 12 * density
        if (x < t.key.left - slop || x > t.key.right + slop || y < t.key.top - slop || y > t.key.bottom + slop) {
            val k = keyAt(x, y) ?: return
            if (k !== t.key && !k.isSpecial && !t.key.isSpecial) {
                t.stopTimers()
                t.key = k
                if (previewEnabled) overlay.preview(k, shown(k), this)
                invalidate()
            }
        }
    }

    private fun up(t: Touch) {
        t.stopTimers()
        touches.remove(t)
        when {
            t.popup -> overlay.choice()?.let { listener?.onText(it) }
            t.consumed || t.cursorMode -> Unit
            t.swipe -> listener?.onSwipe(normalise(t.points))
            t.key.isSpecial || t.key.code == Key.SPACE -> listener?.onKey(t.key.code)
            else -> listener?.onText(shown(t.key))
        }
        overlay.hide()
        invalidate()
    }

    private fun onLongPress(t: Touch) {
        if (t.key.code == Key.SPACE) {
            t.consumed = true
            listener?.onLongSpace()
            return
        }
        val upper = shift != Shift.OFF
        val options = t.key.more.map { if (upper && it != "ß") it.uppercase() else it }
        t.popup = true
        t.points.clear()
        overlay.options(t.key, options, this, t.x0)
    }

    /** Pixels to key-widths, with (0,0) at the top left of the Q key. */
    private fun normalise(p: List<Float>): FloatArray {
        val q = rows.first { it[0].code == 'q'.code }[0]
        val unit = q.right - q.left
        return FloatArray(p.size) {
            if (it % 2 == 0) (p[it] - q.left) / unit else KeyGeometry.rowToY((p[it] - q.top) / rowHeight)
        }
    }

    fun cancelTouches() {
        touches.forEach { it.stopTimers() }
        touches.clear()
        if (::overlay.isInitialized) overlay.hide()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelTouches()
        super.onDetachedFromWindow()
    }

    // ---- TalkBack: slide to hear keys, lift to type -----------------------------------------

    private var hovered: Key? = null

    override fun onHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val k = keyAt(event.x, event.y)
                if (k != null && k !== hovered) {
                    hovered = k
                    announceForAccessibility(if (k.code == Key.SPACE) "Space" else shown(k))
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                val k = hovered ?: return true
                hovered = null
                if (event.y >= 0 && event.y <= height) {
                    down(-1, k.left + 1, k.top + 1, event.eventTime)
                    touches.firstOrNull { it.id == -1 }?.let { up(it) }
                }
            }
        }
        return true
    }
}

/** Transparent layer above the keyboard that shows the pressed letter and long-press choices. */
class PopupOverlay(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var labels: List<String> = emptyList()
    private var selected = 0
    private var cell = 0f
    private var visible = false
    private val at = IntArray(2)
    private val mine = IntArray(2)
    var theme = Theme.DARK

    private fun offset(source: View) {
        source.getLocationInWindow(at)
        getLocationInWindow(mine)
        at[0] -= mine[0]
        at[1] -= mine[1]
    }

    fun preview(key: Key, label: String, source: View) {
        offset(source)
        labels = listOf(label)
        selected = -1
        val w = maxOf(key.right - key.left, 34 * density) + 8 * density
        val h = 50 * density
        val cx = at[0] + (key.left + key.right) / 2
        val bottom = at[1] + key.top - 1 * density
        place(cx - w / 2, bottom - h, w, h)
        cell = w
    }

    fun options(key: Key, items: List<String>, source: View, fingerX: Float) {
        offset(source)
        labels = items
        cell = minOf(42 * density, (width - 12 * density) / items.size)
        val w = cell * items.size
        val h = 50 * density
        // The first option opens under the finger; the bar slides left when it would leave the screen.
        val cx = at[0] + (key.left + key.right) / 2
        place(cx - cell / 2, at[1] + key.top - 1 * density - h, w, h)
        sourceX = at[0].toFloat()
        slide(fingerX)
    }

    private var sourceX = 0f

    private fun place(x: Float, y: Float, w: Float, h: Float) {
        val left = x.coerceIn(4 * density, maxOf(4 * density, width - w - 4 * density))
        val top = maxOf(1 * density, y)
        box.set(left, top, left + w, top + h)
        visible = true
        invalidate()
    }

    fun slide(x: Float) {
        val i = ((x + sourceX - box.left) / cell).toInt().coerceIn(0, labels.size - 1)
        if (i != selected) {
            selected = i
            invalidate()
        }
    }

    fun choice(): String? = labels.getOrNull(selected)

    fun hide() {
        if (visible) {
            visible = false
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!visible) return
        val r = 9 * density
        paint.style = Paint.Style.FILL
        paint.color = 0x40000000
        box.offset(0f, 1.5f * density)
        canvas.drawRoundRect(box, r, r, paint)
        box.offset(0f, -1.5f * density)
        paint.color = theme.popup
        canvas.drawRoundRect(box, r, r, paint)
        paint.textAlign = Paint.Align.CENTER
        for (i in labels.indices) {
            val left = box.left + i * cell
            if (i == selected) {
                paint.color = theme.accent
                val inset = 3 * density
                canvas.drawRoundRect(RectF(left + inset, box.top + inset, left + cell - inset, box.bottom - inset), 7 * density, 7 * density, paint)
            }
            paint.color = if (i == selected) theme.onAccent else theme.text
            paint.textSize = (if (selected < 0) 27f else 21f) * density
            canvas.drawText(labels[i], left + cell / 2, box.centerY() + paint.textSize * 0.35f, paint)
        }
    }
}
