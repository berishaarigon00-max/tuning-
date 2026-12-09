package de.socialduo.core

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density + 0.5f).toInt()
val Float.dp: Float get() = this * Resources.getSystem().displayMetrics.density

/** Farben hell/dunkel – folgt der Systemeinstellung. */
class Palette(val dark: Boolean, val accent: Int) {
    val bg = if (dark) 0xFF000000.toInt() else 0xFFF2F2F7.toInt()
    val card = if (dark) 0xFF1C1C1E.toInt() else Color.WHITE
    val card2 = if (dark) 0xFF2C2C2E.toInt() else 0xFFF2F2F7.toInt()
    val text = if (dark) 0xFFF5F5F7.toInt() else 0xFF1C1C1E.toInt()
    val text2 = if (dark) 0xFF98989F.toInt() else 0xFF6C6C70.toInt()
    val line = if (dark) 0xFF38383A.toInt() else 0xFFE5E5EA.toInt()
    val good = if (dark) 0xFF30D158.toInt() else 0xFF248A3D.toInt()
    val bad = if (dark) 0xFFFF453A.toInt() else 0xFFD70015.toInt()
    val warn = if (dark) 0xFFFF9F0A.toInt() else 0xFFB25000.toInt()
    /** Plattformfarbe, im Dunkeln etwas heller. */
    fun net(n: Net) = when (n) {
        Net.INSTAGRAM -> if (dark) 0xFFFF5C93.toInt() else 0xFFD62976.toInt()
        Net.TIKTOK -> if (dark) 0xFF25F4EE.toInt() else 0xFF00A3A8.toInt()
        Net.THREADS -> if (dark) 0xFFB4B4BE.toInt() else 0xFF5A5A66.toInt()
    }

    companion object {
        fun of(ctx: Context, accent: Int) = Palette(
            (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES, accent)
    }
}

object Fmt {
    private val de = Locale.GERMANY
    /** 1.234 · 12,3 Tsd. · 1,2 Mio. */
    fun num(v: Number?): String {
        if (v == null) return "–"
        val d = v.toDouble()
        val a = kotlin.math.abs(d)
        return when {
            a >= 1_000_000 -> String.format(de, "%.1f Mio.", d / 1_000_000).replace(",0 ", " ")
            a >= 10_000 -> String.format(de, "%.1f Tsd.", d / 1000).replace(",0 ", " ")
            a < 10 && d != Math.floor(d) -> String.format(de, "%.1f", d)
            else -> NumberFormat.getIntegerInstance(de).format(Math.round(d))
        }
    }
    fun full(v: Number?) = if (v == null) "–" else NumberFormat.getIntegerInstance(de).format(Math.round(v.toDouble()))
    fun pct(v: Double?) = if (v == null) "–" else String.format(de, "%.1f %%", v)
    fun delta(now: Double, before: Double): String {
        if (before == 0.0) return if (now > 0) "neu" else "±0 %"
        val p = (now - before) * 100 / before
        if (kotlin.math.abs(p) < 0.5) return "±0 %"
        return (if (p > 0) "+" else "") + String.format(de, if (kotlin.math.abs(p) < 10) "%.1f %%" else "%.0f %%", p)
    }
    /** Kurz für Achsen: 950 · 4,6k · 13,7k · 1,2 Mio. */
    fun axis(v: Double): String {
        val a = kotlin.math.abs(v)
        return when {
            a >= 1_000_000 -> String.format(de, "%.1f Mio.", v / 1_000_000)
            a >= 1000 -> String.format(de, "%.1fk", v / 1000).replace(",0k", "k")
            else -> String.format(de, "%.0f", v)
        }
    }
    fun date(t: Long) = SimpleDateFormat("dd.MM.yyyy", de).format(Date(t))
    fun dateTime(t: Long) = SimpleDateFormat("EE dd.MM. HH:mm", de).format(Date(t))
    fun time(t: Long) = SimpleDateFormat("HH:mm", de).format(Date(t))
    fun shortDay(day: String) = day.takeLast(5).split("-").let { "${it[1]}.${it[0]}." }
}

/** Kleiner Baukasten für Oberflächen ohne XML. */
class Ui(val ctx: Context, val p: Palette) {
    fun text(s: CharSequence, sp: Float = 15f, color: Int = p.text, weight: Int = 400): TextView = TextView(ctx).apply {
        text = s; textSize = sp; setTextColor(color); typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        setLineSpacing(0f, 1.12f)
    }
    fun title(s: String) = text(s, 28f, p.text, 800).apply { setPadding(4.dp, 12.dp, 0, 8.dp) }
    fun header(s: String) = text(s.uppercase(), 12.5f, p.text2, 600).apply { letterSpacing = 0.04f; setPadding(16.dp, 18.dp, 16.dp, 6.dp) }
    fun note(s: CharSequence) = text(s, 13f, p.text2).apply { setPadding(16.dp, 6.dp, 16.dp, 4.dp) }

    fun vbox() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun hbox() = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun round(r: Float, c: Int) = GradientDrawable().apply { cornerRadius = r; setColor(c) }
    fun stroke(r: Float, c: Int, w: Int) = GradientDrawable().apply { cornerRadius = r; setStroke(w, c) }

    fun card(): LinearLayout = vbox().apply { background = round(16f.dp, p.card); setPadding(16.dp, 14.dp, 16.dp, 14.dp) }

    fun llp(w: Int = -1, h: Int = -2, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }

    fun clickable(v: View, fn: () -> Unit) {
        v.isClickable = true
        v.foreground = RippleDrawable(ColorStateList.valueOf(0x22808080), null, round(16f.dp, Color.WHITE))
        v.setOnClickListener { fn() }
    }

