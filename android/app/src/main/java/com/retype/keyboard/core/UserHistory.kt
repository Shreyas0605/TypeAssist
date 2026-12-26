package com.retype.keyboard.core

import java.io.File
import java.util.Locale

/**
 * What this person actually types: words, and which words follow which. It lives only on the phone,
 * and lets predictions adapt to names, slang and mixed-language words the base model never saw.
 */
class UserHistory(private val file: File?) {
    private class Entry(var display: String, var count: Float)

    private val words = HashMap<String, Entry>()
    private val followers = HashMap<String, HashMap<String, Float>>()
    private val blocked = HashSet<String>()
    private var total = 0f
    private var pairs = 0

    @Volatile
    var dirty = false
        private set

    init {
        load()
    }

    /** A word counts as "known" once it has been typed twice, so one-off typos are not learned. */
    fun knows(lower: String) = (words[lower]?.count ?: 0f) >= KNOWN

    fun isBlocked(lower: String) = blocked.contains(lower)

    fun display(lower: String): String? = words[lower]?.display

    @Synchronized
    fun learn(prev2: String?, prev1: String?, word: String, weight: Float = 1f) {
        val key = word.lowercase(Locale.ROOT)
        if (key.isEmpty() || key.length > 32) return
        blocked.remove(key)
        val e = words[key]
        if (e == null) words[key] = Entry(word, weight)
        else {
            e.count += weight
            // Sentence capitals must not turn "hello" into "Hello" for ever.
            if (word == key || e.display != key) e.display = if (word == key) key else word
        }
        total += weight
        if (prev1 != null) {
            follow(prev1, key, weight)
            if (prev2 != null) follow("$prev2 $prev1", key, weight)
        }
        dirty = true
        if (words.size > MAX_WORDS || pairs > MAX_PAIRS) prune()
    }

    private fun follow(context: String, word: String, weight: Float) {
        val m = followers.getOrPut(context) { HashMap(4) }
        if (!m.containsKey(word)) pairs++
        m[word] = (m[word] ?: 0f) + weight
    }

    /** Removes a word completely and stops suggesting it. */
    @Synchronized
    fun forget(word: String) {
        val key = word.lowercase(Locale.ROOT)
        words.remove(key)?.let { total -= it.count }
        for (m in followers.values) if (m.remove(key) != null) pairs--
        blocked.add(key)
        dirty = true
    }

    @Synchronized
    fun clear() {
        words.clear()
        followers.clear()
        blocked.clear()
        total = 0f
        pairs = 0
        dirty = false
        file?.delete()
    }

    val wordCount get() = words.size

    /** Confidence in the personal model for this context, 0..0.65. */
    fun weight(prev2: String?, prev1: String?): Float {
        var n = 0f
        if (prev1 != null) n += followers[prev1]?.values?.sum() ?: 0f
        if (prev1 != null && prev2 != null) n += 2 * (followers["$prev2 $prev1"]?.values?.sum() ?: 0f)
        val context = 0.65f * n / (n + 5f)
        return maxOf(context, 0.12f * minOf(1f, total / 400f))
    }

    /** P(word | context) under the personal model. */
    fun probability(prev2: String?, prev1: String?, lower: String): Float {
        val uni = (words[lower]?.count ?: 0f) / (total + 50f)
        if (prev1 == null) return uni
        val bi = share(prev1, lower)
        val tri = if (prev2 != null) share("$prev2 $prev1", lower) else -1f
        return when {
            tri >= 0 -> 0.6f * tri + 0.3f * maxOf(bi, 0f) + 0.1f * uni
            bi >= 0 -> 0.75f * bi + 0.25f * uni
            else -> uni
        }
    }

    private fun share(context: String, lower: String): Float {
        val m = followers[context] ?: return -1f
        return (m[lower] ?: 0f) / m.values.sum()
    }

    /** Words the personal model can offer here, optionally limited to a prefix. */
    fun candidates(prev2: String?, prev1: String?, prefix: String, limit: Int): List<String> {
        val out = LinkedHashSet<String>()
        fun take(m: Map<String, Float>?) {
            m ?: return
            m.entries.filter { it.key.startsWith(prefix) && it.key != prefix }
                .sortedByDescending { it.value }.take(limit).forEach { out.add(it.key) }
        }
        if (prev1 != null) {
            if (prev2 != null) take(followers["$prev2 $prev1"])
            take(followers[prev1])
        }
        if (prefix.isNotEmpty()) {
            words.entries.filter { it.value.count >= KNOWN && it.key.startsWith(prefix) && it.key != prefix }
                .sortedByDescending { it.value.count }.take(limit).forEach { out.add(it.key) }
        }
        return out.filter { it !in blocked && (knows(it)) }
    }

    /** Known personal words within one edit-length of [length]; used as correction targets. */
    fun knownWords(length: Int): List<String> =
        words.entries.filter { it.value.count >= KNOWN && kotlin.math.abs(it.key.length - length) <= 1 }.map { it.key }

    fun swipeWords(): List<String> = words.values.filter { it.count >= KNOWN }.map { it.display }

    private fun prune() {
        for (e in words.values) e.count *= 0.6f
        words.entries.removeAll { it.value.count < 0.9f }
        total = words.values.map { it.count }.sum()
        pairs = 0
        val contexts = followers.entries.iterator()
        while (contexts.hasNext()) {
            val m = contexts.next().value
            for (k in m.keys.toList()) {
                val v = m.getValue(k) * 0.6f
                if (v < 0.9f || k !in words) m.remove(k) else m[k] = v
            }
            if (m.isEmpty()) contexts.remove() else pairs += m.size
        }
    }

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        try {
            f.forEachLine { line ->
                val p = line.split('\t')
                when (p[0]) {
                    "w" -> {
                        val c = p[2].toFloat()
                        words[p[1].lowercase(Locale.ROOT)] = Entry(p[1], c)
                        total += c
                    }
                    "f" -> follow(p[1], p[2], p[3].toFloat())
                    "x" -> blocked.add(p[1])
                }
            }
        } catch (_: Exception) {
            words.clear()
            followers.clear()
            total = 0f
            pairs = 0
        }
    }

    /** Safe to call from a background thread. */
    fun save() {
        val f = file ?: return
        if (!dirty) return
        val text = synchronized(this) {
            dirty = false
            buildString {
                for (e in words.values) append("w\t").append(e.display).append('\t').append(e.count).append('\n')
                for ((c, m) in followers) for ((w, n) in m)
                    append("f\t").append(c).append('\t').append(w).append('\t').append(n).append('\n')
                for (w in blocked) append("x\t").append(w).append('\n')
            }
        }
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(f)
    }

    private companion object {
        const val KNOWN = 2f
        const val MAX_WORDS = 8000
        const val MAX_PAIRS = 40000
    }
}
