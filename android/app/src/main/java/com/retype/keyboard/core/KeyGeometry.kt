package com.retype.keyboard.core

import kotlin.math.hypot

/** Where each letter sits, in key-widths. Used to judge which typos are likely and to read swipes. */
object KeyGeometry {
    private const val ROW_HEIGHT = 1.35f
    private val rows = arrayOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val indent = floatArrayOf(0f, 0.5f, 1.5f)
    val x = FloatArray(26)
    val y = FloatArray(26)
    private val cost = FloatArray(26 * 26)

    init {
        for (r in rows.indices) for (c in rows[r].indices) {
            val i = rows[r][c] - 'a'
            x[i] = c + indent[r] + 0.5f
            y[i] = (r + 0.5f) * ROW_HEIGHT
        }
        for (a in 0 until 26) for (b in 0 until 26) {
            val d = hypot(x[a] - x[b], y[a] - y[b])
            cost[a * 26 + b] = when {
                a == b -> 0f
                d <= 1.1f -> 0.85f
                d <= 1.7f -> 1.05f
                isVowel(a) && isVowel(b) -> 0.9f
                else -> 2f
            }
        }
    }

    /** Converts a row index (0 = QWERTY row) and fraction to the same vertical unit as [y]. */
    fun rowToY(row: Float) = row * ROW_HEIGHT

    private fun isVowel(i: Int) = "aeiouy".indexOf('a' + i) >= 0

    fun substitution(a: Char, b: Char): Float {
        if (a == b) return 0f
        val i = a - 'a'
        val j = b - 'a'
        return if (i in 0..25 && j in 0..25) cost[i * 26 + j] else 2f
    }

    fun adjacent(a: Char, b: Char) = substitution(a, b) in 0.01f..1.06f
}
