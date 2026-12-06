package de.glas.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** Bringt jedes App-Symbol in dieselbe abgerundete Quadrat-Form („Squircle“) mit Glaskante. */
object IconFactory {

    fun squircle(size: Float, inset: Float = 0f): Path {
        val p = Path()
        val r = size / 2 - inset
        val n = 5.0
        val steps = 160
        for (i in 0..steps) {
            val t = 2 * Math.PI * i / steps
            val c = cos(t); val s = sin(t)
            val x = size / 2 + r * (sign(c) * abs(c).pow(2 / n)).toFloat()
            val y = size / 2 + r * (sign(s) * abs(s).pow(2 / n)).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        return p
    }

    fun render(d: Drawable, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (d is AdaptiveIconDrawable) {
            val e = size / 4  // Android-Ebenen sind größer als der sichtbare Bereich
            d.background?.let { it.setBounds(-e, -e, size + e, size + e); it.draw(c) }
            d.foreground?.let { it.setBounds(-e, -e, size + e, size + e); it.draw(c) }
        } else {
            c.drawColor(Color.WHITE)
            val m = (size * 0.13f).toInt()
            d.setBounds(m, m, size - m, size - m)
            d.draw(c)
        }
        // alles außerhalb der Form weich ausschneiden
        val clip = squircle(size.toFloat()).apply { fillType = Path.FillType.INVERSE_WINDING }
        c.drawPath(clip, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        // feine helle Glaskante
        c.drawPath(squircle(size.toFloat(), 0.6f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = size / 90f; color = 0x40FFFFFF
        })
        return bmp
    }
}