    fun button(s: String, filled: Boolean = true, color: Int = p.accent, fn: () -> Unit): TextView = text(s, 16f, if (filled) Color.WHITE else color, 600).apply {
        gravity = Gravity.CENTER; setPadding(18.dp, 12.dp, 18.dp, 12.dp)
        background = if (filled) round(14f.dp, color) else round(14f.dp, (color and 0x00FFFFFF) or 0x1F000000)
        clickable(this, fn)
    }

    fun chip(s: String, on: Boolean, color: Int = p.accent, fn: () -> Unit) = text(s, 14f, if (on) Color.WHITE else p.text, 600).apply {
        gravity = Gravity.CENTER; setPadding(14.dp, 7.dp, 14.dp, 7.dp)
        background = if (on) round(50f.dp, color) else round(50f.dp, p.card)
        clickable(this, fn)
    }

    /** Zeile in einer Karte: Titel, Untertitel, Wert rechts. */
    fun row(title: String, sub: String? = null, value: String? = null, valueColor: Int = p.text2, dot: Int? = null, fn: (() -> Unit)? = null): LinearLayout =
        hbox().apply {
            setPadding(0, 10.dp, 0, 10.dp)
            if (dot != null) addView(View(ctx).apply { background = round(5f.dp, dot) }, llp(10.dp, 10.dp, r = 10.dp))
            val left = vbox()
            left.addView(text(title, 15.5f))
            if (!sub.isNullOrEmpty()) left.addView(text(sub, 13f, p.text2).apply { maxLines = 3 })
            addView(left, llp(0, -2, 1f))
            if (value != null) addView(text(value, 15f, valueColor, 500).apply { gravity = Gravity.END }, llp(-2, -2, l = 8.dp))
            if (fn != null) { addView(text("›", 22f, p.text2), llp(-2, -2, l = 8.dp)); clickable(this, fn) }
        }

    fun divider() = View(ctx).apply { setBackgroundColor(p.line) }

    /** Karte mit Zeilen, getrennt durch Linien. */
    fun group(vararg rows: View): LinearLayout = card().apply {
        setPadding(16.dp, 2.dp, 16.dp, 2.dp)
        rows.forEachIndexed { i, r -> if (i > 0) addView(divider(), llp(-1, 1)); addView(r) }
    }

    fun input(hint: String, value: String = "", multi: Boolean = false, secret: Boolean = false): EditText = EditText(ctx).apply {
        this.hint = hint; setText(value); textSize = 15f; setTextColor(p.text); setHintTextColor(p.text2)
        background = round(12f.dp, p.card).apply { setStroke(1, p.line) }; setPadding(14.dp, 12.dp, 14.dp, 12.dp)
        inputType = when { multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        if (multi) { minLines = 4; gravity = Gravity.TOP or Gravity.START }
    }

    /** Kennzahl-Kachel: Wert groß, Name klein, Veränderung farbig. */
    fun kpi(label: String, value: String, delta: String? = null, deltaGood: Boolean? = null, small: Boolean = false): LinearLayout = card().apply {
        setPadding(if (small) 10.dp else 14.dp, 12.dp, if (small) 8.dp else 14.dp, 12.dp)
        addView(text(label, if (small) 12f else 13f, p.text2, 500).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        addView(text(value, if (small) 18f else 24f, p.text, 700).apply { maxLines = 1 }, llp(t = 2.dp))
        if (delta != null) addView(text((when (deltaGood) { true -> "▲ "; false -> "▼ "; null -> "" }) + delta, 13f,
            when (deltaGood) { true -> p.good; false -> p.bad; null -> p.text2 }, 600), llp(t = 2.dp))
    }

    /** Raster aus Kacheln, [cols] pro Zeile. */
    fun grid(cols: Int, items: List<View>, gap: Int = 10.dp): LinearLayout = vbox().apply {
        items.chunked(cols).forEachIndexed { i, rowItems ->
            val r = hbox(); r.gravity = Gravity.TOP
            rowItems.forEachIndexed { j, v -> r.addView(v, llp(0, -2, 1f, l = if (j > 0) gap else 0)) }
            repeat(cols - rowItems.size) { r.addView(View(ctx), llp(0, 1, 1f, l = gap)) }
            addView(r, llp(t = if (i > 0) gap else 0))
        }
    }

    fun segmented(options: List<String>, selected: Int, fn: (Int) -> Unit): LinearLayout = hbox().apply {
        background = round(10f.dp, if (p.dark) p.card2 else 0xFFE3E3E8.toInt()); setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        options.forEachIndexed { i, o ->
            addView(text(o, 13.5f, p.text, if (i == selected) 600 else 400).apply {
                gravity = Gravity.CENTER; setPadding(4.dp, 7.dp, 4.dp, 7.dp)
                if (i == selected) background = round(8f.dp, p.card)
                setOnClickListener { fn(i) }
            }, llp(0, -2, 1f))
        }
    }

    fun alert(title: String, msg: CharSequence, ok: String = "OK", cancel: String? = null, fn: (() -> Unit)? = null) {
        val b = AlertDialog.Builder(ctx).setTitle(title).setMessage(msg).setPositiveButton(ok) { _, _ -> fn?.invoke() }
        if (cancel != null) b.setNegativeButton(cancel, null)
        if (ctx is Activity && (ctx.isFinishing || ctx.isDestroyed)) return
        b.show()
    }

    fun frame() = FrameLayout(ctx)
    fun mp() = ViewGroup.LayoutParams(-1, -1)
}
