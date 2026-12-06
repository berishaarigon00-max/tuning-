package de.glas.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** App-Mediathek: automatisch sortierte Kategorien + Suche mit alphabetischer Liste. */
@SuppressLint("ViewConstructor")
class AppLibraryView(private val l: LauncherActivity) : FrameLayout(l) {
    private val scroll = ScrollView(l).apply { isVerticalScrollBarEnabled = false; clipToPadding = false }
    private val content = Ui.vbox(l)
    private val searchBox = Ui.vbox(l).apply { visibility = View.GONE }
    private val input = EditText(l)
    private val results = Ui.vbox(l)
    private var top = 0; private var bottom = 0
    var searching = false; private set

    init {
        scroll.addView(content)
        addView(scroll, Ui.flp(-1, -1))
        // Suchmodus
        val bar = Ui.hbox(l)
        input.apply {
            hint = "App-Mediathek"; setHintTextColor(Ui.TEXT2); setTextColor(0xFFFFFFFF.toInt()); textSize = 17f
            background = Ui.round(14f.dp, 0x4DFFFFFF); setPadding(14.dp, 0, 14.dp, 0); setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_GO
            setCompoundDrawablesRelativeWithIntrinsicBounds(Glyphs.drawable(l, "search", Ui.TEXT2, 18), null, null, null)
            compoundDrawablePadding = 8.dp
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = showResults(s.toString())
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            setOnEditorActionListener { _, _, _ -> filtered(text.toString()).firstOrNull()?.let { Apps.launch(it.key, null) }; true }
        }
        bar.addView(input, Ui.llp(0, 44.dp, 1f))
        bar.addView(Ui.text(l, "Abbrechen", 17f, Ui.BLUE).apply { setPadding(14.dp, 0, 4.dp, 0); setOnClickListener { exitSearch() } })
        searchBox.addView(bar, Ui.llp(-1, -2, l = 16.dp, r = 16.dp))
        val rs = ScrollView(l).apply { isVerticalScrollBarEnabled = false }
        rs.addView(results)
        searchBox.addView(rs, Ui.llp(-1, -1, t = 10.dp))
        addView(searchBox, Ui.flp(-1, -1))
    }

    fun setInsets(t: Int, b: Int) {
        top = t; bottom = b
        scroll.setPadding(0, t + 12.dp, 0, b + 20.dp)
        searchBox.setPadding(0, t + 8.dp, 0, 0)
    }

    private fun boxSize() = (resources.displayMetrics.widthPixels - 2 * 20.dp - 18.dp) / 2

    fun refresh() {
        content.removeAllViews()
        val pill = Ui.hbox(l).apply {
            background = Ui.round(14f.dp, 0x40FFFFFF); setPadding(14.dp, 0, 14.dp, 0); gravity = Gravity.CENTER
            addView(GlyphView(l, "search", Ui.TEXT2), Ui.llp(18.dp, 18.dp, r = 8.dp))
            addView(Ui.text(l, "App-Mediathek", 17f, Ui.TEXT2))
            setOnClickListener { enterSearch() }
        }
        content.addView(pill, Ui.llp(-1, 44.dp, l = 20.dp, r = 20.dp, b = 18.dp))
        val groups = mutableListOf<Pair<String, List<AppInfo>>>()
        groups += "Vorschläge" to Apps.suggestions(8)
        groups += "Zuletzt hinzugefügt" to Apps.list.sortedByDescending { it.installed }.take(8)
        Apps.list.groupBy { categoryOf(it) }.entries
            .sortedWith(compareBy({ it.key == OTHER }, { -it.value.size }))
            .forEach { groups += it.key to it.value }
        var row: LinearLayout? = null
        groups.filter { it.second.isNotEmpty() }.forEachIndexed { i, (name, apps) ->
            if (i % 2 == 0) { row = Ui.hbox(l).apply { gravity = Gravity.TOP }; content.addView(row, Ui.llp(-1, -2, l = 20.dp, r = 20.dp, b = 14.dp)) }
            row!!.addView(box(name, apps), Ui.llp(boxSize(), -2, l = if (i % 2 == 1) 18.dp else 0))
        }
        if (searching) showResults(input.text.toString())
    }

