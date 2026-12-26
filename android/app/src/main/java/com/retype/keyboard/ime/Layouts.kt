package com.retype.keyboard.ime

/** One key. [more] lists the long-press alternatives; the first is the default choice. */
class Key(
    val code: Int,
    val label: String,
    val weight: Float = 1f,
    val hint: String = "",
    val more: List<String> = emptyList()
) {
    // Filled in by KeyboardView when it lays the rows out.
    var left = 0f
    var top = 0f
    var right = 0f
    var bottom = 0f

    val isLetter get() = code in 'a'.code..'z'.code
    val isSpecial get() = code < 0

    companion object {
        const val SHIFT = -1
        const val DELETE = -2
        const val ENTER = -3
        const val SYMBOLS = -4
        const val SYMBOLS2 = -5
        const val LETTERS = -6
        const val EMOJI = -7
        const val GLOBE = -8
        const val SPACE = 32
    }
}

enum class Page { LETTERS, SYMBOLS, SYMBOLS2, NUMBERS, PHONE }

object Layouts {
    private val accents = mapOf(
        'a' to "à á â ä ã å ā æ", 'c' to "ç", 'd' to "", 'e' to "è é ê ë ē", 'i' to "ì í î ï ī",
        'l' to "ł", 'n' to "ñ ń", 'o' to "ò ó ô ö õ ō ø œ", 's' to "ß ś š", 'u' to "ù ú û ü ū", 'y' to "ÿ", 'z' to "ž ź"
    )

    // Shown small in the corner of the letter keys and typed with a long press.
    private const val HINT2 = "@#₹_&-+()"
    private const val HINT3 = "*\"':;!?"

    private fun letters(s: String, hints: String) = s.mapIndexed { i, c ->
        val hint = hints.getOrNull(i)?.toString() ?: ""
        val more = (if (hint.isEmpty()) emptyList() else listOf(hint)) + accents[c].orEmpty().split(' ').filter { it.isNotEmpty() }
        Key(c.code, c.toString(), 1f, hint, more)
    }

    private val symbolMore = mapOf(
        '₹' to "$ € £ ¥ ¢", '-' to "– — _ ·", '/' to "\\", '"' to "“ ” „ « »", '\'' to "‘ ’ ‚ ‹ ›", '!' to "¡", '?' to "¿",
        '*' to "★ † ‡", '+' to "±", '(' to "[ { <", ')' to "] } >", '1' to "½ ⅓ ¼ ¹", '2' to "⅔ ²", '3' to "¾ ³", '0' to "° ⁿ",
        '%' to "‰", '=' to "≠ ≈ ∞", '•' to "♪ ♥ ♠ ♦ ♣", '.' to "… , ! ? :", ',' to "; '"
    )

    private fun symbols(s: String) = s.map { c ->
        Key(c.code, c.toString(), 1f, "", symbolMore[c].orEmpty().split(' ').filter { it.isNotEmpty() })
    }

    private val numberRow get() = symbols("1234567890")
    private val period get() = Key('.'.code, ".", 1f, "", listOf("?", "!", ",", ":", ";", "…", "/", "@"))

    private fun bottom(switchTo: Key, globe: Boolean, comma: Key, stop: Key): List<Key> {
        val row = arrayListOf(switchTo)
        if (globe) row += Key(Key.GLOBE, "Next keyboard")
        row += Key(Key.EMOJI, "Emoji")
        row += comma
        row += Key(Key.SPACE, " ", if (globe) 3f else 4f)
        row += stop
        row += Key(Key.ENTER, "Enter", 1.5f)
        return row
    }

    fun rows(page: Page, numbers: Boolean, globe: Boolean): List<List<Key>> {
        val comma = Key(','.code, ",", 1f, "", listOf("'", ";", ":", "\"", "(", ")"))
        val delete = Key(Key.DELETE, "Delete", 1.5f)
        return when (page) {
            Page.LETTERS -> listOfNotNull(
                if (numbers) numberRow else null,
                letters("qwertyuiop", if (numbers) "" else "1234567890"),
                letters("asdfghjkl", HINT2),
                listOf(Key(Key.SHIFT, "Shift", 1.5f)) + letters("zxcvbnm", HINT3) + delete,
                bottom(Key(Key.SYMBOLS, "?123", 1.5f), globe, comma, period)
            )
            Page.SYMBOLS -> listOfNotNull(
                numberRow,
                symbols("@#₹_&-+()/"),
                listOf(Key(Key.SYMBOLS2, "=\\<", 1.5f)) + symbols("*\"':;!?") + delete,
                bottom(Key(Key.LETTERS, "ABC", 1.5f), globe, comma, period)
            )
            Page.SYMBOLS2 -> listOf(
                symbols("~`|•√π÷×§∆"),
                symbols("£¢€$^°={}\\"),
                listOf(Key(Key.SYMBOLS, "?123", 1.5f)) + symbols("%©®™✓[]") + delete,
                bottom(Key(Key.LETTERS, "ABC", 1.5f), globe, Key('<'.code, "<"), Key('>'.code, ">"))
            )
            Page.NUMBERS -> listOf(
                symbols("123") + Key('-'.code, "-"),
                symbols("456") + Key(Key.SPACE, " "),
                symbols("789") + Key(Key.DELETE, "Delete"),
                listOf(Key(','.code, ","), Key('0'.code, "0"), Key('.'.code, "."), Key(Key.ENTER, "Enter"))
            )
            Page.PHONE -> listOf(
                symbols("123") + Key('-'.code, "-"),
                symbols("456") + Key('+'.code, "+"),
                symbols("789") + Key(Key.DELETE, "Delete"),
                listOf(Key('*'.code, "*"), Key('0'.code, "0"), Key('#'.code, "#"), Key(Key.ENTER, "Enter"))
            )
        }
    }
}
