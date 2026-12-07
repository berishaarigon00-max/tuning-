package de.glas.launcher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Bedienungshilfe: schmale unsichtbare Streifen am oberen Bildschirmrand, damit Mitteilungen (links)
 * und Kontrollzentrum (rechts) aus JEDER App heraus nach unten gezogen werden können.
 * Die Mitte bleibt frei für die normale Samsung-Leiste. Außerdem: Sperren, Bildschirmfoto, Ein/Aus-Menü.
 */
class EdgeService : AccessibilityService() {
    private val strips = mutableListOf<View>()
    private val prefs by lazy { getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == "edge_strips" || k == "nav_pill") refresh()
    }
    private var pill: View? = null
    val buds by lazy { BudsWatcher(this) }
    val island by lazy { Island(this) }
    val standby by lazy { StandByWatcher(this) }

    /** Bildschirm geht aus → Glas-Sperrbildschirm schon bereitlegen (wie beim Original sofort sichtbar beim Einschalten). */
    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!prefs.getBoolean("lock_screen", false)) return
            val am = getSystemService(android.media.AudioManager::class.java)
            if (am.mode == android.media.AudioManager.MODE_IN_CALL || am.mode == android.media.AudioManager.MODE_IN_COMMUNICATION ||
                am.mode == android.media.AudioManager.MODE_RINGTONE) return // nicht während Telefonaten
            try {
                startActivity(Intent(this@EdgeService, LockScreenActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            } catch (_: Exception) {}
        }
    }

    override fun onServiceConnected() {
        instance = this
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        registerReceiver(screenOff, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
        refresh()
        buds.start()
        island.start()
        standby.start()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Walls.syncDarkMode(this)   // Glas-Hintergrund hell/dunkel nachziehen
        island.refresh()           // im Querformat ausblenden
    }
    override fun onInterrupt() {}

    override fun onDestroy() {
        removeStrips(); prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        try { unregisterReceiver(screenOff) } catch (_: Exception) {}
        buds.stop()
        island.stop()
        standby.stop()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun refresh() {
        removeStrips()
        if (prefs.getBoolean("edge_strips", true)) addStrips()
        if (prefs.getBoolean("nav_pill", false)) addPill()
    }

    /** Home-Balken unten (nur Anzeige, Berührungen gehen an die Samsung-Wischgesten darunter). */
    private fun addPill() {
        val wm = getSystemService(WindowManager::class.java)
        val v = PillView(this)
        val lp = WindowManager.LayoutParams(
            140.dp, 14.dp, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = 2.dp }
        try { wm.addView(v, lp); strips += v; pill = v } catch (_: Exception) {}
    }

    /** Heller Balken mit dunklem Saum – auf hellem und dunklem Inhalt sichtbar. */
    private class PillView(c: Context) : View(c) {
        private val edge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000 }
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFFFFF.toInt() }
        override fun onDraw(cv: android.graphics.Canvas) {
            val h = 5f.dp; val w = 134f.dp
            val l = (width - w) / 2; val t = (height - h) / 2
            cv.drawRoundRect(l - 1f.dp, t - 1f.dp, l + w + 1f.dp, t + h + 1f.dp, h, h, edge)
            cv.drawRoundRect(l, t, l + w, t + h, h / 2, h / 2, fill)
        }
    }

    private fun removeStrips() {
        val wm = getSystemService(WindowManager::class.java)
        strips.forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        strips.clear()
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun addStrips() {
        val wm = getSystemService(WindowManager::class.java)
        val w = resources.displayMetrics.widthPixels
        fun strip(gravity: Int, width: Int, open: () -> Unit) {
            val v = View(this)
            var downY = 0f; var fired = false
            v.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downY = e.rawY; fired = false }
                    MotionEvent.ACTION_MOVE -> if (!fired && e.rawY - downY > 36.dp) { fired = true; open() }
                }
                true
            }
            val lp = WindowManager.LayoutParams(
                width, 14.dp, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                this.gravity = Gravity.TOP or gravity
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            try { wm.addView(v, lp); strips += v } catch (_: Exception) {}
        }
        strip(Gravity.LEFT, (w * 0.4f).toInt()) { start(NotificationCenterActivity::class.java) }
        strip(Gravity.RIGHT, (w * 0.4f).toInt()) { start(ControlCenterActivity::class.java) }
    }

    private fun start(c: Class<*>) {
        try {
            startActivity(Intent(this, c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (_: Exception) {}
    }

    fun lock() = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    fun screenshot() = performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
    fun powerDialog() = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)

    companion object {
        var instance: EdgeService? = null

        fun enabled(ctx: Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return flat.split(":").any { android.content.ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
        }
    }
}
