package de.glas.launcher

import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Eigene Glas-Hintergründe. Werden auf dem Gerät in voller Auflösung gezeichnet (keine fremden Bilder),
 * jeweils in einer hellen und einer dunklen Fassung – auf Wunsch passend zum Dunkelmodus.
 */
object Walls {
    class Design(val id: String, val name: String, val draw: (Canvas, Float, Float, Boolean) -> Unit)

    private val cache = LruCache<String, Bitmap>(6)

    val ALL = listOf(
        Design("bloom", "Blüte", ::bloom),
        Design("waves", "Wellen", ::waves),
        Design("aurora", "Polarlicht", ::aurora),
        Design("dunes", "Dünen", ::dunes),
        Design("prism", "Prisma", ::prism),
        Design("rings", "Ringe", ::rings),
        Design("mist", "Nebel", ::mist),
    )

    fun byIndex(i: Int) = ALL[i.coerceIn(0, ALL.size - 1)]
    fun isDark(c: Context) = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    fun render(i: Int, w: Int, h: Int, dark: Boolean): Bitmap {
        val key = "$i/$w/$h/$dark"
        cache.get(key)?.let { return it }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        byIndex(i).draw(Canvas(b), w.toFloat(), h.toFloat(), dark)
        cache.put(key, b)
        return b
    }

    /** Bildschirmgroß für den Sperrbildschirm bzw. als Systemhintergrund. */
    fun full(c: Context, i: Int, dark: Boolean = isDark(c)): Bitmap {
        val dm = c.resources.displayMetrics
        val w = minOf(dm.widthPixels, dm.heightPixels); val h = maxOf(dm.widthPixels, dm.heightPixels)
        return render(i, w, h, dark)
    }

    // ---------- Als Systemhintergrund ----------
    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** which: "both" | "home" | "lock" */
    fun apply(c: Context, i: Int, which: String) {
        prefs(c).edit().putInt("wall_id", i).putString("wall_which", which).apply()
        applyNow(c)
    }

    private fun applyNow(c: Context) {
        val p = prefs(c)
        val i = p.getInt("wall_id", -1); if (i < 0) return
        val dark = if (p.getBoolean("wall_auto", true)) isDark(c) else p.getBoolean("wall_dark", false)
        val flags = when (p.getString("wall_which", "both")) {
            "home" -> WallpaperManager.FLAG_SYSTEM; "lock" -> WallpaperManager.FLAG_LOCK
            else -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        }
        try { WallpaperManager.getInstance(c).setBitmap(full(c, i, dark), null, true, flags) } catch (_: Exception) {}
        p.edit().putString("wall_applied", "$i/$dark/$flags").apply()
    }

    /** Hell/Dunkel hat gewechselt → passende Fassung setzen (im Hintergrund). */
    fun syncDarkMode(c: Context) {
        val p = prefs(c)
        val i = p.getInt("wall_id", -1)
        if (i < 0 || !p.getBoolean("wall_auto", true)) return
        val dark = isDark(c)
        if (p.getString("wall_applied", "")?.startsWith("$i/$dark/") == true) return
        Thread { applyNow(c.applicationContext) }.start()
    }

    // ---------- Zeichenhilfen ----------
    private fun bg(c: Canvas, w: Float, h: Float, vararg colors: Int) =
        c.drawRect(0f, 0f, w, h, Paint().apply { shader = LinearGradient(0f, 0f, w * 0.3f, h, colors, null, Shader.TileMode.CLAMP) })

