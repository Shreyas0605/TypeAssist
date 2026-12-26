package com.retype.keyboard.ime

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Line icons on a 24 x 24 grid, drawn in code so the keyboard needs no image files. */
enum class Icon(private val data: String, private val filled: Boolean = false) {
    SHIFT("M12 4.5 L20 12.5 H15.5 V19 H8.5 V12.5 H4 Z"),
    SHIFT_ON("M12 4.5 L20 12.5 H15.5 V19 H8.5 V12.5 H4 Z", true),
    SHIFT_LOCK("M12 2.5 L20 10.5 H15.5 V16 H8.5 V10.5 H4 Z M8.5 19 H15.5 V20.5 H8.5 Z", true),
    DELETE("M9 6 H20.5 V18 H9 L3 12 Z M12 9.5 L17 14.5 M17 9.5 L12 14.5"),
    ENTER("M19 6.5 V12.5 H5.5 M9.5 8.5 L5.5 12.5 L9.5 16.5"),
    SEARCH("M10.5 4.5 C13.8 4.5 16.5 7.2 16.5 10.5 C16.5 13.8 13.8 16.5 10.5 16.5 C7.2 16.5 4.5 13.8 4.5 10.5 C4.5 7.2 7.2 4.5 10.5 4.5 Z M15 15 L20 20"),
    SEND("M4.5 5 L20 12 L4.5 19 L6.5 12 Z M6.5 12 H13"),
    GO("M5 12 H19 M13 6 L19 12 L13 18"),
    DONE("M5 12.5 L10 17.5 L19.5 7"),
    GLOBE("M12 3.5 C16.7 3.5 20.5 7.3 20.5 12 C20.5 16.7 16.7 20.5 12 20.5 C7.3 20.5 3.5 16.7 3.5 12 C3.5 7.3 7.3 3.5 12 3.5 Z M12 3.5 C14.5 6 15.7 8.8 15.7 12 C15.7 15.2 14.5 18 12 20.5 C9.5 18 8.3 15.2 8.3 12 C8.3 8.8 9.5 6 12 3.5 Z M3.5 12 H20.5"),
    EMOJI("M12 3.5 C16.7 3.5 20.5 7.3 20.5 12 C20.5 16.7 16.7 20.5 12 20.5 C7.3 20.5 3.5 16.7 3.5 12 C3.5 7.3 7.3 3.5 12 3.5 Z M8.8 9.2 V10 M15.2 9.2 V10 M8 14 C9 15.6 10.4 16.4 12 16.4 C13.6 16.4 15 15.6 16 14"),
    AI("M10.5 5 C11.2 10.2 12.8 11.8 18 12.5 C12.8 13.2 11.2 14.8 10.5 20 C9.8 14.8 8.2 13.2 3 12.5 C8.2 11.8 9.8 10.2 10.5 5 Z M18 2.8 C18.4 5.4 19.1 6.1 21.7 6.5 C19.1 6.9 18.4 7.6 18 10.2 C17.6 7.6 16.9 6.9 14.3 6.5 C16.9 6.1 17.6 5.4 18 2.8 Z", true),
    MIC("M12 3.5 C13.7 3.5 15 4.8 15 6.5 V11.5 C15 13.2 13.7 14.5 12 14.5 C10.3 14.5 9 13.2 9 11.5 V6.5 C9 4.8 10.3 3.5 12 3.5 Z M5.8 11.5 C5.8 14.9 8.6 17.7 12 17.7 C15.4 17.7 18.2 14.9 18.2 11.5 M12 17.7 V20.8 M9 20.8 H15"),
    KEYBOARD("M4 6 H20 C20.6 6 21 6.4 21 7 V17 C21 17.6 20.6 18 20 18 H4 C3.4 18 3 17.6 3 17 V7 C3 6.4 3.4 6 4 6 Z M7 9.7 H7.1 M10.3 9.7 H10.4 M13.6 9.7 H13.7 M17 9.7 H17.1 M8.5 14.3 H15.5"),
    REFRESH("M19 12 C19 15.9 15.9 19 12 19 C8.1 19 5 15.9 5 12 C5 8.1 8.1 5 12 5 C14.6 5 16.8 6.3 18.1 8.4 M18.6 4.4 V8.6 H14.4"),
    UNDO("M8.5 5.5 L4.5 9.5 L8.5 13.5 M4.5 9.5 H14 C17.3 9.5 19.5 11.7 19.5 14.3 C19.5 16.9 17.3 19 14 19 H10"),
    CHECK("M5 12.5 L10 17.5 L19.5 7");

    private val path by lazy { parse(data) }

    fun draw(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int, paint: Paint) {
        val s = size / 24f
        canvas.save()
        canvas.translate(cx - size / 2, cy - size / 2)
        canvas.scale(s, s)
        paint.color = color
        paint.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        paint.strokeWidth = 1.7f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, paint)
        canvas.restore()
        paint.style = Paint.Style.FILL
    }

    private companion object {
        val token = Regex("[MLHVCZ]|-?[0-9.]+")

        fun parse(d: String): Path {
            val p = Path()
            val t = token.findAll(d).map { it.value }.toList()
            var i = 0
            var x = 0f
            var y = 0f
            fun n() = t[i++].toFloat()
            while (i < t.size) when (t[i++]) {
                "M" -> { x = n(); y = n(); p.moveTo(x, y) }
                "L" -> { x = n(); y = n(); p.lineTo(x, y) }
                "H" -> { x = n(); p.lineTo(x, y) }
                "V" -> { y = n(); p.lineTo(x, y) }
                "C" -> { val a = n(); val b = n(); val c = n(); val e = n(); x = n(); y = n(); p.cubicTo(a, b, c, e, x, y) }
                "Z" -> p.close()
            }
            return p
        }
    }
}
