package com.retype.keyboard.ime

import android.content.Context
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.TextView

/** Emoji grid with one tab per category. The list comes from assets/emoji.txt (Unicode data). */
class EmojiPanel(context: Context, private val prefs: Prefs) : LinearLayout(context) {
    interface Listener {
        fun onEmoji(e: String)
        fun onDelete(count: Int)
        fun onClose()
    }

    var listener: Listener? = null
    private val density = resources.displayMetrics.density
    private val grid = GridView(context)
    private val bar = LinearLayout(context)
    private var theme = Theme.DARK
    private var category = 0
    private var shown: List<String> = emptyList()

    /** Category name to emoji, limited to what this phone's font can draw. */
    private val groups: List<List<String>> by lazy {
        val p = Paint()
        context.assets.open("emoji.txt").bufferedReader().readLines().filter { it.isNotEmpty() }
            .map { line -> line.split(' ').filter { p.hasGlyph(it) } }
    }
    private val tabs = listOf("🕘", "😀", "👋", "🐻", "🍔", "🚗", "⚽", "💡", "🔣", "🏁")

    private val cells = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = convertView as? TextView ?: TextView(context).apply {
                textSize = 25f
                gravity = Gravity.CENTER
                height = dp(44f)
            }
            v.setTextColor(theme.text)
            v.text = shown[position]
            return v
        }
    }

    private fun dp(v: Float) = (v * density).toInt()

    init {
        orientation = VERTICAL
        isClickable = true
        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = dp(44f)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.isVerticalScrollBarEnabled = false
        grid.adapter = cells
        grid.setOnItemClickListener { _, _, position, _ ->
            val e = shown[position]
            listener?.onEmoji(e)
            prefs.recentEmoji = listOf(e) + prefs.recentEmoji.filter { it != e }
        }
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(46f)))
    }

    fun open(t: Theme) {
        theme = t
        setBackgroundColor(t.background)
        category = if (prefs.recentEmoji.isEmpty()) 1 else 0
        select(category)
    }

    private fun select(c: Int) {
        category = c
        shown = if (c == 0) prefs.recentEmoji else groups.getOrElse(c - 1) { emptyList() }
        cells.notifyDataSetChanged()
        grid.setSelection(0)
        buildBar()
    }

    private fun buildBar() {
        bar.removeAllViews()
        bar.setGravity(Gravity.CENTER_VERTICAL)
        val abc = TextView(context)
        abc.text = "ABC"
        abc.textSize = 15f
        abc.gravity = Gravity.CENTER
        abc.setTextColor(theme.text)
        abc.setOnClickListener { listener?.onClose() }
        bar.addView(abc, LayoutParams(dp(54f), LayoutParams.MATCH_PARENT))
        for (i in tabs.indices) {
            val v = TextView(context)
            v.text = tabs[i]
            v.textSize = 16f
            v.gravity = Gravity.CENTER
            v.setTextColor(theme.text)
            v.alpha = if (i == category) 1f else 0.45f
            v.setOnClickListener { select(i) }
            bar.addView(v, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        val delete = IconButton(context, Icon.DELETE, "Delete")
        delete.color = theme.text
        var count = 0
        val repeat = object : Runnable {
            override fun run() {
                count++
                listener?.onDelete(count)
                delete.postDelayed(this, 60)
            }
        }
        delete.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    count = 0
                    listener?.onDelete(0)
                    delete.postDelayed(repeat, 380)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> delete.removeCallbacks(repeat)
            }
            true
        }
        bar.addView(delete, LayoutParams(dp(48f), LayoutParams.MATCH_PARENT))
    }
}
