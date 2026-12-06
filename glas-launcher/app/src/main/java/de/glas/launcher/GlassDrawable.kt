package de.glas.launcher

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * „Flüssigglas“: durchscheinende Fläche, heller Glanz oben und eine Lichtkante,
 * die oben links und unten rechts aufleuchtet. radius < 0 = Kreis/Kapsel.
 */
class GlassDrawable(private val radius: Float, private val tint: Int, private val edgeAlpha: Int = 0x80) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f.dp }
    private val r = RectF()
    private var sheenFor = -1f

    private fun rad() = if (radius < 0) minOf(bounds.width(), bounds.height()) / 2f else radius

    override fun onBoundsChange(b: android.graphics.Rect) {
        sheenFor = -1f
        val h = b.height().toFloat(); val w = b.width().toFloat()
        val a = edgeAlpha shl 24
        edge.shader = LinearGradient(b.left.toFloat(), b.top.toFloat(), b.left + w, b.top + h,
            intArrayOf(a or 0xFFFFFF, 0x10FFFFFF, 0x08FFFFFF, (edgeAlpha * 2 / 3 shl 24) or 0xFFFFFF),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val rr = rad()
        if (sheenFor != Look.glass) { sheenFor = Look.glass
            sheen.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.top + bounds.height() * 0.5f, (Look.sheenAlpha() shl 24) or 0xFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP) }
        r.set(bounds); fill.color = if (tint ushr 24 >= 0xE0) tint else Look.glassTint(tint)
        c.drawRoundRect(r, rr, rr, fill)
        c.drawRoundRect(r, rr, rr, sheen)
        r.inset(0.6f.dp, 0.6f.dp)
        c.drawRoundRect(r, rr, rr, edge)
    }

    override fun getOutline(o: Outline) { o.setRoundRect(bounds, rad()) }
    override fun setAlpha(alpha: Int) { fill.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { fill.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
