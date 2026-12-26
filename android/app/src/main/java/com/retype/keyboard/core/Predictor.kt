package com.retype.keyboard.core

import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

/** What the suggestion strip should show, and what the space bar would do. */
class Suggestions(
    /** The word being typed, exactly as typed. Empty when predicting the next word. */
    val typed: String,
    /** Best first. Never contains [typed]. */
    val words: List<String>,
    /** Replacement that space or punctuation should apply, or null to keep [typed]. */
    val autocorrect: String?,
    /** False when [typed] looks like a typo or a new word. */
    val typedIsKnown: Boolean
) {
    companion object {
        val NONE = Suggestions("", emptyList(), null, true)
    }
}

/** The word under the cursor and the words before it, read from the text field itself. */
class TypingContext(textBeforeCursor: CharSequence) {
    val current: String
    /** Up to three lower-cased previous words in this sentence, nearest first; "<s>" marks its start. */
    val previous: List<String>

    init {
        val t = textBeforeCursor
        var i = t.length
        while (i > 0 && isWordChar(t[i - 1])) i--
        // A quote that opens a word is not part of it.
        while (i < t.length && (t[i] == '\'' || t[i] == '’')) i++
        current = t.substring(i).replace('’', '\'')
        val out = ArrayList<String>(3)
        while (out.size < 3) {
            while (i > 0 && !isWordChar(t[i - 1]) && !endsSentence(t[i - 1])) i--
            if (i == 0 || endsSentence(t[i - 1])) {
                out.add(START)
                break
            }
            val end = i
            while (i > 0 && isWordChar(t[i - 1])) i--
            val w = t.substring(i, end).replace('’', '\'').trim('\'').lowercase(Locale.ROOT)
            out.add(if (w.isNotEmpty() && w[0].isDigit()) NUMBER else w)
        }
        previous = out
    }

    val prev1: String? get() = previous.getOrNull(0)
    val prev2: String? get() = previous.getOrNull(1)

    companion object {
        const val START = "<s>"
        const val NUMBER = "<num>"
        fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’' ||
            Character.getType(c) == Character.NON_SPACING_MARK.toInt() ||
            Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt()
        fun endsSentence(c: Char) = c == '.' || c == '!' || c == '?' || c == '\n' || c == '।'
    }
}

class Predictor(private val lm: LanguageModel, val history: UserHistory) {
    private class Candidate(val word: String, val lower: String, val score: Float, val cost: Float, val complete: Boolean)

    private inner class Scorer(val c: TypingContext) {
        private val ids = c.previous.map { id(it) }
        private val ctx = lm.Context(ids.getOrElse(2) { -1 }, ids.getOrElse(1) { -1 }, ids.getOrElse(0) { -1 })
        private val lambda = history.weight(c.prev2, c.prev1)

        private fun id(w: String) = when (w) {
            TypingContext.START -> LanguageModel.START
            TypingContext.NUMBER -> LanguageModel.NUMBER
            else -> lm.idOf(w).let { if (it < 0) LanguageModel.UNKNOWN else it }
        }

        fun blend(lower: String, base: Float): Float {
            val p = (1 - lambda) * 10f.pow(base) + lambda * history.probability(c.prev2, c.prev1, lower)
            return if (p > 0f) log10(p) else -10f
        }

        fun score(lower: String, id: Int = lm.idOf(lower)): Float =
            blend(lower, if (id >= 0) ctx.score(id) else -10f)

        fun top(n: Int, lo: Int, hi: Int) = ctx.top(n, lo, hi)
    }

    fun isKnown(lower: String) = lm.idOf(lower) >= 0 || history.knows(lower)

    private fun display(lower: String, id: Int): String =
        history.display(lower)?.takeIf { history.knows(lower) && (id < 0 || it == lm.word(id)) }
            ?: if (id >= 0) lm.word(id) else lower

    /** Main entry point: reads the text before the cursor and returns what to offer. */
    fun suggest(before: CharSequence, capitalizeNext: Boolean = false, limit: Int = 8): Suggestions {
        val c = TypingContext(before)
        return if (c.current.isEmpty()) nextWords(c, capitalizeNext, limit) else completeWord(c, limit)
    }

