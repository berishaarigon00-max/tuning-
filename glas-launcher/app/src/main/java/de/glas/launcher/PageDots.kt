package de.glas.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Glas-Pille über dem Dock: Seitenpunkte bzw. „Suchen“. Antippen öffnet die Suche. */
class PageDots(ctx: Context) : View(ctx) {
    var count = 1; set(v) { field = v; requestLayout(); invalidate() }
    var position = 0f; set(v) { field = v; invalidate() }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 13f.dp; isFakeBoldText = true }

    override fun onMeasure(w: Int, h: Int) {
        val width = if (count > 1) (count * 15 + 22).dp else 104.dp
        setMeasuredDimension(width, 28.dp)
    }

    override fun onDraw(c: Canvas) {
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), height / 2f, height / 2f, bg)
        if (count <= 1) {
            c.save(); c.translate(14f.dp, 6f.dp); Glyphs.draw("search", c, 16f.dp, 0xFFFFFFFF.toInt()); c.restore()
            c.drawText("Suchen", 36f.dp, 19f.dp, txt)
            return
        }
        val start = (width - (count - 1) * 15f.dp) / 2
        for (i in 0 until count) {
            val near = (1f - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
            dot.color = android.graphics.Color.argb((90 + 165 * near).toInt(), 255, 255, 255)
            c.drawCircle(start + i * 15f.dp, height / 2f, 3.6f.dp, dot)
        }
    }
}
