package de.glas.launcher

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.DecimalFormat

/** Suche: Apps, Kontakte, Einstellungen, Rechner, Web – über unscharfem Hintergrund. */
class SpotlightActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var results: LinearLayout
    private var first: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Glass.blurWindow(this, 0.35f)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val root = FrameLayout(this)
        val col = Ui.vbox(this)
        input = EditText(this).apply {
            hint = "Suchen"; setHintTextColor(Ui.TEXT2); setTextColor(0xFFFFFFFF.toInt()); textSize = 18f
            background = Ui.glass(16f.dp, 0x40FFFFFF); setPadding(14.dp, 0, 14.dp, 0); setSingleLine()
            setCompoundDrawablesRelativeWithIntrinsicBounds(Glyphs.drawable(this@SpotlightActivity, "search", Ui.TEXT2, 20), null, null, null)
            compoundDrawablePadding = 10.dp; imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, _, _ -> first?.invoke(); true }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = search(s.toString().trim())
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        val bar = Ui.hbox(this)
        bar.addView(input, Ui.llp(0, 48.dp, 1f))
        bar.addView(Ui.text(this, "Abbrechen", 17f, Ui.BLUE).apply { setPadding(14.dp, 0, 0, 0); setOnClickListener { close() } })
        col.addView(bar, Ui.llp(-1, -2, l = 16.dp, r = 16.dp))
        results = Ui.vbox(this)
        col.addView(ScrollView(this).apply { addView(results); isVerticalScrollBarEnabled = false }, Ui.llp(-1, -1, t = 12.dp))
        root.addView(col, Ui.flp(-1, -1))
        root.setOnClickListener { close() }
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins ->
            col.setPadding(0, ins.getInsets(android.view.WindowInsets.Type.statusBars()).top + 10.dp, 0, 0); ins
        }
        col.alpha = 0f; col.translationY = (-30).dp.toFloat()
        col.animate().alpha(1f).translationY(0f).setDuration(220).start()
        search("")
        input.requestFocus()
    }

    private fun section(title: String) = results.addView(Ui.text(this, title, 13f, Ui.TEXT2, 600), Ui.llp(-1, -2, l = 20.dp, t = 14.dp, b = 6.dp))

    private fun group(): LinearLayout = Ui.vbox(this).apply { background = Ui.glass(18f.dp, 0x33FFFFFF) }
        .also { results.addView(it, Ui.llp(-1, -2, l = 16.dp, r = 16.dp)) }

    private fun row(g: LinearLayout, title: String, sub: String?, glyph: String, action: () -> Unit) {
        if (g.childCount > 0) g.addView(View(this).apply { setBackgroundColor(0x22FFFFFF) }, Ui.llp(-1, 1, l = 52.dp))
        val r = Ui.hbox(this).apply { setPadding(14.dp, 10.dp, 14.dp, 10.dp); setOnClickListener { action(); close() } }
        r.addView(GlyphView(this, glyph, 0xFFFFFFFF.toInt()), Ui.llp(24.dp, 24.dp, r = 14.dp))
        val t = Ui.vbox(this)
        t.addView(Ui.text(this, title, 16.5f).apply { maxLines = 1 })
        if (sub != null) t.addView(Ui.text(this, sub, 13f, Ui.TEXT2), Ui.llp(-2, -2, t = 2.dp))
        r.addView(t)
        g.addView(r)
        if (first == null) first = { action(); close() }
    }

    private fun search(q: String) {
        results.removeAllViews(); first = null
        // Rechner
        calc(q)?.let { v -> section("Rechner"); row(group(), "= $v", q, "calc") { copy(v) } }
        // Apps
        val apps = if (q.isEmpty()) Apps.suggestions(8) else Apps.list.filter { it.label.contains(q, true) }
            .sortedBy { !it.label.startsWith(q, true) }.take(8)
        if (apps.isNotEmpty()) {
            section(if (q.isEmpty()) "Vorschläge" else "Apps")
            val grid = Ui.vbox(this).apply { background = Ui.glass(18f.dp, 0x33FFFFFF); setPadding(6.dp, 10.dp, 6.dp, 4.dp) }
            apps.chunked(4).forEach { ch ->
                val line = Ui.hbox(this)
                ch.forEach { a ->
                    val cell = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL
                        setOnClickListener { Apps.launch(a.key, this); finish() } }
                    cell.addView(android.widget.ImageView(this).apply { setImageBitmap(a.icon) }, Ui.llp(56.dp, 56.dp))
                    cell.addView(Ui.text(this, a.label, 12f).apply { maxLines = 1; gravity = Gravity.CENTER
                        ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.llp(-1, -2, t = 5.dp, b = 8.dp))
                    line.addView(cell, Ui.llp(0, -2, 1f))
                }
                repeat(4 - ch.size) { line.addView(View(this), Ui.llp(0, 1, 1f)) }
                grid.addView(line)
            }
            results.addView(grid, Ui.llp(-1, -2, l = 16.dp, r = 16.dp))
            if (q.isNotEmpty() && first == null) first = { Apps.launch(apps[0].key, null); finish() }
        }
        if (q.isEmpty()) return
        // Kontakte
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            val g by lazy { section("Kontakte"); group() }
            try {
                contentResolver.query(Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(q)),
                    arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                    null, null, null)?.use { c ->
                    var n = 0
                    while (c.moveToNext() && n++ < 4) {
                        val uri = ContactsContract.Contacts.getLookupUri(c.getLong(0), c.getString(1))
                        row(g, c.getString(2) ?: "", null, "person") { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }
                }
            } catch (_: Exception) {}
        }
        // Einstellungen
        val settings = SETTINGS.filter { (name, _) -> name.contains(q, true) }.take(3)
        if (settings.isNotEmpty()) {
            section("Einstellungen"); val g = group()
            settings.forEach { (name, action) -> row(g, name, null, "gear") { startActivity(Intent(action)) } }
        }
        // Web
        section("Web"); val g = group()
        row(g, "„$q“ im Web suchen", null, "web") {
            try { startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", q)) }
            catch (_: Exception) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))) }
        }
        row(g, "„$q“ im Play Store suchen", null, "search") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(q))))
        }
    }

    private fun copy(v: String) {
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Ergebnis", v))
    }

    private fun close() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        finish()
    }

    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        else @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
    }

    /** Kleiner Rechner: + − × ÷ ^ % und Klammern, Komma oder Punkt. */
    private fun calc(q: String): String? {
        if (q.length < 3 || !q.any { it in "+-*/×÷^%x:" } || !q.all { it.isDigit() || it in " +-*/×÷^%x:().," }) return null
        val s = q.replace('×', '*').replace('x', '*').replace('÷', '/').replace(':', '/').replace(',', '.').replace(" ", "")
        var i = 0
        fun peek() = if (i < s.length) s[i] else '\u0000'
        lateinit var expr: () -> Double
        fun num(): Double {
            if (peek() == '(') { i++; val v = expr(); if (peek() == ')') i++; return v }
            if (peek() == '-') { i++; return -num() }
            val st = i
            while (peek().isDigit() || peek() == '.') i++
            if (st == i) throw IllegalArgumentException()
            var v = s.substring(st, i).toDouble()
            if (peek() == '%') { i++; v /= 100 }
            return v
        }
        fun pow(): Double { val b = num(); return if (peek() == '^') { i++; Math.pow(b, pow()) } else b }
        fun term(): Double { var v = pow(); while (peek() == '*' || peek() == '/') { val o = s[i++]; val r = pow(); v = if (o == '*') v * r else v / r }; return v }
        expr = { var v = term(); while (peek() == '+' || peek() == '-') { val o = s[i++]; val r = term(); v = if (o == '+') v + r else v - r }; v }
        return try {
            val v = expr()
            if (i != s.length || v.isNaN() || v.isInfinite()) null else DecimalFormat("#,##0.########").format(v)
        } catch (_: Exception) { null }
    }

    companion object {
        val SETTINGS = listOf(
            "WLAN" to Settings.ACTION_WIFI_SETTINGS, "Bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "Display & Helligkeit" to Settings.ACTION_DISPLAY_SETTINGS, "Töne & Lautstärke" to Settings.ACTION_SOUND_SETTINGS,
            "Akku" to Intent.ACTION_POWER_USAGE_SUMMARY, "Apps" to Settings.ACTION_APPLICATION_SETTINGS,
            "Mobile Daten" to Settings.ACTION_DATA_ROAMING_SETTINGS, "Standort" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "Datenschutz" to Settings.ACTION_PRIVACY_SETTINGS, "Sicherheit" to Settings.ACTION_SECURITY_SETTINGS,
            "Benachrichtigungen" to Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS, "Sprache" to Settings.ACTION_LOCALE_SETTINGS,
            "Datum & Uhrzeit" to Settings.ACTION_DATE_SETTINGS, "Hintergrundbild" to Intent.ACTION_SET_WALLPAPER,
            "Speicher" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "Einstellungen" to Settings.ACTION_SETTINGS,
            "Bedienungshilfen" to Settings.ACTION_ACCESSIBILITY_SETTINGS, "NFC" to Settings.ACTION_NFC_SETTINGS,
        )
    }
}
