package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/** Verkleinerte (scale < 1) oder volle Vorschau eines Sperrbildschirms. */
@SuppressLint("ViewConstructor")
class LockPreviewView(ctx: Context, var cfg: LockConfig, private val scale: Float) : FrameLayout(ctx) {
    val bg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    val date: TextClock = TextClock(ctx).apply {
        format24Hour = "EEEE, d. MMMM"; format12Hour = format24Hour; textSize = 19f * scale; gravity = Gravity.CENTER
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
    }
    val clock: TextClock = TextClock(ctx).apply {
        format24Hour = "H:mm"; format12Hour = "h:mm"; textSize = 112f * scale; gravity = Gravity.CENTER; includeFontPadding = false
    }

    init {
        clipToOutline = true
        addView(bg, LayoutParams(-1, -1))
        addView(View(ctx).apply { setBackgroundColor(0x22000000) }, LayoutParams(-1, -1))
        val col = Ui.vbox(ctx).apply { gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(GlyphView(ctx, "lockclosed", Color.WHITE), Ui.llp((22 * scale).toInt().dp, (22 * scale).toInt().dp, b = (10 * scale).toInt().dp))
        col.addView(date, Ui.llp(-1, -2))
        col.addView(clock, Ui.llp(-1, -2))
        addView(col, LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = (52 * scale).toInt().dp })
        bind(cfg, "show")
    }

    fun bind(c: LockConfig, event: String) {
        cfg = c
        when (c.type) {
            LockStyles.COLOR -> { bg.setImageDrawable(null); bg.background = LockStyles.gradient(c.colors) }
            LockStyles.GLAS -> { bg.background = null; bg.setImageBitmap(Walls.render(c.colors, 360, 780, Walls.isDark(context))) }
            LockStyles.PHOTO, LockStyles.SHUFFLE -> {
                bg.background = null
                val f = LockStyles.currentImage(context, c, event)
                bg.setImageBitmap(f?.let { LockStyles.decode(it, (resources.displayMetrics.heightPixels * maxOf(scale, 0.5f)).toInt()) })
            }
            else -> { // Android-Hintergrund: im echten Sperrbildschirm scheint er durch; in der Vorschau ein Verlauf
                bg.setImageDrawable(null)
                bg.background = if (scale < 1f || context !is LockScreenActivity) systemPreview() else null
            }
        }
        LockStyles.styleClock(clock, date, c)
    }

    private fun systemPreview(): android.graphics.drawable.Drawable =
        try { android.app.WallpaperManager.getInstance(context).drawable ?: LockStyles.gradient(4) } catch (e: Exception) { LockStyles.gradient(4) }
}

