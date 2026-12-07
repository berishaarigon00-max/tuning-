package de.glas.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Einstellungen im Stil gruppierter Listen: große Titel, farbige Symbole, Unterseiten mit Zurück-Navigation. */
class SettingsActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }
    private lateinit var stage: FrameLayout
    private val stack = mutableListOf<PageEntry>()
    private var topInset = 0
    private var bottomInset = 0

    // Farben: folgen dem hellen/dunklen Systemdesign
    private val dark by lazy { (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES }
    private val BG get() = if (dark) 0xFF000000.toInt() else 0xFFF2F2F7.toInt()
    private val CELL get() = if (dark) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()
    private val SEP get() = if (dark) 0xFF38383A.toInt() else 0xFFC6C6C8.toInt()
    private val TXT get() = if (dark) Color.WHITE else Color.BLACK
    private val TXT2 get() = if (dark) 0xFF8E8E93.toInt() else 0xFF8A8A8E.toInt()
    private val FIELD get() = if (dark) 0xFF1C1C1E.toInt() else 0xFFE3E3E8.toInt()
    private val GREEN = 0xFF34C759.toInt()
    private val BLUE get() = if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()

    inner class PageEntry(val title: String, val root: Boolean, val build: Page.() -> Unit) {
        var prevTitle = "Zurück"
        lateinit var view: FrameLayout
        var page: Page? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        stage = FrameLayout(this).apply { setBackgroundColor(BG); isFocusableInTouchMode = true; descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS }
        setContentView(stage)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        window.decorView.windowInsetsController?.setSystemBarsAppearance(
            if (dark) 0 else android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        stage.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            if (b.top != topInset || b.bottom != bottomInset) { topInset = b.top; bottomInset = b.bottom; stack.forEach { rebuild(it) } }
            ins
        }
        if (intent.getBooleanExtra("welcome", false)) push("Willkommen", root = true) { setupPage(welcome = true) }
        else push("Einstellungen", root = true) { rootPage() }
        if (intent.getStringExtra("page") == "setup") push("Einrichtung") { setupPage(false) }
    }

    override fun onResume() { super.onResume(); EdgeService.instance?.buds?.refresh(); stack.lastOrNull()?.let { rebuild(it) } }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (stack.size > 1) pop() else super.onBackPressed() }

    // ================= Navigation =================
    private fun push(title: String, root: Boolean = false, build: Page.() -> Unit) {
        hideKeyboard()
        val e = PageEntry(title, root, build)
        stack.lastOrNull()?.let { e.prevTitle = it.title }
        e.view = FrameLayout(this).apply { setBackgroundColor(BG); elevation = 8f.dp }
        stack.lastOrNull()?.view?.animate()?.translationX(-stage.width * 0.3f)?.setDuration(320)?.start()
        stage.addView(e.view, FrameLayout.LayoutParams(-1, -1))
        rebuild(e)
        stage.requestFocus()
        if (stack.isNotEmpty()) {
            e.view.translationX = resources.displayMetrics.widthPixels.toFloat()
            e.view.animate().translationX(0f).setDuration(320).setInterpolator(android.view.animation.PathInterpolator(0.25f, 1f, 0.3f, 1f)).start()
        }
        stack += e
    }

    private fun pop() {
        hideKeyboard()
        val e = stack.removeAt(stack.size - 1)
        e.view.animate().translationX(stage.width.toFloat()).setDuration(260).withEndAction { stage.removeView(e.view) }.start()
        stack.lastOrNull()?.let { rebuild(it); it.view.animate().translationX(0f).setDuration(260).start() }
    }

    private fun rebuild(e: PageEntry) {
        val oldScroll = e.page?.scroll?.scrollY ?: 0
        e.view.removeAllViews()
        val p = Page(e)
        e.page = p
        e.build.invoke(p)
        p.scroll.post { p.scroll.scrollTo(0, oldScroll) }
    }

    private fun hideKeyboard() = currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }

    // ================= Seitenbaukasten =================
    inner class Page(val entry: PageEntry) {
        val scroll = ScrollView(this@SettingsActivity).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
        var body = Ui.vbox(this@SettingsActivity)
        private val nav = FrameLayout(this@SettingsActivity)
        private val navTitle = Ui.text(this@SettingsActivity, entry.title, 17f, TXT, 600).apply { alpha = 0f; maxLines = 1 }
        private val navLine = View(this@SettingsActivity).apply { setBackgroundColor(SEP); alpha = 0f }
        val large: TextView

        init {
            val navH = 44.dp
            body.setPadding(0, topInset + navH, 0, bottomInset + 36.dp)
            large = Ui.text(this@SettingsActivity, entry.title, 34f, TXT, 700)
            body.addView(large, Ui.llp(-1, -2, l = 20.dp, t = 2.dp, b = 10.dp))
            scroll.addView(body)
            entry.view.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            nav.setPadding(0, topInset, 0, 0)
            nav.addView(navTitle, Ui.flp(-2, navH, Gravity.CENTER_HORIZONTAL).also { navTitle.gravity = Gravity.CENTER_VERTICAL })
            nav.addView(navLine, Ui.flp(-1, 1, Gravity.BOTTOM))
            if (!entry.root) {
                val back = Ui.hbox(this@SettingsActivity).apply {
                    setPadding(8.dp, 0, 12.dp, 0)
                    addView(Chevron(this@SettingsActivity, BLUE, left = true), Ui.llp(13.dp, 22.dp))
                    val prev = entry.prevTitle
                    addView(Ui.text(this@SettingsActivity, prev, 17f, BLUE).apply { maxLines = 1 }, Ui.llp(-2, -2, l = 6.dp))
                    setOnClickListener { pop() }
                }
                nav.addView(back, Ui.flp(-2, navH))
            }
            entry.view.addView(nav, FrameLayout.LayoutParams(-1, topInset + navH))
            scroll.setOnScrollChangeListener { _, _, y, _, _ ->
                val f = ((y - large.top - large.height / 2f) / 20.dp).coerceIn(0f, 1f)
                navTitle.alpha = f; navLine.alpha = f
                nav.setBackgroundColor(if (f > 0f) (BG and 0x00FFFFFF) or ((0xF0 * f).toInt() shl 24) else 0)
            }
        }

        fun text(t: String, size: Float = 15f, color: Int = TXT2, center: Boolean = false) =
            body.addView(Ui.text(this@SettingsActivity, t, size, color).apply { if (center) gravity = Gravity.CENTER; setLineSpacing(2f.dp, 1f) },
                Ui.llp(-1, -2, l = 20.dp, r = 20.dp, b = 8.dp))

        fun view(v: View, lp: LinearLayout.LayoutParams = Ui.llp(-1, -2, l = 16.dp, r = 16.dp)) = body.addView(v, lp)

        /** Gruppierte Liste mit optionaler Überschrift und Fußnote. */
        fun group(header: String? = null, footer: String? = null, rows: Group.() -> Unit) {
            if (header != null) body.addView(Ui.text(this@SettingsActivity, header.uppercase(), 13f, TXT2),
                Ui.llp(-1, -2, l = 36.dp, t = 18.dp, b = 7.dp))
            val g = Group()
            g.rows()
            if (g.box.childCount == 0) return
            body.addView(g.box, Ui.llp(-1, -2, l = 16.dp, r = 16.dp, t = if (header == null) 18.dp else 0))
            if (footer != null) body.addView(Ui.text(this@SettingsActivity, footer, 13f, TXT2).apply { setLineSpacing(1.5f.dp, 1f) },
                Ui.llp(-1, -2, l = 36.dp, r = 28.dp, t = 7.dp))
        }
    }

    inner class Group {
        val box = Ui.vbox(this@SettingsActivity).apply {
            background = Ui.round(12f.dp, CELL); clipToOutline = true
        }
        private var lastHasIcon = false

        private fun sep(hasIcon: Boolean) {
            if (box.childCount > 0) box.addView(View(this@SettingsActivity).apply { setBackgroundColor(SEP) },
                Ui.llp(-1, 1, l = if (hasIcon || lastHasIcon) 60.dp else 16.dp))
        }

        private fun baseRow(title: String, icon: Pair<Int, String>?, sub: String? = null, titleColor: Int = TXT): LinearLayout {
            sep(icon != null); lastHasIcon = icon != null
            val r = Ui.hbox(this@SettingsActivity).apply {
                setPadding(16.dp, 0, 14.dp, 0); minimumHeight = if (sub != null) 60.dp else 46.dp
                background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x22000000), null,
                    android.graphics.drawable.ColorDrawable(Color.WHITE))
            }
            if (icon != null) r.addView(SquircleIcon(this@SettingsActivity, icon.first, icon.second), Ui.llp(30.dp, 30.dp, r = 14.dp))
            val t = Ui.vbox(this@SettingsActivity).apply { setPadding(0, 10.dp, 0, 10.dp) }
            t.addView(Ui.text(this@SettingsActivity, title, 17f, titleColor))
            if (sub != null) t.addView(Ui.text(this@SettingsActivity, sub, 13f, TXT2).apply { setLineSpacing(1f.dp, 1f) }, Ui.llp(-2, -2, t = 2.dp))
            r.addView(t, Ui.llp(0, -2, 1f))
            box.addView(r, Ui.llp(-1, -2))
            return r
        }

        /** Zeile mit Wert und Pfeil (öffnet Unterseite oder Systemeinstellung). */
        fun nav(title: String, icon: Pair<Int, String>? = null, value: String? = null, sub: String? = null,
                badge: Int = 0, chevron: Boolean = true, click: (() -> Unit)?) {
            val r = baseRow(title, icon, sub)
            if (badge > 0) r.addView(Ui.text(this@SettingsActivity, "$badge", 14f, Color.WHITE, 600).apply {
                gravity = Gravity.CENTER; minWidth = 24.dp; setPadding(7.dp, 0, 7.dp, 0)
                background = Ui.round(12f.dp, 0xFFFF3B30.toInt())
            }, Ui.llp(-2, 24.dp, r = 8.dp))
            if (value != null) r.addView(Ui.text(this@SettingsActivity, value, 17f, TXT2).apply { maxLines = 1 }, Ui.llp(-2, -2, r = 8.dp))
            if (click != null && chevron) r.addView(Chevron(this@SettingsActivity, if (dark) 0xFF5A5A5E.toInt() else 0xFFC4C4C7.toInt()), Ui.llp(9.dp, 15.dp))
            if (click != null) r.setOnClickListener { click() } else r.isClickable = false
        }

        /** Berechtigung: grüner Haken oder blaue "Erlauben"-Schaltfläche. */
        fun perm(title: String, icon: Pair<Int, String>?, sub: String, ok: Boolean, click: () -> Unit) {
            val r = baseRow(title, icon, sub)
            if (ok) r.addView(Ui.text(this@SettingsActivity, "✓", 19f, GREEN, 700))
            else r.addView(Ui.text(this@SettingsActivity, "Erlauben", 14f, Color.WHITE, 600).apply {
                setPadding(12.dp, 6.dp, 12.dp, 6.dp); background = Ui.round(999f, BLUE) })
            r.setOnClickListener { click() }
        }

        fun toggle(title: String, icon: Pair<Int, String>? = null, key: String, def: Boolean, sub: String? = null, changed: ((Boolean) -> Unit)? = null) {
            val r = baseRow(title, icon, sub)
            val sw = Switch(this@SettingsActivity).apply {
                isChecked = prefs.getBoolean(key, def)
                thumbTintList = ColorStateList.valueOf(Color.WHITE)
                trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(GREEN, if (dark) 0xFF39393D.toInt() else 0xFFE9E9EA.toInt()))
                trackTintMode = android.graphics.PorterDuff.Mode.SRC
                setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean(key, v).apply(); changed?.invoke(v) }
            }
            r.addView(sw)
            r.setOnClickListener { sw.toggle() }
        }

        fun action(title: String, color: Int = BLUE, center: Boolean = false, click: () -> Unit) {
            val r = baseRow(title, null, titleColor = color)
            if (center) (r.getChildAt(0) as LinearLayout).gravity = Gravity.CENTER_HORIZONTAL
            r.setOnClickListener { click() }
        }

        fun custom(v: View) { sep(false); lastHasIcon = false; box.addView(v, Ui.llp(-1, -2)) }
    }

    // ================= Seiten =================
    private fun Page.rootPage() {
        // Suchfeld
        val search = EditText(this@SettingsActivity).apply {
            hint = "Suchen"; setHintTextColor(TXT2); setTextColor(TXT); textSize = 17f; isSingleLine = true
            background = Ui.round(11f.dp, FIELD); setPadding(36.dp, 8.dp, 12.dp, 8.dp)
            setCompoundDrawablesRelative(null, null, null, null)
        }
        val searchBox = FrameLayout(this@SettingsActivity)
        searchBox.addView(search, Ui.flp(-1, 38.dp))
        searchBox.addView(GlyphView(this@SettingsActivity, "search", TXT2), Ui.flp(17.dp, 17.dp, Gravity.CENTER_VERTICAL, l = 11.dp))
        view(searchBox, Ui.llp(-1, -2, l = 16.dp, r = 16.dp, b = 4.dp))
        val results = Ui.vbox(this@SettingsActivity)
        val normal = Ui.vbox(this@SettingsActivity)
        body.addView(results, Ui.llp(-1, -2))
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s.toString().trim().lowercase()
                results.removeAllViews()
                normal.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
                if (q.isEmpty()) return
                val hits = searchIndex().filter { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
                val g = Group()
                if (hits.isEmpty()) {
                    results.addView(Ui.text(this@SettingsActivity, "Keine Ergebnisse für „$s“", 17f, TXT2).apply { gravity = Gravity.CENTER },
                        Ui.llp(-1, -2, t = 40.dp)); return
                }
                hits.forEach { (t, where, go) -> g.nav(t, sub = where) { go() } }
                results.addView(g.box, Ui.llp(-1, -2, l = 16.dp, r = 16.dp, t = 14.dp))
            }
        })

        // Alles Übrige kommt in "normal", damit die Suche es ausblenden kann
        body.addView(normal, Ui.llp(-1, -2))
        body = normal

        // Kopf-Karte
        group {
            val r = Ui.hbox(this@SettingsActivity).apply {
                setPadding(16.dp, 12.dp, 14.dp, 12.dp)
                setOnClickListener { push("Info") { aboutPage() } }
            }
            r.addView(android.widget.ImageView(this@SettingsActivity).apply {
                try { setImageBitmap(IconFactory.render(packageManager.getApplicationIcon(packageName), 120)) } catch (_: Exception) {}
            }, Ui.llp(60.dp, 60.dp))
            val t = Ui.vbox(this@SettingsActivity)
            t.addView(Ui.text(this@SettingsActivity, "Glas", 22f, TXT, 500))
            t.addView(Ui.text(this@SettingsActivity, "Launcher, Mitteilungen & Kontrollzentrum", 13f, TXT2), Ui.llp(-2, -2, t = 3.dp))
            r.addView(t, Ui.llp(0, -2, 1f, l = 14.dp))
            r.addView(Chevron(this@SettingsActivity, if (dark) 0xFF5A5A5E.toInt() else 0xFFC4C4C7.toInt()), Ui.llp(9.dp, 15.dp))
            custom(r)
        }
        val missing = missingSetup()
        if (missing > 0) group {
            nav("Einrichtung abschließen", badge = missing) { push("Einrichtung") { setupPage(false) } }
        }

        group {
            nav("Flugmodus", 0xFFFF9500.toInt() to "plane", if (Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1) "An" else "Aus") {
                sys(Settings.ACTION_AIRPLANE_MODE_SETTINGS) }
            nav("WLAN", 0xFF007AFF.toInt() to "wifi", if (getSystemService(WifiManager::class.java).isWifiEnabled) "An" else "Aus") { sys(Settings.ACTION_WIFI_SETTINGS) }
            nav("Bluetooth", 0xFF007AFF.toInt() to "bluetooth", if (btOn()) "An" else "Aus") { sys(Settings.ACTION_BLUETOOTH_SETTINGS) }
            nav("Kopfhörer", 0xFF8E8E93.toInt() to "buds", Buds.last?.let { b -> if (b.connected) "Verbunden" else null }) { push("Kopfhörer") { budsPage() } }
            nav("Mobilfunk", 0xFF34C759.toInt() to "antenna") { sys(Settings.ACTION_NETWORK_OPERATOR_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS) }
            nav("Persönlicher Hotspot", 0xFF34C759.toInt() to "hotspot") { sys("android.settings.TETHER_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS) }
        }
        group {
            nav("Mitteilungen", 0xFFFF3B30.toInt() to "bell") { push("Mitteilungen") { notificationsPage() } }
            nav("Töne & Haptik", 0xFFFF2D55.toInt() to "speaker") { sys(Settings.ACTION_SOUND_SETTINGS) }
            nav("Fokus", 0xFF5856D6.toInt() to "moon", if (dndOn()) "An" else null) { sys(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS, Settings.ACTION_SOUND_SETTINGS) }
            nav("Bildschirmzeit", 0xFF5856D6.toInt() to "timer") { pkgOrSys("com.samsung.android.forest", "com.google.android.apps.wellbeing") }
        }
        group {
            nav("Allgemein", 0xFF8E8E93.toInt() to "gear") { push("Allgemein") { generalPage() } }
            nav("Kontrollzentrum", 0xFF8E8E93.toInt() to "grid") { push("Kontrollzentrum") { controlCenterPage() } }
            nav("Anzeige & Helligkeit", 0xFF007AFF.toInt() to "sun") { sys(Settings.ACTION_DISPLAY_SETTINGS) }
            nav("Darstellung & Glas", 0xFF0A84FF.toInt() to "contrast", styleName(Look.iconStyle)) { push("Darstellung") { lookPage() } }
            nav("Home-Bildschirm & App-Mediathek", 0xFF5856D6.toInt() to "grid") { push("Home-Bildschirm") { homePage() } }
            nav("Bedienungshilfen", 0xFF007AFF.toInt() to "person") { push("Bedienungshilfen") { accessibilityPage() } }
            nav("Sperrbildschirm", 0xFF5856D6.toInt() to "lockclosed", if (prefs.getBoolean("lock_screen", false)) "An" else "Aus") {
                push("Sperrbildschirm") { lockPage() } }
            nav("Dynamic Island", 0xFF1C1C1E.toInt() to "focus", if (prefs.getBoolean("island", true)) "An" else "Aus") {
                push("Dynamic Island") { islandPage() } }
            nav("Standby", 0xFFFF453A.toInt() to "moon", if (prefs.getBoolean("standby", true)) "An" else "Aus") {
                push("Standby") { standbyPage() } }
            nav("Navigationsleiste", 0xFF8E8E93.toInt() to "chevdown", if (prefs.getBoolean("nav_pill", false)) "Balken" else null) {
                push("Navigationsleiste") { navPage() } }
            nav("Hintergrundbild", 0xFF32ADE6.toInt() to "photo", prefs.getInt("wall_id", -1).takeIf { it >= 0 }?.let { Walls.byIndex(it).name }) {
                push("Hintergrundbild") { wallpaperPage() } }
            nav("Suche", 0xFF8E8E93.toInt() to "search") { startActivity(Intent(this@SettingsActivity, SpotlightActivity::class.java)) }
        }
        group {
            nav("Akku", 0xFF34C759.toInt() to "battery", batteryPct()) { sys(Intent.ACTION_POWER_USAGE_SUMMARY, Settings.ACTION_BATTERY_SAVER_SETTINGS) }
            nav("Datenschutz & Sicherheit", 0xFF007AFF.toInt() to "lockclosed") { push("Datenschutz") { privacyPage() } }
        }
        group {
            nav("Apps", 0xFF5856D6.toInt() to "grid") { sys(Settings.ACTION_APPLICATION_SETTINGS) }
            nav("Alle Systemeinstellungen", 0xFF636366.toInt() to "gear") { sys(Settings.ACTION_SETTINGS) }
        }
        text("Glas ist ein eigenständiger Launcher und nicht mit Apple verbunden.", 12f, TXT2, center = true)
    }

    private fun searchIndex(): List<Triple<String, String, () -> Unit>> = listOf(
        Triple("Standard-Launcher", "Allgemein", { requestHome() }),
        Triple("Mitteilungszugriff", "Mitteilungen", { openListenerAccess() }),
        Triple("Zähler an App-Symbolen", "Mitteilungen", { push("Mitteilungen") { notificationsPage() } }),
        Triple("Steuerelemente anpassen", "Kontrollzentrum", { push("Kontrollzentrum") { controlCenterPage() } }),
        Triple("Symbol-Stil (Dunkel, Klar, Getönt)", "Darstellung", { push("Darstellung") { lookPage() } }),
        Triple("Glas-Deckkraft / Transparenz", "Darstellung", { push("Darstellung") { lookPage() } }),
        Triple("Sperrbildschirm", "Einstellungen", { push("Sperrbildschirm") { lockPage() } }),
        Triple("Navigationsleiste / Home-Balken", "Einstellungen", { push("Navigationsleiste") { navPage() } }),
        Triple("Raster / Symbolgröße", "Home-Bildschirm", { push("Home-Bildschirm") { homePage() } }),
        Triple("Neue Apps hinzufügen", "Home-Bildschirm", { push("Home-Bildschirm") { homePage() } }),
        Triple("Anordnung zurücksetzen", "Home-Bildschirm", { push("Home-Bildschirm") { homePage() } }),
        Triple("Glas-Bedienungshilfe", "Bedienungshilfen", { push("Bedienungshilfen") { accessibilityPage() } }),
        Triple("Wischgesten", "Bedienungshilfen", { push("Bedienungshilfen") { accessibilityPage() } }),
        Triple("Kalender, Standort, Kontakte", "Datenschutz", { push("Datenschutz") { privacyPage() } }),
        Triple("Hintergrundbild", "Einstellungen", { wallpaper() }),
        Triple("WLAN", "System", { sys(Settings.ACTION_WIFI_SETTINGS) }),
        Triple("Bluetooth", "System", { sys(Settings.ACTION_BLUETOOTH_SETTINGS) }),
        Triple("Anzeige & Helligkeit", "System", { sys(Settings.ACTION_DISPLAY_SETTINGS) }),
        Triple("Töne & Haptik", "System", { sys(Settings.ACTION_SOUND_SETTINGS) }),
        Triple("Akku", "System", { sys(Intent.ACTION_POWER_USAGE_SUMMARY) }),
        Triple("Apps", "System", { sys(Settings.ACTION_APPLICATION_SETTINGS) }),
        Triple("Info / Version", "Allgemein", { push("Info") { aboutPage() } }),
    )

    private fun Page.setupPage(welcome: Boolean) {
        if (welcome) text("Ein paar Schritte, dann ist alles bereit. Jeder Punkt lässt sich später in den Einstellungen ändern.", 16f)
        restrictedHint()
        group("Wichtig", "Ohne Standard-Launcher öffnet die Home-Taste weiter den Samsung-Startbildschirm.") {
            perm("Als Standard-Launcher", 0xFF007AFF.toInt() to "grid", "Home-Taste öffnet Glas", isDefaultHome()) { requestHome() }
            perm("Mitteilungszugriff", 0xFFFF3B30.toInt() to "bell", "Mitteilungsfeld, Zähler, Musik", notificationAccess()) {
                openListenerAccess() }
            perm("Glas-Bedienungshilfe", 0xFF007AFF.toInt() to "person", "Mitteilungen & Kontrollzentrum in jeder App", EdgeService.enabled(this@SettingsActivity)) {
                sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        }
        permissionGroup("Kontrollzentrum & Heute")
        if (welcome) {
            val done = Ui.text(this@SettingsActivity, "Los geht's", 17f, Color.WHITE, 600).apply {
                gravity = Gravity.CENTER; background = Ui.round(14f.dp, BLUE); setOnClickListener { finish() } }
            view(done, Ui.llp(-1, 52.dp, l = 20.dp, r = 20.dp, t = 26.dp))
        }
    }

    private fun Page.restrictedHint() {
        if (notificationAccess() && EdgeService.enabled(this@SettingsActivity)) return
        group("Schalter gesperrt oder ausgegraut?",
            "Android sperrt bei Apps, die nicht aus dem Play Store installiert wurden, den Mitteilungszugriff und die Bedienungshilfen. " +
            "So hebst du die Sperre auf:\n" +
            "1. Einmal versuchen, den Schalter einzuschalten (es kommt „Eingeschränkte Einstellung“ – mit OK schließen).\n" +
            "2. Hier „App-Info öffnen“ tippen.\n" +
            "3. Oben rechts auf ⋮ tippen → „Eingeschränkte Einstellungen zulassen“ → mit PIN/Fingerabdruck bestätigen.\n" +
            "4. Zurückkommen und den Schalter erneut einschalten.") {
            nav("Schritt 1: Mitteilungszugriff versuchen", 0xFFFF3B30.toInt() to "bell") { openListenerAccess() }
            nav("Schritt 2+3: App-Info öffnen", 0xFFFF9500.toInt() to "info") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
    }

    /** Öffnet direkt den Schalter für Glas (statt der ganzen Liste). */
    private fun openListenerAccess() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, BadgeService::class.java).flattenToString()))
        } catch (e: Exception) { sys(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
    }

    private fun Page.permissionGroup(header: String) = group(header) {
        perm("Systemeinstellungen ändern", 0xFF8E8E93.toInt() to "sun", "Helligkeit & Ausrichtungssperre", Settings.System.canWrite(this@SettingsActivity)) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) }
        perm("„Nicht stören“", 0xFF5856D6.toInt() to "moon", "Fokus & Stumm im Kontrollzentrum",
            getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted) { sys(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }
        perm("Bluetooth-Status", 0xFF007AFF.toInt() to "bluetooth", "Bluetooth-Taste zeigt An/Aus", has(Manifest.permission.BLUETOOTH_CONNECT)) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 4) }
        perm("Kalender", 0xFFFF3B30.toInt() to "calendar", "Termine in der Heute-Ansicht", has(Manifest.permission.READ_CALENDAR)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1) }
        perm("Standort (ungefähr)", 0xFF007AFF.toInt() to "location", "Wetter in der Heute-Ansicht", has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 2) }
        perm("Kontakte", 0xFF8E8E93.toInt() to "person", "Kontakte in der Suche", has(Manifest.permission.READ_CONTACTS)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 3) }
    }

    private fun Page.notificationsPage() {
        group(footer = "Oben links am Bildschirmrand nach unten ziehen öffnet die Mitteilungen. In anderen Apps braucht das die Glas-Bedienungshilfe.") {
            perm("Mitteilungszugriff", 0xFFFF3B30.toInt() to "bell", if (notificationAccess()) "Erlaubt" else "Nötig für das Mitteilungsfeld", notificationAccess()) {
                openListenerAccess() }
            nav("Mitteilungsfeld öffnen", 0xFF007AFF.toInt() to "bell") {
                startActivity(Intent(this@SettingsActivity, NotificationCenterActivity::class.java)) }
        }
        text("Anzeigen als", 13f)
        val modes = listOf("count", "stack", "list")
        val cur = modes.indexOf(prefs.getString("notif_layout", "stack")).coerceAtLeast(0)
        view(segmented(listOf("Anzahl", "Stapel", "Liste"), cur) { i ->
            prefs.edit().putString("notif_layout", modes[i]).apply(); rebuild(entry)
        }, Ui.llp(-1, 36.dp, l = 16.dp, r = 16.dp))
        text("Stapel: alle Mitteilungen liegen übereinander – Tippen fächert sie auf. Anzahl: nur die Zahl. Liste: alle einzeln.", 13f)
        group("Kennzeichen") {
            toggle("Zähler an App-Symbolen", key = "badges", def = true)
        }
        restrictedHint()
        group("System", "Welche App überhaupt Mitteilungen senden darf, legt Android fest.") {
            nav("Mitteilungen pro App") { sys("android.settings.ALL_APPS_NOTIFICATION_SETTINGS", Settings.ACTION_APPLICATION_SETTINGS) }
            nav("Nicht stören / Fokus") { sys(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS, Settings.ACTION_SOUND_SETTINGS) }
        }
    }

    private fun styleName(s: String) = when (s) {
        Look.STYLE_DARK -> "Dunkel"; Look.STYLE_CLEAR -> "Klar"; Look.STYLE_TINTED -> "Getönt"; else -> "Standard"
    }

    /** Symbol-Stil und Glas-Deckkraft mit Live-Vorschau. */
    private fun Page.lookPage() {
        // Vorschau: Hintergrund-Verlauf mit Glas-Dock und vier Beispielsymbolen
        val samples = Apps.list.take(4).mapNotNull { a -> try { packageManager.getActivityIcon(a.component) } catch (e: Exception) { null } }
            .ifEmpty { listOfNotNull(try { packageManager.getApplicationIcon(packageName) } catch (e: Exception) { null } ?: packageManager.defaultActivityIcon) }
        val preview = FrameLayout(this@SettingsActivity).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF2E3A8C.toInt(), 0xFF8E3A9C.toInt(), 0xFFF08A4B.toInt())).apply { cornerRadius = 16f.dp }
            clipToOutline = true
        }
        val dock = Ui.hbox(this@SettingsActivity).apply { gravity = Gravity.CENTER; background = Ui.glass(30f.dp); setPadding(10.dp, 10.dp, 10.dp, 10.dp) }
        val iconPx = 54.dp
        samples.take(4).forEach { d ->
            dock.addView(android.widget.ImageView(this@SettingsActivity).apply {
                setImageBitmap(IconFactory.render(d, iconPx, Look.iconStyle, Look.tint)) }, Ui.llp(iconPx, iconPx, l = 6.dp, r = 6.dp))
        }
        preview.addView(dock, Ui.flp(-2, -2, Gravity.CENTER))
        view(preview, Ui.llp(-1, 170.dp, l = 16.dp, r = 16.dp, t = 4.dp))

        group("Symbol-Stil") {
            val row = Ui.hbox(this@SettingsActivity).apply { setPadding(8.dp, 14.dp, 8.dp, 12.dp) }
            listOf(Look.STYLE_DEFAULT, Look.STYLE_DARK, Look.STYLE_CLEAR, Look.STYLE_TINTED).forEach { st ->
                val col = Ui.vbox(this@SettingsActivity).apply { gravity = Gravity.CENTER_HORIZONTAL }
                val sel = st == Look.iconStyle
                val img = android.widget.ImageView(this@SettingsActivity).apply {
                    samples.firstOrNull()?.let { setImageBitmap(IconFactory.render(it, 50.dp, st, Look.tint)) }
                    background = if (st == Look.STYLE_CLEAR || st == Look.STYLE_DEFAULT && !Look.iconBg) Ui.round(14f.dp, 0xFF6E6E80.toInt()) else null
                    setPadding(4.dp, 4.dp, 4.dp, 4.dp)
                }
                col.addView(img, Ui.llp(58.dp, 58.dp))
                col.addView(Ui.text(this@SettingsActivity, styleName(st), 13f, if (sel) BLUE else TXT, if (sel) 600 else 400), Ui.llp(-2, -2, t = 6.dp))
                col.addView(View(this@SettingsActivity).apply { background = Ui.round(4f.dp, if (sel) BLUE else 0) }, Ui.llp(8.dp, 8.dp, t = 4.dp))
                col.setOnClickListener { Look.setIconStyle(this@SettingsActivity, st); rebuild(entry) }
                row.addView(col, Ui.llp(0, -2, 1f))
            }
            custom(row)
            if (Look.iconStyle == Look.STYLE_DEFAULT) {
                toggle("Hintergrund-Fläche", key = "icon_bg", def = false,
                    sub = if (Look.iconBg) "Symbole mit farbiger Fläche" else "Aus: nur das farbige Motiv, ohne Fläche") { on ->
                    Look.setIconBg(this@SettingsActivity, on); rebuild(entry) }
            }
            if (Look.iconStyle == Look.STYLE_TINTED) {
                val tints = Ui.hbox(this@SettingsActivity).apply { setPadding(16.dp, 10.dp, 16.dp, 12.dp) }
                Look.TINTS.forEach { t ->
                    tints.addView(View(this@SettingsActivity).apply {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(t)
                            if (t == Look.tint) setStroke(3.dp, TXT) else setStroke(1, SEP)
                        }
                        setOnClickListener { Look.setIconStyle(this@SettingsActivity, Look.STYLE_TINTED, t); rebuild(entry) }
                    }, Ui.llp(32.dp, 32.dp, r = 14.dp))
                }
                custom(tints)
            }
        }

        group("Glas", "Bestimmt, wie durchsichtig Dock, Ordner, Widgets, Kontrollzentrum und Mitteilungen sind. Links: klar wie Glas, rechts: getönt und besser lesbar.") {
            val r = Ui.hbox(this@SettingsActivity).apply { setPadding(16.dp, 8.dp, 16.dp, 8.dp); minimumHeight = 52.dp }
            r.addView(Ui.text(this@SettingsActivity, "Klar", 15f, TXT2))
            val bar = android.widget.SeekBar(this@SettingsActivity).apply {
                max = 100; progress = (Look.glass * 100).toInt()
                progressTintList = ColorStateList.valueOf(BLUE); thumbTintList = ColorStateList.valueOf(Color.WHITE)
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar, p: Int, user: Boolean) {
                        if (!user) return
                        Look.setGlass(this@SettingsActivity, p / 100f)
                        dock.background = Ui.glass(30f.dp)
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar) {}
                })
            }
            r.addView(bar, Ui.llp(0, -2, 1f, l = 8.dp, r = 8.dp))
            r.addView(Ui.text(this@SettingsActivity, "Getönt", 15f, TXT2))
            custom(r)
        }
        group("Symbol-Paket", "Erstellt die App „Glas Symbole“ mit allen Symbolen im gewählten Stil. Danach in Good Lock → Theme Park → Symbol → „Glas Symbole“ wählen, dann gelten die Symbole überall im System. Nach einem Stilwechsel einfach neu erstellen.") {
            nav("Symbol-Paket erstellen", 0xFF5856D6.toInt() to "grid", if (IconPack.installed(this@SettingsActivity)) "Installiert" else null) { makeIconPack() }
            nav("Theme Park öffnen", 0xFFFF9500.toInt() to "contrast") {
                val i = packageManager.getLaunchIntentForPackage("com.samsung.android.themedesigner")
                if (i != null) startActivity(i)
                else try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("samsungapps://ProductDetail/com.samsung.android.themedesigner"))) }
                catch (_: Exception) { Toast.makeText(this@SettingsActivity, "Theme Park gibt es in Good Lock (Galaxy Store)", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun Page.lockPage() {
        val edge = EdgeService.enabled(this@SettingsActivity)
        text("Große Uhr, Datum, kleine Widgets (Akku, Wecker), deine Mitteilungen unten sowie Taschenlampe und Kamera. Zum Öffnen nach oben wischen. Lang auf den Sperrbildschirm drücken, um Hintergrund, Fotoshuffle, Schrift und Farbe zu ändern.")
        group(footer = "Der Glas-Sperrbildschirm liegt über dem Samsung-Sperrbildschirm. Beim Hochwischen fragt Android wie gewohnt nach PIN, Muster oder Fingerabdruck – deine Sicherheit bleibt beim System. " +
            "Entsperrst du schon vorher mit Fingerabdruck oder Gesicht, zeigt das Schloss oben „offen“ und ein Wisch genügt.") {
            toggle("Glas-Sperrbildschirm", 0xFF5856D6.toInt() to "lockclosed", key = "lock_screen", def = false,
                sub = if (edge) null else "Braucht die Glas-Bedienungshilfe") { on ->
                if (on && !edge) { Toast.makeText(this@SettingsActivity, "Bitte zuerst die Glas-Bedienungshilfe einschalten", Toast.LENGTH_LONG).show()
                    sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
            }
            nav("Sperrbildschirme & Hintergründe", 0xFFFF9500.toInt() to "photo", LockStyles.TYPE_NAMES[LockStyles.active(this@SettingsActivity).type]) {
                startActivity(Intent(this@SettingsActivity, LockGalleryActivity::class.java)) }
            nav("Vorschau ansehen", 0xFF007AFF.toInt() to "lockclosed") {
                startActivity(Intent(this@SettingsActivity, LockScreenActivity::class.java)) }
        }
        if (!edge) group {
            perm("Glas-Bedienungshilfe", 0xFF007AFF.toInt() to "person", "Nötig, damit der Sperrbildschirm beim Einschalten erscheint", false) {
                sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        }
        group("Tipps", "Damit unter dem Glas-Sperrbildschirm nichts doppelt erscheint, kannst du bei Samsung die Mitteilungen auf dem Sperrbildschirm auf „Nur Symbole“ stellen. " +
            "Das Hintergrundbild ist dein normales Startbildschirm-Hintergrundbild.") {
            nav("Samsung-Sperrbildschirm") { sys("android.settings.LOCK_SCREEN_SETTINGS", Settings.ACTION_SECURITY_SETTINGS) }
            nav("Hintergrundbild ändern") { wallpaper() }
        }
    }

    private fun Page.navPage() {
        val edge = EdgeService.enabled(this@SettingsActivity)
        text("Statt Tasten unten ein schmaler Balken: nach oben wischen = Startbildschirm, nach oben wischen und halten = offene Apps, am Balken seitlich wischen = zur vorigen App.")
        group("So geht's", "1. Samsung-Einstellungen → Anzeige → Navigationsleiste → „Wischgesten“ wählen.\n" +
            "2. Dort „Gestenhinweis“ ausschalten (sonst siehst du zwei Balken).\n" +
            "3. Hier „Glas-Home-Balken“ einschalten.\nDie Gesten selbst kommen von Samsung und funktionieren dadurch in jeder App zuverlässig.") {
            nav("1. Samsung-Navigationsleiste öffnen", 0xFF8E8E93.toInt() to "gear") { openNavSettings() }
            toggle("3. Glas-Home-Balken", 0xFF636366.toInt() to "chevdown", key = "nav_pill", def = false,
                sub = if (edge) null else "Braucht die Glas-Bedienungshilfe") { on ->
                if (on && !edge) { Toast.makeText(this@SettingsActivity, "Bitte zuerst die Glas-Bedienungshilfe einschalten", Toast.LENGTH_LONG).show()
                    sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
            }
        }
    }

    /** Zeigt oben, warum Insel/Standby nicht laufen (Bedienungshilfe aus, von Samsung gesperrt, Fehler). */
    private fun Page.serviceStatus(errKey: String) {
        val on = EdgeService.enabled(this@SettingsActivity)
        val running = EdgeService.instance != null
        if (on && running) {
            prefs.getString(errKey, null)?.let { text("Letzter Fehler: $it", 13f, 0xFFFF453A.toInt()) }
            return
        }
        group(header = "Noch nicht aktiv",
            footer = if (!on) "Bei Apps, die nicht aus dem Play Store kommen, sperrt Android die Bedienungshilfe zuerst. " +
                "Dann in der App-Info oben rechts auf ⋮ tippen → „Eingeschränkte Einstellungen zulassen“ und danach die Bedienungshilfe einschalten."
            else "Die Bedienungshilfe ist eingeschaltet, läuft aber nicht (z. B. nach dem Update). Einmal aus- und wieder einschalten.") {
            if (!on) nav("1. Eingeschränkte Einstellungen zulassen", 0xFF8E8E93.toInt() to "gear", sub = "App-Info → ⋮") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
            nav(if (on) "Bedienungshilfe neu starten" else "2. Glas-Bedienungshilfe einschalten", 0xFF007AFF.toInt() to "person",
                sub = "Installierte Apps → Glas") { sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        }
    }

    private fun Page.islandPage() {
        val edge = EdgeService.enabled(this@SettingsActivity)
        serviceStatus("island_err")
        text("Die schwarze Pille um die Frontkamera zeigt, was gerade läuft: Anrufe, Timer und Stoppuhr, Navigation, Musik mit Cover und Downloads. Beim Laden und beim Umschalten auf lautlos erscheint sie kurz.")
        group(footer = "Antippen öffnet die App. Lange drücken klappt die Insel groß auf – mit Tasten wie Pause, Weiter oder Auflegen. Nach oben wischen klappt sie wieder zu.") {
            toggle("Dynamic Island", 0xFF1C1C1E.toInt() to "focus", key = "island", def = true,
                sub = if (edge) null else "Braucht die Glas-Bedienungshilfe")
            toggle("Kleine Pille immer zeigen", key = "island_idle", def = true, sub = "Auch wenn nichts läuft")
        }
        group(footer = "Musik, Anrufe und Timer erkennt Glas über den Mitteilungszugriff.") {
            perm("Mitteilungszugriff", 0xFFFF3B30.toInt() to "bell", "Für Musik, Anrufe & Timer", notificationAccess()) { openListenerAccess() }
            perm("Glas-Bedienungshilfe", 0xFF007AFF.toInt() to "person", "Damit die Insel über jeder App liegt", edge) { sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
            nav("Vorschau anzeigen", 0xFF5856D6.toInt() to "focus") {
                val i = EdgeService.instance?.island
                if (i == null) Toast.makeText(this@SettingsActivity, "Bitte zuerst die Glas-Bedienungshilfe einschalten", Toast.LENGTH_LONG).show()
                else i.show(Island.Flash("bell", "Glas", Color.WHITE, 0))
            }
        }
    }

    private fun Page.standbyPage() {
        serviceStatus("standby_err")
        text("Liegt das Handy beim Laden quer, zeigt Glas eine große Uhr mit Kalender und Akku – wie ein Wecker auf dem Nachttisch. Nachts wird alles rot und gedimmt, damit es nicht blendet.")
        group(footer = "Ladekabel dran, Handy sperren und quer hinstellen – nach 2 Sekunden geht Standby an, auch wenn der Bildschirm aus war. Wischen nach oben, Abstecken oder wieder hochkant nehmen beendet Standby.") {
            toggle("Standby beim Laden", 0xFFFF453A.toInt() to "moon", key = "standby", def = true,
                sub = if (EdgeService.enabled(this@SettingsActivity)) null else "Braucht die Glas-Bedienungshilfe")
            toggle("Nachtmodus (rot)", key = "standby_night", def = true, sub = "Von 22 bis 6 Uhr")
            nav("Jetzt ausprobieren", 0xFF5856D6.toInt() to "moon") { startActivity(Intent(this@SettingsActivity, StandByActivity::class.java)) }
        }
    }

    private fun Page.budsPage() {
        val edge = EdgeService.enabled(this@SettingsActivity)
        text("Verbindest du Kopfhörer, fährt unten ein Fenster mit dem Akkustand hoch. Bei Ohrhörern mit Case wird links, rechts und das Case einzeln angezeigt – so brauchst du keine Extra-App mehr.")
        group(footer = "„Geräte in der Nähe“ braucht Glas, um den Akkustand aus dem Bluetooth-Signal der Kopfhörer zu lesen. Er wird nicht zur Ortung verwendet.") {
            perm("Geräte in der Nähe", 0xFF007AFF.toInt() to "bluetooth", "Akkustand links, rechts & Case", Buds.hasPerms(this@SettingsActivity)) {
                requestPermissions(Buds.PERMS, 5) }
            perm("Glas-Bedienungshilfe", 0xFF007AFF.toInt() to "person", "Damit das Fenster über jeder App erscheint", edge) {
                sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        }
        group(footer = "Beim Öffnen des Cases sucht Glas sparsam nach den Kopfhörern, aber nur solange der Bildschirm an ist. Es reagiert nur auf Kopfhörer direkt neben dem Handy.") {
            toggle("Fenster beim Verbinden", 0xFF34C759.toInt() to "buds", key = "buds_popup", def = true)
            toggle("Schon beim Öffnen des Cases", 0xFFFF9500.toInt() to "buds", key = "buds_lid", def = true)
        }
        group {
            nav("Vorschau anzeigen", 0xFF5856D6.toInt() to "buds") {
                val svc = EdgeService.instance
                if (svc != null) svc.buds.show(Buds.last ?: Buds.demo())
                else BudsPopup(this@SettingsActivity, window.decorView as ViewGroup).show(Buds.last ?: Buds.demo())
            }
        }
        Buds.last?.let { b ->
            group("Zuletzt gesehen") {
                fun v(x: Int) = if (x >= 0) "$x %" else "–"
                if (b.hasPods) { nav("Links", value = v(b.left), click = null); nav("Rechts", value = v(b.right), click = null); nav("Case", value = v(b.case), click = null) }
                else nav(b.name, value = v(b.single), click = null)
            }
        }
    }

    private fun makeIconPack() {
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Bitte „Unbekannte Apps installieren“ für Glas erlauben und dann nochmal tippen", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        Toast.makeText(this, "Symbol-Paket wird erstellt …", Toast.LENGTH_SHORT).show()
        IconPack.createAndInstall(this) { err ->
            if (err != null) Toast.makeText(this, "Symbol-Paket fehlgeschlagen: $err", Toast.LENGTH_LONG).show()
        }
    }

    private fun openNavSettings() {
        val tries = listOf(
            Intent().setClassName("com.android.settings", "com.android.settings.Settings\$NavigationBarSettingsActivity"),
            Intent().setClassName("com.android.settings", "com.android.settings.Settings\$NavigationModeSettingsActivity"),
            Intent("android.settings.NAVIGATION_MODE_SETTINGS"),
            Intent(Settings.ACTION_DISPLAY_SETTINGS),
        )
        for (i in tries) try { startActivity(i); return } catch (_: Exception) {}
    }

    private fun Page.controlCenterPage() {
        val ids = Controls.selected(this@SettingsActivity)
        text("Tippe auf ⊖, um ein Steuerelement zu entfernen, oder auf ⊕, um es hinzuzufügen. Im Kontrollzentrum geht das auch über „+“ oben links.")
        group(footer = "Oben rechts am Bildschirmrand nach unten ziehen öffnet das Kontrollzentrum.") {
            toggle("Zugriff in Apps", key = "edge_strips", def = true, sub = if (EdgeService.enabled(this@SettingsActivity)) null else "Glas-Bedienungshilfe ist aus")
        }
        group("Enthaltene Steuerelemente") {
            ids.forEachIndexed { i, id ->
                val c = Controls.byId(id) ?: return@forEachIndexed
                custom(controlRow(c, minus = true, up = i > 0) { action ->
                    if (action == "up") { ids.removeAt(i); ids.add(i - 1, id) } else ids.remove(id)
                    Controls.save(this@SettingsActivity, ids); rebuild(entry)
                })
            }
        }
        group("Weitere Steuerelemente") {
            Controls.ALL.filter { it.id !in ids }.forEach { c ->
                custom(controlRow(c, minus = false, up = false) { ids += c.id; Controls.save(this@SettingsActivity, ids); rebuild(entry) })
            }
        }
        group { action("Standard wiederherstellen", center = true) {
            Controls.save(this@SettingsActivity, Controls.DEFAULT); rebuild(entry) } }
    }

    private fun controlRow(c: Control, minus: Boolean, up: Boolean, act: (String) -> Unit): View {
        val r = Ui.hbox(this).apply { setPadding(14.dp, 0, 14.dp, 0); minimumHeight = 46.dp }
        r.addView(TextView(this).apply {
            text = if (minus) "–" else "+"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            background = Ui.round(11f.dp, if (minus) 0xFFFF3B30.toInt() else GREEN)
            setOnClickListener { act("toggle") }
        }, Ui.llp(22.dp, 22.dp, r = 12.dp))
        r.addView(SquircleIcon(this, if (c.onColor != 0 && c.onColor != Color.WHITE) c.onColor else 0xFF8E8E93.toInt(), c.glyph), Ui.llp(30.dp, 30.dp, r = 12.dp))
        r.addView(Ui.text(this, c.name, 17f, TXT), Ui.llp(0, -2, 1f))
        if (up) r.addView(Ui.text(this, "↑", 19f, TXT2).apply { setPadding(12.dp, 6.dp, 4.dp, 6.dp); setOnClickListener { act("up") } })
        return r
    }

    private fun Page.homePage() {
        val cols = prefs.getInt("cols", 4)
        text("Symbolraster", 13f)
        view(segmented(listOf("4 × 6  Groß", "5 × 6  Mehr Apps"), if (cols == 4) 0 else 1) { i ->
            prefs.edit().putInt("cols", if (i == 0) 4 else 5).apply(); rebuild(entry)
        }, Ui.llp(-1, 36.dp, l = 16.dp, r = 16.dp))
        group("Sortieren", "Das Dock bleibt, wie es ist. Danach kannst du alles wie gewohnt wieder verschieben.") {
            nav("Alphabetisch sortieren", 0xFF007AFF.toInt() to "grid") {
                android.app.AlertDialog.Builder(this@SettingsActivity)
                    .setTitle("Alphabetisch sortieren")
                    .setItems(arrayOf("Alle Apps & Ordner (A–Z über alle Seiten)", "Nur den Inhalt der Ordner")) { _, which ->
                        prefs.edit().putString("sort_request", if (which == 0) "all" else "folders").apply()
                        Toast.makeText(this@SettingsActivity, "Sortiert – zum Ansehen zum Home-Bildschirm wechseln", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Abbrechen", null).show()
            }
        }
        group("Neu geladene Apps", "Neue Apps landen sonst nur in der App-Mediathek (ganz nach links wischen).") {
            toggle("Zum Home-Bildschirm hinzufügen", key = "new_apps_home", def = true)
        }
        group("Mitteilungskennzeichen") {
            toggle("Zähler an App-Symbolen", key = "badges", def = true)
        }
        group("Bearbeiten", "Lange auf eine freie Stelle drücken, um Symbole zu verschieben. Ein Symbol auf ein anderes ziehen und kurz halten erstellt einen Ordner.") {
            nav("Hintergrundbild ändern") { wallpaper() }
        }
        group { action("Home-Bildschirm zurücksetzen", 0xFFFF3B30.toInt()) {
            AlertDialog.Builder(this@SettingsActivity, if (dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("Home-Bildschirm zurücksetzen?").setMessage("Ordner und deine Anordnung gehen verloren.")
                .setPositiveButton("Zurücksetzen") { _, _ ->
                    prefs.edit().remove("layout").apply()
                    Toast.makeText(this@SettingsActivity, "Wird neu aufgebaut.", Toast.LENGTH_SHORT).show()
                    finishAffinity(); startActivity(Intent(this@SettingsActivity, LauncherActivity::class.java)) }
                .setNegativeButton("Abbrechen", null).show()
        } }
    }

    private fun Page.accessibilityPage() {
        val on = EdgeService.enabled(this@SettingsActivity)
        group(footer = "Die Glas-Bedienungshilfe legt zwei unsichtbare Streifen an den oberen Rand: links für Mitteilungen, rechts für das Kontrollzentrum. " +
            "Die Mitte bleibt für die Samsung-Leiste frei. Glas liest dabei keine Bildschirminhalte.") {
            perm("Glas-Bedienungshilfe", 0xFF007AFF.toInt() to "person", if (on) "Eingeschaltet" else "Bedienungshilfen → Installierte Apps → Glas", on) {
                sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
            toggle("Ränder oben aktiv", key = "edge_strips", def = true)
        }
        restrictedHint()
        group("Gesten") {
            listOf(
                "Oben links nach unten" to "Mitteilungen",
                "Oben rechts nach unten" to "Kontrollzentrum",
                "Mitte nach unten" to "Suche",
                "Nach rechts wischen" to "Heute-Ansicht",
                "Ganz nach links" to "App-Mediathek",
                "Symbol lang drücken" to "Schnellaktionen",
                "Symbol auf Symbol halten" to "Ordner",
            ).forEach { (a, b) -> nav(a, value = b, click = null) }
        }
        group("System") { nav("Android-Bedienungshilfen") { sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) } }
    }

    private fun Page.privacyPage() {
        text("Glas fragt nur, was eine Funktion wirklich braucht. Alles bleibt auf deinem Handy – nur das Wetter wird mit ungefährem Standort bei Open-Meteo abgefragt.")
        group("Zugriff") {
            perm("Mitteilungen", 0xFFFF3B30.toInt() to "bell", "Mitteilungsfeld, Zähler, Musik", notificationAccess()) { openListenerAccess() }
            perm("Bedienungshilfe", 0xFF007AFF.toInt() to "person", "Ränder, Sperren, Bildschirmfoto", EdgeService.enabled(this@SettingsActivity)) { sys(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        }
        permissionGroup("Funktionen")
        restrictedHint()
        group { nav("App-Berechtigungen in Android") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } }
    }

    private fun Page.generalPage() {
        group {
            nav("Info", value = null) { push("Info") { aboutPage() } }
        }
        group(footer = "Der Standard-Launcher bestimmt, was die Home-Taste öffnet.") {
            perm("Standard-Launcher", null, if (isDefaultHome()) "Glas" else "Ein anderer Launcher", isDefaultHome()) { requestHome() }
            nav("Einrichtung") { push("Einrichtung") { setupPage(false) } }
        }
        group {
            nav("Datum & Uhrzeit") { sys(Settings.ACTION_DATE_SETTINGS) }
            nav("Tastatur") { sys(Settings.ACTION_INPUT_METHOD_SETTINGS) }
            nav("Sprache & Region") { sys(Settings.ACTION_LOCALE_SETTINGS) }
            nav("Speicher") { sys(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) }
        }
        group { nav("Softwareupdate") { sys("android.settings.SYSTEM_UPDATE_SETTINGS", Settings.ACTION_DEVICE_INFO_SETTINGS) } }
    }

    private fun Page.aboutPage() {
        val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        group {
            nav("Name", value = "Glas", click = null)
            nav("Version", value = v, click = null)
            nav("Gerät", value = Build.MODEL, click = null)
            nav("Android", value = Build.VERSION.RELEASE, click = null)
            nav("Apps", value = Apps.list.size.toString(), click = null)
            nav("Steuerelemente", value = Controls.selected(this@SettingsActivity).size.toString(), click = null)
        }
        group { nav("Geräteinfo von Android") { sys(Settings.ACTION_DEVICE_INFO_SETTINGS) } }
        text("Glas ist ein eigenständiges Projekt und steht in keiner Verbindung zu Apple. Symbole und Namen sind eigene Entwürfe.", 13f)
    }

    // ================= Bausteine =================
    private fun segmented(items: List<String>, sel: Int, pick: (Int) -> Unit): View {
        val box = Ui.hbox(this).apply { background = Ui.round(9f.dp, FIELD); setPadding(2.dp, 2.dp, 2.dp, 2.dp) }
        items.forEachIndexed { i, t ->
            box.addView(Ui.text(this, t, 13f, TXT, if (i == sel) 600 else 400).apply {
                gravity = Gravity.CENTER
                if (i == sel) { background = Ui.round(7f.dp, if (dark) 0xFF636366.toInt() else Color.WHITE); elevation = 1f.dp }
                setOnClickListener { if (i != sel) pick(i) }
            }, Ui.llp(0, -1, 1f))
        }
        return box
    }

    @SuppressLint("ViewConstructor")
    private class SquircleIcon(ctx: Context, fill: Int, val glyph: String) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
        override fun onDraw(c: Canvas) {
            val s = width.toFloat()
            c.drawPath(IconFactory.squircle(s), p)
            val g = s * 0.62f
            c.save(); c.translate((s - g) / 2, (s - g) / 2); Glyphs.draw(glyph, c, g, Color.WHITE); c.restore()
        }
    }

    @SuppressLint("ViewConstructor")
    private class Chevron(ctx: Context, ink: Int, val left: Boolean = false) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; style = Paint.Style.STROKE; strokeWidth = 2.2f.dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val i = p.strokeWidth
            val path = android.graphics.Path()
            if (left) { path.moveTo(w - i, i); path.lineTo(i, h / 2); path.lineTo(w - i, h - i) }
            else { path.moveTo(i, i); path.lineTo(w - i, h / 2); path.lineTo(i, h - i) }
            c.drawPath(path, p)
        }
    }

    // ================= Hilfen =================
    private fun sys(vararg actions: String) {
        for (a in actions) try { startActivity(Intent(a)); return } catch (_: Exception) {}
        Toast.makeText(this, "Auf diesem Gerät nicht verfügbar", Toast.LENGTH_SHORT).show()
    }

    private fun pkgOrSys(vararg pkgs: String) {
        val i = pkgs.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
        if (i != null) startActivity(i) else sys(Settings.ACTION_SETTINGS)
    }

    /** Glas-Hintergründe mit Vorschau (hell links, dunkel rechts), dazu eigenes Foto. */
    private fun Page.wallpaperPage() {
        val cur = prefs.getInt("wall_id", -1)
        text("Eigene Glas-Hintergründe, jeweils hell und dunkel. Tippe auf einen, um ihn zu setzen.")
        val grid = android.widget.GridLayout(this@SettingsActivity).apply { columnCount = 2 }
        val w = (resources.displayMetrics.widthPixels - 16.dp * 2 - 12.dp) / 2
        Walls.ALL.forEachIndexed { i, d ->
            val cell = Ui.vbox(this@SettingsActivity).apply { gravity = Gravity.CENTER_HORIZONTAL }
            val pair = Ui.hbox(this@SettingsActivity).apply {
                clipToOutline = true
                background = Ui.round(18f.dp, 0)
                foreground = if (i == cur) android.graphics.drawable.GradientDrawable().apply { cornerRadius = 18f.dp; setStroke(3.dp, BLUE) } else null
            }
            for (dark in listOf(false, true)) pair.addView(android.widget.ImageView(this@SettingsActivity).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setImageBitmap(Walls.render(i, 160, 346, dark))
            }, Ui.llp(0, -1, 1f))
            cell.addView(pair, Ui.llp(w, (w * 1.05f).toInt()))
            cell.addView(Ui.text(this@SettingsActivity, d.name, 14f, if (i == cur) BLUE else TXT, if (i == cur) 600 else 400), Ui.llp(-2, -2, t = 6.dp, b = 14.dp))
            cell.setOnClickListener { askWallTarget(i) }
            grid.addView(cell, android.widget.GridLayout.LayoutParams().apply { width = w; setMargins(0, 0, if (i % 2 == 0) 12.dp else 0, 0) })
        }
        view(grid)
        group(footer = "Ist „Automatisch“ an, wechselt der Hintergrund mit dem Dunkelmodus von Android (z. B. bei Sonnenuntergang).") {
            toggle("Hell/Dunkel automatisch", 0xFF5856D6.toInt() to "contrast", key = "wall_auto", def = true) { Walls.syncDarkMode(this@SettingsActivity) }
        }
        group {
            nav("Eigenes Foto oder Android-Hintergründe", 0xFF32ADE6.toInt() to "photo") {
                prefs.edit().putInt("wall_id", -1).apply(); wallpaper() }
            nav("Sperrbildschirme anpassen", 0xFF5856D6.toInt() to "lockclosed") {
                startActivity(Intent(this@SettingsActivity, LockGalleryActivity::class.java)) }
        }
    }

    private fun askWallTarget(i: Int) {
        val opts = arrayOf("Sperr- & Home-Bildschirm", "Nur Home-Bildschirm", "Nur Sperrbildschirm")
        android.app.AlertDialog.Builder(this).setTitle(Walls.byIndex(i).name).setItems(opts) { _, which ->
            val target = listOf("both", "home", "lock")[which]
            Toast.makeText(this, "Hintergrund wird gesetzt …", Toast.LENGTH_SHORT).show()
            Thread {
                Walls.apply(applicationContext, i, target)
                // Glas-Sperrbildschirm gleich mit umstellen, damit beide zusammenpassen
                if (target != "home") {
                    val cfg = LockStyles.all(this).firstOrNull { it.type == LockStyles.GLAS && it.colors == i }
                        ?: LockConfig(type = LockStyles.GLAS, colors = i).also { LockStyles.upsert(this, it) }
                    LockStyles.setActive(this, cfg.id)
                }
                runOnUiThread { stack.lastOrNull()?.let { rebuild(it) } }
            }.start()
        }.setNegativeButton("Abbrechen", null).show()
    }

    private fun wallpaper() {
        try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Hintergrundbild")) }
        catch (e: Exception) { sys(Settings.ACTION_DISPLAY_SETTINGS) }
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun btOn() = try { getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true } catch (e: SecurityException) { false }
    private fun dndOn() = getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
    private fun batteryPct(): String {
        val bm = getSystemService(android.os.BatteryManager::class.java)
        return "${bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)} %"
    }

    private fun missingSetup(): Int = listOf(isDefaultHome(), notificationAccess(), EdgeService.enabled(this)).count { !it }

    private fun isDefaultHome(): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
    }

    private fun requestHome() {
        val rm = getSystemService(RoleManager::class.java)
        if (rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
            try { startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 9); return } catch (_: Exception) {}
        }
        sys(Settings.ACTION_HOME_SETTINGS)
    }

    private fun notificationAccess(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    }
}
