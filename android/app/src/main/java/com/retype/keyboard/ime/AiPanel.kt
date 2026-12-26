package com.retype.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.retype.keyboard.core.Language
import com.retype.keyboard.core.Tone

/** Takes the place of the keys while the person picks a rewrite: one tab per tone, tap a card to use it. */
class AiPanel(context: Context) : LinearLayout(context) {
    interface Listener {
        fun onClose()
        fun onAgain()
        fun onUse(text: String)
        fun onOpenSettings()
        fun onSpeak()
        fun onLanguage(language: Language)
    }

    /** What the button under a message does. */
    enum class Action { SETTINGS, RETRY, SPEAK }

    var listener: Listener? = null
    private var theme = Theme.DARK
    private val density = resources.displayMetrics.density
    private val tabs = LinearLayout(context)
    private val languages = LinearLayout(context)
    private val list = LinearLayout(context)
    private val scroller = ScrollView(context)
    private val message = TextView(context)
    private val action = TextView(context)
    private val notice = LinearLayout(context)
    private val loading = LoadingView(context)
    private val body = FrameLayout(context)
    private val close = IconButton(context, Icon.KEYBOARD, "Back to keyboard")
    private val again = IconButton(context, Icon.REFRESH, "New versions")
    private var options: Map<Tone, List<String>> = emptyMap()
    private var typedTone = Tone.OFFICIAL
    private var spokenTone = Tone.CORRECTED
    private var tone: Tone
        get() = if (heard != null) spokenTone else typedTone
        set(v) = if (heard != null) spokenTone = v else typedTone = v
    private var note = ""
    private var onAction = Action.RETRY
    private var heard: String? = null
    private var language = ""

    private fun dp(v: Float) = (v * density).toInt()

    init {
        orientation = VERTICAL
        isClickable = true // Touches must not fall through to the keys underneath.
        val top = LinearLayout(context)
        top.orientation = HORIZONTAL
        top.setGravity(Gravity.CENTER_VERTICAL)
        top.setPadding(dp(4f), dp(2f), dp(4f), 0)
        val tabScroll = HorizontalScrollView(context)
        tabScroll.isHorizontalScrollBarEnabled = false
        tabScroll.addView(tabs, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        top.addView(close, LayoutParams(dp(44f), dp(44f)))
        top.addView(tabScroll, LayoutParams(0, dp(44f), 1f))
        top.addView(again, LayoutParams(dp(44f), dp(44f)))
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        languages.setPadding(dp(8f), dp(2f), dp(8f), dp(4f))
        languages.visibility = GONE
        addView(languages, LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)))

        list.orientation = VERTICAL
        list.setPadding(dp(8f), dp(4f), dp(8f), dp(8f))
        scroller.isVerticalScrollBarEnabled = false
        scroller.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        notice.orientation = VERTICAL
        notice.setGravity(Gravity.CENTER)
        notice.setPadding(dp(28f), 0, dp(28f), dp(16f))
        message.gravity = Gravity.CENTER
        message.textSize = 15f
        action.gravity = Gravity.CENTER
        action.textSize = 15f
        action.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        action.setPadding(dp(22f), dp(11f), dp(22f), dp(11f))
        notice.addView(message, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(16f)
        notice.addView(action, lp)

        for (v in listOf(scroller, notice, loading))
            body.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        close.setOnClickListener { listener?.onClose() }
        again.setOnClickListener { listener?.onAgain() }
        action.setOnClickListener {
            when (onAction) {
                Action.SETTINGS -> listener?.onOpenSettings()
                Action.RETRY -> listener?.onAgain()
                Action.SPEAK -> listener?.onSpeak()
            }
        }
    }

    fun applyTheme(t: Theme) {
        theme = t
        setBackgroundColor(t.background)
        close.color = t.text
        again.color = t.text
        message.setTextColor(t.dim)
        action.setTextColor(t.onAccent)
        action.background = rounded(t.accent, 22f)
        loading.color = t.key
        buildTabs()
        if (heard != null) buildLanguages()
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        setCornerRadius(radius * density)
    }

    private fun buildTabs() {
        tabs.removeAllViews()
        for (t in Tone.values()) {
            val on = t == tone
            val v = TextView(context)
            v.text = if (t == Tone.CORRECTED && heard != null) "As spoken" else t.label
            v.textSize = 14f
            v.gravity = Gravity.CENTER
            v.typeface = Typeface.create(if (on) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            v.setTextColor(if (on) theme.accent else theme.dim)
            v.setPadding(dp(8f), 0, dp(8f), 0)
            if (on) v.background = rounded((theme.accent and 0xFFFFFF) or 0x24000000, 16f)
            v.isSelected = on
            v.setOnClickListener { tone = t; buildTabs(); buildList() }
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, dp(32f))
            lp.topMargin = dp(6f)
            tabs.addView(v, lp)
        }
    }

