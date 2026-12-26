package com.retype.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** The row above the keys: the AI button, up to three words, then the microphone. */
class SuggestionStrip(context: Context) : View(context) {
    interface Listener {
        fun onAi()
        fun onMic()
        fun onPick(word: String)
        fun onForget(word: String)
        fun onUndo()
    }

    class Slot(val text: String, val word: String, val strong: Boolean = false)

    var listener: Listener? = null
    var theme = Theme.DARK
        set(v) { field = v; invalidate() }
    var aiEnabled = true
        set(v) { field = v; invalidate() }
    var micEnabled = true
        set(v) { field = v; invalidate() }
    var undoVisible = false
        set(v) { field = v; invalidate() }

    /** Left, centre, right. The centre is what the space bar would choose. */
    var slots: List<Slot?> = emptyList()
        set(v) { field = v; forgetting = null; invalidate() }

    private var forgetting: String? = null
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val normal = Typeface.create("sans-serif", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var pressed = NONE
    private var downX = 0f
    private val longPress = Runnable {
        val w = slots.getOrNull(pressed)?.word ?: return@Runnable
        forgetting = w
        pressed = NONE
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private val aiWidth get() = 58 * density
    private val undoWidth get() = if (undoVisible) 84 * density else 0f
    private val micWidth get() = if (micEnabled) 46 * density else 0f
    private val slotsEnd get() = width - undoWidth - micWidth - 2 * density
    private fun slotWidth() = (slotsEnd - aiWidth) / 3

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (HEIGHT * density).toInt())

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(theme.background)
        val cy = height / 2f
        if (aiEnabled) {
            rect.set(7 * density, 6.5f * density, aiWidth - 5 * density, height - 4.5f * density)
            paint.color = if (pressed == AI) theme.accent else (theme.accent and 0xFFFFFF) or 0x2E000000
            canvas.drawRoundRect(rect, rect.height() / 2, rect.height() / 2, paint)
            Icon.AI.draw(canvas, rect.centerX(), rect.centerY(), 21 * density, if (pressed == AI) theme.onAccent else theme.accent, paint)
        }
        if (micEnabled) {
            val cx = width - micWidth / 2 - 2 * density
            if (pressed == MIC) {
                paint.color = theme.key
                canvas.drawCircle(cx, cy + density, 19 * density, paint)
            }
            Icon.MIC.draw(canvas, cx, cy + density, 23 * density, if (pressed == MIC) theme.accent else theme.text, paint)
        }
        if (undoVisible) {
            rect.set(slotsEnd, 6.5f * density, width - micWidth - 4 * density, height - 4.5f * density)
            paint.color = if (pressed == UNDO) theme.keyPressed else theme.key
            canvas.drawRoundRect(rect, rect.height() / 2, rect.height() / 2, paint)
            Icon.UNDO.draw(canvas, rect.left + 18 * density, rect.centerY(), 17 * density, theme.text, paint)
            text(canvas, "Undo", rect.left + 48 * density, rect.centerY(), 14f, theme.text, bold, 100f * density)
        }
        val word = forgetting
        if (word != null) {
            val w = width - aiWidth - micWidth
            text(canvas, "Stop suggesting \"$word\"?", aiWidth + w * 0.31f, cy, 14f, theme.text, normal, w * 0.6f)
            text(canvas, "Remove", aiWidth + w * 0.72f, cy, 14f, theme.bad, bold, w * 0.2f)
            text(canvas, "Keep", aiWidth + w * 0.91f, cy, 14f, theme.dim, bold, w * 0.16f)
            return
        }
        val w = slotWidth()
        for (i in 0 until 3) {
            val left = aiWidth + i * w
            val s = slots.getOrNull(i)
            if (s != null) {
                if (pressed == i) {
                    rect.set(left + 2 * density, 5 * density, left + w - 2 * density, height - 3 * density)
                    paint.color = theme.key
                    canvas.drawRoundRect(rect, 8 * density, 8 * density, paint)
                }
                text(canvas, s.text, left + w / 2, cy + density, 16.5f, theme.text, if (s.strong) bold else normal, w - 10 * density)
            }
            if (i > 0 && slots.isNotEmpty()) {
                paint.color = theme.line
                canvas.drawRect(left, 13 * density, left + density, height - 11 * density, paint)
            }
        }
    }

    private fun text(canvas: Canvas, s: String, cx: Float, cy: Float, sp: Float, color: Int, face: Typeface, max: Float) {
        paint.typeface = face
        paint.textAlign = Paint.Align.CENTER
        paint.color = color
        paint.textSize = sp * density
        val w = paint.measureText(s)
        var shown = s
        if (w > max) {
            paint.textSize *= maxOf(0.72f, max / w)
            while (shown.length > 3 && paint.measureText(shown) > max) shown = shown.dropLast(if (shown.endsWith("…")) 2 else 1) + "…"
        }
        canvas.drawText(shown, cx, cy + paint.textSize * 0.35f, paint)
    }

    private fun target(x: Float): Int = when {
        aiEnabled && x < aiWidth -> AI
        micEnabled && x > width - micWidth -> MIC
        undoVisible && x > slotsEnd -> UNDO
        forgetting != null -> when {
            x > aiWidth + (width - aiWidth - micWidth) * 0.82f -> KEEP
            x > aiWidth + (width - aiWidth - micWidth) * 0.6f -> REMOVE
            else -> NONE
        }
        x >= aiWidth -> ((x - aiWidth) / slotWidth()).toInt().coerceIn(0, 2).let { if (slots.getOrNull(it) != null) it else NONE }
        else -> NONE
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                pressed = target(event.x)
                if (pressed in 0..2) postDelayed(longPress, 500)
                if (pressed != NONE) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > 40 * density) release()
            MotionEvent.ACTION_CANCEL -> release()
            MotionEvent.ACTION_UP -> {
                val p = pressed
                release()
                when (p) {
                    AI -> listener?.onAi()
                    MIC -> listener?.onMic()
                    UNDO -> listener?.onUndo()
                    KEEP -> { forgetting = null; invalidate() }
                    REMOVE -> forgetting?.let { forgetting = null; listener?.onForget(it) }
                    in 0..2 -> slots.getOrNull(p)?.let { listener?.onPick(it.word) }
                }
            }
        }
        return true
    }

    private fun release() {
        removeCallbacks(longPress)
        pressed = NONE
        invalidate()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER) when (val t = target(event.x)) {
            AI -> announceForAccessibility("Rewrite with AI")
            MIC -> announceForAccessibility("Speak a message")
            UNDO -> announceForAccessibility("Undo")
            in 0..2 -> announceForAccessibility(slots[t]?.word ?: "")
        }
        return super.onHoverEvent(event)
    }

    companion object {
        const val HEIGHT = 46
        private const val NONE = -1
        private const val AI = 10
        private const val UNDO = 11
        private const val REMOVE = 12
        private const val KEEP = 13
        private const val MIC = 14
    }
}
