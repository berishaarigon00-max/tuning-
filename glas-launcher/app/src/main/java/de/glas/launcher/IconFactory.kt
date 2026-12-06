package de.glas.launcher

import android.graphics.Bitmap
import android.graphics.Shader
import android.graphics.LinearGradient
import android.graphics.ColorMatrixColorFilter
import android.graphics.ColorMatrix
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

    fun render(d: Drawable, size: Int, look: String = Look.STYLE_DEFAULT, tint: Int = Look.tint): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sz = size.toFloat()
        val adaptive = d as? AdaptiveIconDrawable
        val e = size / 4  // Android-Ebenen sind größer als der sichtbare Bereich
        val m = (size * 0.13f).toInt()

        // 1) Hintergrund
        when (look) {
            Look.STYLE_DEFAULT -> if (adaptive?.background != null) {
                adaptive.background.setBounds(-e, -e, size + e, size + e); adaptive.background.draw(c)
            } else c.drawColor(Color.WHITE)
            Look.STYLE_DARK -> c.drawRect(0f, 0f, sz, sz, Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, sz, 0xFF3A3A3C.toInt(), 0xFF141416.toInt(), Shader.TileMode.CLAMP) })
            Look.STYLE_TINTED -> c.drawRect(0f, 0f, sz, sz, Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, sz, 0xFF2C2C2E.toInt(), 0xFF0E0E10.toInt(), Shader.TileMode.CLAMP) })
            Look.STYLE_CLEAR -> c.drawRect(0f, 0f, sz, sz, Paint().apply {
                shader = LinearGradient(0f, 0f, sz, sz, 0x66FFFFFF, 0x22FFFFFF, Shader.TileMode.CLAMP) })
        }

        // 2) Vordergrund (das eigentliche Motiv)
        val fg: Drawable? = adaptive?.foreground ?: d
        val fgPaint = when (look) {
            Look.STYLE_CLEAR -> Paint().apply { colorFilter = ColorMatrixColorFilter(monoMatrix(0xFFFFFFFF.toInt(), 1.25f)); alpha = 235 }
            Look.STYLE_TINTED -> Paint().apply { colorFilter = ColorMatrixColorFilter(monoMatrix(tint, 1.35f)) }
            Look.STYLE_DARK -> if (adaptive == null) null else Paint().apply { colorFilter = ColorMatrixColorFilter(brighten(1.1f)) }
            else -> null
        }
        if (fg != null) {
            val layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val lc = Canvas(layer)
            if (adaptive != null) fg.setBounds(-e, -e, size + e, size + e) else fg.setBounds(m, m, size - m, size - m)
            fg.draw(lc)
            c.drawBitmap(layer, 0f, 0f, fgPaint)
        }

        // 3) alles außerhalb der Form weich ausschneiden
        val clip = squircle(sz).apply { fillType = Path.FillType.INVERSE_WINDING }
        c.drawPath(clip, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        // 4) Lichtkante (bei Klar kräftiger, wie geschliffenes Glas)
        c.drawPath(squircle(sz, 0.6f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = size / (if (look == Look.STYLE_CLEAR) 55f else 90f)
            shader = LinearGradient(0f, 0f, sz, sz, intArrayOf(if (look == Look.STYLE_CLEAR) 0xB0FFFFFF.toInt() else 0x50FFFFFF, 0x10FFFFFF, 0x40FFFFFF),
                null, Shader.TileMode.CLAMP)
        })
        return bmp
    }

    /** Graustufen nach Helligkeit, eingefärbt mit [color]; Transparenz bleibt. */
    private fun monoMatrix(color: Int, gain: Float): ColorMatrix {
        val r = Color.red(color) / 255f * gain; val g = Color.green(color) / 255f * gain; val b = Color.blue(color) / 255f * gain
        val lr = 0.299f; val lg = 0.587f; val lb = 0.114f
        return ColorMatrix(floatArrayOf(
            lr * r, lg * r, lb * r, 0f, 0f,
            lr * g, lg * g, lb * g, 0f, 0f,
            lr * b, lg * b, lb * b, 0f, 0f,
            0f, 0f, 0f, 1f, 0f))
    }

    private fun brighten(f: Float) = ColorMatrix().apply { setScale(f, f, f, 1f) }
}
