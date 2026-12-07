package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.WallpaperManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.Toast

/** Der Home-Bildschirm. */
class LauncherActivity : Activity() {
    lateinit var root: Root
    lateinit var homeContent: FrameLayout
    lateinit var pager: Pager
    lateinit var dock: FrameLayout
    lateinit var dockCells: CellLayout
    lateinit var dots: PageDots
    lateinit var today: TodayView
    lateinit var library: AppLibraryView
    private lateinit var editBar: FrameLayout
    val homeCells = mutableListOf<CellLayout>()
    var layout = HomeLayout(); private set
    private var layoutReady = false
    val drag = DragController(this)
    val menus = Menus(this)
    var editMode = false; private set
    private var folderView: FolderOverlay? = null
    val folderOpen get() = folderView != null
    lateinit var prefs: SharedPreferences
    var cols = 4; val rows = 6
    val cap get() = cols * rows
    var iconSize = 60.dp
    var showBadges = true
    var insetTop = 0; var insetBottom = 0
    private val appsListener = { onAppsChanged() }
    private val badgeListener = { refreshIcons() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        prefs = getSharedPreferences("launcher", MODE_PRIVATE)
        readSettings()

        root = Root()
        homeContent = FrameLayout(this)
        pager = Pager(this)
        today = TodayView(this)
        library = AppLibraryView(this)
        dock = FrameLayout(this).apply { background = Ui.glass(34f.dp, 0x40FFFFFF, 0x59FFFFFF) }
        dockCells = CellLayout(this, 4, 1, IconView.Place.DOCK)
        dock.addView(dockCells, Ui.flp(-1, -1))
        dots = PageDots(this).apply { setOnClickListener { openSpotlight() } }
        editBar = buildEditBar()

        homeContent.addView(pager, Ui.flp(-1, -1))
        homeContent.addView(dots, Ui.flp(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        homeContent.addView(dock, Ui.flp(-1, 92.dp, Gravity.BOTTOM))
        root.addView(homeContent, Ui.flp(-1, -1))
        root.addView(editBar, Ui.flp(-1, -2, Gravity.TOP))
        setContentView(root)

        pager.canSwipeDown = { p -> !editMode && !drag.active && p in 1..layout.pages.size }
        pager.onSwipeDown = { x, y -> onSwipeDown(x, y) }
        pager.onScroll = { pos -> onPagerScroll(pos) }
        pager.onPage = { p -> if (p == 0) today.refresh() }

        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            insetTop = b.top; insetBottom = b.bottom
            applyInsets(); ins
        }

        Apps.listeners += appsListener
        Apps.badgeListeners += badgeListener
        if (Apps.loaded) onAppsChanged()
        if (!prefs.getBoolean("welcomed", false)) {
            prefs.edit().putBoolean("welcomed", true).apply()
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("welcome", true))
        }
    }

    override fun onDestroy() {
        Apps.listeners -= appsListener
        Apps.badgeListeners -= badgeListener
        super.onDestroy()
    }

    fun readSettings() {
        cols = prefs.getInt("cols", 4)
        showBadges = prefs.getBoolean("badges", true)
    }

    override fun onStart() { super.onStart(); today.startWidgets() }
    override fun onStop() { super.onStop(); today.stopWidgets() }

    private var resumed = false
    override fun onPause() { super.onPause(); resumed = false }

    override fun onResume() {
        super.onResume()
        resumed = true
        invalidateAll(root)
        val oldCols = cols
        readSettings()
        if (oldCols != cols && layoutReady) { homeCells.clear(); applyInsets(); layout.clean(cap); rebuildPages(); save() }
        today.refresh()
        refreshIcons()
        if (layoutReady) applyPendingSort()
        Walls.syncDarkMode(this)
    }

    /** Wunsch aus den Einstellungen: „Alphabetisch sortieren“. */
    private fun applyPendingSort() {
        val mode = prefs.getString("sort_request", null) ?: return
        prefs.edit().remove("sort_request").apply()
        layout.sortAlphabetically({ k -> Apps[k]?.label ?: k }, cap, all = mode == "all")
        closeFolder()
        rebuildPages(); save()
        pager.snapTo(1, false)
    }