/** Galerie: lang auf den Sperrbildschirm drücken → Sperrbildschirme wählen, anpassen, hinzufügen, löschen. */
class LockGalleryActivity : Activity() {
    private lateinit var strip: LinearLayout
    private lateinit var scroller: HorizontalScrollView
    private lateinit var label: TextView
    private val cards = mutableListOf<Pair<LockConfig, View>>()
    private var cardW = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF0B0B0D.toInt()) }
        setContentView(root)
        val dm = resources.displayMetrics
        cardW = (dm.widthPixels * 0.64f).toInt()
        val cardH = (cardW * dm.heightPixels / dm.widthPixels.toFloat()).toInt()

        val top = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        top.addView(Ui.text(this, "Sperrbildschirm", 17f, weight = 600))
        top.addView(Ui.text(this, "Zum Auswählen tippen · Lang drücken zum Löschen", 13f, Ui.TEXT2), Ui.llp(-2, -2, t = 4.dp))
        root.addView(top, Ui.flp(-1, -2, Gravity.TOP))

        scroller = object : HorizontalScrollView(this) {
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val r = super.onTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) post { snap(0) }
                return r
            }
            override fun fling(v: Int) = snap(v)
            override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); updateLabel() }
        }.apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        strip = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; val side = (dm.widthPixels - cardW) / 2; setPadding(side, 0, side, 0) }
        scroller.addView(strip)
        root.addView(scroller, Ui.flp(-1, cardH + 20.dp, Gravity.CENTER_VERTICAL))
        label = Ui.text(this, "", 15f, Color.WHITE, 600).apply { gravity = Gravity.CENTER }
        label.translationY = cardH / 2f + 34f.dp
        root.addView(label, Ui.flp(-1, -2, Gravity.CENTER_VERTICAL))

        val bottom = Ui.hbox(this).apply { gravity = Gravity.CENTER }
        bottom.addView(Ui.text(this, "Anpassen", 16f, weight = 600).apply {
            gravity = Gravity.CENTER; background = Ui.glass(999f, 0x40FFFFFF, 0x60FFFFFF); setPadding(32.dp, 12.dp, 32.dp, 12.dp)
            setOnClickListener { centered()?.let { edit(it) } }; Ui.pressable(this)
        })
        bottom.addView(FrameLayout(this).apply {
            background = Ui.glassCircle(Ui.BLUE)
            addView(GlyphView(this@LockGalleryActivity, "plus", Color.WHITE), FrameLayout.LayoutParams(20.dp, 20.dp, Gravity.CENTER))
            setOnClickListener { addSheet(root) }; Ui.pressable(this)
        }, Ui.llp(48.dp, 48.dp, l = 18.dp))
        root.addView(bottom, Ui.flp(-1, -2, Gravity.BOTTOM))

        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            (top.layoutParams as FrameLayout.LayoutParams).topMargin = b.top + 16.dp
            (bottom.layoutParams as FrameLayout.LayoutParams).bottomMargin = b.bottom + 28.dp
            top.requestLayout(); ins
        }
        build(cardH)
    }

    override fun onResume() { super.onResume(); if (cards.isNotEmpty()) build(cards[0].second.layoutParams.height) }

    private fun build(cardH: Int) {
        strip.removeAllViews(); cards.clear()
        val activeId = LockStyles.active(this).id
        LockStyles.all(this).forEach { cfg ->
            val v = LockPreviewView(this, cfg, 0.64f).apply {
                background = Ui.round(26f.dp, Color.BLACK)
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                setOnClickListener { LockStyles.setActive(this@LockGalleryActivity, cfg.id); performHapticFeedback(HapticFeedbackConstants.CONFIRM); finish() }
                setOnLongClickListener { askDelete(cfg); true }
            }
            if (cfg.id == activeId) v.foreground = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 26f.dp; setStroke(3.dp, Ui.BLUE) }
            strip.addView(v, Ui.llp(cardW, cardH, l = 8.dp, r = 8.dp))
            cards += cfg to v
        }
        val idx = cards.indexOfFirst { it.first.id == activeId }.coerceAtLeast(0)
        scroller.post { scroller.scrollTo(idx * (cardW + 16.dp), 0); updateLabel() }
    }

    private fun centeredIndex() = ((scroller.scrollX + (cardW + 16.dp) / 2) / (cardW + 16.dp)).coerceIn(0, maxOf(0, cards.size - 1))
    private fun centered() = cards.getOrNull(centeredIndex())?.first
    private fun updateLabel() { label.text = centered()?.let { LockStyles.TYPE_NAMES[it.type] } ?: "" }

    private fun snap(v: Int) {
        val step = cardW + 16.dp
        var i = centeredIndex()
        if (v > 800) i = minOf(cards.size - 1, (scroller.scrollX / step) + 1) else if (v < -800) i = maxOf(0, scroller.scrollX / step)
        scroller.smoothScrollTo(i * step, 0)
    }

    private fun edit(cfg: LockConfig) = startActivity(Intent(this, LockEditorActivity::class.java).putExtra("id", cfg.id))

    private fun askDelete(cfg: LockConfig) {
        if (cards.size <= 1) return Toast.makeText(this, "Mindestens ein Sperrbildschirm muss bleiben", Toast.LENGTH_SHORT).show()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Diesen Sperrbildschirm löschen?")
            .setPositiveButton("Löschen") { _, _ -> LockStyles.delete(this, cfg.id); build(cards[0].second.layoutParams.height) }
            .setNegativeButton("Abbrechen", null).show()
    }

    /** Auswahl für einen neuen Sperrbildschirm (wie die Kacheln beim Hinzufügen). */
    private fun addSheet(root: FrameLayout) {
        val dim = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); isClickable = true }
        val sheet = Ui.vbox(this).apply { background = Ui.glass(30f.dp, 0xF22C2C2E.toInt(), 0x50FFFFFF); setPadding(20.dp, 20.dp, 20.dp, 28.dp); isClickable = true }
        sheet.addView(Ui.text(this, "Neuer Sperrbildschirm", 20f, weight = 700), Ui.llp(-2, -2, b = 18.dp))
        val row = Ui.hbox(this)
        listOf(Triple(LockStyles.PHOTO, "photo", 0xFF0A84FF.toInt()), Triple(LockStyles.SHUFFLE, "rotate", 0xFFFF9F0A.toInt()),
            Triple(LockStyles.GLAS, "photo", 0xFF30B0C7.toInt()),
            Triple(LockStyles.COLOR, "contrast", 0xFFBF5AF2.toInt()), Triple(LockStyles.SYSTEM, "grid", 0xFF8E8E93.toInt())).forEach { (type, glyph, color) ->
            val col = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(FrameLayout(this).apply {
                background = Ui.glassCircle(color)
                addView(GlyphView(this@LockGalleryActivity, glyph, Color.WHITE), FrameLayout.LayoutParams(26.dp, 26.dp, Gravity.CENTER))
            }, Ui.llp(60.dp, 60.dp))
            col.addView(Ui.text(this, LockStyles.TYPE_NAMES.getValue(type).replace("Android-", "Android-\n"), 12f, Color.WHITE).apply { gravity = Gravity.CENTER }, Ui.llp(-2, -2, t = 8.dp))
            col.setOnClickListener {
                root.removeView(dim)
                startActivity(Intent(this, LockEditorActivity::class.java).putExtra("new", type))
            }
            row.addView(col, Ui.llp(0, -2, 1f))
        }
        sheet.addView(row)
        dim.setOnClickListener { root.removeView(dim) }
        dim.addView(sheet, Ui.flp(-1, -2, Gravity.BOTTOM, l = 8.dp, r = 8.dp, b = 8.dp))
        root.addView(dim, FrameLayout.LayoutParams(-1, -1))
        sheet.translationY = 400f.dp; sheet.animate().translationY(0f).setDuration(260).start()
    }
}

