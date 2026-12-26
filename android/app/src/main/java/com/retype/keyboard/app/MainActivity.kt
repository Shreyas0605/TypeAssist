package com.retype.keyboard.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.retype.keyboard.core.Gemini
import com.retype.keyboard.core.GeminiException
import com.retype.keyboard.core.GeminiModel
import com.retype.keyboard.core.ModelResult
import com.retype.keyboard.core.ModelState
import com.retype.keyboard.ime.Icon
import com.retype.keyboard.ime.IconButton
import com.retype.keyboard.ime.Prefs
import com.retype.keyboard.ime.Prefs.Flag
import com.retype.keyboard.ime.Theme
import java.io.File
import java.util.concurrent.Executors

/** Set-up, the Gemini key and typing options, one tab each. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var theme: Theme
    private lateinit var tabs: LinearLayout
    private lateinit var content: LinearLayout
    private val work = Executors.newSingleThreadExecutor()
    private var tab = TAB_SETUP
    private val density get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        tab = savedInstanceState?.getInt(TAB) ?: intent.getIntExtra(TAB, if (ready()) TAB_AI else TAB_SETUP)
        build()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tab = intent.getIntExtra(TAB, tab)
        showTab()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(TAB, tab)
    }

    /** The system's keyboard picker is a dialog, so focus returning is when the set-up state changes. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && tab == TAB_SETUP && setupState != Triple(enabled(), chosen(), micAllowed())) showTab()
    }

    override fun onDestroy() {
        work.shutdownNow()
        super.onDestroy()
    }

    // ---- Building blocks --------------------------------------------------------------------

    private fun dp(v: Int) = (v * density).toInt()
    private fun face(strong: Boolean) = Typeface.create(if (strong) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)

    private fun shape(color: Int, radius: Int, border: Int = 0) = GradientDrawable().apply {
        setColor(color)
        setCornerRadius(radius * density)
        if (border != 0) setStroke(dp(1), border)
    }

    private fun text(s: String, size: Float, color: Int = theme.text, strong: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        typeface = face(strong)
        setTextColor(color)
        setLineSpacing(2 * density, 1f)
    }

    private fun ViewGroup.put(v: View, top: Int = 0, width: Int = MATCH, height: Int = WRAP) {
        val lp = LinearLayout.LayoutParams(width, height)
        lp.topMargin = dp(top)
        addView(v, lp)
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) =
        text(label, 15.5f, if (primary) theme.onAccent else theme.text, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(13), dp(18), dp(13))
            background = shape(if (primary) theme.accent else theme.key, 24)
            setOnClickListener { onClick() }
        }

    private fun build() {
        theme = Theme.of(this, prefs)
        window.statusBarColor = theme.background
        window.navigationBarColor = theme.background
        val lightBars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or 0x10
        window.decorView.systemUiVisibility = if (theme.dark) 0 else lightBars
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.setBackgroundColor(theme.background)
        // Only non-zero when Android draws the app behind the system bars.
        page.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }
        val title = text("Retype", 24f, strong = true)
        title.setPadding(dp(20), dp(18), dp(20), dp(12))
        page.put(title)
        tabs = LinearLayout(this)
        tabs.setPadding(dp(14), 0, dp(14), 0)
        page.put(tabs)
        val line = View(this)
        line.setBackgroundColor(theme.line)
        page.put(line, 0, MATCH, 1)
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(20), dp(20), dp(20), dp(32))
        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        page.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(page)
        showTab()
    }

    private fun showTab() {
        tabs.removeAllViews()
        listOf("Set up", "AI", "Typing").forEachIndexed { i, label ->
            val on = i == tab
            val cell = LinearLayout(this)
            cell.orientation = LinearLayout.VERTICAL
            cell.setGravity(Gravity.CENTER_HORIZONTAL)
            val t = text(label, 15.5f, if (on) theme.text else theme.dim, on)
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(10), 0, dp(10))
            cell.put(t)
            val bar = View(this)
            bar.background = shape(if (on) theme.accent else 0, 2)
            cell.put(bar, 0, dp(40), dp(3))
            cell.setOnClickListener { tab = i; showTab() }
            tabs.addView(cell, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        content.removeAllViews()
        when (tab) {
            TAB_SETUP -> setupTab()
            TAB_AI -> aiTab()
            else -> typingTab()
        }
    }

    // ---- Set up -------------------------------------------------------------------------------

    private var setupState = Triple(false, false, false)
    private fun micAllowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun imm() = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private fun enabled() = imm().enabledInputMethodList.any { it.packageName == packageName }
    private fun chosen() = try {
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith("$packageName/")
    } catch (_: SecurityException) {
        false // Some phones hide this setting from apps; the step then simply stays open.
    }
    private fun ready() = enabled() && chosen()

    private fun setupTab() {
        val on = enabled()
        val using = on && chosen()
        setupState = Triple(on, chosen(), micAllowed())
        step("Turn on Retype", "Switch it on in your phone's keyboard list. Android shows the same warning for every keyboard you install.", on, true) {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        step("Make it your keyboard", "Choose Retype in the pop-up.", using, on) { imm().showInputMethodPicker() }
        step("Add your Gemini key", "Needed for the AI and microphone buttons. Everything else works without it.", prefs.geminiKey.isNotEmpty(), true) {
            tab = TAB_AI
            showTab()
        }
        step("Allow the microphone", "Needed only to speak messages. Retype listens only between tapping the microphone and Done.", micAllowed(), true) {
            startActivity(Intent(this, MicPermissionActivity::class.java))
        }
        val box = EditText(this)
        box.hint = "Try typing here"
        box.setHintTextColor(theme.dim)
        box.setTextColor(theme.text)
        box.textSize = 16f
        box.gravity = Gravity.TOP
        box.minLines = 3
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        box.background = shape(theme.special, 14, theme.line)
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        content.put(box, 12)
    }

    private fun step(title: String, detail: String, done: Boolean, available: Boolean, open: () -> Unit) {
        val card = LinearLayout(this)
        card.setGravity(Gravity.CENTER_VERTICAL)
        card.setPadding(dp(16), dp(14), dp(12), dp(14))
        card.background = shape(theme.special, 14)
        val words = LinearLayout(this)
        words.orientation = LinearLayout.VERTICAL
        words.put(text(title, 16.5f, strong = true))
        words.put(text(detail, 14f, theme.dim), 2)
        card.addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (done) {
            val tick = IconButton(this, Icon.CHECK, "Done")
            tick.color = theme.accent
            tick.isClickable = false
            card.addView(tick, LinearLayout.LayoutParams(dp(44), dp(44)))
        } else {
            val b = button("Open", true) { open() }
            b.isEnabled = available
            b.alpha = if (available) 1f else 0.4f
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.leftMargin = dp(12)
            card.addView(b, lp)
        }
        card.setOnClickListener { if (available) open() }
        content.put(card, if (content.childCount == 0) 0 else 10)
    }

    // ---- AI -----------------------------------------------------------------------------------

    private var results: List<ModelResult> = emptyList()
    private var testing = false
    private var status = ""
    private var statusBad = false

    private fun aiTab() {
        val key = prefs.geminiKey
        content.put(text("Gemini key", 16.5f, strong = true))
        val field = EditText(this)
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        field.hint = if (key.isEmpty()) "Paste your key" else "Saved, ending in " + key.takeLast(4)
        field.setHintTextColor(theme.dim)
        field.setTextColor(theme.text)
        field.textSize = 16f
        field.background = shape(theme.special, 14, theme.line)
        field.setPadding(dp(16), dp(14), dp(16), dp(14))
        content.put(field, 8)

        val go = button(if (testing) "Testing models" else if (key.isEmpty()) "Save and test" else "Test again", true) {
            val typed = field.text.toString().trim()
            if (typed.isNotEmpty()) {
                prefs.geminiKey = typed
                prefs.models = emptyList()
                results = emptyList()
            }
            if (prefs.geminiKey.isEmpty()) {
                status = "Paste a key first."
                statusBad = true
                showTab()
            } else test()
        }
        go.isEnabled = !testing
        go.alpha = if (testing) 0.5f else 1f
        content.put(go, 12)
        if (key.isEmpty()) {
            content.put(button("Get a key from Google AI Studio", false) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
            }, 10)
        }
        if (status.isNotEmpty()) content.put(text(status, 14.5f, if (statusBad) theme.bad else theme.dim), 12)

        val rows = if (results.isNotEmpty()) results else prefs.models.map {
            ModelResult(GeminiModel(it.id, it.id, false), ModelState.WORKING, it.millis, it.style)
        }
        if (rows.isNotEmpty()) {
            content.put(text("Model", 16.5f, strong = true), 26)
            content.put(text("Chosen for you by testing your key. Tap another working model to switch.", 14f, theme.dim), 2)
            val chosen = prefs.models.firstOrNull()?.id
            for (r in rows) content.put(modelRow(r, r.model.id == chosen && !testing), 8)
        }

        content.put(text("Rewriting", 16.5f, strong = true), 26)
        content.put(toggle(Flag.ENGLISH), 6)
        content.put(text("Your text goes to Google only when you tap the AI button, and your voice only when you tap Done after speaking. Both use your key. Password fields show neither button.", 14f, theme.dim), 14)
        if (key.isNotEmpty()) content.put(button("Remove key", false) {
            prefs.geminiKey = ""
            prefs.models = emptyList()
            results = emptyList()
            status = ""
            showTab()
        }, 20)
    }

    private fun modelRow(r: ModelResult, chosen: Boolean): View {
        val row = LinearLayout(this)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setPadding(dp(16), dp(12), dp(12), dp(12))
        row.background = shape(theme.special, 14, if (chosen) theme.accent else 0)
        val works = r.state == ModelState.WORKING
        val name = text(r.model.label, 15.5f, if (works) theme.text else theme.dim, chosen)
        row.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(text(when (r.state) {
            ModelState.WAITING -> "Waiting"
            ModelState.TESTING -> "Testing"
            ModelState.WORKING -> String.format("%.1f s", r.millis / 1000.0)
            else -> r.note
        }, 14f, if (works) theme.accent else theme.dim), LinearLayout.LayoutParams(WRAP, WRAP))
        if (chosen) {
            val tick = IconButton(this, Icon.CHECK, "In use")
            tick.color = theme.accent
            tick.isClickable = false
            row.addView(tick, LinearLayout.LayoutParams(dp(30), dp(24)))
        }
        if (works && !testing) row.setOnClickListener {
            prefs.models = prefs.models.sortedBy { it.id != r.model.id }
            showTab()
        }
        return row
    }

    private fun test() {
        testing = true
        status = "Asking Google which models your key can use."
        statusBad = false
        results = emptyList()
        showTab()
        val gemini = Gemini(prefs.geminiKey)
        work.execute {
            var final: List<ModelResult> = emptyList()
            var error: String? = null
            try {
                final = gemini.findModels { rows ->
                    runOnUiThread {
                        if (testing) {
                            results = rows
                            status = "Sending each model a short test message."
                            if (tab == TAB_AI) showTab()
                        }
                    }
                }
            } catch (e: GeminiException) {
                error = e.message
            } catch (e: Exception) {
                error = "The test could not finish. Try again."
            }
            runOnUiThread {
                testing = false
                if (error != null) {
                    results = emptyList()
                    status = error
                    statusBad = true
                } else {
                    results = final
                    val best = Gemini.choose(final)
                    if (best == null) {
                        prefs.models = emptyList()
                        status = "The key is valid, but no model answered. The free quota may be used up. Try again later."
                        statusBad = true
                    } else {
                        prefs.models = Gemini.ready(final, best.model.id)
                        status = "Ready. Using ${best.model.label}."
                        statusBad = false
                    }
                }
                if (tab == TAB_AI) showTab()
            }
        }
    }

    // ---- Typing -------------------------------------------------------------------------------

    private fun typingTab() {
        content.put(text("Look", 16.5f, strong = true))
        content.put(choice(listOf("System", "Light", "Dark"), prefs.theme) { prefs.theme = it; build() }, 8)
        content.put(text("Key height", 16.5f, strong = true), 22)
        content.put(choice(listOf("Short", "Normal", "Tall"), prefs.height) { prefs.height = it; showTab() }, 8)
        content.put(text("Typing", 16.5f, strong = true), 22)
        for (f in listOf(Flag.SUGGEST, Flag.AUTOCORRECT, Flag.SWIPE, Flag.LEARN, Flag.AUTOCAP, Flag.DOUBLE_SPACE)) content.put(toggle(f), 4)
        content.put(text("Keys", 16.5f, strong = true), 22)
        for (f in listOf(Flag.NUMBERS, Flag.POPUP, Flag.VIBRATE, Flag.SOUND)) content.put(toggle(f), 4)
        content.put(button("Forget learned words", false) {
            // The keyboard holds its own copy in memory, so ask it to drop that as well.
            File(filesDir, "words.txt").delete()
            prefs.forgetRequests++
            status = ""
            showTab()
        }, 22)
    }

    private fun toggle(f: Flag): View {
        val row = LinearLayout(this)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setPadding(0, dp(9), 0, dp(9))
        val words = LinearLayout(this)
        words.orientation = LinearLayout.VERTICAL
        words.put(text(f.title, 16f))
        if (f.detail.isNotEmpty()) words.put(text(f.detail, 14f, theme.dim), 1)
        row.addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        val s = Switch(this)
        s.contentDescription = f.title
        s.isChecked = prefs.flag(f)
        s.setOnCheckedChangeListener { _, on -> prefs.set(f, on) }
        row.addView(s, LinearLayout.LayoutParams(WRAP, WRAP))
        row.setOnClickListener { s.isChecked = !s.isChecked }
        return row
    }

    private fun choice(labels: List<String>, current: Int, pick: (Int) -> Unit): View {
        val row = LinearLayout(this)
        row.background = shape(theme.special, 14)
        row.setPadding(dp(4), dp(4), dp(4), dp(4))
        labels.forEachIndexed { i, l ->
            val v = text(l, 15f, if (i == current) theme.onAccent else theme.text, i == current)
            v.gravity = Gravity.CENTER
            v.setPadding(0, dp(9), 0, dp(9))
            if (i == current) v.background = shape(theme.accent, 11)
            v.setOnClickListener { pick(i) }
            row.addView(v, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        return row
    }

    companion object {
        const val TAB = "tab"
        const val TAB_SETUP = 0
        const val TAB_AI = 1
        const val TAB_TYPING = 2
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
