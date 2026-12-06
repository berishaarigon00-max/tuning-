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

    fun render(d: Drawable, size: Int, look: String = Look.STYLE_DEFAULT, tint: Int = Look.tint, withBg: Boolean = Look.iconBg): Bitmap {
        if (look == Look.STYLE_DEFAULT && !withBg) return bare(d, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sz = size.toFloat()
        val adaptive = d as? AdaptiveIconDrawable
        val e = size / 4  // Android-Ebenen sind größer als der sichtbare Bereich
        val m = (size * 0.13f).toInt()

        // Alte Symbole ohne Ebenen, die schon eine eigene Form (Kreis, Quadrat) mitbringen:
        // vollflächig einpassen statt klein auf Weiß – sonst sieht man einen weißen Rand um das Symbol
        if (adaptive == null && look == Look.STYLE_DEFAULT) shaped(d, size)?.let { (bg, src) ->
            c.drawColor(bg)
            c.drawBitmap(src, null, android.graphics.RectF(-sz * 0.02f, -sz * 0.02f, sz * 1.02f, sz * 1.02f), Paint(Paint.FILTER_BITMAP_FLAG))
            return finish(c, bmp, size, look)
        }

        // 1) Hintergrund
        when (look) {
            Look.STYLE_DEFAULT -> {
                c.drawColor(Color.WHITE) // falls die Hintergrund-Ebene (teilweise) durchsichtig ist
                adaptive?.background?.let { it.setBounds(-e, -e, size + e, size + e); it.draw(c) }
            }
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

        return finish(c, bmp, size, look)
    }

    private fun finish(c: Canvas, bmp: Bitmap, size: Int, look: String): Bitmap {
        val sz = size.toFloat()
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

    /**
     * Ohne Hintergrund: nur das eigentliche Motiv in seinen Farben, frei auf dem Hintergrundbild.
     * Ist das Motiv nur weiß (die Farbe steckte im Hintergrund), wird es in der Hintergrundfarbe eingefärbt.
     */
    private fun bare(d: Drawable, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val adaptive = d as? AdaptiveIconDrawable
        if (adaptive == null) {
            // altes Symbol: hat seine Form schon selbst
            d.setBounds(0, 0, size, size); d.draw(c); return clipShape(c, bmp, size)
        }
        val fg = adaptive.foreground ?: return bmp
        val e = (size * 0.36f).toInt()   // Motiv etwas größer, weil keine Fläche mehr drumherum ist
        fg.setBounds(-e, -e, size + e, size + e)
        val layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        fg.draw(Canvas(layer))
        val bgColor = adaptive.background?.let { avgColor(it) }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (bgColor != null && isWhitish(layer) && saturation(bgColor) > 0.2f) {
            paint.colorFilter = android.graphics.PorterDuffColorFilter(bgColor, PorterDuff.Mode.SRC_IN)
        }
        c.drawBitmap(layer, 0f, 0f, paint)
        return clipShape(c, bmp, size)
    }

    /** Motive, die bis an den Rand reichen, sauber in die Symbolform schneiden. */
    private fun clipShape(c: Canvas, bmp: Bitmap, size: Int): Bitmap {
        val clip = squircle(size.toFloat()).apply { fillType = Path.FillType.INVERSE_WINDING }
        c.drawPath(clip, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        return bmp
    }

    private fun avgColor(d: Drawable): Int? {
        val n = 24
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, n, n); d.draw(Canvas(b))
        var r = 0L; var g = 0L; var bl = 0L; var cnt = 0
        for (y in 0 until n) for (x in 0 until n) { val p = b.getPixel(x, y); if (Color.alpha(p) > 128) { r += Color.red(p); g += Color.green(p); bl += Color.blue(p); cnt++ } }
        return if (cnt == 0) null else Color.rgb((r / cnt).toInt(), (g / cnt).toInt(), (bl / cnt).toInt())
    }

    private fun saturation(c: Int): Float { val hsv = FloatArray(3); Color.colorToHSV(c, hsv); return hsv[1] }

    /** Motiv besteht (fast) nur aus Weiß/hellem Grau? */
    private fun isWhitish(b: Bitmap): Boolean {
        val step = maxOf(1, b.width / 32)
        var vis = 0; var light = 0
        for (y in 0 until b.height step step) for (x in 0 until b.width step step) {
            val p = b.getPixel(x, y)
            if (Color.alpha(p) < 100) continue
            vis++
            val hsv = FloatArray(3); Color.colorToHSV(p, hsv)
            if (hsv[1] < 0.15f && hsv[2] > 0.8f) light++
        }
        return vis > 0 && light > vis * 0.85f
    }

    /**
     * Prüft, ob ein altes Symbol eine eigene, fast volle Form hat. Gibt dann die Randfarbe als Hintergrund
     * und den auf die Form zugeschnittenen Ausschnitt zurück, sonst null (freies Logo → auf Weiß).
     */
    private fun shaped(d: Drawable, size: Int): Pair<Int, Bitmap>? = try {
        val n = 96
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, n, n); d.draw(Canvas(b))
        var l = n; var t = n; var r = -1; var btm = -1
        val px = IntArray(n * n); b.getPixels(px, 0, n, 0, 0, n, n)
        for (y in 0 until n) for (x in 0 until n) if (Color.alpha(px[y * n + x]) > 40) {
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > btm) btm = y
        }
        val w = r - l + 1; val h = btm - t + 1
        if (w < n * 0.6f || h < n * 0.6f || w.toFloat() / h !in 0.85f..1.18f) null else {
            var filled = 0
            for (y in t..btm) for (x in l..r) if (Color.alpha(px[y * n + x]) > 40) filled++
            if (filled < w * h * 0.74f) null else {
                // Randfarbe: Pixel knapp innerhalb der Form mitteln
                var rs = 0; var gs = 0; var bs = 0; var cnt = 0
                val inset = maxOf(3, w / 10)
                for (i in 0 until 24) {
                    val f = i / 24f
                    listOf(l + inset to (t + f * h).toInt(), r - inset to (t + f * h).toInt(),
                        (l + f * w).toInt() to t + inset, (l + f * w).toInt() to btm - inset).forEach { (x, y) ->
                        val p = px[y.coerceIn(0, n - 1) * n + x.coerceIn(0, n - 1)]
                        if (Color.alpha(p) > 200) { rs += Color.red(p); gs += Color.green(p); bs += Color.blue(p); cnt++ }
                    }
                }
                val bg = if (cnt == 0) Color.WHITE else Color.rgb(rs / cnt, gs / cnt, bs / cnt)
                // Ausschnitt in voller Auflösung
                val full = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, size, size); d.draw(Canvas(full))
                val k = size / n.toFloat()
                val crop = Bitmap.createBitmap(full, (l * k).toInt(), (t * k).toInt(),
                    (w * k).toInt().coerceAtMost(size - (l * k).toInt()), (h * k).toInt().coerceAtMost(size - (t * k).toInt()))
                bg to crop
            }
        }
    } catch (_: Exception) { null }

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
