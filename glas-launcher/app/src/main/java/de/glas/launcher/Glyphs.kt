package de.glas.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Eigene Linien-Symbole (24×24-Raster), damit keine fremden Icon-Sets nötig sind. */
object Glyphs {
    fun draw(name: String, c: Canvas, size: Float, color: Int) {
        val s = size / 24f
        val st = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2f * s; strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND; this.color = color
        }
        val fi = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
        fun p(vararg xy: Float, close: Boolean = false) = Path().apply {
            moveTo(xy[0] * s, xy[1] * s)
            var i = 2
            while (i < xy.size) { lineTo(xy[i] * s, xy[i + 1] * s); i += 2 }
            if (close) close()
        }
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, paint: Paint = st) = c.drawLine(x1 * s, y1 * s, x2 * s, y2 * s, paint)
        fun circle(x: Float, y: Float, r: Float, paint: Paint = st) = c.drawCircle(x * s, y * s, r * s, paint)
        fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float, paint: Paint = st) =
            c.drawRoundRect(RectF(l * s, t * s, r * s, b * s), rad * s, rad * s, paint)
        fun arc(cx: Float, cy: Float, r: Float, start: Float, sweep: Float) =
            c.drawArc(RectF((cx - r) * s, (cy - r) * s, (cx + r) * s, (cy + r) * s), start, sweep, false, st)
        fun rays(cx: Float, cy: Float, r1: Float, r2: Float, n: Int, paint: Paint = st) {
            for (k in 0 until n) {
                val a = Math.PI * 2 * k / n
                line(cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(), cx + r2 * cos(a).toFloat(), cy + r2 * sin(a).toFloat(), paint)
            }
        }
        when (name) {
            "search" -> { circle(10.5f, 10.5f, 6.5f); line(15.5f, 15.5f, 20.5f, 20.5f) }
            "plane" -> {
                c.drawPath(p(12f, 8.5f, 21.5f, 14f, 21.5f, 15.8f, 12f, 13f, 2.5f, 15.8f, 2.5f, 14f, close = true), fi)
                st.strokeWidth = 3f * s; line(12f, 3.5f, 12f, 18.5f); st.strokeWidth = 2f * s
                c.drawPath(p(8.5f, 21f, 12f, 18.5f, 15.5f, 21f), st)
            }
            "antenna" -> { rr(3.5f, 16f, 6.5f, 20.5f, 1f, fi); rr(8.5f, 13f, 11.5f, 20.5f, 1f, fi); rr(13.5f, 9.5f, 16.5f, 20.5f, 1f, fi); rr(18.5f, 5.5f, 21.5f, 20.5f, 1f, fi) }
            "wifi" -> { arc(12f, 19f, 4.5f, -135f, 90f); arc(12f, 19f, 9f, -135f, 90f); arc(12f, 19f, 13.5f, -135f, 90f); circle(12f, 19f, 1.6f, fi) }
            "bluetooth" -> c.drawPath(p(6.5f, 7.5f, 17f, 16f, 12f, 20.5f, 12f, 3.5f, 17f, 8f, 6.5f, 16.5f), st)
            "rotate" -> {
                arc(12f, 12f, 8.5f, -50f, 290f)
                c.drawPath(p(17.3f, 2.8f, 17.6f, 6.6f, 13.8f, 6.9f), st)
                rr(9f, 11.5f, 15f, 16.5f, 1.2f, fi)
                arc(12f, 11.5f, 2f, 180f, 180f)
            }
            "moon" -> {
                val a = Path().apply { addCircle(12f * s, 12f * s, 8.5f * s, Path.Direction.CW) }
                val b = Path().apply { addCircle(16.5f * s, 8f * s, 7f * s, Path.Direction.CW) }
                a.op(b, Path.Op.DIFFERENCE); c.drawPath(a, fi)
            }
            "flashlight" -> {
                c.drawPath(p(7f, 3f, 17f, 3f, 17f, 6f, 14.5f, 10f, 9.5f, 10f, 7f, 6f, close = true), st)
                rr(9.5f, 10f, 14.5f, 21f, 1.5f); circle(12f, 14.5f, 1.3f, fi)
            }
            "timer" -> { circle(12f, 13.5f, 7.5f); line(12f, 13.5f, 12f, 9.5f); line(10f, 3.5f, 14f, 3.5f); line(18f, 7f, 19.5f, 5.5f) }
            "calc" -> {
                rr(5f, 3f, 19f, 21f, 3f); st.strokeWidth = 2.4f * s; line(8.5f, 7f, 15.5f, 7f)
                for (yy in floatArrayOf(11.5f, 14.7f, 17.9f)) for (xx in floatArrayOf(8.7f, 12f, 15.3f)) circle(xx, yy, 1.05f, fi)
            }
            "camera" -> { rr(3f, 7f, 21f, 19.5f, 3f); c.drawPath(p(8.5f, 7f, 10f, 4.5f, 14f, 4.5f, 15.5f, 7f), st); circle(12f, 13.2f, 3.6f) }
            "alarm" -> { circle(12f, 13f, 7.5f); line(12f, 13f, 12f, 9.5f); line(12f, 13f, 14.5f, 14.5f); line(4f, 6.5f, 7f, 3.8f); line(20f, 6.5f, 17f, 3.8f) }
            "gear" -> { circle(12f, 12f, 3f); circle(12f, 12f, 6.8f); st.strokeWidth = 2.6f * s; rays(12f, 12f, 7f, 9.6f, 8) }
            "sun" -> { circle(12f, 12f, 4f, fi); rays(12f, 12f, 7f, 9.5f, 8) }
            "speaker" -> {
                c.drawPath(p(3.5f, 9.5f, 7.5f, 9.5f, 12.5f, 5f, 12.5f, 19f, 7.5f, 14.5f, 3.5f, 14.5f, close = true), fi)
                arc(12.5f, 12f, 4.5f, -45f, 90f); arc(12.5f, 12f, 8.5f, -45f, 90f)
            }
            "play" -> c.drawPath(p(7.5f, 4.5f, 19.5f, 12f, 7.5f, 19.5f, close = true), fi)
            "pause" -> { rr(6.5f, 4.5f, 10.5f, 19.5f, 1.2f, fi); rr(13.5f, 4.5f, 17.5f, 19.5f, 1.2f, fi) }
            "next" -> { c.drawPath(p(4f, 6f, 12f, 12f, 4f, 18f, close = true), fi); c.drawPath(p(12f, 6f, 20f, 12f, 12f, 18f, close = true), fi) }
            "prev" -> { c.drawPath(p(20f, 6f, 12f, 12f, 20f, 18f, close = true), fi); c.drawPath(p(12f, 6f, 4f, 12f, 12f, 18f, close = true), fi) }
            "plus" -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            "minus" -> line(5f, 12f, 19f, 12f)
            "info" -> { circle(12f, 12f, 9f); line(12f, 11f, 12f, 16.5f); circle(12f, 7.8f, 1.2f, fi) }
            "grid" -> { rr(4.5f, 4.5f, 10.5f, 10.5f, 2f); rr(13.5f, 4.5f, 19.5f, 10.5f, 2f); rr(4.5f, 13.5f, 10.5f, 19.5f, 2f); rr(13.5f, 13.5f, 19.5f, 19.5f, 2f) }
            "remove" -> { circle(12f, 12f, 9f); line(8f, 12f, 16f, 12f) }
            "trash" -> { line(4.5f, 6.5f, 19.5f, 6.5f); c.drawPath(p(9.5f, 6.5f, 10f, 3.8f, 14f, 3.8f, 14.5f, 6.5f), st); c.drawPath(p(6.5f, 6.5f, 7.5f, 20.5f, 16.5f, 20.5f, 17.5f, 6.5f), st) }
            "add" -> { rr(4f, 4f, 20f, 20f, 4f); line(12f, 8.5f, 12f, 15.5f); line(8.5f, 12f, 15.5f, 12f) }
            "pencil" -> { c.drawPath(p(4f, 20f, 5f, 15.5f, 15.5f, 5f, 19f, 8.5f, 8.5f, 19f, close = true), st); line(13f, 7.5f, 16.5f, 11f) }
            "phone" -> c.drawPath(Path().apply {
                moveTo(6.5f * s, 3.5f * s); lineTo(9.5f * s, 3.5f * s); lineTo(11f * s, 8f * s); lineTo(8.8f * s, 9.8f * s)
                quadTo(10.5f * s, 13.5f * s, 14.2f * s, 15.2f * s); lineTo(16f * s, 13f * s); lineTo(20.5f * s, 14.5f * s); lineTo(20.5f * s, 17.5f * s)
                quadTo(20.5f * s, 20.5f * s, 17.5f * s, 20.5f * s); quadTo(4f * s, 19.5f * s, 3.5f * s, 6.5f * s); quadTo(3.5f * s, 3.5f * s, 6.5f * s, 3.5f * s); close()
            }, fi)
            "bolt" -> c.drawPath(p(13.5f, 2.5f, 5.5f, 13.5f, 11.5f, 13.5f, 10.5f, 21.5f, 18.5f, 10.5f, 12.5f, 10.5f).apply { close() }, fi)
            "buds" -> { circle(7.5f, 7f, 3.5f); rr(6.3f, 9f, 8.7f, 19f, 1.2f); circle(16.5f, 7f, 3.5f); rr(15.3f, 9f, 17.7f, 19f, 1.2f) }
            "battery" -> { rr(2.5f, 7f, 19f, 17f, 3f); rr(20.3f, 10f, 22f, 14f, 1f, fi); rr(5f, 9.5f, 12f, 14.5f, 1.2f, fi) }
            "bell" -> { c.drawPath(p(6f, 17f, 6f, 11f, 7f, 7.5f, 12f, 5f, 17f, 7.5f, 18f, 11f, 18f, 17f), st); line(4f, 17f, 20f, 17f); arc(12f, 18.5f, 2.2f, 0f, 180f) }
            "photo" -> { rr(3f, 5f, 21f, 19f, 3f); circle(8.5f, 9.5f, 1.6f, fi); c.drawPath(p(3.5f, 17f, 9f, 12f, 13f, 15.5f, 16f, 13f, 20.5f, 17f), st) }
            "web" -> { circle(12f, 12f, 9f); line(3f, 12f, 21f, 12f); c.drawOval(RectF(8f * s, 3f * s, 16f * s, 21f * s), st) }
            "person" -> { circle(12f, 8.5f, 3.8f); arc(12f, 21f, 7.5f, 200f, 140f) }
            "chev" -> c.drawPath(p(9f, 5f, 16f, 12f, 9f, 19f), st)
            "cloud", "rain", "snow", "storm", "partly" -> {
                if (name == "partly") { circle(7f, 7f, 3f, fi); rays(7f, 7f, 4.6f, 6.2f, 8) }
                val cl = Path().apply {
                    addCircle(9f * s, 13.5f * s, 4.5f * s, Path.Direction.CW)
                    op(Path().apply { addCircle(14.5f * s, 11.5f * s, 5.5f * s, Path.Direction.CW) }, Path.Op.UNION)
                    op(Path().apply { addRoundRect(RectF(4.5f * s, 13f * s, 20f * s, 18f * s), 2.5f * s, 2.5f * s, Path.Direction.CW) }, Path.Op.UNION)
                }
                c.drawPath(cl, fi)
                when (name) {
                    "rain" -> { line(8f, 20f, 7f, 22.5f); line(12f, 20f, 11f, 22.5f); line(16f, 20f, 15f, 22.5f) }
                    "snow" -> { circle(8f, 21f, 1f, fi); circle(12f, 22f, 1f, fi); circle(16f, 21f, 1f, fi) }
                    "storm" -> c.drawPath(p(12.5f, 18f, 10.5f, 21f, 13f, 21f, 11f, 23.5f), st)
                }
            }
            "fog" -> { line(4f, 9f, 20f, 9f); line(6f, 13f, 18f, 13f); line(4f, 17f, 20f, 17f) }
            "calendar" -> { rr(3.5f, 5f, 20.5f, 20.5f, 3f); line(3.5f, 10f, 20.5f, 10f); line(8f, 3f, 8f, 6.5f); line(16f, 3f, 16f, 6.5f) }
            "bellslash" -> { c.drawPath(p(6f, 17f, 6f, 11f, 7f, 7.5f, 12f, 5f, 17f, 7.5f, 18f, 11f, 18f, 17f), st); line(4f, 17f, 20f, 17f); line(4f, 4f, 20f, 20f) }
            "screenshot" -> { c.drawPath(p(4f, 9f, 4f, 4f, 9f, 4f), st); c.drawPath(p(15f, 4f, 20f, 4f, 20f, 9f), st); c.drawPath(p(20f, 15f, 20f, 20f, 15f, 20f), st); c.drawPath(p(9f, 20f, 4f, 20f, 4f, 15f), st); circle(12f, 12f, 2.5f, fi) }
            "lockclosed" -> { rr(5.5f, 10.5f, 18.5f, 20.5f, 2.5f, fi); arc(12f, 10.5f, 4f, 180f, 180f); line(8f, 10.5f, 8f, 11f); line(16f, 10.5f, 16f, 11f) }
            "contrast" -> { circle(12f, 12f, 8.5f); c.drawArc(RectF(3.5f * s, 3.5f * s, 20.5f * s, 20.5f * s), 90f, 180f, true, fi) }
            "location" -> c.drawPath(p(20f, 4f, 4f, 11f, 11f, 13f, 13f, 20f, close = true), fi)
            "nfc" -> { arc(8f, 12f, 3f, -60f, 120f); arc(8f, 12f, 7f, -55f, 110f); arc(8f, 12f, 11f, -50f, 100f) }
            "hotspot" -> { circle(12f, 12f, 2f, fi); arc(12f, 12f, 5.5f, -150f, 120f); arc(12f, 12f, 5.5f, 30f, 120f); arc(12f, 12f, 9.5f, -150f, 120f); arc(12f, 12f, 9.5f, 30f, 120f) }
            "mic" -> { rr(9f, 3f, 15f, 14f, 3f); arc(12f, 11f, 6.5f, 0f, 180f); line(12f, 17.5f, 12f, 21f) }
            "card" -> { rr(3f, 6f, 21f, 18f, 2.5f); line(3f, 10f, 21f, 10f); line(6.5f, 14.5f, 10f, 14.5f) }
            "qr" -> { rr(4f, 4f, 10f, 10f, 1.5f); rr(14f, 4f, 20f, 10f, 1.5f); rr(4f, 14f, 10f, 20f, 1.5f); rr(14f, 14f, 16f, 16f, 0.5f, fi); rr(18f, 18f, 20f, 20f, 0.5f, fi) }
            "lockopen" -> { rr(5.5f, 10.5f, 18.5f, 20.5f, 2.5f, fi); arc(16f, 7f, 4f, 180f, 180f); line(12f, 7f, 12f, 10.5f); line(20f, 7f, 20f, 8.5f) }
            "power" -> { arc(12f, 13f, 7.5f, -60f, 300f); line(12f, 3.5f, 12f, 11f) }
            "focus" -> { val a = Path().apply { addCircle(12f * s, 12f * s, 8.5f * s, Path.Direction.CW) }
                a.op(Path().apply { addCircle(16.5f * s, 8f * s, 7f * s, Path.Direction.CW) }, Path.Op.DIFFERENCE); c.drawPath(a, fi) }
            "chevdown" -> c.drawPath(p(5f, 9f, 12f, 16f, 19f, 9f), st)
            "reply" -> { c.drawPath(p(9f, 5f, 4f, 10f, 9f, 15f), st); c.drawPath(p(4f, 10f, 14f, 10f, 19f, 13f, 20f, 19f), st) }
            "send" -> c.drawPath(p(12f, 20f, 12f, 5f, 6f, 11f, 12f, 5f, 18f, 11f), st)
            "close" -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        }
    }

    fun drawable(ctx: Context, name: String, color: Int, sizeDp: Int = 22): Drawable {
        val px = sizeDp.dp
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        draw(name, Canvas(b), px.toFloat(), color)
        return BitmapDrawable(ctx.resources, b)
    }
}

class GlyphView(ctx: Context, var glyph: String, var color: Int) : View(ctx) {
    override fun onDraw(c: Canvas) {
        val sz = minOf(width, height).toFloat()
        c.save(); c.translate((width - sz) / 2, (height - sz) / 2)
        Glyphs.draw(glyph, c, sz, color)
        c.restore()
    }
    fun set(g: String, col: Int) { glyph = g; color = col; invalidate() }
}