    /** After speaking, the same message can be had in any of the four languages with one tap. */
    private fun buildLanguages() {
        languages.removeAllViews()
        languages.visibility = if (heard.isNullOrEmpty()) GONE else VISIBLE
        for ((i, l) in Language.values().withIndex()) {
            val on = l.label.equals(language, true)
            val v = TextView(context)
            v.text = l.native
            v.textSize = 14f
            v.gravity = Gravity.CENTER
            v.contentDescription = l.label
            v.isSelected = on
            v.setTextColor(if (on) theme.onAccent else theme.text)
            v.background = rounded(if (on) theme.accent else theme.special, 10f)
            v.setOnClickListener { if (!on) listener?.onLanguage(l) }
            val lp = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            if (i > 0) lp.leftMargin = dp(6f)
            languages.addView(v, lp)
        }
    }

    private fun buildList() {
        list.removeAllViews()
        scroller.scrollTo(0, 0)
        for (text in options[tone].orEmpty()) {
            val v = TextView(context)
            v.text = text
            v.textSize = 16f
            v.setTextColor(theme.text)
            v.setLineSpacing(2 * density, 1f)
            v.setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            v.background = rounded(theme.key, 12f)
            v.setOnClickListener { listener?.onUse(text) }
            val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8f)
            list.addView(v, lp)
        }
        val said = heard.orEmpty()
        if (said.isNotEmpty() || note.isNotEmpty()) {
            val v = TextView(context)
            v.text = if (note.isNotEmpty()) note else "Heard: $said"
            v.textSize = 13f
            v.setTextColor(if (note.isNotEmpty()) theme.bad else theme.dim)
            v.setLineSpacing(density, 1f)
            v.setPadding(dp(10f), dp(2f), dp(10f), dp(4f))
            list.addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        if (options[tone].isNullOrEmpty()) {
            val v = TextView(context)
            v.text = "Nothing in this style. Tap refresh to try again."
            v.textSize = 15f
            v.gravity = Gravity.CENTER
            v.setTextColor(theme.dim)
            v.setPadding(dp(16f), dp(40f), dp(16f), 0)
            list.addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    private fun only(v: View) {
        for (c in listOf(scroller, notice, loading)) c.visibility = if (c === v) VISIBLE else GONE
    }

    /** Switches between the typed and the spoken layout; null means typed. */
    private fun setHeard(text: String?) {
        heard = text
        buildTabs()
        buildLanguages()
    }

    fun showLoading(note: String = "", spoken: Boolean = false) {
        if (!spoken) setHeard(null) else if (heard == null) {
            language = ""
            setHeard("")
        }
        loading.note = note
        loading.noteColor = theme.dim
        again.isEnabled = false
        only(loading)
    }

    /** [heard] and [language] are given when the message was spoken. [note] reports a problem above the cards. */
    fun showOptions(o: Map<Tone, List<String>>, heard: String? = null, language: String = "", note: String = "") {
        options = o
        this.language = language
        this.note = note
        again.isEnabled = true
        setHeard(heard)
        buildList()
        only(scroller)
    }

    fun showMessage(text: String, button: String?, onAction: Action = Action.RETRY) {
        languages.visibility = GONE
        message.text = text
        action.text = button ?: ""
        action.visibility = if (button == null) GONE else VISIBLE
        this.onAction = onAction
        again.isEnabled = onAction == Action.RETRY
        only(notice)
    }
}

class IconButton(context: Context, private val icon: Icon, label: String) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    var color = 0
        set(v) { field = v; invalidate() }

    init {
        contentDescription = label
        isClickable = true
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.35f
    }

    override fun onDraw(canvas: Canvas) = icon.draw(canvas, width / 2f, height / 2f, 23 * density, color, paint)
}

/** Three blank cards that breathe while Gemini works. */
private class LoadingView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var color = 0
    var note = ""
        set(v) { field = v; invalidate() }
    var noteColor = 0

    override fun onDraw(canvas: Canvas) {
        val t = (System.currentTimeMillis() % 1400) / 1400f
        val h = 58 * density
        var y = 4 * density
        for (i in 0 until 3) {
            val phase = Math.sin((t - i * 0.12) * 2 * Math.PI).toFloat()
            paint.color = (color and 0xFFFFFF) or ((150 + 80 * phase).toInt() shl 24)
            canvas.drawRoundRect(8 * density, y, width - 8 * density, y + h, 12 * density, 12 * density, paint)
            y += h + 8 * density
        }
        if (note.isNotEmpty()) {
            paint.color = noteColor
            paint.textSize = 14 * density
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(note, width / 2f, y + 16 * density, paint)
        }
        if (visibility == VISIBLE) postInvalidateDelayed(40)
    }
}