/** Editor: Hintergrund (Foto, Fotoshuffle, Farbe), Uhr-Schrift und -Farbe; „Fertig“ fragt nach Hintergrundpaar. */
class LockEditorActivity : Activity() {
    private lateinit var cfg: LockConfig
    private var isNew = false
    private lateinit var preview: LockPreviewView
    private lateinit var panel: LinearLayout
    private lateinit var root: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        val newType = intent.getStringExtra("new")
        isNew = newType != null
        cfg = if (isNew) LockConfig(type = newType!!) else LockStyles.all(this).firstOrNull { it.id == intent.getStringExtra("id") } ?: LockStyles.active(this)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = LockPreviewView(this, cfg, 1f)
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        // Uhr antippen → Schrift & Farbe
        preview.clock.setOnClickListener { showPanel("style") }
        preview.clock.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 16f.dp; setStroke(1.dp, 0x66FFFFFF) }

        val topBar = FrameLayout(this)
        topBar.addView(pill("Abbrechen") { finish() }, Ui.flp(-2, -2, Gravity.START))
        topBar.addView(pill("Fertig", Ui.BLUE) { done() }, Ui.flp(-2, -2, Gravity.END))
        root.addView(topBar, Ui.flp(-1, -2, Gravity.TOP, l = 16.dp, r = 16.dp))

        panel = Ui.vbox(this).apply { background = Ui.glass(30f.dp, 0xE62C2C2E.toInt(), 0x50FFFFFF); setPadding(18.dp, 16.dp, 18.dp, 18.dp); isClickable = true }
        root.addView(panel, Ui.flp(-1, -2, Gravity.BOTTOM, l = 8.dp, r = 8.dp))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            (topBar.layoutParams as FrameLayout.LayoutParams).topMargin = b.top + 8.dp
            (panel.layoutParams as FrameLayout.LayoutParams).bottomMargin = b.bottom + 8.dp
            topBar.requestLayout(); ins
        }
        showPanel("background")
        if (isNew && (cfg.type == LockStyles.PHOTO || cfg.type == LockStyles.SHUFFLE)) pick()
    }

    private fun pill(t: String, color: Int = 0x40FFFFFF, click: () -> Unit) = Ui.text(this, t, 16f, weight = 600).apply {
        setPadding(18.dp, 9.dp, 18.dp, 9.dp); background = Ui.glass(999f, color, 0x60FFFFFF); setOnClickListener { click() }; Ui.pressable(this)
    }

    private fun refresh() = preview.bind(cfg, "show")

    private fun chipRow(): LinearLayout = Ui.hbox(this)

    private fun showPanel(which: String) {
        panel.removeAllViews()
        fun title(t: String) = panel.addView(Ui.text(this, t, 13f, Ui.TEXT2, 600), Ui.llp(-2, -2, b = 10.dp))
        if (which == "style") {
            title("SCHRIFT")
            val fonts = Ui.hbox(this)
            LockStyles.FONTS.keys.forEach { f ->
                fonts.addView(Ui.vbox(this).apply {
                    gravity = Gravity.CENTER
                    background = Ui.round(14f.dp, if (f == cfg.font) 0x55FFFFFF else 0x22FFFFFF)
                    addView(TextView(this@LockEditorActivity).apply { text = "12"; textSize = 24f; setTextColor(Color.WHITE); typeface = LockStyles.typeface(f); gravity = Gravity.CENTER })
                    addView(Ui.text(this@LockEditorActivity, LockStyles.FONT_NAMES[f] ?: f, 10f, Ui.TEXT2).apply { gravity = Gravity.CENTER })
                    setOnClickListener { cfg.font = f; refresh(); showPanel("style") }
                }, Ui.llp(0, 64.dp, 1f, l = 3.dp, r = 3.dp))
            }
            panel.addView(fonts, Ui.llp(-1, -2))
            title(""); title("FARBE")
            val colors = Ui.hbox(this)
            LockStyles.CLOCK_COLORS.forEach { c ->
                colors.addView(View(this).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c)
                        setStroke(if (c == cfg.clockColor) 3.dp else 1.dp, if (c == cfg.clockColor) Ui.BLUE else 0x66FFFFFF)
                    }
                    contentDescription = if (c == LockStyles.GLASS_INK) "Glas" else null
                    setOnClickListener { cfg.clockColor = c; refresh(); showPanel("style") }
                }, Ui.llp(28.dp, 28.dp, r = 8.dp))
            }
            panel.addView(colors)
            panel.addView(Ui.text(this, "Zweite Farbe = Glas (durchscheinend)", 11f, Ui.TEXT2), Ui.llp(-2, -2, t = 6.dp))
            panel.addView(pill("Zurück zum Hintergrund") { showPanel("background") }, Ui.llp(-2, -2, t = 12.dp))
            return
        }
        // Hintergrund
        when (cfg.type) {
            LockStyles.PHOTO -> { title("FOTO"); panel.addView(pill("Anderes Foto wählen") { pick() }) }
            LockStyles.SHUFFLE -> {
                title("FOTOSHUFFLE · ${cfg.images.size} FOTOS")
                panel.addView(pill("Fotos auswählen") { pick() })
                title(""); title("WECHSELN")
                val seg = Ui.hbox(this).apply { background = Ui.round(10f.dp, 0x33FFFFFF); setPadding(2.dp, 2.dp, 2.dp, 2.dp) }
                listOf("wake" to "Beim Einschalten", "tap" to "Beim Tippen", "hour" to "Stündlich", "day" to "Täglich").forEach { (k, n) ->
                    seg.addView(Ui.text(this, n, 11f, Color.WHITE, if (k == cfg.shuffle) 600 else 400).apply {
                        gravity = Gravity.CENTER; setPadding(2.dp, 8.dp, 2.dp, 8.dp)
                        if (k == cfg.shuffle) background = Ui.round(8f.dp, 0x66FFFFFF)
                        setOnClickListener { cfg.shuffle = k; showPanel("background") }
                    }, Ui.llp(0, -2, 1f))
                }
                panel.addView(seg, Ui.llp(-1, -2))
            }
            LockStyles.COLOR -> {
                title("FARBVERLAUF")
                val row = Ui.hbox(this)
                LockStyles.GRADIENTS.indices.forEach { i ->
                    row.addView(View(this).apply {
                        background = LockStyles.gradient(i).apply { shape = android.graphics.drawable.GradientDrawable.OVAL
                            if (i == cfg.colors) setStroke(3.dp, Color.WHITE) }
                        setOnClickListener { cfg.colors = i; refresh(); showPanel("background") }
                    }, Ui.llp(40.dp, 40.dp, r = 10.dp))
                }
                panel.addView(row)
            }
            LockStyles.GLAS -> {
                title("GLAS-HINTERGRUND · " + Walls.byIndex(cfg.colors).name.uppercase())
                val row = Ui.hbox(this)
                Walls.ALL.indices.forEach { i ->
                    row.addView(android.widget.ImageView(this).apply {
                        setImageBitmap(Walls.render(i, 120, 260, Walls.isDark(this@LockEditorActivity)))
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        background = Ui.round(10f.dp, 0)
                        foreground = if (i == cfg.colors) android.graphics.drawable.GradientDrawable().apply { cornerRadius = 10f.dp; setStroke(3.dp, Color.WHITE) } else null
                        setOnClickListener { cfg.colors = i; refresh(); showPanel("background") }
                    }, Ui.llp(0, 96.dp, 1f, r = 6.dp))
                }
                panel.addView(row, Ui.llp(-1, -2))
                panel.addView(Ui.text(this, "Hell oder dunkel – passend zum Dunkelmodus.", 12f, Ui.TEXT2), Ui.llp(-2, -2, t = 8.dp))
            }
            else -> { title("ANDROID-HINTERGRUND"); panel.addView(Ui.text(this, "Zeigt dein normales Hintergrundbild.", 14f, Color.WHITE)) }
        }
        panel.addView(Ui.text(this, "Tippe auf die Uhr, um Schrift und Farbe zu ändern.", 12f, Ui.TEXT2), Ui.llp(-2, -2, t = 14.dp))
    }

    private fun pick() {
        val multi = cfg.type == LockStyles.SHUFFLE
        val i = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).apply {
            if (multi) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, minOf(50, MediaStore.getPickImagesMaxLimit()))
        } else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multi)
        try { startActivityForResult(i, 7) } catch (e: Exception) { Toast.makeText(this, "Keine Fotoauswahl gefunden", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 7) return
        val uris = buildList {
            data?.clipData?.let { cd -> for (k in 0 until cd.itemCount) add(cd.getItemAt(k).uri) }
            if (isEmpty()) data?.data?.let { add(it) }
        }
        if (uris.isEmpty()) { if (cfg.images.isEmpty()) finish(); return }
        Toast.makeText(this, if (uris.size > 1) "${uris.size} Fotos werden übernommen …" else "Foto wird übernommen …", Toast.LENGTH_SHORT).show()
        Thread {
            val names = uris.mapNotNull { LockStyles.import(this, it) }
            runOnUiThread {
                if (names.isEmpty()) { Toast.makeText(this, "Foto konnte nicht geladen werden", Toast.LENGTH_SHORT).show(); return@runOnUiThread }
                cfg.images = names.toMutableList(); cfg.index = 0
                refresh(); showPanel("background")
            }
        }.start()
    }

    private fun done() {
        if ((cfg.type == LockStyles.PHOTO || cfg.type == LockStyles.SHUFFLE) && cfg.images.isEmpty()) return pick()
        fun save(pair: Boolean?) {
            LockStyles.upsert(this, cfg); LockStyles.setActive(this, cfg.id)
            if (pair != null) Thread { LockStyles.applySystemWallpaper(applicationContext, cfg, pair) }.start()
            finish()
        }
        if (cfg.type == LockStyles.SYSTEM) return save(null)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Hintergrund festlegen")
            .setItems(arrayOf("Als Hintergrundpaar festlegen (Sperr- & Startbildschirm)", "Nur für den Sperrbildschirm")) { _, w -> save(w == 0) }
            .setNegativeButton("Abbrechen", null).show()
    }
}