    private fun box(name: String, apps: List<AppInfo>): View {
        val s = boxSize()
        val wrap = Ui.vbox(l).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val grid = FrameLayout(l).apply { background = Ui.glass(26f.dp, 0x33FFFFFF, 0x4DFFFFFF) }
        val pad = 12.dp; val slot = (s - 3 * pad) / 2
        val showCluster = apps.size > 4
        val big = if (showCluster) apps.take(3) else apps.take(4)
        big.forEachIndexed { i, a ->
            val v = IconView(l, AppItem(a.key), IconView.Place.LIBRARY).apply { showLabel = false; sizeOverride = slot }
            grid.addView(v, Ui.flp(slot, slot, l = pad + (i % 2) * (slot + pad), t = pad + (i / 2) * (slot + pad)))
        }
        if (showCluster) {
            val cl = Cluster(l, apps.drop(3).take(4).map { it.key })
            cl.setOnClickListener { l.openCategory(name, apps.map { it.key }) }
            grid.addView(cl, Ui.flp(slot, slot, l = pad * 2 + slot, t = pad * 2 + slot))
        }
        wrap.addView(grid, Ui.llp(s, s))
        wrap.addView(Ui.text(l, name, 12.5f, 0xE6FFFFFF.toInt(), 500).apply { gravity = Gravity.CENTER }, Ui.llp(-1, -2, t = 6.dp))
        return wrap
    }

    private class Cluster(ctx: Context, val keys: List<String>) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        override fun onDraw(c: Canvas) {
            val gap = width * 0.08f; val sz = (width - gap) / 2
            keys.forEachIndexed { i, k ->
                val b = Apps[k]?.icon ?: return@forEachIndexed
                val x = (i % 2) * (sz + gap); val y = (i / 2) * (sz + gap)
                c.drawBitmap(b, null, RectF(x, y, x + sz, y + sz), p)
            }
        }
    }

    // ---------- Suche ----------
    fun enterSearch() {
        searching = true
        scroll.visibility = View.GONE; searchBox.visibility = View.VISIBLE
        input.setText("")
        showResults("")
        input.requestFocus()
        l.getSystemService(InputMethodManager::class.java).showSoftInput(input, 0)
    }

    fun exitSearch() {
        searching = false
        l.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        searchBox.visibility = View.GONE; scroll.visibility = View.VISIBLE
    }

    private fun filtered(q: String) = if (q.isBlank()) Apps.list else
        Apps.list.filter { it.label.contains(q.trim(), true) }.sortedBy { !it.label.startsWith(q.trim(), true) }

    private fun showResults(q: String) {
        results.removeAllViews()
        var letter = ""
        for (a in filtered(q)) {
            val first = a.label.take(1).uppercase().let { if (it.firstOrNull()?.isLetter() == true) it else "#" }
            if (q.isBlank() && first != letter) {
                letter = first
                results.addView(Ui.text(l, letter, 13f, Ui.TEXT2, 600), Ui.llp(-1, -2, l = 20.dp, t = 10.dp, b = 2.dp))
            }
            val row = Ui.hbox(l).apply { setPadding(16.dp, 0, 16.dp, 0) }
            val iv = IconView(l, AppItem(a.key), IconView.Place.LIBRARY).apply { showLabel = false; sizeOverride = 40.dp }
            row.addView(iv, Ui.llp(48.dp, 52.dp))
            row.addView(Ui.text(l, a.label, 17f).apply { maxLines = 1 }, Ui.llp(0, -2, 1f, l = 12.dp))
            row.setOnClickListener { Apps.launch(a.key, iv) }
            row.setOnLongClickListener { l.menus.showFor(iv); true }
            results.addView(row, Ui.llp(-1, 54.dp))
        }
        results.setPadding(0, 0, 0, bottom + 300.dp)
    }

    companion object {
        const val OTHER = "Weitere"
        private val SOCIAL = listOf("whatsapp", "telegram", "messenger", "signal", "instagram", "facebook", "tiktok", "snapchat", "twitter", "threads", "discord", "reddit", "linkedin")
        private val SHOP = listOf("shop", "amazon", "ebay", "zalando", "vinted", "kleinanzeigen", "temu", "aliexpress")
        private val MONEY = listOf("bank", "pay", "wallet", "sparkasse", "finance", "trade", "crypto", "n26", "revolut")

        fun categoryOf(a: AppInfo?): String {
            a ?: return OTHER
            val id = (a.pkg + " " + a.label).lowercase()
            return when {
                SOCIAL.any { it in id } -> "Soziale Netze"
                MONEY.any { it in id } -> "Finanzen"
                SHOP.any { it in id } -> "Shopping"
                else -> when (a.category) {
                    ApplicationInfo.CATEGORY_GAME -> "Spiele"
                    ApplicationInfo.CATEGORY_AUDIO -> "Musik & Audio"
                    ApplicationInfo.CATEGORY_VIDEO -> "Unterhaltung"
                    ApplicationInfo.CATEGORY_IMAGE -> "Fotos & Video"
                    ApplicationInfo.CATEGORY_SOCIAL -> "Soziale Netze"
                    ApplicationInfo.CATEGORY_NEWS -> "Nachrichten"
                    ApplicationInfo.CATEGORY_MAPS -> "Navigation & Reisen"
                    ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Produktivität"
                    ApplicationInfo.CATEGORY_ACCESSIBILITY -> "Dienstprogramme"
                    else -> if (a.system || "game" in id) (if ("game" in id) "Spiele" else "Dienstprogramme") else OTHER
                }
            }
        }
    }
}
