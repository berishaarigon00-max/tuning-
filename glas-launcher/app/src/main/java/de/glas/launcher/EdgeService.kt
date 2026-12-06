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
    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k == "edge_strips") refresh() }

    override fun onServiceConnected() {
        instance = this
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        removeStrips(); prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun refresh() { removeStrips(); if (prefs.getBoolean("edge_strips", true)) addStrips() }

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
