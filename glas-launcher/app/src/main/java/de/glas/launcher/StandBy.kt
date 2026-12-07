package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Lage des Handys: quer hingestellt? (Erdanziehung zeigt dann zur Seite, nicht nach hinten.) */
object Tilt {
    fun landscape(x: Float, y: Float, z: Float) = abs(x) > 7f && abs(y) < 5f && abs(z) < 6.5f
    fun portrait(x: Float, y: Float, z: Float) = abs(y) > 7f && abs(x) < 5f
}

/** Startet Standby automatisch: Laden + Bildschirm an + gesperrt + quer hingestellt (2 Sekunden lang). */
class StandByWatcher(private val ctx: Context) : SensorEventListener {
    private val prefs = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private var charging = false
    private var screenOn = true
    private var listening = false
    private var sideSince = 0L
    private var armed = true      // erst wieder starten, nachdem das Handy einmal hochkant war
    private val wake = ctx.getSystemService(android.os.PowerManager::class.java)
        .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "glas:standby").apply { setReferenceCounted(false) }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> charging = true
                Intent.ACTION_POWER_DISCONNECTED -> { charging = false; armed = true }
                Intent.ACTION_SCREEN_ON -> screenOn = true
                Intent.ACTION_SCREEN_OFF -> screenOn = false
            }
            update()
        }
    }

    fun start() {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        charging = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
        }
        try { ctx.registerReceiver(receiver, f) } catch (_: Exception) {}
        update()
    }

    fun stop() {
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        listen(false)
    }

    // Beim Laden auch bei ausgeschaltetem Bildschirm aufpassen (wie das Original: hinstellen → Uhr geht an).
    private fun update() = listen(charging && prefs.getBoolean("standby", true) && !StandByActivity.showing)

    private fun listen(on: Boolean) {
        if (on == listening) return
        listening = on
        val acc = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        if (on) { try { wake.acquire(12 * 3600_000L) } catch (_: Exception) {}; sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_NORMAL) }
        else { sm.unregisterListener(this); try { if (wake.isHeld) wake.release() } catch (_: Exception) {} }
        sideSince = 0L
    }

    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
        if (Tilt.portrait(x, y, z)) armed = true
        if (!Tilt.landscape(x, y, z)) { sideSince = 0L; return }
        val now = SystemClock.elapsedRealtime()
        if (sideSince == 0L) { sideSince = now; return }
        if (now - sideSince < 2000 || !armed) return
        // „nicht in Benutzung“: Bildschirm aus, System-Sperre oder Glas-Sperrbildschirm vorne
        val idle = !ctx.getSystemService(android.os.PowerManager::class.java).isInteractive ||
            ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked || LockScreenActivity.front
        if (!idle) return
        armed = false; sideSince = 0L
        listen(false)
        try {
            ctx.startActivity(Intent(ctx, StandByActivity::class.java).putExtra("auto", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (e: Exception) { prefs.edit().putString("standby_err", e.javaClass.simpleName + ": " + e.message).apply(); update() }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    fun resume() = update()
}

/** Standby: große Uhr quer, Seiten zum Wischen (Uhr · Widgets · Hintergrund), nachts rot. */
class StandByActivity : Activity(), SensorEventListener {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var pager: Pager
    private val clocks = mutableListOf<TextView>()
    private val dates = mutableListOf<TextView>()
    private val tinted = mutableListOf<View>()
    private lateinit var battery: BatteryRing
    private lateinit var info: TextView
    private var night = false
    private var portraitSince = 0L
    private var wasLandscape = false   // erst nach dem Querlegen beim Hochkant-Halten beenden (sonst schließt „Ausprobieren“ sofort)

    private val tick = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 1000L * (60 - Calendar.getInstance().get(Calendar.SECOND)).coerceAtLeast(1)) }
    }
    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_POWER_DISCONNECTED) finish() else refresh() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.setBackgroundColor(Color.BLACK)
        window.insetsController?.let { it.hide(android.view.WindowInsets.Type.systemBars()); it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }

        pager = Pager(this)
        pager.addView(clockPage())
        pager.addView(widgetPage())
        pager.addView(wallPage())
        val root = object : FrameLayout(this) {
            var y0 = 0f
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) y0 = e.y
                if (e.actionMasked == MotionEvent.ACTION_UP && y0 - e.y > 120.dp) { finish(); return true } // nach oben wischen
                return false
            }
        }
        root.addView(pager, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        pager.snapTo(getSharedPreferences("launcher", MODE_PRIVATE).getInt("standby_page", 0), false)
        pager.onPage = { getSharedPreferences("launcher", MODE_PRIVATE).edit().putInt("standby_page", it).apply() }
    }

    private fun clockText(sp: Float) = Ui.text(this, "", sp, Color.WHITE, 800).apply {
        typeface = LockStyles.typeface("schwer"); gravity = Gravity.CENTER; includeFontPadding = false; letterSpacing = -0.03f
    }.also { clocks += it; tinted += it }

    private fun dateText(sp: Float) = Ui.text(this, "", sp, 0xFFB0B0B8.toInt(), 600).also { dates += it; tinted += it }

    private fun clockPage(): View {
        val v = Ui.vbox(this).apply { gravity = Gravity.CENTER }
        v.addView(clockText(150f), Ui.llp(-2, -2))
        v.addView(dateText(22f).apply { gravity = Gravity.CENTER }, Ui.llp(-2, -2, t = 4.dp))
        return v
    }

    private fun widgetPage(): View {
        val row = Ui.hbox(this).apply { gravity = Gravity.CENTER; setPadding(30.dp, 20.dp, 30.dp, 20.dp) }
        val left = Ui.vbox(this).apply { gravity = Gravity.CENTER; background = Ui.round(36f.dp, 0xFF1C1C1E.toInt()) }
        left.addView(clockText(84f), Ui.llp(-2, -2))
        left.addView(dateText(18f), Ui.llp(-2, -2, t = 6.dp))
        row.addView(left, Ui.llp(0, -1, 1.2f, r = 16.dp))
        val right = Ui.vbox(this).apply { gravity = Gravity.CENTER; background = Ui.round(36f.dp, 0xFF1C1C1E.toInt()); setPadding(16.dp, 16.dp, 16.dp, 16.dp) }
        battery = BatteryRing(this).also { tinted += it }
        right.addView(battery, Ui.llp(120.dp, 120.dp))
        info = Ui.text(this, "", 16f, 0xFFB0B0B8.toInt(), 500).apply { gravity = Gravity.CENTER }.also { tinted += it }
        right.addView(info, Ui.llp(-2, -2, t = 12.dp))
        row.addView(right, Ui.llp(0, -1, 1f))
        return row
    }

    private fun wallPage(): View {
        val f = FrameLayout(this)
        val idx = getSharedPreferences("launcher", MODE_PRIVATE).getInt("wall_id", 0).coerceAtLeast(0)
        f.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val dm = resources.displayMetrics
            setImageBitmap(Walls.render(idx, maxOf(dm.widthPixels, dm.heightPixels) / 2, minOf(dm.widthPixels, dm.heightPixels) / 2, true))
        }.also { tinted += it }, FrameLayout.LayoutParams(-1, -1))
        val v = Ui.vbox(this).apply { gravity = Gravity.END or Gravity.BOTTOM; setPadding(0, 0, 36.dp, 28.dp) }
        v.addView(clockText(96f).apply { gravity = Gravity.END; setShadowLayer(16f.dp, 0f, 2f.dp, 0x66000000) }, Ui.llp(-2, -2))
        v.addView(dateText(18f).apply { setTextColor(Color.WHITE) }, Ui.llp(-2, -2))
        f.addView(v, FrameLayout.LayoutParams(-1, -1))
        return f
    }

    private fun refresh() {
        val now = Date()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        night = getSharedPreferences("launcher", MODE_PRIVATE).getBoolean("standby_night", true) && (hour >= 22 || hour < 6)
        val time = SimpleDateFormat("HH:mm", Locale.GERMANY).format(now)
        val date = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY).format(now)
        clocks.forEach { it.text = time }; dates.forEach { it.text = date }
        val bi = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val pct = (bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0) * 100 / maxOf(1, bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100)
        if (::battery.isInitialized) { battery.value = pct; battery.invalidate() }
        val alarm = getSystemService(AlarmManager::class.java).nextAlarmClock
        if (::info.isInitialized) info.text = buildString {
            append("Lädt · $pct %")
            if (alarm != null) append("\nWecker ").append(SimpleDateFormat("EE HH:mm", Locale.GERMANY).format(Date(alarm.triggerTime)))
        }
        // Nachts: alles in gedämpftem Rot (wie beim Original), damit es im Dunkeln nicht blendet
        val red = 0xFFFF3B30.toInt()
        clocks.forEach { it.setTextColor(if (night) red else Color.WHITE) }
        dates.forEach { it.setTextColor(if (night) 0xFFB3261E.toInt() else 0xFFB0B0B8.toInt()) }
        if (::battery.isInitialized) battery.color = if (night) red else 0xFF30D158.toInt()
        window.attributes = window.attributes.apply { screenBrightness = if (night) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        tinted.filterIsInstance<ImageView>().forEach { it.alpha = if (night) 0.25f else 1f }
    }

    override fun onResume() {
        super.onResume(); showing = true
        registerReceiver(power, IntentFilter().apply { addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_BATTERY_CHANGED) })
        main.post(tick)
        getSystemService(SensorManager::class.java)?.let { sm -> sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } }
    }

    override fun onPause() {
        super.onPause(); showing = false
        try { unregisterReceiver(power) } catch (_: Exception) {}
        main.removeCallbacks(tick)
        getSystemService(SensorManager::class.java)?.unregisterListener(this)
        EdgeService.instance?.standby?.resume()
    }

    /** Wieder hochkant → Standby beenden. */
    override fun onSensorChanged(e: SensorEvent) {
        if (Tilt.landscape(e.values[0], e.values[1], e.values[2])) wasLandscape = true
        if (wasLandscape && Tilt.portrait(e.values[0], e.values[1], e.values[2])) {
            val now = SystemClock.elapsedRealtime()
            if (portraitSince == 0L) portraitSince = now else if (now - portraitSince > 1500) finish()
        } else portraitSince = 0L
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** Akku-Ring für die Widget-Seite. */
    class BatteryRing(ctx: Context) : View(ctx) {
        var value = 0; var color = 0xFF30D158.toInt()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 12f.dp }
        private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 30f.dp; isFakeBoldText = true }
        override fun onDraw(c: Canvas) {
            val r = RectF(8f.dp, 8f.dp, width - 8f.dp, height - 8f.dp)
            p.color = 0x33FFFFFF; c.drawArc(r, 0f, 360f, false, p)
            p.color = color; c.drawArc(r, -90f, 3.6f * value, false, p)
            t.color = color; c.drawText("$value", width / 2f, height / 2f + 10f.dp, t)
        }
    }

    companion object { @Volatile var showing = false }
}

