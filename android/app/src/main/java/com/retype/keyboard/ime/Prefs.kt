package com.retype.keyboard.ime

import android.content.Context
import android.content.SharedPreferences
import com.retype.keyboard.core.ReadyModel
import com.retype.keyboard.core.ThinkingStyle

/** Settings shared by the app and the keyboard, which run in the same process. */
class Prefs(context: Context) {
    private val app = context.applicationContext ?: context
    private val p: SharedPreferences = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secrets = SecretStore(p)

    var theme: Int
        get() = p.getInt("theme", THEME_SYSTEM)
        set(v) = p.edit().putInt("theme", v).apply()
    var height: Int
        get() = p.getInt("height", 1)
        set(v) = p.edit().putInt("height", v).apply()

    fun flag(f: Flag) = p.getBoolean(f.key, f.default)
    fun set(f: Flag, on: Boolean) = p.edit().putBoolean(f.key, on).apply()

    /** The Gemini key, encrypted with a key that never leaves the phone's secure hardware. */
    var geminiKey: String
        get() = secrets.get("gemini_key")
        set(v) = secrets.put("gemini_key", v)

    /** Models that passed the test, the chosen one first. */
    var models: List<ReadyModel>
        get() = p.getString("models", "").orEmpty().split('\n').mapNotNull {
            val f = it.split(' ')
            if (f.size == 3) try {
                ReadyModel(f[0], ThinkingStyle.valueOf(f[1]), f[2].toLong())
            } catch (_: IllegalArgumentException) { null } else null
        }
        set(v) = p.edit().putString("models", v.joinToString("\n") { "${it.id} ${it.style} ${it.millis}" }).apply()

    /** Bumped by the app when learned words are cleared, so the running keyboard clears its copy too. */
    var forgetRequests: Int
        get() = p.getInt("forget", 0)
        set(v) = p.edit().putInt("forget", v).apply()

    var recentEmoji: List<String>
        get() = p.getString("emoji", "").orEmpty().split(' ').filter { it.isNotEmpty() }
        set(v) = p.edit().putString("emoji", v.take(32).joinToString(" ")).apply()

    enum class Flag(val key: String, val default: Boolean, val title: String, val detail: String) {
        SUGGEST("suggest", true, "Word suggestions", "Next words and completions above the keys"),
        AUTOCORRECT("autocorrect", true, "Auto-correct", "Fix typos when you press space. Backspace undoes it"),
        SWIPE("swipe", true, "Swipe typing", "Slide through the letters of a word"),
        LEARN("learn", true, "Learn my words", "Kept on this phone only"),
        AUTOCAP("autocap", true, "Auto-capitalise", "Start sentences with a capital"),
        DOUBLE_SPACE("double_space", true, "Double-space full stop", "Two spaces type a full stop"),
        NUMBERS("numbers", false, "Number row", "Always show 1 to 0 above the letters"),
        POPUP("popup", true, "Key preview", "Show the letter above your finger"),
        VIBRATE("vibrate", true, "Vibrate on key press", ""),
        SOUND("sound", false, "Sound on key press", ""),
        ENGLISH("english", false, "Always rewrite in English", "Turns Kannada, Hindi or mixed text into English")
    }

    companion object {
        const val THEME_SYSTEM = 0
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2
    }
}