    /** Glas-Deckkraft kann sich in den Einstellungen geändert haben → alles neu zeichnen. */
    private fun invalidateAll(v: View) {
        v.invalidate()
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) invalidateAll(v.getChildAt(i))
    }

    // ---------- Aufbau ----------
    private fun applyInsets() {
        val w = resources.displayMetrics.widthPixels
        val dockBottom = insetBottom + 10.dp
        (dock.layoutParams as FrameLayout.LayoutParams).setMargins(10.dp, 0, 10.dp, dockBottom)
        (dots.layoutParams as FrameLayout.LayoutParams).bottomMargin = dockBottom + 92.dp + 12.dp
        (editBar.layoutParams as FrameLayout.LayoutParams).topMargin = insetTop + 4.dp
        val cellW = (w - 16.dp) / cols
        iconSize = minOf((cellW * 0.72f).toInt(), 62.dp)
        homeCells.forEach { applyCellMargins(it) }
        today.setInsets(insetTop, insetBottom); library.setInsets(insetTop, insetBottom)
        root.requestLayout()
    }

    private fun applyCellMargins(c: CellLayout) {
        val lp = (c.layoutParams as? FrameLayout.LayoutParams) ?: return
        lp.setMargins(8.dp, insetTop + 16.dp, 8.dp, insetBottom + 10.dp + 92.dp + 12.dp + 28.dp + 10.dp)
    }

    private fun wrap(c: CellLayout): FrameLayout {
        (c.parent as? FrameLayout)?.let { return it }
        return FrameLayout(this).apply { addView(c, Ui.flp(-1, -1)); applyCellMargins(c) }
    }

    fun rebuildPages() {
        while (homeCells.size < layout.pages.size) homeCells += CellLayout(this, cols, rows, IconView.Place.HOME)
        while (homeCells.size > layout.pages.size) homeCells.removeAt(homeCells.size - 1)
        val page = pager.page
        pager.removeAllViews()
        pager.addView(today)
        homeCells.forEach { pager.addView(wrap(it)) }
        pager.addView(library)
        refreshHome(false)
        if (page == 0 && !layoutReady) pager.snapTo(1, false)
        else pager.snapTo(page.coerceIn(0, layout.pages.size + 1), false)
        dots.count = layout.pages.size
        try {
            WallpaperManager.getInstance(this).setWallpaperOffsetSteps(1f / maxOf(1, pager.childCount - 1), 0f)
        } catch (_: Exception) {}
    }

    fun refreshHome(animate: Boolean) {
        if (homeCells.size != layout.pages.size) { rebuildPages(); return }
        layout.pages.forEachIndexed { i, p -> homeCells[i].setItems(p) }
        dockCells.setItems(layout.dock)
        dots.count = layout.pages.size
    }

    fun refreshIcons() {
        homeCells.forEach { it.refresh() }; dockCells.refresh(); folderView?.refreshIcons()
    }

    private fun onAppsChanged() {
        if (!layoutReady) {
            layout = prefs.getString("layout", null)?.let { HomeLayout.fromJson(it) } ?: defaultLayout()
        }
        layout.sync(Apps.map.keys, cap, prefs.getBoolean("new_apps_home", true))
        if (editMode) layout.clean(cap, keepTrailingEmpty = true)
        rebuildPages()
        layoutReady = true
        save()
        library.refresh()
        today.refresh()
        folderView?.refresh()
        applyPendingSort()
    }

    fun save() { if (layoutReady || layout.known.isNotEmpty()) prefs.edit().putString("layout", layout.toJson()).apply() }

    /** Startaufstellung wie beim neuen iPhone: Dock + wichtigste Apps auf Seite 1, Rest dahinter. */
    private fun defaultLayout(): HomeLayout {
        val me = Process.myUserHandle()
        val used = mutableSetOf<String>()
        fun byPkg(pkg: String?) = pkg?.let { p -> Apps.list.firstOrNull { it.pkg == p && it.user == me }?.key }?.takeIf { it !in used }
        fun byIntent(i: Intent) = byPkg(packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName)
        fun cat(c: String) = byIntent(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, c))
        fun take(k: String?) = k?.also { used += it }

        val dock = listOfNotNull(
            take(byIntent(Intent(Intent.ACTION_DIAL))),
            take(byIntent(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")))),
            take(byIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")))),
            take(byIntent(Intent(MediaStore.ACTION_IMAGE_CAPTURE))),
        ).map { AppItem(it) }.toMutableList<Item>()
        val first = listOfNotNull(
            take(cat(Intent.CATEGORY_APP_CALENDAR)), take(cat(Intent.CATEGORY_APP_GALLERY)),
            take(byIntent(Intent(AlarmClock.ACTION_SHOW_ALARMS))), take(byPkg("com.sec.android.daemonapp")),
            take(cat(Intent.CATEGORY_APP_EMAIL)), take(byPkg("com.samsung.android.app.notes")),
            take(cat(Intent.CATEGORY_APP_MAPS)), take(cat(Intent.CATEGORY_APP_MUSIC)),
            take(byPkg("com.android.vending")), take(cat(Intent.CATEGORY_APP_CONTACTS)),
            take(cat(Intent.CATEGORY_APP_CALCULATOR)), take(byPkg("com.sec.android.app.myfiles")),
            take(byPkg("com.anthropic.claude")), take(byPkg("com.google.android.youtube")),
            take(byIntent(Intent(Settings.ACTION_SETTINGS))),
        )
        val pages = mutableListOf(first.map { AppItem(it) as Item }.toMutableList())
        for (a in Apps.list) if (a.key !in used) pages.last().add(AppItem(a.key))
        return HomeLayout(pages, dock, Apps.map.keys.toMutableSet()).also { it.cascade(cap) }
    }

    private fun buildEditBar(): FrameLayout {
        fun pill(text: String, glyph: String?, onClick: () -> Unit) = Ui.hbox(this).apply {
            background = Ui.glass(18f.dp, 0x55FFFFFF, 0x66FFFFFF)
            setPadding(14.dp, 0, 14.dp, 0)
            if (glyph != null) addView(GlyphView(this@LauncherActivity, glyph, Color.WHITE), Ui.llp(16.dp, 16.dp, r = 6.dp))
            addView(Ui.text(this@LauncherActivity, text, 15f, weight = 600))
            setOnClickListener { onClick() }
            Ui.pressable(this)
        }
        return FrameLayout(this).apply {
            visibility = View.GONE
            addView(pill("Widget", "plus") { setEdit(false); pager.snapTo(0); today.pickWidget() },
                Ui.flp(-2, 36.dp, Gravity.START or Gravity.CENTER_VERTICAL, 14.dp))
            addView(pill("Anpassen", "gear") { startActivity(Intent(this@LauncherActivity, SettingsActivity::class.java)) },
                Ui.flp(-2, 36.dp, Gravity.CENTER))
            addView(pill("Fertig", null) { setEdit(false) }, Ui.flp(-2, 36.dp, Gravity.END or Gravity.CENTER_VERTICAL, r = 14.dp))
        }
    }

    // ---------- Seiten & Gesten ----------
    private fun onPagerScroll(pos: Float) {
        val n = layout.pages.size
        val vis = when {
            pos < 1f -> pos.coerceIn(0f, 1f)
            pos > n -> (1f - (pos - n)).coerceIn(0f, 1f)
            else -> 1f
        }
        dock.alpha = vis; dock.translationY = (1 - vis) * 60.dp
        dots.alpha = vis; dots.position = pos - 1
        dock.visibility = if (vis == 0f) View.INVISIBLE else View.VISIBLE
        try {
            val wm = WallpaperManager.getInstance(this)
            if (root.windowToken != null) wm.setWallpaperOffsets(root.windowToken, (pos / maxOf(1, pager.childCount - 1)).coerceIn(0f, 1f), 0.5f)
        } catch (_: Exception) {}
    }

    fun currentHomeIndex(): Int? = (pager.page - 1).takeIf { it in layout.pages.indices }

    fun flipWhileDragging(side: Int) {
        val target = pager.page + side
        if (target < 1) return
        if (target > layout.pages.size) {
            if (layout.pages.last().isEmpty()) return
            layout.pages.add(mutableListOf()); rebuildPages()
        }
        pager.snapTo(target)
    }

    private fun onSwipeDown(x: Float, y: Float) {
        if (y < root.height * 0.2f) {
            if (x > root.width / 2f) openControlCenter() else expandNotifications()
        } else openSpotlight()
    }

    fun openSpotlight() = startActivity(Intent(this, SpotlightActivity::class.java),
        ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())

    private fun openControlCenter() = startActivity(Intent(this, ControlCenterActivity::class.java),
        ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())

    /** Eigenes Mitteilungsfeld; ohne Mitteilungszugriff die Samsung-Leiste. */
    @SuppressLint("WrongConstant")
    private fun expandNotifications() {
        if (BadgeService.connected) {
            startActivity(Intent(this, NotificationCenterActivity::class.java), ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())
            return
        }
        try {
            val sb = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sb)
        } catch (e: Exception) {
            startActivity(Intent(this, NotificationCenterActivity::class.java))
        }
    }

    // ---------- Bearbeiten ----------
    fun setEdit(on: Boolean) {
        if (editMode == on) return
        editMode = on
        if (on) {
            root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (layout.pages.last().isNotEmpty()) layout.pages.add(mutableListOf())
            editBar.visibility = View.VISIBLE; editBar.alpha = 0f; editBar.animate().alpha(1f).setDuration(200).start()
        } else {
            layout.clean(cap)
            editBar.animate().alpha(0f).setDuration(150).withEndAction { editBar.visibility = View.GONE }.start()
            save()
        }
        refreshHome(false)
        refreshIcons()
        today.setEditing(on)
    }

    fun onEmptyLongPress() = setEdit(true)
    fun onEmptyTap() { if (editMode) setEdit(false) }

    fun removeItem(item: Item, keepAppsOnHome: Boolean) {
        val c = layout.containerOf(item) ?: return
        val pos = c.indexOfFirst { it === item }
        c.removeAt(pos)
        if (item is FolderItem && keepAppsOnHome) c.addAll(pos, item.apps.map { AppItem(it) })
        layout.clean(cap, keepTrailingEmpty = editMode)
        refreshHome(true); save()
    }

    fun addToHome(key: String) {
        if (layout.onHome(key)) return
        val page = layout.pages.indexOfFirst { it.size < cap }.takeIf { it >= 0 } ?: run { layout.pages.add(mutableListOf()); layout.pages.size - 1 }
        layout.pages[page].add(AppItem(key))
        refreshHome(false); save()
        Toast.makeText(this, "Zum Home-Bildschirm hinzugefügt (Seite ${page + 1})", Toast.LENGTH_SHORT).show()
    }

    fun folderName(a: String, b: String): String {
        val ca = AppLibraryView.categoryOf(Apps[a]); val cb = AppLibraryView.categoryOf(Apps[b])
        return if (ca == cb && ca != AppLibraryView.OTHER) ca else "Ordner"
    }

    fun findIconView(item: Item): IconView? =
        dockCells.viewFor(item.id) ?: homeCells.firstNotNullOfOrNull { it.viewFor(item.id) }

    // ---------- Ordner ----------
    fun openFolder(v: IconView) {
        val f = v.item as? FolderItem ?: return
        showOverlay(FolderOverlay(this, f, f.name, { f.apps.toList() }, v))
    }

    fun openCategory(title: String, keys: List<String>) = showOverlay(FolderOverlay(this, null, title, { keys }, null))

    private fun showOverlay(o: FolderOverlay) {
        closeFolder()
        folderView = o
        menus.blurHome(true)
        root.addView(o, Ui.flp(-1, -1))
        o.animateIn()
    }

    fun closeFolder() {
        val f = folderView ?: return
        folderView = null
        f.animate().alpha(0f).setDuration(160).withEndAction { root.removeView(f) }.start()
        menus.blurHome(false)
        refreshHome(false); save()
    }

    fun refreshFolder() = folderView?.refresh()

    // ---------- System ----------
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME) && resumed) goHome()
    }

    private fun goHome() {
        menus.dismiss()
        when {
            folderOpen -> closeFolder()
            editMode -> setEdit(false)
            library.searching -> library.exitSearch()
            else -> pager.snapTo(1)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goHome()

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        today.onResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        today.refresh()
    }

    inner class Root : FrameLayout(this@LauncherActivity) {
        override fun onInterceptTouchEvent(e: MotionEvent) = drag.active || super.onInterceptTouchEvent(e)

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (drag.active) { drag.onTouch(e); return true }
            return super.onTouchEvent(e)
        }
    }
}
