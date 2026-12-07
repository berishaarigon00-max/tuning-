package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.provider.MediaStore
import android.text.format.DateFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Sperrbildschirm im Glas-Stil. Er liegt ÜBER dem Android-Sperrbildschirm:
 * Nach oben wischen fragt Android nach PIN/Fingerabdruck – die Sicherheit bleibt also beim System.
 */
class LockScreenActivity : NotificationCenterActivity() {
    override fun onStart() { super.onStart(); front = true }
    override fun onStop() { front = false; super.onStop() }
    companion object { @Volatile var front = false }

    override val lockMode = true

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        window.decorView.findViewWithTag<View>("lockscroll")?.scrollTo(0, 0)
    }
}

object LockExtras {
    /** Kleine Glas-Widgets unter der Uhr: Akku, nächster Wecker, Mitteilungen. */
    fun widgets(a: Activity): View {
        val row = Ui.hbox(a).apply { gravity = Gravity.CENTER }
        val bm = a.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        row.addView(RingWidget(a, pct / 100f, "$pct", if (bm.isCharging) 0xFF30D158.toInt() else Color.WHITE), Ui.llp(58.dp, 58.dp, l = 8.dp, r = 8.dp))
        val next = a.getSystemService(AlarmManager::class.java).nextAlarmClock
        if (next != null) {
            val box = Ui.vbox(a).apply { gravity = Gravity.CENTER; background = Ui.glass(999f, 0x30FFFFFF, 0x50FFFFFF); setPadding(18.dp, 0, 18.dp, 0) }
            val line = Ui.hbox(a).apply { gravity = Gravity.CENTER }
            line.addView(GlyphView(a, "alarm", Color.WHITE), Ui.llp(16.dp, 16.dp, r = 6.dp))
            line.addView(Ui.text(a, DateFormat.getTimeFormat(a).format(java.util.Date(next.triggerTime)), 17f, weight = 600))
            box.addView(line)
            box.addView(Ui.text(a, "Wecker", 12f, Ui.TEXT2), Ui.llp(-2, -2, t = 2.dp))
            row.addView(box, Ui.llp(-2, 58.dp, l = 8.dp, r = 8.dp))
        }
        val n = BadgeService.instance?.visible()?.size ?: 0
        if (n > 0) {
            val box = Ui.vbox(a).apply { gravity = Gravity.CENTER; background = Ui.glass(999f, 0x30FFFFFF, 0x50FFFFFF); setPadding(18.dp, 0, 18.dp, 0) }
            box.addView(Ui.text(a, "$n", 17f, weight = 700))
            box.addView(Ui.text(a, if (n == 1) "Mitteilung" else "Mitteilungen", 12f, Ui.TEXT2), Ui.llp(-2, -2, t = 2.dp))
            row.addView(box, Ui.llp(-2, 58.dp, l = 8.dp, r = 8.dp))
        }
        return row
    }

    /** Taschenlampe & Kamera unten, Wisch-Hinweis und Home-Balken; nach oben ziehen entsperrt. */
    @SuppressLint("ClickableViewAccessibility")
    fun bottomBar(a: Activity, frame: FrameLayout, content: View, unlock: () -> Unit) {
        Controls.findTorch(a)
        fun round(glyph: String, click: (View) -> Unit) = FrameLayout(a).apply {
            background = Ui.glassCircle(0x40FFFFFF)
            addView(GlyphView(a, glyph, Color.WHITE), FrameLayout.LayoutParams(24.dp, 24.dp, Gravity.CENTER))
            // wie beim Original: kräftig drücken (lang drücken) statt nur antippen
            setOnLongClickListener { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); click(this); true }
            setOnClickListener { animate().scaleX(1.12f).scaleY(1.12f).setDuration(90).withEndAction { animate().scaleX(1f).scaleY(1f).start() }.start() }
        }
        val torch = round("flashlight") { v ->
            val id = Controls.torchId ?: return@round
            try { a.getSystemService(CameraManager::class.java).setTorchMode(id, !Controls.torchOn); Controls.torchOn = !Controls.torchOn } catch (_: Exception) {}
            v.background = Ui.glassCircle(if (Controls.torchOn) 0xF2FFFFFF.toInt() else 0x40FFFFFF)
            ((v as FrameLayout).getChildAt(0) as GlyphView).set("flashlight", if (Controls.torchOn) 0xFF1C1C1E.toInt() else Color.WHITE)
        }
        val cam = round("camera") {
            try { a.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (e: Exception) { try { a.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }
        }
        val bar = FrameLayout(a)
        bar.addView(torch, Ui.flp(52.dp, 52.dp, Gravity.START or Gravity.BOTTOM, l = 44.dp, b = 44.dp))
        bar.addView(cam, Ui.flp(52.dp, 52.dp, Gravity.END or Gravity.BOTTOM, r = 44.dp, b = 44.dp))
        val hint = Ui.text(a, "Zum Öffnen nach oben wischen", 14f, 0xCCFFFFFF.toInt(), 500).apply { gravity = Gravity.CENTER }
        bar.addView(hint, Ui.flp(-1, -2, Gravity.BOTTOM, b = 26.dp))
        bar.addView(View(a).apply { background = Ui.round(3f.dp, Color.WHITE) }, Ui.flp(134.dp, 5.dp, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, b = 9.dp))
        frame.addView(bar, FrameLayout.LayoutParams(-1, -1).apply { gravity = Gravity.BOTTOM })
        bar.isClickable = false

        // Wischzone unten (zwischen den beiden Tasten): Inhalt fährt mit dem Finger nach oben
        val zone = View(a)
        var y0 = 0f
        zone.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> y0 = e.rawY
                MotionEvent.ACTION_MOVE -> { val d = (y0 - e.rawY).coerceAtLeast(0f); content.translationY = -d; content.alpha = 1f - (d / frame.height).coerceIn(0f, 0.7f); hint.alpha = 1f - d / 120.dp }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val d = y0 - e.rawY
                    content.animate().translationY(0f).alpha(1f).setDuration(220).start(); hint.animate().alpha(1f).start()
                    if (d > 90.dp || d > 30.dp && e.eventTime - e.downTime < 250) unlock()
                }
            }
            true
        }
        frame.addView(zone, Ui.flp(-1, 110.dp, Gravity.BOTTOM, l = 110.dp, r = 110.dp))
        hint.animate().alpha(0.55f).setDuration(1200).withEndAction { hint.animate().alpha(1f).setDuration(1200).start() }.start()
    }

    /** Ring mit Wert in der Mitte (Akku). */
    @SuppressLint("ViewConstructor")
    private class RingWidget(a: Activity, val v: Float, val label: String, val ink: Int) : View(a) {
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f.dp; color = 0x40FFFFFF }
        private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f.dp; strokeCap = Paint.Cap.ROUND; color = ink }
        private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 16f.dp; textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false) }
        private val glass = Ui.glassCircle(0x30FFFFFF)
        override fun onDraw(c: Canvas) {
            glass.setBounds(0, 0, width, height); glass.draw(c)
            val i = 9f.dp; val r = RectF(i, i, width - i, height - i)
            c.drawArc(r, 0f, 360f, false, bg); c.drawArc(r, -90f, 360f * v, false, fg)
            c.drawText(label, width / 2f, height / 2f - (tx.descent() + tx.ascent()) / 2, tx)
        }
    }
}
