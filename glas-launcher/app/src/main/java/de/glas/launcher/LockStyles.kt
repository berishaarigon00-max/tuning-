package de.glas.launcher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Ein gespeicherter Sperrbildschirm (Hintergrund + Uhr-Stil). */
data class LockConfig(
    val id: String = UUID.randomUUID().toString(),
    var type: String = LockStyles.SYSTEM,       // system | photo | shuffle | color
    var images: MutableList<String> = mutableListOf(),
    var colors: Int = 0,                        // Index in LockStyles.GRADIENTS
    var font: String = "standard",
    var clockColor: Int = 0xFFFFFFFF.toInt(),
    var shuffle: String = "wake",               // wake | tap | hour | day
    var index: Int = 0,
    var lastChange: Long = 0,
) {
    fun toJson() = JSONObject().put("id", id).put("type", type).put("images", JSONArray(images)).put("colors", colors)
        .put("font", font).put("clockColor", clockColor).put("shuffle", shuffle).put("index", index).put("last", lastChange)

    companion object {
        fun fromJson(o: JSONObject) = LockConfig(
            o.getString("id"), o.optString("type", LockStyles.SYSTEM),
            o.optJSONArray("images")?.let { a -> MutableList(a.length()) { a.getString(it) } } ?: mutableListOf(),
            o.optInt("colors"), o.optString("font", "standard"), o.optInt("clockColor", 0xFFFFFFFF.toInt()),
            o.optString("shuffle", "wake"), o.optInt("index"), o.optLong("last"))
    }
}

object LockStyles {
    const val SYSTEM = "system"; const val PHOTO = "photo"; const val SHUFFLE = "shuffle"; const val COLOR = "color"; const val GLAS = "glas"
    const val GLASS_INK = 0xB3FFFFFF.toInt()

    /** Schriften für die Uhr: Name → (Familie, Stärke). */
    val FONTS = linkedMapOf(
        "standard" to ("sans-serif" to 700), "duenn" to ("sans-serif" to 200), "schwer" to ("sans-serif" to 900),
        "schmal" to ("sans-serif-condensed" to 700), "serif" to ("serif" to 600), "mono" to ("monospace" to 500),
    )
    val FONT_NAMES = mapOf("standard" to "Standard", "duenn" to "Dünn", "schwer" to "Schwer", "schmal" to "Schmal", "serif" to "Serif", "mono" to "Mono")
    val CLOCK_COLORS = listOf(0xFFFFFFFF.toInt(), GLASS_INK, 0xFFFFD60A.toInt(), 0xFFFF6482.toInt(), 0xFF64D2FF.toInt(), 0xFF30D158.toInt(), 0xFFBF5AF2.toInt(), 0xFF1C1C1E.toInt())
    val GRADIENTS = listOf(
        intArrayOf(0xFF1D2B64.toInt(), 0xFF7B3FA0.toInt(), 0xFFE9745A.toInt()),
        intArrayOf(0xFF0F2027.toInt(), 0xFF2C5364.toInt(), 0xFF64D2FF.toInt()),
        intArrayOf(0xFFFF5F6D.toInt(), 0xFFFFC371.toInt()),
        intArrayOf(0xFF134E5E.toInt(), 0xFF71B280.toInt()),
        intArrayOf(0xFF232526.toInt(), 0xFF414345.toInt()),
        intArrayOf(0xFFF7797D.toInt(), 0xFFC471ED.toInt(), 0xFF12C2E9.toInt()),
    )
    val TYPE_NAMES = mapOf(SYSTEM to "Android-Hintergrund", PHOTO to "Foto", SHUFFLE to "Fotoshuffle", COLOR to "Farbe", GLAS to "Glas-Hintergrund")

    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun dir(c: Context) = File(c.filesDir, "lock").apply { mkdirs() }

    fun all(c: Context): MutableList<LockConfig> {
        val s = prefs(c).getString("lock_configs", null) ?: return mutableListOf(LockConfig(id = "default"))
        return try { JSONArray(s).let { a -> MutableList(a.length()) { LockConfig.fromJson(a.getJSONObject(it)) } } }
        catch (e: Exception) { mutableListOf(LockConfig(id = "default")) }.ifEmpty { mutableListOf(LockConfig(id = "default")) }
    }

    fun saveAll(c: Context, list: List<LockConfig>) {
        prefs(c).edit().putString("lock_configs", JSONArray(list.map { it.toJson() }).toString()).apply()
        // Bilder ohne Sperrbildschirm aufräumen
        val used = list.flatMap { it.images }.toSet()
        dir(c).listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
    }

    fun activeId(c: Context) = prefs(c).getString("lock_active", null)
    fun active(c: Context): LockConfig { val l = all(c); return l.firstOrNull { it.id == activeId(c) } ?: l.first() }
    fun setActive(c: Context, id: String) = prefs(c).edit().putString("lock_active", id).apply()

