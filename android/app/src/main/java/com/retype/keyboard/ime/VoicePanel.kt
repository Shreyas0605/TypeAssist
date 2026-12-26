package com.retype.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Shown in place of the keys while the person speaks. */
class VoicePanel(context: Context) : LinearLayout(context) {
    interface Listener {
        fun onVoiceDone()
        fun onVoiceCancel()
        fun onVoiceContinue()
    }

    var listener: Listener? = null
    private val density = resources.displayMetrics.density
    private val timer = TextView(context)
    private val hint = TextView(context)
    private val wave = WaveView(context)
    private val again = TextView(context)
    private val done = TextView(context)
    private val cancel = TextView(context)
    private var theme = Theme.DARK

    private fun dp(v: Float) = (v * density).toInt()

    init {
        orientation = VERTICAL
        isClickable = true
        keepScreenOn = true // A long message must not be cut off by the screen going dark.
        setPadding(dp(20f), dp(14f), dp(20f), dp(14f))
        timer.textSize = 28f
        timer.gravity = Gravity.CENTER
        timer.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        hint.textSize = 14f
        hint.gravity = Gravity.CENTER
        addView(timer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(wave, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(hint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(context)
        for ((i, b) in listOf(cancel, again, done).withIndex()) {
            b.textSize = 15.5f
            b.gravity = Gravity.CENTER
            b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val lp = LayoutParams(0, dp(48f), 1f)
            if (i > 0) lp.leftMargin = dp(10f)
            row.addView(b, lp)
        }
        cancel.text = "Cancel"
        again.text = "Continue"
        done.text = "Done"
        cancel.setOnClickListener { listener?.onVoiceCancel() }
        again.setOnClickListener { listener?.onVoiceContinue() }
        done.setOnClickListener { listener?.onVoiceDone() }
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(14f)
        addView(row, lp)
    }

    fun applyTheme(t: Theme) {
        theme = t
        setBackgroundColor(t.background)
        timer.setTextColor(t.text)
        hint.setTextColor(t.dim)
        wave.color = t.accent
        wave.rest = t.line
        for (b in listOf(cancel, again)) {
            b.setTextColor(t.text)
            b.background = rounded(t.key)
        }
        done.setTextColor(t.onAccent)
        done.background = rounded(t.accent)
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        setCornerRadius(24 * density)
    }

    fun show(recording: Boolean, millis: Long, busy: Boolean = false) {
        again.visibility = if (recording) GONE else VISIBLE
        hint.text = if (recording) "Take your time, pauses are fine. At the end, say the language to write in: Telugu, Kannada, Hindi or English."
        else if (busy) "Something else is using the microphone. Everything you said is kept."
        else "Paused. Everything you said is kept."
        time(millis)
        if (!recording) wave.settle()
    }

    fun time(millis: Long) {
        val s = millis / 1000
        val text = String.format("%d:%02d", s / 60, s % 60)
        if (timer.text.toString() != text) timer.text = text
    }

    fun level(v: Float) = wave.push(v)

    fun reset() = wave.clear()
}

/** A scrolling row of bars, one per reading of the microphone. */
private class WaveView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val levels = FloatArray(48)
    var color = 0
    var rest = 0

    fun push(v: Float) {
        System.arraycopy(levels, 1, levels, 0, levels.size - 1)
        // Speech is mostly quiet in absolute terms; the root makes normal talking clearly visible.
        levels[levels.size - 1] = Math.sqrt(v.toDouble()).toFloat()
        invalidate()
    }

    fun settle() = invalidate()

    fun clear() {
        levels.fill(0f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val step = width / levels.size.toFloat()
        val bar = step * 0.5f
        val middle = height / 2f
        val room = height / 2f - 6 * density
        for (i in levels.indices) {
            val h = maxOf(bar / 2, levels[i] * room)
            paint.color = if (levels[i] > 0.06f) color else rest
            val x = i * step + (step - bar) / 2
            canvas.drawRoundRect(x, middle - h, x + bar, middle + h, bar / 2, bar / 2, paint)
        }
    }
}
