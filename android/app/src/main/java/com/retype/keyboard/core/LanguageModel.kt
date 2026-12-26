package com.retype.keyboard.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Read-only 4-gram language model, memory-mapped from assets/en.lm.
 *
 * Nothing here is a hand-written prediction: every probability was estimated from real text by
 * model/train (see model/README.md). Word ids are alphabetical, so all words that share a prefix
 * form one contiguous id range, which makes completion a pair of binary searches.
 */
class LanguageModel(source: ByteBuffer) {
    private val b: ByteBuffer = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)

    val size: Int
    private val triCount: Int
    private val quadCount: Int
    private val s = IntArray(19)

    init {
        require(b.getInt(0) == 0x4D4C5452) { "Not a Retype language model" }
        require(b.getInt(4) == 1) { "Unsupported model version" }
        size = b.getInt(8)
        triCount = b.getInt(12)
        quadCount = b.getInt(16)
        for (i in s.indices) s[i] = b.getInt(20 + 4 * i)
    }

    companion object {
        const val START = 0
        const val NUMBER = 1
        const val UNKNOWN = 2
        const val FIRST_WORD = 3
        private const val STR_OFF = 0
        private const val STR = 1
        private const val FLAGS = 2
        private const val UNI = 3
        private const val UNI_BO = 4
        private const val BI_IDX = 5
        private const val BI_ID = 6
        private const val BI_P = 7
        private const val TRI_KEY = 8
        private const val TRI_BO = 9
        private const val TRI_IDX = 10
        private const val TRI_ID = 11
        private const val TRI_P = 12
        private const val QUAD_KEY = 13
        private const val QUAD_KEY2 = 14
        private const val QUAD_BO = 15
        private const val QUAD_IDX = 16
        private const val QUAD_ID = 17
        private const val QUAD_P = 18
    }

    private fun u8(section: Int, i: Int) = b.get(s[section] + i).toInt() and 0xFF
    private fun u16(section: Int, i: Int) = b.getShort(s[section] + 2 * i).toInt() and 0xFFFF
    private fun i32(section: Int, i: Int) = b.getInt(s[section] + 4 * i)

    private fun prob(section: Int, i: Int) = -u8(section, i) / 28f
    private fun backoff(section: Int, i: Int) = u8(section, i) / 64f - 3.2f

    fun length(id: Int) = i32(STR_OFF, id + 1) - i32(STR_OFF, id)

    /** Lower-cased character [i] of word [id]. */
    fun charAt(id: Int, i: Int): Char {
        val c = b.get(s[STR] + i32(STR_OFF, id) + i).toInt()
        return (if (c in 65..90) c + 32 else c).toChar()
    }

    /** The word as it should be displayed, e.g. "India", "I'm", "hello". */
    fun word(id: Int): String {
        val o = s[STR] + i32(STR_OFF, id)
        val n = length(id)
        val sb = StringBuilder(n)
        for (i in 0 until n) sb.append(b.get(o + i).toInt().toChar())
        return sb.toString()
    }

    fun isBlocked(id: Int) = u8(FLAGS, id) and 2 != 0

    /** log10 unigram probability */
    fun unigram(id: Int) = prob(UNI, id)

    private fun compare(id: Int, key: String): Int {
        val n = length(id)
        val m = minOf(n, key.length)
        for (i in 0 until m) {
            val d = charAt(id, i) - key[i]
            if (d != 0) return d
        }
        return n - key.length
    }

    fun idOf(lower: String): Int {
        val i = lowerBound(lower)
        return if (i < size && compare(i, lower) == 0) i else -1
    }

    /** First id whose word is >= [key]. */
    fun lowerBound(key: String): Int {
        var lo = FIRST_WORD
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compare(mid, key) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** First id after every word starting with the first [n] characters of word [id]. */
    fun endOfPrefix(id: Int, n: Int): Int {
        var step = 1
        var lo = id
        while (lo + step < size && sharesPrefix(id, lo + step, n)) {
            lo += step
            step *= 2
        }
        var hi = minOf(size, lo + step)
        lo += 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sharesPrefix(id, mid, n)) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun sharesPrefix(a: Int, c: Int, n: Int): Boolean {
        if (length(c) < n) return false
        for (i in 0 until n) if (charAt(a, i) != charAt(c, i)) return false
        return true
    }

    private fun findTri(w2: Int, w1: Int): Int {
        val key = (w2.toLong() shl 16) or w1.toLong()
        var lo = 0
        var hi = triCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val k = i32(TRI_KEY, mid).toLong() and 0xFFFFFFFFL
            if (k == key) return mid
            if (k < key) lo = mid + 1 else hi = mid - 1
        }
        return -1
    }

    private fun findQuad(w3: Int, w2: Int, w1: Int): Int {
        val key = (w3.toLong() shl 32) or (w2.toLong() shl 16) or w1.toLong()
        var lo = 0
        var hi = quadCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val k = ((i32(QUAD_KEY, mid).toLong() and 0xFFFFFFFFL) shl 16) or u16(QUAD_KEY2, mid).toLong()
            if (k == key) return mid
            if (k < key) lo = mid + 1 else hi = mid - 1
        }
        return -1
    }

    /** One n-gram order's followers for a fixed context. */
    private inner class Followers(val ids: Int, val probs: Int, val from: Int, val to: Int) {
        fun lower(id: Int): Int {
            var lo = from
            var hi = to
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (u16(ids, mid) < id) lo = mid + 1 else hi = mid
            }
            return lo
        }

        fun find(id: Int): Int {
            val i = lower(id)
            return if (i < to && u16(ids, i) == id) i else -1
        }
    }

    /**
     * The language model conditioned on up to three previous words ([w3] [w2] [w1] _).
     * Pass -1 for words that are not available.
     */
    inner class Context(w3: Int, w2: Int, w1: Int) {
        private val orders = ArrayList<Followers>(3)
        private val penalties = FloatArray(4)

        init {
            var penalty = 0f
            if (w1 >= 0 && w2 >= 0 && w3 >= 0) {
                val q = findQuad(w3, w2, w1)
                if (q >= 0) {
                    penalties[orders.size] = penalty
                    orders.add(Followers(QUAD_ID, QUAD_P, i32(QUAD_IDX, q), i32(QUAD_IDX, q + 1)))
                    penalty += backoff(QUAD_BO, q)
                }
            }
            if (w1 >= 0 && w2 >= 0) {
                val t = findTri(w2, w1)
                if (t >= 0) {
                    penalties[orders.size] = penalty
                    orders.add(Followers(TRI_ID, TRI_P, i32(TRI_IDX, t), i32(TRI_IDX, t + 1)))
                    penalty += backoff(TRI_BO, t)
                }
            }
            if (w1 >= 0) {
                penalties[orders.size] = penalty
                orders.add(Followers(BI_ID, BI_P, i32(BI_IDX, w1), i32(BI_IDX, w1 + 1)))
                penalty += backoff(UNI_BO, w1)
            }
            penalties[orders.size] = penalty
        }

        /** log10 P(id | context) */
        fun score(id: Int): Float {
            for (k in orders.indices) {
                val i = orders[k].find(id)
                if (i >= 0) return penalties[k] + prob(orders[k].probs, i)
            }
            return penalties[orders.size] + unigram(id)
        }

        /** Best [n] words with ids in [lo, hi), i.e. sharing a prefix, or any word at all. */
        fun top(n: Int, lo: Int = FIRST_WORD, hi: Int = size): List<Scored> {
            val best = TopN(n)
            for (k in orders.indices) {
                val f = orders[k]
                var i = f.lower(lo)
                while (i < f.to) {
                    val id = u16(f.ids, i)
                    if (id >= hi) break
                    val p = penalties[k] + prob(f.probs, i)
                    if (best.accepts(p) && !isBlocked(id) && !seenAbove(id, k)) best.add(id, p)
                    i++
                }
            }
            val pen = penalties[orders.size]
            for (id in lo until hi) {
                val p = pen + unigram(id)
                if (best.accepts(p) && !isBlocked(id) && !seenAbove(id, orders.size)) best.add(id, p)
            }
            return best.sorted()
        }

        private fun seenAbove(id: Int, order: Int): Boolean {
            for (k in 0 until order) if (orders[k].find(id) >= 0) return true
            return false
        }
    }

    class Scored(val id: Int, val score: Float)

    class TopN(private val n: Int) {
        private val ids = IntArray(n)
        private val scores = FloatArray(n)
        private var count = 0

        fun accepts(p: Float) = count < n || p > scores[count - 1]

        fun add(id: Int, p: Float) {
            var i = if (count < n) count++ else n - 1
            while (i > 0 && scores[i - 1] < p) {
                scores[i] = scores[i - 1]
                ids[i] = ids[i - 1]
                i--
            }
            scores[i] = p
            ids[i] = id
        }

        fun sorted() = List(count) { Scored(ids[it], scores[it]) }
    }
}
