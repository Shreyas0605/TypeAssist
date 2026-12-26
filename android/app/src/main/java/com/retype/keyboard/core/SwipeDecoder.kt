package com.retype.keyboard.core

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Turns a finger path into words by comparing it with the ideal path through each word's letters.
 * Coordinates are in key-widths, matching [KeyGeometry].
 */
class SwipeDecoder(private val lm: LanguageModel) {
    class Match(val word: String, val cost: Float)

    private val a = FloatArray(POINTS * 2)
    private val b = FloatArray(POINTS * 2)
    private val raw = FloatArray(64)

    fun decode(path: FloatArray, extraWords: List<String> = emptyList()): List<Match> {
        val n = path.size / 2
        if (n < 2) return emptyList()
        val length = resample(path, n, a)
        val startKeys = near(path[0], path[1])
        val endKeys = near(path[2 * n - 2], path[2 * n - 1])
        val best = LanguageModel.TopN(24)
        for (s in startKeys) {
            var id = lm.lowerBound(s.toString())
            val end = if (s == 'z') lm.size else lm.lowerBound((s + 1).toString())
            while (id < end) {
                val len = lm.length(id)
                if (len > 1 && lm.charAt(id, len - 1) in endKeys && !lm.isBlocked(id)) {
                    val c = cost(len, length) { lm.charAt(id, it) }
                    // A light prior keeps rare words from crowding out the shortlist.
                    val score = -c + 0.45f * lm.unigram(id)
                    if (c < MAX_COST && best.accepts(score)) best.add(id, score)
                }
                id++
            }
        }
        val out = best.sorted().mapTo(ArrayList()) { Match(lm.word(it.id), -(it.score - 0.45f * lm.unigram(it.id))) }
        for (w in extraWords) {
            val l = w.lowercase()
            if (l.length > 1 && l.length < 25 && l[0] in startKeys && l.last() in endKeys && l.all { it in 'a'..'z' || it == '\'' }) {
                val c = cost(l.length, length) { l[it] }
                if (c < MAX_COST) out.add(Match(w, c))
            }
        }
        return out
    }

    private inline fun cost(len: Int, length: Float, charAt: (Int) -> Char): Float {
        var k = 0
        var prev = ' '
        for (i in 0 until minOf(len, 30)) {
            val c = charAt(i)
            if (c == '\'' || c == prev) continue
            val j = c - 'a'
            if (j !in 0..25) return Float.MAX_VALUE
            raw[2 * k] = KeyGeometry.x[j]
            raw[2 * k + 1] = KeyGeometry.y[j]
            k++
            prev = c
        }
        if (k < 2) return Float.MAX_VALUE
        var ideal = 0f
        for (i in 1 until k) ideal += hypot(raw[2 * i] - raw[2 * i - 2], raw[2 * i + 1] - raw[2 * i - 1])
        if (abs(ideal - length) > 1.2f + 0.45f * maxOf(ideal, length)) return Float.MAX_VALUE
        resample(raw, k, b)
        var sum = 0f
        for (i in 0 until POINTS) {
            val d = hypot(a[2 * i] - b[2 * i], a[2 * i + 1] - b[2 * i + 1])
            val w = if (i == 0 || i == POINTS - 1) 2f else 1f
            sum += w * d * d
        }
        return sum / (POINTS + 2) * SHARPNESS + 0.12f * abs(ideal - length)
    }

    private fun near(px: Float, py: Float): List<Char> {
        val order = (0 until 26).sortedBy { hypot(KeyGeometry.x[it] - px, KeyGeometry.y[it] - py) }
        val d0 = hypot(KeyGeometry.x[order[0]] - px, KeyGeometry.y[order[0]] - py)
        return order.filter { hypot(KeyGeometry.x[it] - px, KeyGeometry.y[it] - py) < maxOf(1.05f, d0 + 0.1f) }.map { 'a' + it }
    }

    /** Evenly spaces [n] points along the path; returns the path length. */
    private fun resample(p: FloatArray, n: Int, out: FloatArray): Float {
        var total = 0f
        for (i in 1 until n) total += hypot(p[2 * i] - p[2 * i - 2], p[2 * i + 1] - p[2 * i - 1])
        val step = total / (POINTS - 1)
        out[0] = p[0]
        out[1] = p[1]
        var k = 1
        var walked = 0f
        for (i in 1 until n) {
            val x0 = p[2 * i - 2]
            val y0 = p[2 * i - 1]
            val seg = hypot(p[2 * i] - x0, p[2 * i + 1] - y0)
            while (k < POINTS - 1 && seg > 0f && walked + seg >= k * step) {
                val f = (k * step - walked) / seg
                out[2 * k] = x0 + f * (p[2 * i] - x0)
                out[2 * k + 1] = y0 + f * (p[2 * i + 1] - y0)
                k++
            }
            walked += seg
        }
        while (k < POINTS) {
            out[2 * k] = p[2 * n - 2]
            out[2 * k + 1] = p[2 * n - 1]
            k++
        }
        return total
    }

    private companion object {
        const val POINTS = 40
        const val SHARPNESS = 5f
        const val MAX_COST = 8f
    }
}
