package com.retype.keyboard.ime

import android.content.Context
import android.content.res.Configuration

class Theme(
    val dark: Boolean,
    val background: Int,
    val key: Int,
    val keyPressed: Int,
    val special: Int,
    val text: Int,
    val dim: Int,
    val popup: Int,
    val accent: Int,
    val onAccent: Int,
    val line: Int,
    val bad: Int
) {
    companion object {
        val DARK = Theme(
            true, 0xFF15171A.toInt(), 0xFF2D3035.toInt(), 0xFF43474E.toInt(), 0xFF212428.toInt(),
            0xFFF1F2F4.toInt(), 0xFF9AA0A8.toInt(), 0xFF3A3E45.toInt(), 0xFF6FD3B5.toInt(), 0xFF06281F.toInt(),
            0xFF2A2D32.toInt(), 0xFFFF9B8F.toInt()
        )
        val LIGHT = Theme(
            false, 0xFFE4E7EB.toInt(), 0xFFFFFFFF.toInt(), 0xFFD3D8DE.toInt(), 0xFFCBD1D8.toInt(),
            0xFF16181B.toInt(), 0xFF5C636C.toInt(), 0xFFFFFFFF.toInt(), 0xFF0B7A5E.toInt(), 0xFFFFFFFF.toInt(),
            0xFFCDD3DA.toInt(), 0xFFB3261E.toInt()
        )

        fun of(context: Context, prefs: Prefs): Theme = when (prefs.theme) {
            Prefs.THEME_LIGHT -> LIGHT
            Prefs.THEME_DARK -> DARK
            else -> {
                val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                if (night == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
            }
        }
    }
}
