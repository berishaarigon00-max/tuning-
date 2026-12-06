package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Kontrollzentrum im Flüssigglas-Stil: runde Schalter, Kapsel-Regler, frei anpassbar. */
class ControlCenterActivity : Activity() {
    private lateinit var scroll: ScrollView
    private lateinit var grid: FrameLayout
    private lateinit var pagesBox: android.widget.LinearLayout
    private lateinit var indicator: android.widget.LinearLayout
    private val pageUpdaters = mutableListOf<() -> Unit>()
    private val updaters = mutableListOf<() -> Unit>()
    private var media: MediaController? = null
    private var editing = false
    private var downY = 0f

    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id == Controls.torchId) { Controls.torchOn = enabled; update() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Glass.blurWindow(this, 0.5f)
        val screenH = resources.displayMetrics.heightPixels
        scroll = object : ScrollView(this) {
            private var flung = false
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) downY = e.rawY
                return super.onInterceptTouchEvent(e)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                // Auf der letzten Seite nach oben wischen → schließen
                if (e.actionMasked == MotionEvent.ACTION_UP && !canScrollVertically(1) && downY - e.rawY > 120.dp && !editing) { finish(); return true }
                if (e.actionMasked == MotionEvent.ACTION_DOWN) flung = false
                val r = super.onTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) post { if (!flung) snap(0) }
                return r
            }
            override fun fling(velocityY: Int) {
                flung = true
                // innerhalb einer langen ersten Seite normal scrollen, sonst seitenweise einrasten
                val tops = pageTops()
                val firstEnd = tops.getOrElse(1) { 0 } - height
                if (scrollY < firstEnd - 10 && velocityY > 0 || scrollY in 1 until firstEnd && velocityY < 0 && scrollY > 10) super.fling(velocityY)
                else snap(velocityY)
            }
            fun snap(v: Int) {
                val tops = pageTops()
                val firstEnd = tops.getOrElse(1) { 0 } - height
                if (v == 0 && scrollY in 1 until firstEnd) return
                val cur = tops.indexOfLast { it <= scrollY + height / 2 }.coerceAtLeast(0)
                val target = when {
                    v > 1500 -> tops.indexOfFirst { it > scrollY }.takeIf { it >= 0 } ?: cur
                    v < -1500 -> tops.indexOfLast { it < scrollY }.takeIf { it >= 0 } ?: cur
                    else -> cur
                }
                smoothScrollTo(0, tops[target])
            }
            override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); updateIndicator() }
        }.apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        pagesBox = Ui.vbox(this)
        grid = FrameLayout(this).apply { minimumHeight = screenH }
        grid.setOnClickListener { if (editing) setEditing(false) else finish() }
        pagesBox.addView(grid, android.widget.LinearLayout.LayoutParams(-1, -2))
        pagesBox.addView(musicPage().apply { minimumHeight = screenH; setOnClickListener { finish() } }, android.widget.LinearLayout.LayoutParams(-1, -2))
        pagesBox.addView(connectionsPage().apply { minimumHeight = screenH; setOnClickListener { finish() } }, android.widget.LinearLayout.LayoutParams(-1, -2))
        scroll.addView(pagesBox, FrameLayout.LayoutParams(-1, -2))
        val frame = FrameLayout(this)
        frame.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        indicator = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        listOf("grid", "play", "wifi").forEachIndexed { i, g ->
            indicator.addView(GlyphView(this, g, Color.WHITE).apply {
                setOnClickListener { scroll.smoothScrollTo(0, pageTops()[i]) }
                setPadding(2.dp, 2.dp, 2.dp, 2.dp)
            }, Ui.llp(14.dp, 14.dp, t = 9.dp, b = 9.dp))
        }
        frame.addView(indicator, Ui.flp(18.dp, -2, Gravity.END or Gravity.CENTER_VERTICAL, r = 3.dp))
        setContentView(frame)
        scroll.setOnApplyWindowInsetsListener { _, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars())
            for (i in 0 until pagesBox.childCount) pagesBox.getChildAt(i).setPadding(0, bars.top + 14.dp, 0, bars.bottom + 40.dp)
            ins
        }
        Controls.findTorch(this)
        try { getSystemService(CameraManager::class.java).registerTorchCallback(torchCb, null) } catch (_: Exception) {}
        build()
        grid.alpha = 0f; grid.translationY = (-60).dp.toFloat(); grid.scaleX = 0.94f; grid.scaleY = 0.94f
        grid.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(300)
            .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.9f, 0.3f, 1.05f)).start()
    }

    override fun onResume() { super.onResume(); update() }
    override fun onDestroy() {
        try { getSystemService(CameraManager::class.java).unregisterTorchCallback(torchCb) } catch (_: Exception) {}
        super.onDestroy()
    }
    override fun onBackPressed() { if (editing) setEditing(false) else finish() }
    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        else @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
    }

    private fun update() { updaters.forEach { it() }; pageUpdaters.forEach { it() }; updateIndicator() }

    private fun pageTops(): List<Int> = (0 until pagesBox.childCount).map { pagesBox.getChildAt(it).top }

    private fun updateIndicator() {
        if (!::indicator.isInitialized) return
        val tops = pageTops()
        val cur = tops.indexOfLast { it <= scroll.scrollY + scroll.height / 2 }.coerceAtLeast(0)
        for (i in 0 until indicator.childCount) indicator.getChildAt(i).alpha = if (i == cur) 1f else 0.35f
        indicator.visibility = if (editing) View.GONE else View.VISIBLE
    }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    // ---------- Raster: 4 Spalten ----------
    private val pad = 24.dp
    private val gap = 16.dp
    private val top = 56.dp   // Platz für "+" und Ein/Aus-Taste
    private fun unit() = (resources.displayMetrics.widthPixels - 2 * pad - 3 * gap) / 4
    private fun place(v: View, col: Int, row: Int, w: Int = 1, h: Int = 1) {
        val u = unit()
        grid.addView(v, Ui.flp(w * u + (w - 1) * gap, h * u + (h - 1) * gap, l = pad + col * (u + gap), t = top + row * (u + gap)))
    }

    private fun setEditing(on: Boolean) {
        editing = on
        grid.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        build()
    }

    private fun build() {
        grid.removeAllViews(); updaters.clear()
        // Kopfzeile: Anpassen (+) links, Ausschalten rechts
        val plus = circleButton(if (editing) "close" else "plus", 36.dp) { setEditing(!editing) }
        grid.addView(plus, Ui.flp(36.dp, 36.dp, l = pad, t = 4.dp))
        val power = circleButton("power", 36.dp) { Controls.needEdge(this) { it.powerDialog() } }
        grid.addView(power, Ui.flp(36.dp, 36.dp, Gravity.TOP or Gravity.END, r = pad, t = 4.dp))
        if (editing) {
            val hint = Ui.text(this, "Steuerelemente bearbeiten", 15f, weight = 600)
            grid.addView(hint, Ui.flp(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL, t = 12.dp))
        }

        place(connectivity(), 0, 0, 2, 2)
        place(mediaTile(), 2, 0, 2, 2)
        place(focusTile(), 0, 2, 2, 1)

        val am = getSystemService(AudioManager::class.java)
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        place(CapsuleSlider(this, "sun", brightness()) { v ->
            if (!Settings.System.canWrite(this)) { Controls.askWrite(this); return@CapsuleSlider }
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, (v * v * 254 + 1).toInt())
        }, 2, 2, 1, 2)
        place(CapsuleSlider(this, "speaker", am.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVol.toFloat()) { v ->
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (v * maxVol).toInt(), 0)
        }, 3, 2, 1, 2)

        // Frei wählbare runde Steuerelemente
        val ids = Controls.selected(this)
        val slots = mutableListOf(0 to 3, 1 to 3)
        var row = 4
        while (slots.size < ids.size + (if (editing) 1 else 0)) { for (c in 0..3) slots += c to row; row++ }
        ids.forEachIndexed { i, id ->
            val (c, r) = slots[i]
            place(controlButton(Controls.byId(id)!!, ids), c, r)
        }
        if (editing) {
            val (c, r) = slots[ids.size]
            val add = FrameLayout(this).apply {
                background = Ui.glassCircle(0x22FFFFFF)
                addView(GlyphView(this@ControlCenterActivity, "plus", Color.WHITE), FrameLayout.LayoutParams(unit() / 3, unit() / 3, Gravity.CENTER))
                setOnClickListener { addSheet() }
            }
            Ui.pressable(add); place(add, c, r)
        }
        update()
    }

    private fun circleButton(glyph: String, size: Int, click: () -> Unit) = FrameLayout(this).apply {
        background = Ui.glassCircle(0x30FFFFFF)
        addView(GlyphView(this@ControlCenterActivity, glyph, Color.WHITE), FrameLayout.LayoutParams(size / 2, size / 2, Gravity.CENTER))
        setOnClickListener { click() }
        Ui.pressable(this)
    }

    /** Runder Schalter; im Bearbeiten-Modus mit Minus zum Entfernen. */
    private fun controlButton(ctl: Control, ids: MutableList<String>): View {
        val u = unit()
        val f = FrameLayout(this)
        val circle = FrameLayout(this)
        val g = GlyphView(this, ctl.glyph, Color.WHITE)
        circle.addView(g, FrameLayout.LayoutParams(u * 2 / 5, u * 2 / 5, Gravity.CENTER))
        f.addView(circle, FrameLayout.LayoutParams(-1, -1))
        circle.contentDescription = ctl.name
        if (editing) {
            circle.isClickable = false
            f.addView(TextView(this).apply {
                text = "–"; gravity = Gravity.CENTER; setTextColor(Color.BLACK); textSize = 16f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = Ui.round(11f.dp, 0xFFE5E5EA.toInt())
                setOnClickListener { ids.remove(ctl.id); Controls.save(this@ControlCenterActivity, ids); build() }
            }, FrameLayout.LayoutParams(22.dp, 22.dp, Gravity.TOP or Gravity.START))
            f.startAnimation(android.view.animation.RotateAnimation(-2f, 2f, u / 2f, u / 2f).apply {
                duration = 130; repeatMode = android.view.animation.Animation.REVERSE; repeatCount = android.view.animation.Animation.INFINITE
                startOffset = (Math.random() * 100).toLong()
            })
        } else {
            circle.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                ctl.run(this); circle.postDelayed({ update() }, 250)
            }
            circle.setOnLongClickListener { toast(ctl.name); true }
            Ui.pressable(circle)
        }
        updaters += {
            val on = ctl.onColor != 0 && try { ctl.isOn(this) } catch (_: Exception) { false }
            circle.background = Ui.glassCircle(if (on) ctl.onColor else 0x30FFFFFF)
            g.set(ctl.glyph, if (on && ctl.onColor == Color.WHITE || on && ctl.onColor == 0xFFFFD60A.toInt()) 0xFF1C1C1E.toInt() else Color.WHITE)
        }
        return f
    }

    private fun addSheet() {
        val ids = Controls.selected(this)
        val avail = Controls.ALL.filter { it.id !in ids }
        if (avail.isEmpty()) return toast("Alle Steuerelemente sind schon da")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Steuerelement hinzufügen")
            .setItems(avail.map { it.name }.toTypedArray()) { _, i ->
                ids += avail[i].id; Controls.save(this, ids); build()
            }.setNegativeButton("Abbrechen", null).show()
    }

    // ---------- Verbindungen (2×2) ----------
    private fun connectivity(): View {
        val conn = FrameLayout(this).apply { background = Ui.glass(34f.dp, 0x30FFFFFF, 0x50FFFFFF); isClickable = true }
        val inner = 2 * unit() + gap
        val p = 18.dp
        val b = (inner - 2 * p - 14.dp) / 2
        fun btn(col: Int, row: Int, glyph: String, on: () -> Boolean, color: Int, click: () -> Unit) {
            val f = FrameLayout(this)
            val g = GlyphView(this, glyph, Color.WHITE)
            f.addView(g, FrameLayout.LayoutParams(b * 9 / 20, b * 9 / 20, Gravity.CENTER))
            f.setOnClickListener { if (!editing) click() }
            Ui.pressable(f)
            conn.addView(f, Ui.flp(b, b, l = p + col * (b + 14.dp), t = p + row * (b + 14.dp)))
            updaters += { f.background = Ui.glassCircle(if (on()) color else 0x30FFFFFF) }
        }
        fun open(i: Intent) { try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { toast("Nicht verfügbar") } }
        btn(0, 0, "plane", { Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }, 0xFFFF9F0A.toInt()) {
            open(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) }
        btn(1, 0, "antenna", { try { Settings.Global.getInt(contentResolver, "mobile_data", 1) == 1 } catch (e: Exception) { true } }, 0xFF30D158.toInt()) {
            open(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
        btn(0, 1, "wifi", { getSystemService(WifiManager::class.java).isWifiEnabled }, Ui.BLUE) { open(Intent(Settings.Panel.ACTION_WIFI)) }
        btn(1, 1, "bluetooth", { try { getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true } catch (e: SecurityException) { false } }, Ui.BLUE) {
            open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        return conn
    }

    // ---------- Fokus (2×1 Kapsel) ----------
    private fun focusTile(): View {
        val nm = getSystemService(NotificationManager::class.java)
        fun on() = nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        val box = Ui.hbox(this).apply { setPadding(10.dp, 0, 16.dp, 0) }
        val icon = FrameLayout(this)
        val g = GlyphView(this, "moon", Color.WHITE)
        icon.addView(g, FrameLayout.LayoutParams(20.dp, 20.dp, Gravity.CENTER))
        val col = Ui.vbox(this)
        val title = Ui.text(this, "Fokus", 15f, weight = 600)
        val sub = Ui.text(this, "", 12f, Ui.TEXT2)
        col.addView(title); col.addView(sub, Ui.llp(-2, -2, t = 2.dp))
        box.addView(icon, Ui.llp(40.dp, 40.dp))
        box.addView(col, Ui.llp(0, -2, 1f, l = 10.dp))
        box.setOnClickListener {
            if (editing) return@setOnClickListener
            if (!nm.isNotificationPolicyAccessGranted) {
                toast("Bitte „Nicht stören“-Zugriff für Glas erlauben")
                startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); return@setOnClickListener
            }
            nm.setInterruptionFilter(if (on()) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            box.postDelayed({ update() }, 200)
        }
        box.setOnLongClickListener { startActivity(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
        Ui.pressable(box)
        updaters += {
            val o = on()
            box.background = Ui.glass(999f, if (o) 0xF2FFFFFF.toInt() else 0x30FFFFFF, 0x50FFFFFF)
            icon.background = Ui.glassCircle(if (o) 0xFF5E5CE6.toInt() else 0x30FFFFFF)
            title.setTextColor(if (o) 0xFF1C1C1E.toInt() else Color.WHITE)
            sub.setTextColor(if (o) 0x991C1C1E.toInt() else Ui.TEXT2)
            sub.text = if (o) "Nicht stören · An" else "Aus"
        }
        return box
    }

    // ---------- Musik (2×2) ----------
    private fun mediaTile(): View {
        val f = FrameLayout(this).apply {
            background = Ui.glass(34f.dp, 0x30FFFFFF, 0x50FFFFFF); setPadding(16.dp, 14.dp, 16.dp, 6.dp); isClickable = true
        }
        val col = Ui.vbox(this)
        val art = ImageView(this).apply { clipToOutline = true; background = Ui.round(10f.dp, 0x40FFFFFF); scaleType = ImageView.ScaleType.CENTER_CROP }
        val title = Ui.text(this, "Keine Wiedergabe", 15f, weight = 600).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val artist = Ui.text(this, "", 13f, Ui.TEXT2).apply { maxLines = 1 }
        val row = Ui.hbox(this).apply { gravity = Gravity.CENTER }
        val play = GlyphView(this, "play", Color.WHITE)
        fun btn(g: GlyphView, click: () -> Unit) = row.addView(FrameLayout(this).apply {
            addView(g, FrameLayout.LayoutParams(22.dp, 22.dp, Gravity.CENTER)); setOnClickListener { click(); postDelayed({ update() }, 300) }
            Ui.pressable(this)
        }, Ui.llp(0, 36.dp, 1f))
        btn(GlyphView(this, "prev", Color.WHITE)) { media?.transportControls?.skipToPrevious() }
        btn(play) {
            val c = media ?: return@btn
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
        }
        btn(GlyphView(this, "next", Color.WHITE)) { media?.transportControls?.skipToNext() }
        col.addView(art, Ui.llp(36.dp, 36.dp))
        col.addView(title, Ui.llp(-1, -2, t = 7.dp))
        col.addView(artist, Ui.llp(-1, -2, t = 2.dp))
        f.addView(col, Ui.flp(-1, -2))
        f.addView(row, Ui.flp(-1, -2, Gravity.BOTTOM))
        f.setOnClickListener {
            val pi = media?.sessionActivity ?: return@setOnClickListener
            NotificationCenterActivity.launch(this, pi); finish()
        }
        updaters += {
            media = try {
                getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(this, BadgeService::class.java)).firstOrNull()
            } catch (e: SecurityException) { null }
            val md = media?.metadata
            if (media == null) {
                title.text = if (BadgeService.connected) "Keine Wiedergabe" else "Musik"
                artist.text = if (BadgeService.connected) "" else "Zugriff fehlt"
                art.setImageDrawable(null)
            } else {
                title.text = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Unbekannt"
                artist.text = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
                art.setImageBitmap(md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART))
            }
            play.set(if (media?.playbackState?.state == PlaybackState.STATE_PLAYING) "pause" else "play", Color.WHITE)
        }
        return f
    }

    private fun pageTitle(t: String) = Ui.text(this, t, 22f, weight = 700)

    /** Seite 2: großer Musik-Player mit Lautstärke. */
    private fun musicPage(): android.widget.LinearLayout {
        val pg = Ui.vbox(this).apply { isClickable = true }
        pg.addView(pageTitle("Musik"), Ui.llp(-2, -2, l = pad, t = 30.dp, b = 16.dp))
        val card = Ui.vbox(this).apply { background = Ui.glass(38f.dp, 0x30FFFFFF, 0x50FFFFFF); setPadding(22.dp, 22.dp, 22.dp, 18.dp); isClickable = true }
        val art = ImageView(this).apply { clipToOutline = true; background = Ui.round(20f.dp, 0x40FFFFFF); scaleType = ImageView.ScaleType.CENTER_CROP }
        val w = resources.displayMetrics.widthPixels - 2 * pad - 44.dp
        card.addView(art, Ui.llp(-1, (w * 0.8f).toInt()))
        val title = Ui.text(this, "Keine Wiedergabe", 20f, weight = 700).apply { maxLines = 1 }
        val artist = Ui.text(this, "", 16f, Ui.TEXT2).apply { maxLines = 1 }
        card.addView(title, Ui.llp(-1, -2, t = 18.dp)); card.addView(artist, Ui.llp(-1, -2, t = 3.dp))
        val row = Ui.hbox(this).apply { gravity = Gravity.CENTER }
        val play = GlyphView(this, "play", Color.WHITE)
        fun btn(g: GlyphView, size: Int, click: () -> Unit) = row.addView(FrameLayout(this).apply {
            addView(g, FrameLayout.LayoutParams(size, size, Gravity.CENTER)); setOnClickListener { click(); postDelayed({ update() }, 300) }; Ui.pressable(this)
        }, Ui.llp(0, 64.dp, 1f))
        btn(GlyphView(this, "prev", Color.WHITE), 30.dp) { media?.transportControls?.skipToPrevious() }
        btn(play, 40.dp) { val c = media ?: return@btn
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play() }
        btn(GlyphView(this, "next", Color.WHITE), 30.dp) { media?.transportControls?.skipToNext() }
        card.addView(row, Ui.llp(-1, -2, t = 10.dp))
        val am = getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val vol = Ui.hbox(this)
        vol.addView(GlyphView(this, "speaker", Ui.TEXT2), Ui.llp(18.dp, 18.dp))
        val bar = android.widget.SeekBar(this).apply {
            this.max = max; progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE); thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar, p: Int, user: Boolean) { if (user) am.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0) }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar) {}
            })
        }
        vol.addView(bar, Ui.llp(0, -2, 1f, l = 6.dp))
        card.addView(vol, Ui.llp(-1, -2, t = 8.dp))
        card.setOnClickListener { media?.sessionActivity?.let { NotificationCenterActivity.launch(this, it); finish() } }
        pg.addView(card, Ui.llp(-1, -2, l = pad, r = pad))
        pageUpdaters += {
            val md = media?.metadata
            title.text = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: if (BadgeService.connected) "Keine Wiedergabe" else "Mitteilungszugriff erlauben"
            artist.text = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
            art.setImageBitmap(md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART))
            play.set(if (media?.playbackState?.state == PlaybackState.STATE_PLAYING) "pause" else "play", Color.WHITE)
        }
        return pg
    }

    /** Seite 3: Verbindungen als große Kacheln mit Status. */
    private fun connectionsPage(): android.widget.LinearLayout {
        val pg = Ui.vbox(this).apply { isClickable = true }
        pg.addView(pageTitle("Verbindungen"), Ui.llp(-2, -2, l = pad, t = 30.dp, b = 16.dp))
        fun open(i: Intent) { try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { toast("Nicht verfügbar") } }
        data class T(val name: String, val glyph: String, val color: Int, val on: () -> Boolean, val go: () -> Unit)
        val tiles = listOf(
            T("WLAN", "wifi", Ui.BLUE, { getSystemService(WifiManager::class.java).isWifiEnabled }) { open(Intent(Settings.Panel.ACTION_WIFI)) },
            T("Bluetooth", "bluetooth", Ui.BLUE, { try { getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true } catch (e: SecurityException) { false } }) {
                open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
            T("Mobile Daten", "antenna", 0xFF30D158.toInt(), { try { Settings.Global.getInt(contentResolver, "mobile_data", 1) == 1 } catch (e: Exception) { true } }) {
                open(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) },
            T("Flugmodus", "plane", 0xFFFF9F0A.toInt(), { Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }) {
                open(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) },
            T("Hotspot", "hotspot", 0xFF30D158.toInt(), { false }) { open(Intent("android.settings.TETHER_SETTINGS")) },
            T("NFC", "nfc", Ui.BLUE, { android.nfc.NfcAdapter.getDefaultAdapter(this)?.isEnabled == true }) { open(Intent(Settings.Panel.ACTION_NFC)) },
            T("Standort", "location", Ui.BLUE, { getSystemService(android.location.LocationManager::class.java).isLocationEnabled }) {
                open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
            T("Teilen", "send", Ui.BLUE, { false }) { open(Intent(Settings.ACTION_WIRELESS_SETTINGS)) },
        )
        var row: android.widget.LinearLayout? = null
        tiles.forEachIndexed { i, t ->
            if (i % 2 == 0) { row = Ui.hbox(this); pg.addView(row, Ui.llp(-1, 72.dp, l = pad, r = pad, b = gap)) }
            val tile = Ui.hbox(this).apply { setPadding(10.dp, 0, 10.dp, 0); isClickable = true }
            val ic = FrameLayout(this)
            val g = GlyphView(this, t.glyph, Color.WHITE)
            ic.addView(g, FrameLayout.LayoutParams(22.dp, 22.dp, Gravity.CENTER))
            tile.addView(ic, Ui.llp(46.dp, 46.dp))
            val tx = Ui.vbox(this)
            val nm = Ui.text(this, t.name, 14f, weight = 600).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val st = Ui.text(this, "", 13f, Ui.TEXT2)
            tx.addView(nm); tx.addView(st, Ui.llp(-2, -2, t = 2.dp))
            tile.addView(tx, Ui.llp(0, -2, 1f, l = 10.dp))
            tile.setOnClickListener { t.go() }
            Ui.pressable(tile)
            row!!.addView(tile, Ui.llp(0, -1, 1f, r = if (i % 2 == 0) gap / 2 else 0, l = if (i % 2 == 1) gap / 2 else 0))
            pageUpdaters += {
                val on = try { t.on() } catch (e: Exception) { false }
                tile.background = Ui.glass(999f, 0x30FFFFFF, 0x50FFFFFF)
                ic.background = Ui.glassCircle(if (on) t.color else 0x30FFFFFF)
                st.text = if (on) "An" else "Aus"
            }
        }
        return pg
    }

    private fun brightness(): Float {
        val v = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
        return kotlin.math.sqrt(v.coerceIn(0f, 1f))
    }

    /** Hoher Kapsel-Regler aus Glas, weiße Füllung von unten. */
    @SuppressLint("ViewConstructor")
    private class CapsuleSlider(ctx: Context, val glyph: String, var value: Float, val onChange: (Float) -> Unit) : View(ctx) {
        private val glassBg = GlassDrawable(-1f, 0x30FFFFFF, 0x60)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private var startY = 0f; private var startV = 0f
        private val clip = android.graphics.Path()
        init { isClickable = true }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val rad = w / 2
            glassBg.setBounds(0, 0, width, height); glassBg.draw(c)
            clip.reset(); clip.addRoundRect(RectF(0f, 0f, w, h), rad, rad, android.graphics.Path.Direction.CW)
            c.save(); c.clipPath(clip)
            c.drawRect(0f, h * (1 - value), w, h, fill)
            c.restore()
            val s = w * 0.36f
            c.save(); c.translate((w - s) / 2, h - s - w * 0.32f)
            Glyphs.draw(glyph, c, s, if (value > 0.2f) 0xFF8E8E93.toInt() else Color.WHITE)
            c.restore()
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = e.y; startV = value; parent.requestDisallowInterceptTouchEvent(true)
                    animate().scaleX(1.06f).scaleY(1.03f).setDuration(120).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val nv = (startV + (startY - e.y) / height).coerceIn(0f, 1f)
                    if ((nv == 0f || nv == 1f) && nv != value) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    value = nv; invalidate(); onChange(value)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            }
            return true
        }
    }
}