    private fun nextWords(c: TypingContext, capitalize: Boolean, limit: Int): Suggestions {
        val scorer = Scorer(c)
        val seen = HashSet<String>()
        val out = ArrayList<Candidate>()
        fun add(lower: String, id: Int, score: Float) {
            if (seen.add(lower) && !history.isBlocked(lower)) out.add(Candidate(display(lower, id), lower, score, 0f, true))
        }
        for (s in scorer.top(limit + 8, LanguageModel.FIRST_WORD, lm.size)) {
            val w = lm.word(s.id).lowercase(Locale.ROOT)
            add(w, s.id, scorer.blend(w, s.score))
        }
        for (w in history.candidates(c.prev2, c.prev1, "", 8)) add(w, lm.idOf(w), scorer.score(w))
        val words = out.sortedByDescending { it.score }.take(limit)
            .map { if (capitalize) capitalized(it.word) else it.word }
        return Suggestions("", words, null, true)
    }

    private fun completeWord(c: TypingContext, limit: Int): Suggestions {
        val typed = c.current
        val lower = typed.lowercase(Locale.ROOT)
        val known = isKnown(lower)
        if (typed.any { it.isDigit() }) return Suggestions(typed, emptyList(), null, true)
        val scorer = Scorer(c)
        val pool = HashMap<String, Candidate>()
        fun offer(w: String, id: Int, lmScore: Float, cost: Float, complete: Boolean) {
            if (w == lower || history.isBlocked(w)) return
            val s = lmScore - EDIT_WEIGHT * cost - (if (complete) 0f else COMPLETION_PENALTY)
            val old = pool[w]
            if (old == null || old.score < s) pool[w] = Candidate(display(w, id), w, s, cost, complete)
        }

        // 1. Words that start with what was typed.
        val lo = lm.lowerBound(lower)
        val first = if (lo < lm.size && startsWith(lo, lower)) lo else -1
        if (first >= 0) {
            for (s in scorer.top(limit + 6, first, lm.endOfPrefix(first, lower.length))) {
                val w = lm.word(s.id).lowercase(Locale.ROOT)
                offer(w, s.id, scorer.blend(w, s.score), 0f, false)
            }
        }
        for (w in history.candidates(c.prev2, c.prev1, lower, 6)) offer(w, lm.idOf(w), scorer.score(w), 0f, false)

        // 2. Words that are a likely typo away.
        if (lower.length >= 2) {
            spellingCandidates(lower) { id, cost, complete ->
                if (complete || lower.length >= 4) {
                    val w = lm.word(id).lowercase(Locale.ROOT)
                    offer(w, id, scorer.score(w, id), cost, complete)
                }
            }
            for (w in history.knownWords(lower.length)) {
                val cost = distance(lower, w)
                if (cost <= limitFor(lower.length)) offer(w, lm.idOf(w), scorer.score(w), cost, true)
            }
            if (!known && lower.length >= 4) splitWords(lower, scorer)?.let { pool[it.lower] = it }
        }

        val ranked = pool.values.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.lower })
        val literal = if (known) scorer.score(lower) else unknownScore(typed, c)
        val fix = ranked.firstOrNull { it.complete }
        val correct = when {
            typed == "i" -> "I"
            fix == null || !correctable(typed) -> null
            !known && fix.score > literal + MARGIN && (ranked[0] === fix || ranked[0].score - fix.score < 1.2f) -> fix.word
            // "ill be there" -> "I'll": a known word is only replaced by adding an apostrophe.
            known && fix.cost <= APOSTROPHE + 0.01f && fix.lower.contains('\'') && !lower.contains('\'') &&
                !history.knows(lower) && fix.score > literal + APOSTROPHE_MARGIN -> fix.word
            known && !history.knows(lower) && lm.unigram(lm.idOf(lower)) < RARE && fix.score > literal + 2.2f -> fix.word
            else -> null
        }
        val words = ArrayList<String>()
        if (correct != null) words.add(matchCase(typed, correct))
        for (r in ranked) {
            if (words.size >= limit) break
            val w = matchCase(typed, r.word)
            if (w != typed && w !in words) words.add(w)
        }
        // Typing "india" should still offer "India".
        if (known && correct == null) {
            val d = matchCase(typed, display(lower, lm.idOf(lower)))
            if (d != typed && d !in words) words.add(0, d)
            else if (d != typed) { words.remove(d); words.add(0, d) }
        }
        val properNoun = if (correct == null && known && typed == lower) {
            val d = display(lower, lm.idOf(lower))
            if (d != lower && !history.knows(lower) && lm.unigram(lm.idOf(lower)) > COMMON_NAME) d else null
        } else null
        return Suggestions(typed, words.take(limit), (correct?.let { matchCase(typed, it) } ?: properNoun)?.takeIf { it != typed }, known)
    }

    /** Ranks a list of exact words (from the swipe decoder) by context. */
    fun rankSwipe(before: CharSequence, decoded: List<SwipeDecoder.Match>, capitalize: Boolean): List<String> {
        val scorer = Scorer(TypingContext(before))
        return decoded.map { m ->
            val w = m.word.lowercase(Locale.ROOT)
            Candidate(m.word, w, SWIPE_LM * scorer.score(w) - m.cost, 0f, true)
        }.sortedByDescending { it.score }.map { if (capitalize) capitalized(it.word) else it.word }.distinct()
    }

    /** How plausible it is that an unknown word was typed on purpose. */
    private fun unknownScore(typed: String, c: TypingContext): Float {
        val longer = 0.45f * maxOf(0, typed.length - 5)
        // A capital in mid-sentence usually means a name.
        val name = if (typed[0].isUpperCase() && c.prev1 != TypingContext.START) 1.8f else 0f
        return UNKNOWN_WORD - longer + name
    }

    private fun startsWith(id: Int, prefix: String): Boolean {
        if (lm.length(id) < prefix.length) return false
        for (i in prefix.indices) if (lm.charAt(id, i) != prefix[i]) return false
        return true
    }

    private fun correctable(typed: String): Boolean {
        if (typed.length < 2) return false
        // Leave acronyms, usernames and camelCase alone.
        for (i in 1 until typed.length) if (typed[i].isUpperCase()) return false
        return typed.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }
    }

    private fun splitWords(t: String, scorer: Scorer): Candidate? {
        var best: Candidate? = null
        for (i in 1 until t.length) {
            val a = lm.idOf(t.substring(0, i))
            val b = lm.idOf(t.substring(i))
            if (a < 0 || b < 0) continue
            if ((i == 1 && t[0] != 'a' && t[0] != 'i') || (t.length - i == 1 && t[i] != 'i' && t[i] != 'a')) continue
            if (lm.unigram(a) < -4.6f || lm.unigram(b) < -4.6f) continue
            val s = scorer.score(t.substring(0, i), a) + lm.Context(-1, -1, a).score(b) - 2.2f
            if (best == null || s > best.score) {
                val text = lm.word(a) + " " + lm.word(b)
                best = Candidate(text, text.lowercase(Locale.ROOT), s, 1f, true)
            }
        }
        return best
    }

    private fun limitFor(n: Int) = when {
        n <= 2 -> 1.06f
        n == 3 -> 1.3f
        n <= 5 -> 2.0f
        n <= 8 -> 2.6f
        else -> 3.4f
    }

    // Reused between key presses; the predictor is only ever used from one thread.
    private val rows = Array(27) { FloatArray(27) }
    private val prefixCost = FloatArray(27)
    private val path = CharArray(27)

    private fun missing(prev: Char, c: Char) = when (c) {
        '\'' -> APOSTROPHE
        prev -> 0.6f
        'a', 'e', 'i', 'o', 'u' -> 1.0f
        else -> 1.3f
    }

    private fun extra(t: String, j: Int, near: Char) = when {
        j > 0 && t[j] == t[j - 1] -> 0.6f
        t[j] == '\'' -> 0.5f
        (j > 0 && KeyGeometry.adjacent(t[j], t[j - 1])) || KeyGeometry.adjacent(t[j], near) -> 0.95f
        else -> 1.5f
    }

    /** Fills edit-distance row [d] (1-based) for word character [c]; returns the smallest value in it. */
    private fun fillRow(t: String, d: Int, c: Char, prev: Char): Float {
        val up = rows[d - 1]
        val row = rows[d]
        row[0] = up[0] + missing(prev, c) + if (d == 1) FIRST_LETTER else 0f
        var min = row[0]
        for (j in 1..t.length) {
            val tc = t[j - 1]
            val wrongStart = if (d == 1 && j == 1 && tc != c) FIRST_LETTER else 0f
            var v = up[j - 1] + KeyGeometry.substitution(tc, c) + wrongStart
            v = minOf(v, up[j] + missing(prev, c))
            v = minOf(v, row[j - 1] + extra(t, j - 1, c))
            if (d > 1 && j > 1 && tc == prev && t[j - 2] == c) v = minOf(v, rows[d - 2][j - 2] + 0.8f)
            row[j] = v
            if (v < min) min = v
        }
        return min
    }

    /**
     * Walks the alphabetical word list as if it were a trie, reusing rows for shared prefixes and
     * skipping whole subtrees once every alignment is too expensive.
     */
    private inline fun spellingCandidates(t: String, found: (id: Int, cost: Float, complete: Boolean) -> Unit) {
        val n = t.length
        if (n > 24) return
        val limit = limitFor(n)
        rows[0][0] = 0f
        for (j in 1..n) rows[0][j] = rows[0][j - 1] + extra(t, j - 1, t[minOf(j, n - 1)]) + if (j == 1) FIRST_LETTER else 0f
        prefixCost[0] = Float.MAX_VALUE
        var valid = 0
        var id = LanguageModel.FIRST_WORD
        outer@ while (id < lm.size) {
            val len = lm.length(id)
            var d = 0
            while (d < valid && d < len && lm.charAt(id, d) == path[d]) d++
            while (d < len) {
                val c = lm.charAt(id, d)
                path[d] = c
                d++
                val min = fillRow(t, d, c, if (d > 1) path[d - 2] else ' ')
                prefixCost[d] = minOf(prefixCost[d - 1], rows[d][n])
                if (min > limit && prefixCost[d] > limit) {
                    valid = d
                    id = lm.endOfPrefix(id, d)
                    continue@outer
                }
            }
            valid = len
            val cost = rows[len][n]
            if (!lm.isBlocked(id)) {
                if (cost <= limit) found(id, cost, true)
                else if (len > n && prefixCost[len] in 0.01f..(limit * 0.7f)) found(id, prefixCost[len], false)
            }
            id++
        }
    }

    private fun distance(t: String, w: String): Float {
        if (w.length > 25 || t.length > 25) return Float.MAX_VALUE
        rows[0][0] = 0f
        for (j in 1..t.length) rows[0][j] = rows[0][j - 1] + 1.5f
        for (d in 1..w.length) fillRow(t, d, w[d - 1], if (d > 1) w[d - 2] else ' ')
        return rows[w.length][t.length]
    }

    companion object {
        private const val APOSTROPHE = 0.15f
        private const val FIRST_LETTER = 0.5f
        const val EDIT_WEIGHT = 2.3f
        private const val COMPLETION_PENALTY = 0.35f
        private const val UNKNOWN_WORD = -7.6f
        private const val MARGIN = 0.4f
        private const val APOSTROPHE_MARGIN = 1.0f
        private const val RARE = -6.4f
        private const val COMMON_NAME = -5.9f
        private const val SWIPE_LM = 0.55f

        fun capitalized(w: String) = if (w.isEmpty()) w else w.substring(0, 1).uppercase(Locale.ROOT) + w.substring(1)

        /** Applies the capitalisation the person is using to a suggestion. */
        fun matchCase(typed: String, word: String): String = when {
            typed.length >= 2 && typed.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase(Locale.ROOT)
            typed.isNotEmpty() && typed[0].isUpperCase() -> capitalized(word)
            else -> word
        }
    }
}
