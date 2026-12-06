package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast

/** Kontrollzentrum: Verbindungen, Musik, Helligkeit, Lautstärke, Taschenlampe & Co. */
class ControlCenterActivity : Activity() {
    private lateinit var grid: FrameLayout
    private var torchOn = false
    private var torchId: String? = null
    private val tiles = mutableListOf<() -> Unit>()   // Zustände aktualisieren
    private var media: MediaController? = null

    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) { if (id == torchId) { torchOn = enabled; update() } }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Glass.blurWindow(this, 0.45f)
        val root = FrameLayout(this)
        grid = FrameLayout(this)
        root.addView(grid, Ui.flp(-1, -2))
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) close(); true }
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins ->
            grid.setPadding(0, ins.getInsets(WindowInsets.Type.statusBars()).top + 28.dp, 0, 0); ins
        }
        val cam = getSystemService(CameraManager::class.java)
        try {
            torchId = cam.cameraIdList.firstOrNull { cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            cam.registerTorchCallback(torchCb, null)
        } catch (_: Exception) {}
        build()
        grid.alpha = 0f; grid.translationY = (-40).dp.toFloat(); grid.scaleX = 0.96f; grid.scaleY = 0.96f
        grid.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(260).start()
    }

    override fun onResume() { super.onResume(); update() }

    override fun onDestroy() {
        try { getSystemService(CameraManager::class.java).unregisterTorchCallback(torchCb) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun close() = finish()
    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        else @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
    }

    private fun update() = tiles.forEach { it() }

    // ---------- Raster (4 Spalten) ----------
    private val pad = 22.dp
    private val gap = 14.dp
    private fun unit() = (resources.displayMetrics.widthPixels - 2 * pad - 3 * gap) / 4
    private fun place(v: View, col: Int, row: Int, w: Int = 1, h: Int = 1) {
        val u = unit()
        grid.addView(v, Ui.flp(w * u + (w - 1) * gap, h * u + (h - 1) * gap, l = pad + col * (u + gap), t = row * (u + gap)))
        v.setOnTouchListener(null)
    }

    private fun build() {
        // Verbindungen (2×2)
        val conn = FrameLayout(this).apply { background = Ui.glass(28f.dp, Ui.TILE, 0x33FFFFFF) }
        place(conn, 0, 0, 2, 2)
        val inner = (2 * unit() + gap)
        val b = (inner - 3 * 16.dp) / 2
        fun round(col: Int, row: Int, glyph: String, active: () -> Boolean, activeColor: Int, click: () -> Unit) {
            val f = FrameLayout(this)
            val g = GlyphView(this, glyph, Color.WHITE)
            f.addView(g, FrameLayout.LayoutParams(b / 2, b / 2, Gravity.CENTER))
            f.setOnClickListener { click() }
            Ui.pressable(f)
            conn.addView(f, Ui.flp(b, b, l = 16.dp + col * (b + 16.dp), t = 16.dp + row * (b + 16.dp)))
            tiles += { val on = active(); f.background = Ui.round(b / 2f, if (on) activeColor else 0x40FFFFFF); g.set(glyph, Color.WHITE) }
        }
        round(0, 0, "plane", { Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }, 0xFFFF9F0A.toInt()) {
            open(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) }
        round(1, 0, "antenna", { mobileOn() }, 0xFF30D158.toInt()) { open(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
        round(0, 1, "wifi", { getSystemService(WifiManager::class.java).isWifiEnabled }, Ui.BLUE) { open(Intent(Settings.Panel.ACTION_WIFI)) }
        round(1, 1, "bluetooth", { btOn() }, Ui.BLUE) { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }

        // Musik (2×2)
        place(mediaTile(), 2, 0, 2, 2)

        // Rotationssperre + Nicht stören
        tile(0, 2, "rotate", { Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0 }) {
            if (!Settings.System.canWrite(this)) return@tile askWrite()
            val locked = Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0
            Settings.System.putInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (locked) 1 else 0)
        }
        tile(1, 2, "moon", { dndOn() }, 0xFF5E5CE6.toInt()) {
            val nm = getSystemService(NotificationManager::class.java)
            if (!nm.isNotificationPolicyAccessGranted) {
                toast("Bitte „Nicht stören“-Zugriff für Glas erlauben"); open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            } else nm.setInterruptionFilter(if (dndOn()) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        }
        // Helligkeit + Lautstärke (je 1×2)
        val am = getSystemService(AudioManager::class.java)
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        place(Slider(this, "sun", brightness()) { v ->
            if (!Settings.System.canWrite(this)) { askWrite(); return@Slider }
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, (v * v * 254 + 1).toInt())
        }, 2, 2, 1, 2)
        place(Slider(this, "speaker", am.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVol.toFloat()) { v ->
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (v * maxVol).toInt(), 0)
        }, 3, 2, 1, 2)
        // weitere Kacheln
        tile(0, 3, "flashlight", { torchOn }, Color.WHITE, darkWhenOn = true) {
            torchId?.let { getSystemService(CameraManager::class.java).setTorchMode(it, !torchOn) } ?: toast("Keine Taschenlampe gefunden")
        }
        tile(1, 3, "timer", { false }) { open(Intent(AlarmClock.ACTION_SET_TIMER)) }
        tile(0, 4, "calc", { false }) { openCalc() }
        tile(1, 4, "camera", { false }) { open(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
        tile(2, 4, "alarm", { false }) { open(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        tile(3, 4, "gear", { false }) { open(Intent(Settings.ACTION_SETTINGS)) }
        tile(2, 5, "battery", { false }) { open(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) }
        tile(3, 5, "bell", { false }) { open(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS)) }
        tile(0, 5, "web", { false }) { open(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
        tile(1, 5, "photo", { false }) { open(Intent(Intent.ACTION_VIEW).setType("image/*")) }
    }

    private fun tile(col: Int, row: Int, glyph: String, active: () -> Boolean, activeColor: Int = Color.WHITE,
                     darkWhenOn: Boolean = activeColor == Color.WHITE, click: () -> Unit) {
        val f = FrameLayout(this)
        val g = GlyphView(this, glyph, Color.WHITE)
        f.addView(g, FrameLayout.LayoutParams(unit() * 2 / 5, unit() * 2 / 5, Gravity.CENTER))
        f.setOnClickListener { click(); f.postDelayed({ update() }, 250) }
        place(f, col, row)
        Ui.pressable(f)
        tiles += {
            val on = active()
            f.background = Ui.glass(24f.dp, if (on) activeColor else Ui.TILE, 0x33FFFFFF)
            g.set(glyph, if (on && darkWhenOn) 0xFF1C1C1E.toInt() else Color.WHITE)
        }
    }

    private fun open(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() } catch (e: Exception) { toast("Nicht verfügbar") }
    }

    private fun openCalc() {
        val i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
        catch (e: Exception) { open(packageManager.getLaunchIntentForPackage("com.sec.android.app.popupcalculator") ?: return) }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun askWrite() {
        toast("Bitte „Systemeinstellungen ändern“ für Glas erlauben")
        startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun brightness(): Float {
        val v = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
        return kotlin.math.sqrt(v.coerceIn(0f, 1f))
    }

    private fun dndOn() = getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL

    private fun btOn() = try { getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true } catch (e: SecurityException) { false }

    private fun mobileOn() = try { Settings.Global.getInt(contentResolver, "mobile_data", 1) == 1 } catch (e: Exception) { true }

    // ---------- Musik ----------
    private fun mediaTile(): View {
        val f = FrameLayout(this).apply { background = Ui.glass(28f.dp, Ui.TILE, 0x33FFFFFF); setPadding(16.dp, 16.dp, 16.dp, 14.dp) }
        val col = Ui.vbox(this)
        val art = ImageView(this).apply { clipToOutline = true; background = Ui.round(10f.dp, 0x40FFFFFF); scaleType = ImageView.ScaleType.CENTER_CROP }
        val title = Ui.text(this, "Keine Wiedergabe", 15f, weight = 600).apply { maxLines = 2 }
        val artist = Ui.text(this, "", 13f, Ui.TEXT2).apply { maxLines = 1 }
        val row = Ui.hbox(this).apply { gravity = Gravity.CENTER }
        val play = GlyphView(this, "play", Color.WHITE)
        fun btn(g: GlyphView, click: () -> Unit) = row.addView(FrameLayout(this).apply {
            addView(g, FrameLayout.LayoutParams(22.dp, 22.dp, Gravity.CENTER)); setOnClickListener { click(); postDelayed({ update() }, 300) }
        }, Ui.llp(0, 40.dp, 1f))
        btn(GlyphView(this, "prev", Color.WHITE)) { media?.transportControls?.skipToPrevious() }
        btn(play) { val c = media ?: return@btn
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play() }
        btn(GlyphView(this, "next", Color.WHITE)) { media?.transportControls?.skipToNext() }
        col.addView(art, Ui.llp(44.dp, 44.dp))
        col.addView(title, Ui.llp(-1, -2, t = 8.dp))
        col.addView(artist, Ui.llp(-1, -2, t = 2.dp))
        f.addView(col, Ui.flp(-1, -2))
        f.addView(row, Ui.flp(-1, -2, Gravity.BOTTOM))
        tiles += {
            media = try {
                getSystemService(MediaSessionManager::class.java)
                    .getActiveSessions(ComponentName(this, BadgeService::class.java)).firstOrNull()
            } catch (e: SecurityException) { null }
            val md = media?.metadata
            if (media == null) {
                title.text = if (BadgeService.connected) "Keine Wiedergabe" else "Musik: Benachrichtigungszugriff in Glas erlauben"
                artist.text = ""; art.setImageDrawable(null)
            } else {
                title.text = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Unbekannt"
                artist.text = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
                art.setImageBitmap(md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART))
            }
            play.set(if (media?.playbackState?.state == PlaybackState.STATE_PLAYING) "pause" else "play", Color.WHITE)
        }
        return f
    }

    /** Senkrechter Glas-Schieberegler. */
    @SuppressLint("ViewConstructor")
    private class Slider(ctx: Context, val glyph: String, var value: Float, val onChange: (Float) -> Unit) : View(ctx) {
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TILE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private var startY = 0f; private var startV = 0f
        override fun onDraw(c: Canvas) {
            val r = RectF(0f, 0f, width.toFloat(), height.toFloat()); val rad = 24f.dp
            c.drawRoundRect(r, rad, rad, bg)
            c.save()
            c.clipRect(0f, height * (1 - value), width.toFloat(), height.toFloat())
            c.drawRoundRect(r, rad, rad, fill)
            c.restore()
            val s = width * 0.36f
            c.save(); c.translate((width - s) / 2, height - s - 18f.dp)
            Glyphs.draw(glyph, c, s, if (value > 0.18f) 0xFF8E8E93.toInt() else Color.WHITE)
            c.restore()
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startY = e.y; startV = value; parent.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> {
                    value = (startV + (startY - e.y) / height).coerceIn(0f, 1f); invalidate(); onChange(value)
                }
            }
            return true
        }
    }
}
