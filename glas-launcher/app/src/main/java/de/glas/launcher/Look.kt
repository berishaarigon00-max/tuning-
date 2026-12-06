package de.glas.launcher

import android.content.Context

/** Darstellung: Glas-Deckkraft (klar ↔ getönt) und Symbol-Stil, wie in den neueren Systemversionen wählbar. */
object Look {
    const val STYLE_DEFAULT = "default"
    const val STYLE_DARK = "dark"
    const val STYLE_CLEAR = "clear"
    const val STYLE_TINTED = "tinted"

    /** 0 = ganz klar, 1 = stark getönt (milchig). */
    @Volatile var glass = 0.5f
    @Volatile var iconStyle = STYLE_DEFAULT
    @Volatile var tint = 0xFFFFB340.toInt()
    /** Standard-Stil: false = nur das farbige Motiv ohne Hintergrund-Fläche. */
    @Volatile var iconBg = false

    val TINTS = listOf(0xFFFFB340.toInt(), 0xFFFF6482.toInt(), 0xFF64D2FF.toInt(), 0xFF30D158.toInt(), 0xFFBF5AF2.toInt(), 0xFFFFFFFF.toInt())

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        glass = p.getFloat("glass_level", 0.5f)
        iconStyle = p.getString("icon_style", STYLE_DEFAULT) ?: STYLE_DEFAULT
        tint = p.getInt("icon_tint", TINTS[0])
        iconBg = p.getBoolean("icon_bg", false)
    }

    fun setIconBg(ctx: Context, on: Boolean) {
        iconBg = on
        ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putBoolean("icon_bg", on).apply()
        Apps.restyle()
    }

    fun setGlass(ctx: Context, v: Float) {
        glass = v.coerceIn(0f, 1f)
        ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putFloat("glass_level", glass).apply()
    }

    fun setIconStyle(ctx: Context, style: String, tintColor: Int = tint) {
        iconStyle = style; tint = tintColor
        ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putString("icon_style", style).putInt("icon_tint", tintColor).apply()
        Apps.restyle()
    }

    /** Deckkraft eines Glas-Farbtons an den Regler anpassen (Mitte = unverändert). */
    fun glassTint(tint: Int): Int {
        val a = tint ushr 24
        val f = 0.35f + 1.3f * glass
        val na = (a * f + (if (glass > 0.75f) (glass - 0.75f) * 120 else 0f)).toInt().coerceIn(0x08, 0xF2)
        return (na shl 24) or (tint and 0xFFFFFF)
    }

    fun sheenAlpha(): Int = (0x10 + 0x30 * (1 - glass)).toInt()
}