    private fun blob(c: Canvas, x: Float, y: Float, r: Float, color: Int) =
        c.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(x, y, r, intArrayOf(color, color and 0x00FFFFFF or ((Color.alpha(color) * 0.45f).toInt() shl 24), color and 0x00FFFFFF),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        })

    private fun a(color: Int, alpha: Float) = (color and 0x00FFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)

    /** Feines Korn, damit Verläufe nicht streifig wirken. */
    private fun grain(c: Canvas, w: Float, h: Float, seed: Int) {
        val r = Random(seed); val p = Paint()
        repeat((w * h / 900).toInt()) {
            p.color = if (r.nextBoolean()) 0x0AFFFFFF else 0x0A000000
            c.drawPoint(r.nextFloat() * w, r.nextFloat() * h, p)
        }
    }

    // ---------- Designs ----------
    /** Blüte: durchscheinende Blütenblätter, die sich um einen Punkt drehen. */
    private fun bloom(c: Canvas, w: Float, h: Float, dark: Boolean) {
        if (dark) bg(c, w, h, 0xFF04050E.toInt(), 0xFF0B1030.toInt(), 0xFF1A0F33.toInt())
        else bg(c, w, h, 0xFFF4F1FF.toInt(), 0xFFDCE4FF.toInt(), 0xFFF6DDF0.toInt())
        val cx = w * 0.56f; val cy = h * 0.6f
        val petals = if (dark) intArrayOf(0xFF2E5BFF.toInt(), 0xFF7A3CFF.toInt(), 0xFFFF3D9A.toInt(), 0xFF00B3FF.toInt(), 0xFF5B2EFF.toInt(), 0xFFFF7A59.toInt(), 0xFF2EE6C8.toInt())
        else intArrayOf(0xFF6F8BFF.toInt(), 0xFFB18CFF.toInt(), 0xFFFF8CC6.toInt(), 0xFF7FD3FF.toInt(), 0xFF9F7BFF.toInt(), 0xFFFFB38C.toInt(), 0xFF8CF0DC.toInt())
        blob(c, cx, cy, w * 0.9f, a(petals[1], if (dark) 0.35f else 0.4f))
        val pl = w * 0.5f; val pw = w * 0.24f
        petals.forEachIndexed { i, col ->
            c.save()
            c.rotate(i * 360f / petals.size - 20f, cx, cy)
            val r = RectF(cx - pw / 2, cy - pl, cx + pw / 2, cy)
            c.drawOval(r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(cx, cy - pl, cx, cy, a(col, if (dark) 0.75f else 0.65f), a(col, 0.05f), Shader.TileMode.CLAMP)
            })
            c.drawOval(r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = w * 0.004f; color = if (dark) 0x30FFFFFF else 0x60FFFFFF
            })
            c.restore()
        }
        blob(c, cx, cy, w * 0.18f, if (dark) 0x40FFFFFF else 0x90FFFFFF.toInt())
        grain(c, w, h, 1)
    }

    /** Wellen: übereinanderliegende, weiche Bänder. */
    private fun waves(c: Canvas, w: Float, h: Float, dark: Boolean) {
        val cols = if (dark) intArrayOf(0xFF020611.toInt(), 0xFF06183A.toInt(), 0xFF0A2C66.toInt(), 0xFF0F4C9A.toInt(), 0xFF1478C8.toInt(), 0xFF1FA6E6.toInt(), 0xFF5ED6FF.toInt())
        else intArrayOf(0xFFEAF7FF.toInt(), 0xFFC6ECFF.toInt(), 0xFF9EDCFF.toInt(), 0xFF6EC4FF.toInt(), 0xFF3FA2F5.toInt(), 0xFF2A7BE0.toInt(), 0xFF1E56C2.toInt())
        c.drawColor(cols[0])
        for (k in 1 until cols.size) {
            val base = h * (0.18f + k * 0.12f)
            val amp = h * 0.035f * (1 + k % 3)
            val path = Path().apply {
                moveTo(0f, h)
                var x = 0f
                while (x <= w + 4) {
                    val y = base + amp * sin((x / w) * 2 * PI * (0.8 + k * 0.17) + k * 1.3).toFloat()
                    if (x == 0f) lineTo(0f, y) else lineTo(x, y)
                    x += w / 60
                }
                lineTo(w, h); close()
            }
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, base - amp, 0f, h, cols[k], cols[minOf(k + 1, cols.size - 1)], Shader.TileMode.CLAMP)
            })
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = w * 0.003f; color = if (dark) 0x40A8E6FF else 0x70FFFFFF
            })
        }
        grain(c, w, h, 2)
    }

    /** Polarlicht: leuchtende Schleier am Himmel. */
    private fun aurora(c: Canvas, w: Float, h: Float, dark: Boolean) {
        if (dark) bg(c, w, h, 0xFF01040A.toInt(), 0xFF041226.toInt(), 0xFF0A0A1F.toInt())
        else bg(c, w, h, 0xFFFFF1E6.toInt(), 0xFFFFD9E8.toInt(), 0xFFE2DEFF.toInt())
        val blobs = if (dark) listOf(0xFF19F0A0.toInt(), 0xFF12C2E9.toInt(), 0xFF8A2BE2.toInt(), 0xFFFF4DA6.toInt())
        else listOf(0xFFFFB38A.toInt(), 0xFFFF8FB8.toInt(), 0xFFB79CFF.toInt(), 0xFF8FD8FF.toInt())
        val pos = listOf(0.25f to 0.28f, 0.75f to 0.38f, 0.35f to 0.58f, 0.8f to 0.72f)
        blobs.forEachIndexed { i, col -> blob(c, w * pos[i].first, h * pos[i].second, w * 0.85f, a(col, if (dark) 0.55f else 0.7f)) }
        // weiche, senkrechte Lichtschleier
        val r = Random(3)
        repeat(if (dark) 9 else 5) {
            val x = r.nextFloat() * w; val top = h * (0.1f + r.nextFloat() * 0.2f); val len = h * (0.25f + r.nextFloat() * 0.2f)
            val bw = w * (0.05f + r.nextFloat() * 0.08f)
            c.drawRect(x - bw / 2, top, x + bw / 2, top + len, Paint().apply {
                shader = LinearGradient(0f, top, 0f, top + len, intArrayOf(0, a(blobs[it % blobs.size], if (dark) 0.22f else 0.15f), 0), null, Shader.TileMode.CLAMP)
                maskFilter = android.graphics.BlurMaskFilter(bw * 0.6f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            })
        }
        if (dark) { val p = Paint(Paint.ANTI_ALIAS_FLAG); repeat(140) { p.color = a(Color.WHITE, 0.3f + r.nextFloat() * 0.6f); c.drawCircle(r.nextFloat() * w, r.nextFloat() * h * 0.55f, w * 0.0018f * (1 + r.nextFloat()), p) } }
        grain(c, w, h, 3)
    }

    /** Dünen: Landschaft in Schichten, nachts mit Sternen und Mond. */
    private fun dunes(c: Canvas, w: Float, h: Float, dark: Boolean) {
        if (dark) bg(c, w, h, 0xFF050816.toInt(), 0xFF121A3D.toInt(), 0xFF2B2550.toInt())
        else bg(c, w, h, 0xFF7FC8FF.toInt(), 0xFFFFD6A5.toInt(), 0xFFFF9E7A.toInt())
        val r = Random(4)
        if (dark) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            repeat(180) { p.color = a(Color.WHITE, 0.2f + r.nextFloat() * 0.7f); c.drawCircle(r.nextFloat() * w, r.nextFloat() * h * 0.6f, w * 0.0016f * (1 + r.nextFloat()), p) }
            blob(c, w * 0.72f, h * 0.2f, w * 0.35f, 0x40DDE6FF)
            c.drawCircle(w * 0.72f, h * 0.2f, w * 0.07f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF2F0E6.toInt() })
        } else {
            blob(c, w * 0.3f, h * 0.42f, w * 0.6f, 0xA0FFF4D6.toInt())
            c.drawCircle(w * 0.3f, h * 0.42f, w * 0.09f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFF6E0.toInt() })
        }
        val layers = if (dark) intArrayOf(0xFF2A2350.toInt(), 0xFF221C44.toInt(), 0xFF1A1636.toInt(), 0xFF120F28.toInt(), 0xFF0A0919.toInt())
        else intArrayOf(0xFFF5A26F.toInt(), 0xFFE8875A.toInt(), 0xFFD06B47.toInt(), 0xFFB25339.toInt(), 0xFF8C3F2E.toInt())
        layers.forEachIndexed { i, col ->
            val y = h * (0.5f + i * 0.1f)
            val path = Path().apply {
                moveTo(0f, h); lineTo(0f, y + h * 0.02f * (i % 2))
                cubicTo(w * 0.3f, y - h * 0.07f, w * 0.55f, y + h * 0.06f, w * (0.8f - i * 0.05f), y - h * 0.03f)
                quadTo(w * 0.95f, y - h * 0.06f, w, y); lineTo(w, h); close()
            }
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
        }
        grain(c, w, h, 4)
    }

    /** Prisma: schräge Glassplitter mit hellen Kanten. */
    private fun prism(c: Canvas, w: Float, h: Float, dark: Boolean) {
        if (dark) bg(c, w, h, 0xFF0B0B12.toInt(), 0xFF16122A.toInt(), 0xFF0E1A2A.toInt())
        else bg(c, w, h, 0xFFFDFBFF.toInt(), 0xFFEFE9FF.toInt(), 0xFFE3F4FF.toInt())
        val r = Random(5)
        val cols = intArrayOf(0xFFFF5E8A.toInt(), 0xFFFFB347.toInt(), 0xFF5EE0A0.toInt(), 0xFF4DA6FF.toInt(), 0xFFA66BFF.toInt())
        repeat(22) { i ->
            val cx = r.nextFloat() * w; val cy = r.nextFloat() * h
            val s = w * (0.25f + r.nextFloat() * 0.45f)
            val ang = -0.6f + r.nextFloat() * 0.3f
            val path = Path().apply {
                moveTo(cx, cy)
                lineTo(cx + s * cos(ang), cy + s * sin(ang) * 2.2f)
                lineTo(cx + s * 0.35f * cos(ang + 1.7f), cy + s * 0.35f * sin(ang + 1.7f) * 2.2f)
                close()
            }
            val col = cols[i % cols.size]
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(cx, cy, cx + s, cy + s, a(col, if (dark) 0.42f else 0.3f), a(col, 0.02f), Shader.TileMode.CLAMP)
            })
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w * 0.0025f; color = if (dark) 0x38FFFFFF else 0x90FFFFFF.toInt() })
        }
        grain(c, w, h, 5)
    }

    /** Ringe: Kreise, die sich von einer Ecke aus ausbreiten. */
    private fun rings(c: Canvas, w: Float, h: Float, dark: Boolean) {
        if (dark) bg(c, w, h, 0xFF100A00.toInt(), 0xFF2A1200.toInt(), 0xFF3D0B1A.toInt())
        else bg(c, w, h, 0xFFFFF4E0.toInt(), 0xFFFFD8B0.toInt(), 0xFFFFB8B8.toInt())
        val cx = w * 0.15f; val cy = h * 0.85f
        val cols = if (dark) intArrayOf(0xFFFF7A1A.toInt(), 0xFFFF3D6E.toInt(), 0xFFFFC21A.toInt()) else intArrayOf(0xFFFF9A3D.toInt(), 0xFFFF5C8A.toInt(), 0xFFFFC94D.toInt())
        for (k in 14 downTo 1) {
            val rad = h * 0.075f * k
            c.drawCircle(cx, cy, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(cx, cy, rad, a(cols[k % 3], 0f), a(cols[k % 3], if (dark) 0.28f else 0.22f), Shader.TileMode.CLAMP)
            })
            c.drawCircle(cx, cy, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w * 0.003f; color = if (dark) 0x30FFD9B0 else 0x80FFFFFF.toInt() })
        }
        grain(c, w, h, 6)
    }

    /** Nebel: weiche Farbwolken (Verlaufsnetz). */
    private fun mist(c: Canvas, w: Float, h: Float, dark: Boolean) {
        if (dark) c.drawColor(0xFF07070C.toInt()) else c.drawColor(0xFFF2F4F8.toInt())
        val cols = if (dark) listOf(0xFF3A1C71.toInt(), 0xFFD76D77.toInt(), 0xFF1D4E89.toInt(), 0xFF0B8457.toInt(), 0xFFFFAF7B.toInt())
        else listOf(0xFFA1C4FD.toInt(), 0xFFFBC2EB.toInt(), 0xFFC2E9FB.toInt(), 0xFFD4FC79.toInt(), 0xFFFFD1A4.toInt())
        val r = Random(7)
        cols.forEachIndexed { i, col -> blob(c, w * r.nextFloat(), h * (0.1f + i * 0.2f), w * (0.7f + r.nextFloat() * 0.4f), a(col, if (dark) 0.7f else 0.85f)) }
        grain(c, w, h, 7)
    }
}
