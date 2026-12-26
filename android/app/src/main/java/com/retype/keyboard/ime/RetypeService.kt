package com.retype.keyboard.ime

import android.content.Context
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.util.Base64
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.retype.keyboard.app.MainActivity
import com.retype.keyboard.app.MicPermissionActivity
import com.retype.keyboard.core.Gemini
import com.retype.keyboard.core.GeminiException
import com.retype.keyboard.core.Language
import com.retype.keyboard.core.LanguageModel
import com.retype.keyboard.core.ReadyModel
import com.retype.keyboard.core.Predictor
import com.retype.keyboard.core.Suggestions
import com.retype.keyboard.core.SwipeDecoder
import com.retype.keyboard.core.Tone
import com.retype.keyboard.core.TypingContext
import com.retype.keyboard.core.UserHistory
import com.retype.keyboard.ime.Prefs.Flag
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.text.BreakIterator
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The keyboard. It keeps no copy of the text: before each decision it reads what is around the
 * cursor in the app being typed into, so moving the cursor or editing elsewhere can never confuse it.
 */
class RetypeService : InputMethodService(), KeyboardView.Listener, SuggestionStrip.Listener, AiPanel.Listener, EmojiPanel.Listener,
    VoicePanel.Listener {
    private lateinit var prefs: Prefs
    private lateinit var predictor: Predictor
    private lateinit var swipe: SwipeDecoder
    private val main = Handler(Looper.getMainLooper())
    private val background = Executors.newSingleThreadExecutor()
    private val network = Executors.newCachedThreadPool()

    private var root: Root? = null
    private lateinit var keys: KeyboardView
    private lateinit var strip: SuggestionStrip
    private lateinit var ai: AiPanel
    private lateinit var emoji: EmojiPanel
    private lateinit var voice: VoicePanel
    private lateinit var overlay: PopupOverlay

    // What the current text field allows.
    private var info = EditorInfo()
    private var canSuggest = false
    private var canCorrect = false
    private var canLearn = false
    private var canRewrite = false
    private var plainKeys = false // terminals and games that only understand key events

    private var suggestions = Suggestions.NONE
    private var forgotten = 0
    private var manualShift = false
    private var autoSpace = false
    private var lastSpaceAt = 0L

    private class Fix(val typed: String, val corrected: String, val after: String)
    private var lastFix: Fix? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        forgotten = prefs.forgetRequests
        val lm = LanguageModel(openModel())
        predictor = Predictor(lm, UserHistory(File(filesDir, "words.txt")))
        swipe = SwipeDecoder(lm)
        recorder = VoiceRecorder(File(cacheDir, "voice"))
        recorder.discard()
    }

    /** Memory-maps the model when it is stored uncompressed in the APK, which costs almost no RAM. */
    private fun openModel(): ByteBuffer = try {
        assets.openFd("en.lm").use { fd ->
            FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
    } catch (_: java.io.IOException) {
        ByteBuffer.wrap(assets.open("en.lm").use { it.readBytes() })
    }

    override fun onDestroy() {
        recorder.discard()
        background.execute { predictor.history.save() }
        background.shutdown()
        network.shutdown()
        super.onDestroy()
    }

    // ---- Views ----------------------------------------------------------------------------

    /** Stacks the panels and the popup layer over the strip and keys, all at the same height. */
    private class Root(context: Context) : FrameLayout(context) {
        lateinit var strip: View
        lateinit var keys: View

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            strip.measure(widthMeasureSpec, MeasureSpec.UNSPECIFIED)
            keys.measure(widthMeasureSpec, MeasureSpec.UNSPECIFIED)
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = strip.measuredHeight + keys.measuredHeight
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c !== strip && c !== keys && c.visibility != GONE)
                    c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            }
            setMeasuredDimension(w, h + paddingBottom)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val w = right - left
            strip.layout(0, 0, w, strip.measuredHeight)
            keys.layout(0, strip.measuredHeight, w, strip.measuredHeight + keys.measuredHeight)
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c !== strip && c !== keys && c.visibility != GONE) c.layout(0, 0, w, strip.measuredHeight + keys.measuredHeight)
            }
        }
    }

    override fun onCreateInputView(): View {
        val r = Root(this)
        strip = SuggestionStrip(this).also { it.listener = this }
        keys = KeyboardView(this).also { it.listener = this }
        ai = AiPanel(this).also { it.listener = this; it.visibility = View.GONE }
        emoji = EmojiPanel(this, prefs).also { it.listener = this; it.visibility = View.GONE }
        voice = VoicePanel(this).also { it.listener = this; it.visibility = View.GONE }
        overlay = PopupOverlay(this)
        keys.overlay = overlay
        r.strip = strip
        r.keys = keys
        for (v in listOf(strip, keys, ai, emoji, voice, overlay)) r.addView(v)
        // Only non-zero when the window draws behind the navigation bar (edge-to-edge).
        r.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
            insets
        }
        root = r
        applySettings()
        return r
    }

    override fun onEvaluateFullscreenMode() = false

    private fun applySettings() {
        val r = root ?: return
        val theme = Theme.of(this, prefs)
        val metrics = resources.displayMetrics
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val size = floatArrayOf(0.9f, 1f, 1.12f)[prefs.height.coerceIn(0, 2)]
        keys.rowHeight = (if (landscape) 40f else 54f) * size * metrics.density
        keys.theme = theme
        keys.swipeEnabled = prefs.flag(Flag.SWIPE) && canSuggest
        keys.previewEnabled = prefs.flag(Flag.POPUP)
        keys.spaceLabel = "English"
        strip.theme = theme
        overlay.theme = theme
        ai.applyTheme(theme)
        voice.applyTheme(theme)
        r.setBackgroundColor(theme.background)
        window?.window?.let { w ->
            w.navigationBarColor = theme.background
            val v = w.decorView
            val light = 0x10 // SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            v.systemUiVisibility = if (theme.dark) v.systemUiVisibility and light.inv() else v.systemUiVisibility or light
        }
    }

    private fun showPage(page: Page) {
        keys.show(page, prefs.flag(Flag.NUMBERS), needsGlobe())
    }

    private fun imm() = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private fun token() = window?.window?.attributes?.token

    private fun needsGlobe(): Boolean = token()?.let { imm().shouldOfferSwitchingToNextInputMethod(it) } ?: false

    // ---- Text field lifecycle ---------------------------------------------------------------

    override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(editorInfo, restarting)
        info = editorInfo ?: EditorInfo()
        if (prefs.forgetRequests != forgotten) {
            forgotten = prefs.forgetRequests
            predictor.history.clear()
        }
        readField()
        applySettings()
        if (!restarting) closePanels()
        lastFix = null
        autoSpace = false
        manualShift = false
        strip.undoVisible = undo != null && restarting
        strip.aiEnabled = canRewrite
        strip.micEnabled = canRewrite
        keys.enterIcon = enterIcon()
        keys.shift = KeyboardView.Shift.OFF
        showPage(startPage())
        refresh()
        // Something spoken earlier is still waiting, for example because the keyboard closed half-way.
        if (canRewrite && speech != Speech.NONE) showSpeech()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (root != null) {
            keys.cancelTouches()
            if (speech == Speech.RECORDING) pauseSpeech()
            closePanels()
        }
        if (finishingInput) undo = null
        background.execute { predictor.history.save() }
    }

    private fun readField() {
        val type = info.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        val text = type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        val password = text && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )
        val address = text && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        )
        val web = text && variation == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        val multiLine = type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        val asksForCorrection = type and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT != 0
        plainKeys = type == InputType.TYPE_NULL
        canSuggest = text && !password && type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 && prefs.flag(Flag.SUGGEST)
        canCorrect = canSuggest && !address && prefs.flag(Flag.AUTOCORRECT) && (asksForCorrection || (multiLine && !web))
        val incognito = info.imeOptions and 0x1000000 != 0 // IME_FLAG_NO_PERSONALIZED_LEARNING
        canLearn = text && !password && !address && !incognito && prefs.flag(Flag.LEARN)
        canRewrite = text && !password && !address
    }

    private fun startPage() = when (info.inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_PHONE -> Page.PHONE
        InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME -> Page.NUMBERS
        else -> Page.LETTERS
    }

    private fun enterAction(): Int {
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return EditorInfo.IME_ACTION_NONE
        return info.imeOptions and EditorInfo.IME_MASK_ACTION
    }

    private fun enterIcon() = when (enterAction()) {
        EditorInfo.IME_ACTION_SEARCH -> Icon.SEARCH
        EditorInfo.IME_ACTION_SEND -> Icon.SEND
        EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> Icon.GO
        EditorInfo.IME_ACTION_DONE -> Icon.DONE
        else -> Icon.ENTER
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        refresh()
    }

    // ---- Suggestions ------------------------------------------------------------------------

    private val refreshNow = Runnable {
        updateShift()
        updateSuggestions()
    }

    private fun refresh() {
        main.removeCallbacks(refreshNow)
        main.post(refreshNow)
    }

    private fun before(n: Int = CONTEXT): String = currentInputConnection?.getTextBeforeCursor(n, 0)?.toString() ?: ""

    private fun insideWord(): Boolean =
        currentInputConnection?.getTextAfterCursor(1, 0)?.firstOrNull()?.let { TypingContext.isWordChar(it) } ?: false

    private fun updateSuggestions() {
        if (root == null) return
        if (!canSuggest) {
            suggestions = Suggestions.NONE
            strip.slots = emptyList()
            return
        }
        val swiped = swipeChoices
        if (swiped != null && swiped.second.isNotEmpty() && before().endsWith(swiped.first + " ")) {
            strip.slots = arrange(swiped.second.getOrNull(0), swiped.second.getOrNull(1), swiped.second.getOrNull(2))
            return
        }
        var s = predictor.suggest(before(), keys.shift != KeyboardView.Shift.OFF)
        if (s.typed.isEmpty() && keys.shift == KeyboardView.Shift.LOCKED)
            s = Suggestions("", s.words.map { it.uppercase(Locale.ROOT) }, null, true)
        suggestions = s
        val fix = s.autocorrect.takeIf { canCorrect && !insideWord() }
        val w = s.words
        strip.slots = when {
            s.typed.isEmpty() -> arrange(w.getOrNull(0), w.getOrNull(1), w.getOrNull(2))
            fix != null -> listOf(
                SuggestionStrip.Slot("\"${s.typed}\"", s.typed),
                SuggestionStrip.Slot(fix, fix, true),
                w.firstOrNull { it != fix }?.let { SuggestionStrip.Slot(it, it) }
            )
            s.typedIsKnown -> arrange(s.typed, w.getOrNull(0), w.getOrNull(1), true)
            else -> listOf(
                SuggestionStrip.Slot("\"${s.typed}\"", s.typed),
                w.getOrNull(0)?.let { SuggestionStrip.Slot(it, it) },
                w.getOrNull(1)?.let { SuggestionStrip.Slot(it, it) }
            )
        }
    }

    private fun arrange(best: String?, second: String?, third: String?, strong: Boolean = false) = listOf(
        second?.let { SuggestionStrip.Slot(it, it) },
        best?.let { SuggestionStrip.Slot(it, it, strong) },
        third?.let { SuggestionStrip.Slot(it, it) }
    )

    private fun updateShift() {
        if (root == null || !keys.showsLetters || keys.shift == KeyboardView.Shift.LOCKED || manualShift) return
        val caps = prefs.flag(Flag.AUTOCAP) && info.inputType != 0 &&
            (currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0) != 0
        keys.shift = if (caps) KeyboardView.Shift.ON else KeyboardView.Shift.OFF
    }

    /** Remembers a finished word and the words before it. */
    private fun learn(contextBefore: String, word: String) {
        if (!canLearn || word.isEmpty() || !word[0].isLetter()) return
        val c = TypingContext(contextBefore)
        // A capital that only marks the start of a sentence says nothing about the word.
        val plain = word.substring(1).let { it == it.lowercase(Locale.ROOT) } && c.prev1 == TypingContext.START
        predictor.history.learn(c.prev2, c.prev1, if (plain) word.lowercase(Locale.ROOT) else word)
    }

    // ---- Typing -----------------------------------------------------------------------------

    private inline fun edit(block: (InputConnection) -> Unit) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        block(ic)
        ic.endBatchEdit()
    }

    override fun onKeyDown(key: Key) {
        if (prefs.flag(Flag.VIBRATE)) keys.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (prefs.flag(Flag.SOUND)) {
            val sound = when (key.code) {
                Key.DELETE -> AudioManager.FX_KEYPRESS_DELETE
                Key.ENTER -> AudioManager.FX_KEYPRESS_RETURN
                Key.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            audio().playSoundEffect(sound)
        }
    }

    override fun onText(text: String) {
        dropUndo()
        val c = text[0]
        when {
            TypingContext.isWordChar(c) -> {
                currentInputConnection?.commitText(text, 1)
                lastFix = null
                autoSpace = false
            }
            text.length == 1 && c in ENDS_WORD -> separator(text)
            else -> {
                finishWord(correct = false)
                currentInputConnection?.commitText(text, 1)
                lastFix = null
                autoSpace = false
            }
        }
        manualShift = false
        if (keys.shift == KeyboardView.Shift.ON) keys.shift = KeyboardView.Shift.OFF
        refresh()
    }

    /** Space or punctuation: fixes the word just typed if needed, then adds [sep]. */
    private fun separator(sep: String) = edit { ic ->
        val ahead = before()
        if (sep != " " && sep != "\n" && autoSpace && ahead.endsWith(" ") && sep[0] in HUGS_WORD) {
            // "hello ␣" then "." becomes "hello. "
            ic.deleteSurroundingText(1, 0)
            ic.commitText("$sep ", 1)
            lastFix = null
            return@edit
        }
        // The space after a tapped word is already there; people still press space out of habit.
        if (sep == " " && autoSpace && ahead.endsWith(" ")) {
            autoSpace = false
            return@edit
        }
        val fixed = finishWord(correct = true)
        ic.commitText(sep, 1)
        lastFix = fixed?.let { Fix(it.typed, it.corrected, sep) }
        autoSpace = false
    }

    /** Applies autocorrect and learning to the word before the cursor. */
    private fun finishWord(correct: Boolean): Fix? {
        if (!canSuggest && !canLearn) return null
        val ic = currentInputConnection ?: return null
        val ahead = before()
        val word = TypingContext(ahead).current
        if (word.isEmpty() || insideWord()) return null
        val context = ahead.substring(0, ahead.length - word.length)
        val better = if (correct && canCorrect) predictor.suggest(ahead).autocorrect else null
        if (better == null) {
            learn(context, word)
            return null
        }
        ic.deleteSurroundingText(word.length, 0)
        ic.commitText(better, 1)
        better.split(' ').fold(context) { c, w -> learn(c, w); "$c$w " }
        return Fix(word, better, "")
    }

    override fun onKey(code: Int) {
        when (code) {
            Key.SHIFT -> { manualShift = true; updateSuggestions() }
            Key.SPACE -> space()
            Key.ENTER -> enter()
            Key.SYMBOLS -> showPage(Page.SYMBOLS)
            Key.SYMBOLS2 -> showPage(Page.SYMBOLS2)
            Key.LETTERS -> { showPage(Page.LETTERS); refresh() }
            Key.EMOJI -> { emoji.open(keys.theme); emoji.visibility = View.VISIBLE }
            Key.GLOBE -> token()?.let { imm().switchToNextInputMethod(it, false) }
        }
    }

    private fun space() {
        dropUndo()
        val now = System.currentTimeMillis()
        val ahead = before(3)
        val quick = now - lastSpaceAt < 900
        lastSpaceAt = now
        if (quick && prefs.flag(Flag.DOUBLE_SPACE) && canSuggest && ahead.length >= 2 && ahead.endsWith(" ") &&
            (ahead[ahead.length - 2].isLetterOrDigit() || ahead[ahead.length - 2] in ")'\"")
        ) {
            edit { it.deleteSurroundingText(1, 0); it.commitText(". ", 1) }
            lastSpaceAt = 0
            lastFix = null
        } else separator(" ")
        manualShift = false
        if (!keys.showsLetters && startPage() == Page.LETTERS) showPage(Page.LETTERS)
        refresh()
    }

    private fun enter() {
        dropUndo()
        val action = enterAction()
        when {
            plainKeys -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED -> separator("\n")
            else -> {
                finishWord(correct = true)
                currentInputConnection?.performEditorAction(action)
            }
        }
        lastFix = null
        manualShift = false
        refresh()
    }

    override fun onDelete(count: Int) {
        dropUndo()
        val ic = currentInputConnection ?: return
        if (count > 0 && prefs.flag(Flag.VIBRATE)) keys.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val fix = lastFix
        lastFix = null
        autoSpace = false
        manualShift = false
        if (plainKeys) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return
        }
        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            ic.commitText("", 1)
            refresh()
            return
        }
        val ahead = before()
        if (fix != null && count == 0 && ahead.endsWith(fix.corrected + fix.after)) {
            // Backspace straight after a correction means "no, I meant what I typed".
            edit {
                it.deleteSurroundingText(fix.corrected.length + fix.after.length, 0)
                it.commitText(fix.typed + fix.after, 1)
            }
            if (canLearn) predictor.history.learn(null, null, fix.typed, 2f)
            refresh()
            return
        }
        when {
            ahead.isEmpty() -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            count > 22 -> ic.deleteSurroundingText(lastWordLength(ahead), 0)
            else -> ic.deleteSurroundingText(lastCharacterLength(ahead), 0)
        }
        refresh()
    }

    private fun lastWordLength(t: String): Int {
        var i = t.length
        while (i > 0 && t[i - 1].isWhitespace()) i--
        while (i > 0 && !t[i - 1].isWhitespace()) i--
        return maxOf(1, t.length - i)
    }

    /** Emoji and accented letters can span several code units but delete as one. */
    private fun lastCharacterLength(t: String): Int {
        val b = BreakIterator.getCharacterInstance()
        b.setText(t)
        val end = b.last()
        val start = b.previous()
        return if (start == BreakIterator.DONE) 1 else end - start
    }

    override fun onCursor(steps: Int) {
        val code = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        // Do not let the arrow key jump out of the text field at either end.
        val ic = currentInputConnection ?: return
        repeat(kotlin.math.abs(steps)) {
            val room = if (steps > 0) ic.getTextAfterCursor(1, 0) else ic.getTextBeforeCursor(1, 0)
            if (!room.isNullOrEmpty()) sendDownUpKeyEvents(code)
        }
        lastFix = null
        autoSpace = false
    }

    override fun onLongSpace() = imm().showInputMethodPicker()

    override fun onSwipe(path: FloatArray) {
        dropUndo()
        val ahead = before()
        val capital = keys.shift != KeyboardView.Shift.OFF
        val words = predictor.rankSwipe(ahead, swipe.decode(path, predictor.history.swipeWords()), capital)
        val word = words.firstOrNull() ?: return
        edit { ic ->
            if (ahead.isNotEmpty() && TypingContext.isWordChar(ahead.last())) finishWord(correct = true)
            val now = before(1)
            val gap = if (now.isNotEmpty() && !now[0].isWhitespace() && now[0] !in "([{\"'#@/-") " " else ""
            learn(before() + gap, word)
            ic.commitText("$gap$word ", 1)
        }
        autoSpace = true
        lastFix = null
        manualShift = false
        if (keys.shift == KeyboardView.Shift.ON) keys.shift = KeyboardView.Shift.OFF
        // Offer the runners-up in place of next-word predictions until something else is typed.
        swipeChoices = Pair(word, words.drop(1).take(3))
        refresh()
    }

    private var swipeChoices: Pair<String, List<String>>? = null

    override fun onPick(word: String) {
        val swiped = swipeChoices
        dropUndo()
        edit { ic ->
            val ahead = before()
            if (swiped != null && word in swiped.second && ahead.endsWith(swiped.first + " ")) {
                ic.deleteSurroundingText(swiped.first.length + 1, 0)
                ic.commitText("$word ", 1)
                return@edit
            }
            val typed = TypingContext(ahead).current
            val rest = ic.getTextAfterCursor(32, 0)?.takeWhile { TypingContext.isWordChar(it) }?.length ?: 0
            val next = ic.getTextAfterCursor(rest + 1, 0)?.getOrNull(rest)
            learn(ahead.substring(0, ahead.length - typed.length), word)
            if (typed == word && !suggestions.typedIsKnown && canLearn) predictor.history.learn(null, null, word) // tapping your own spelling teaches it at once
            ic.deleteSurroundingText(typed.length, if (typed.isEmpty()) 0 else rest)
            ic.commitText(if (next == ' ') word else "$word ", 1)
        }
        autoSpace = true
        lastFix = null
        manualShift = false
        if (keys.shift == KeyboardView.Shift.ON) keys.shift = KeyboardView.Shift.OFF
        refresh()
    }

    override fun onForget(word: String) {
        predictor.history.forget(word)
        updateSuggestions()
    }

    override fun onEmoji(e: String) {
        dropUndo()
        lastFix = null
        autoSpace = false
        currentInputConnection?.commitText(e, 1)
        if (prefs.flag(Flag.VIBRATE)) keys.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun closePanels() {
        aiRequest++
        ai.visibility = View.GONE
        emoji.visibility = View.GONE
        voice.visibility = View.GONE
    }

    override fun onClose() {
        if (speech != Speech.NONE) endSpeech()
        closePanels()
        refresh()
    }

    // ---- AI rewriting -----------------------------------------------------------------------

    /** [spoken] text was added at the cursor; other rewrites replaced what was there. */
    private class Undo(val original: String, val inserted: String, val spoken: Boolean = false)
    private class LastRewrite(val source: String, val options: Map<Tone, List<String>>)

    private var aiRequest = 0
    private var undo: Undo? = null
    private var lastRewrite: LastRewrite? = null

    private fun dropUndo() {
        swipeChoices = null
        if (undo != null) {
            undo = null
            strip.undoVisible = false
        }
    }

    /** The selection if there is one, otherwise everything in the text field. */
    private fun textToRewrite(): String {
        val ic = currentInputConnection ?: return ""
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) return selected.toString()
        return before(FIELD) + (ic.getTextAfterCursor(FIELD, 0) ?: "")
    }

    override fun onAi() {
        ai.visibility = View.VISIBLE
        val said = lastSpoken
        if (undo?.spoken == true && said != null) return ai.showOptions(said.options, said.heard, said.language)
        val text = textToRewrite()
        val last = lastRewrite
        // Tapping AI again after using a version shows the same choices, without another request.
        if (last != null && (text == last.source || last.options.values.any { text in it })) ai.showOptions(last.options)
        else rewrite(text, false)
    }

    override fun onAgain() {
        if (speech != Speech.NONE || undo?.spoken == true) return speakAgain()
        val text = textToRewrite()
        val last = lastRewrite
        if (last != null && (text == last.source || last.options.values.any { text in it })) rewrite(last.source, true)
        else rewrite(text, false)
    }

    private fun rewrite(text: String, again: Boolean) {
        val request = ++aiRequest
        val key = prefs.geminiKey
        when {
            key.isEmpty() -> return ai.showMessage("Add your Gemini key once and Retype can rewrite anything you type.", "Add Gemini key", AiPanel.Action.SETTINGS)
            text.isBlank() -> return ai.showMessage("Type a message first, then tap the AI button to see it rewritten.", null)
            text.length > MAX_REWRITE -> return ai.showMessage("That is too long to rewrite in one go. Select a part of it and tap the AI button again.", null)
        }
        ai.showLoading()
        val english = prefs.flag(Flag.ENGLISH)
        fun show(block: () -> Unit) = main.post { if (request == aiRequest && root != null) block() }
        network.execute {
            try {
                val gemini = Gemini(key)
                val models = workingModels(gemini) { show { ai.showLoading("Finding a model that works with your key") } }
                val r = gemini.rewrite(text, models, if (english) Language.ENGLISH.label else null, again)
                if (r.goneModels.isNotEmpty()) prefs.models = models.filter { it.id !in r.goneModels }
                show {
                    lastRewrite = LastRewrite(text, r.options)
                    ai.showOptions(r.options)
                }
            } catch (e: GeminiException) {
                show { showFailure(e) }
            } catch (e: Exception) {
                show { ai.showMessage("Something went wrong. Try again.", "Try again") }
            }
        }
    }

    /** The models that work with this key, finding them first if that has not been done. Runs off the main thread. */
    private fun workingModels(gemini: Gemini, searching: () -> Unit): List<ReadyModel> {
        prefs.models.let { if (it.isNotEmpty()) return it }
        searching()
        val results = gemini.findModels {}
        val best = Gemini.choose(results)
            ?: throw GeminiException(GeminiException.Kind.NO_QUOTA, "None of the Gemini models work with this key right now.")
        return Gemini.ready(results, best.model.id).also { prefs.models = it }
    }

    private fun showFailure(e: GeminiException) = when (e.kind) {
        GeminiException.Kind.BAD_KEY, GeminiException.Kind.NO_ACCESS, GeminiException.Kind.MODEL_GONE ->
            ai.showMessage(e.message ?: "", "Open Retype", AiPanel.Action.SETTINGS)
        GeminiException.Kind.NO_SPEECH -> ai.showMessage(e.message ?: "", "Speak again", AiPanel.Action.SPEAK)
        else -> ai.showMessage((e.message ?: "Something went wrong.") + if (speech == Speech.FAILED && recording != null) " Your recording is kept." else "", "Try again")
    }

    override fun onUse(text: String) {
        if (speech == Speech.READY || undo?.spoken == true) return useSpoken(text)
        val original = textToRewrite()
        edit { ic ->
            if (ic.getSelectedText(0).isNullOrEmpty())
                ic.deleteSurroundingText(before(FIELD).length, ic.getTextAfterCursor(FIELD, 0)?.length ?: 0)
            ic.commitText(text, 1)
        }
        undo = Undo(original, text)
        strip.undoVisible = true
        lastFix = null
        autoSpace = false
        closePanels()
        refresh()
    }

    override fun onUndo() {
        val u = undo ?: return
        if (before(FIELD).endsWith(u.inserted)) edit { ic ->
            ic.deleteSurroundingText(u.inserted.length, 0)
            ic.commitText(u.original, 1)
        }
        dropUndo()
        refresh()
    }

    // ---- Speaking ---------------------------------------------------------------------------

    /**
     * READY and FAILED survive the keyboard closing, so nothing that was said is ever lost: the panel
     * comes back the next time the keyboard opens, until the person uses the message or closes it.
     */
    private enum class Speech { NONE, RECORDING, PAUSED, WRITING, READY, FAILED }

    private class Spoken(val heard: String, val language: String, val options: Map<Tone, List<String>>)
    private class Recording(val base64: String, val seconds: Int)

    private var speech = Speech.NONE
    private lateinit var recorder: VoiceRecorder
    private var recording: Recording? = null
    private var lastSpoken: Spoken? = null
    private var failure: GeminiException? = null
    private var note = ""
    private var speechRequest = 0
    private var micBusy = false
    private val focus = AudioManager.OnAudioFocusChangeListener { }

    private val listen = object : Runnable {
        override fun run() {
            if (speech != Speech.RECORDING) return
            voice.level(recorder.level())
            voice.time(recorder.millis)
            if (recorder.millis >= VoiceRecorder.LIMIT_MILLIS) onVoiceDone() else main.postDelayed(this, 70)
        }
    }

    override fun onMic() {
        dropUndo()
        if (prefs.geminiKey.isEmpty()) {
            ai.visibility = View.VISIBLE
            return ai.showMessage("Add your Gemini key once, then you can speak your messages.", "Add Gemini key", AiPanel.Action.SETTINGS)
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, MicPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            return
        }
        finishWord(correct = false)
        recorder.discard()
        recording = null
        lastSpoken = null
        voice.reset()
        onVoiceContinue()
    }

    override fun onSpeak() {
        endSpeech()
        closePanels()
        onMic()
    }

    override fun onVoiceContinue() {
        // Pauses music, so that it does not end up in the recording.
        @Suppress("DEPRECATION")
        audio().requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        micBusy = !recorder.start()
        if (!micBusy) {
            speech = Speech.RECORDING
            main.removeCallbacks(listen)
            main.post(listen)
        } else {
            releaseAudio()
            failure = GeminiException(GeminiException.Kind.NO_SPEECH, "The microphone is busy. End any call or other recording and try again.")
            speech = if (recorder.isEmpty) Speech.FAILED else Speech.PAUSED
        }
        showSpeech()
    }

    private fun audio() = getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Suppress("DEPRECATION")
    private fun releaseAudio() {
        audio().abandonAudioFocus(focus)
    }

    private fun pauseSpeech() {
        recorder.pause()
        micBusy = false
        releaseAudio()
        speech = Speech.PAUSED
    }

    /** Puts the right panel on screen for wherever the spoken message has got to. */
    private fun showSpeech() {
        val capturing = speech == Speech.RECORDING || speech == Speech.PAUSED
        voice.visibility = if (capturing) View.VISIBLE else View.GONE
        ai.visibility = if (capturing) View.GONE else View.VISIBLE
        when (speech) {
            Speech.RECORDING, Speech.PAUSED -> voice.show(speech == Speech.RECORDING, recorder.millis, micBusy)
            Speech.WRITING -> ai.showLoading("Writing your message", spoken = true)
            Speech.READY -> lastSpoken?.let { ai.showOptions(it.options, it.heard, it.language, note) }
            Speech.FAILED -> failure?.let { showFailure(it) }
            Speech.NONE -> Unit
        }
    }

    override fun onVoiceDone() {
        val seconds = (recorder.millis / 1000).toInt()
        val sound = recorder.finish()
        releaseAudio()
        if (sound == null || recorder.peak < VoiceRecorder.SILENT) {
            recorder.discard()
            return finishSpeech(null, GeminiException(GeminiException.Kind.NO_SPEECH, "The microphone did not pick anything up. Try again a little closer to the phone."))
        }
        recording = Recording(Base64.encodeToString(sound, Base64.NO_WRAP), seconds)
        recorder.discard()
        write()
    }

    /** Sends the recording to Gemini. It is kept until that works, so a bad connection costs nothing. */
    private fun write() {
        val r = recording ?: return
        ask { gemini, models ->
            val s = gemini.writeFromSpeech(r.base64, "audio/aac", r.seconds, models)
            Pair(Spoken(s.heard, s.language, s.options), s.goneModels)
        }
    }

    /** Says the same thing again: in another language, or with new wording in the same one. */
    private fun rephrase(language: String, again: Boolean) {
        val said = lastSpoken ?: return
        ask { gemini, models ->
            val r = gemini.rewrite(said.heard, models, language.ifEmpty { null }, again, spoken = true)
            Pair(Spoken(said.heard, language, r.options), r.goneModels)
        }
    }

    private fun ask(call: (Gemini, List<ReadyModel>) -> Pair<Spoken, List<String>>) {
        val request = ++speechRequest
        speech = Speech.WRITING
        showSpeech()
        val gemini = Gemini(prefs.geminiKey)
        network.execute {
            var spoken: Spoken? = null
            var error: GeminiException? = null
            try {
                val models = workingModels(gemini) {}
                val (s, gone) = call(gemini, models)
                if (gone.isNotEmpty()) prefs.models = models.filter { it.id !in gone }
                spoken = s
            } catch (e: GeminiException) {
                error = e
            } catch (e: Exception) {
                error = GeminiException(GeminiException.Kind.BAD_REPLY, "Something went wrong.")
            }
            main.post { if (request == speechRequest) finishSpeech(spoken, error) }
        }
    }

    private fun finishSpeech(spoken: Spoken?, error: GeminiException?) {
        note = ""
        if (spoken != null) {
            lastSpoken = spoken
            recording = null
            speech = Speech.READY
        } else if (recording == null && lastSpoken != null && error != null && error.kind != GeminiException.Kind.NO_SPEECH) {
            // Only the change of language or wording failed: keep showing the versions there already are.
            speech = Speech.READY
            note = error.message.orEmpty()
        } else {
            failure = error
            speech = Speech.FAILED
        }
        if (root != null && isInputViewShown) showSpeech()
    }

    private fun speakAgain() {
        val said = lastSpoken
        when {
            recording != null -> write()
            said != null -> rephrase(said.language, true)
        }
    }

    override fun onLanguage(language: Language) = rephrase(language.label, false)

    /** Adds the message at the cursor, or over the selection. A second choice replaces the first. */
    private fun useSpoken(text: String) {
        if (undo?.spoken == true) onUndo()
        val selected = currentInputConnection?.getSelectedText(0)?.toString().orEmpty()
        val ahead = before(1)
        val gap = if (ahead.isNotEmpty() && !ahead[0].isWhitespace() && ahead[0] !in "([{\"'") " " else ""
        currentInputConnection?.commitText(gap + text, 1)
        undo = Undo(selected, gap + text, true)
        strip.undoVisible = true
        lastFix = null
        autoSpace = false
        speech = Speech.NONE
        closePanels()
        refresh()
    }

    /** Throws away the recording and any answer still on its way. */
    private fun endSpeech() {
        speechRequest++
        recorder.discard()
        recording = null
        releaseAudio()
        speech = Speech.NONE
    }

    override fun onVoiceCancel() = onClose()

    override fun onOpenSettings() {
        requestHideSelf(0)
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.TAB, MainActivity.TAB_AI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private companion object {
        const val CONTEXT = 160
        const val FIELD = 20_000
        const val MAX_REWRITE = 6000
        const val ENDS_WORD = " .,!?;:)\n"
        const val HUGS_WORD = ".,!?;:)"
    }
}