    fun upsert(c: Context, cfg: LockConfig) {
        val l = all(c); val i = l.indexOfFirst { it.id == cfg.id }
        if (i >= 0) l[i] = cfg else l += cfg
        saveAll(c, l)
    }

    fun delete(c: Context, id: String) {
        val l = all(c).filter { it.id != id }
        saveAll(c, l.ifEmpty { listOf(LockConfig(id = "default")) })
        if (activeId(c) == id) setActive(c, (l.firstOrNull() ?: LockConfig(id = "default")).id)
    }

    fun typeface(font: String): Typeface {
        val (fam, w) = FONTS[font] ?: FONTS.getValue("standard")
        return Typeface.create(Typeface.create(fam, Typeface.NORMAL), w, false)
    }

    /** Uhr-Schrift und -Farbe anwenden; „Glas“ = halbdurchsichtig mit weichem Schatten. */
    fun styleClock(clock: TextView, date: TextView?, cfg: LockConfig) {
        clock.typeface = typeface(cfg.font)
        clock.setTextColor(cfg.clockColor)
        if (cfg.clockColor == GLASS_INK) clock.setShadowLayer(14f.dp, 0f, 2f.dp, 0x40000000) else clock.setShadowLayer(6f.dp, 0f, 1f.dp, 0x22000000)
        date?.setTextColor(if (cfg.clockColor == 0xFF1C1C1E.toInt()) cfg.clockColor else 0xFFFFFFFF.toInt())
    }

    fun gradient(i: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, GRADIENTS[i.coerceIn(0, GRADIENTS.size - 1)])

    /**
     * Bild für den Hintergrund. event: "wake" (Bildschirm an), "tap" (Tippen), "show" (nur anzeigen).
     * Bei Fotoshuffle wird je nach Einstellung weitergeschaltet.
     */
    fun currentImage(c: Context, cfg: LockConfig, event: String): File? {
        if (cfg.images.isEmpty() || (cfg.type != PHOTO && cfg.type != SHUFFLE)) return null
        if (cfg.type == SHUFFLE && cfg.images.size > 1) {
            val now = System.currentTimeMillis()
            val advance = when (cfg.shuffle) {
                "wake" -> event == "wake"; "tap" -> event == "tap"
                "hour" -> now - cfg.lastChange > 3_600_000; "day" -> now - cfg.lastChange > 86_400_000
                else -> false
            }
            if (advance) { cfg.index = (cfg.index + 1) % cfg.images.size; cfg.lastChange = now; upsert(c, cfg) }
        }
        return File(dir(c), cfg.images[cfg.index.coerceIn(0, cfg.images.size - 1)])
    }

    fun decode(f: File, maxH: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outHeight <= 0) return null
        var s = 1; while (o.outHeight / (s * 2) >= maxH) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }

    /** Ausgewähltes Foto verkleinert in den App-Speicher kopieren (bleibt so dauerhaft verfügbar). */
    fun import(c: Context, uri: Uri): String? = try {
        val dm = c.resources.displayMetrics
        val maxH = (maxOf(dm.heightPixels, dm.widthPixels) * 1.2f).toInt()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1; while (maxOf(o.outHeight, o.outWidth) / (s * 2) >= maxH) s *= 2
        val bmp = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        bmp?.let { b ->
            val name = UUID.randomUUID().toString() + ".jpg"
            File(dir(c), name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            name
        }
    } catch (e: Exception) { null }

    /** Als System-Hintergrund setzen (Sperr- und optional Startbildschirm), damit auch Samsung dasselbe zeigt. */
    fun applySystemWallpaper(c: Context, cfg: LockConfig, alsoHome: Boolean) {
        if (cfg.type == SYSTEM) return
        val dm = c.resources.displayMetrics
        val bmp: Bitmap = (if (cfg.type == GLAS) Walls.full(c, cfg.colors) else null) ?: currentImage(c, cfg, "show")?.let { decode(it, dm.heightPixels) } ?: run {
            Bitmap.createBitmap(dm.widthPixels, dm.heightPixels, Bitmap.Config.ARGB_8888).also { b ->
                Canvas(b).drawRect(0f, 0f, b.width.toFloat(), b.height.toFloat(), Paint().apply {
                    shader = LinearGradient(0f, 0f, b.width.toFloat(), b.height.toFloat(), GRADIENTS[cfg.colors.coerceIn(0, GRADIENTS.size - 1)], null, Shader.TileMode.CLAMP)
                })
            }
        }
        val which = WallpaperManager.FLAG_LOCK or (if (alsoHome) WallpaperManager.FLAG_SYSTEM else 0)
        try { WallpaperManager.getInstance(c).setBitmap(bmp, null, true, which) } catch (_: Exception) {}
    }
}
