package de.glas.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Akkustand von Kopfhörern. -1 = unbekannt. */
data class BudsState(
    val name: String = "Kopfhörer",
    val left: Int = -1, val right: Int = -1, val case: Int = -1,
    val single: Int = -1,
    val chargeL: Boolean = false, val chargeR: Boolean = false, val chargeCase: Boolean = false,
    val connected: Boolean = false,
    val at: Long = System.currentTimeMillis(),
) {
    val hasPods get() = left >= 0 || right >= 0 || case >= 0
}

/**
 * Kopfhörer-Fenster wie beim Original: erscheint beim Verbinden (und auf Wunsch schon beim Öffnen des Cases)
 * mit Akkustand für links, rechts und das Case.
 */
object Buds {
    const val APPLE_ID = 0x004C
    /** Zuletzt bekannter Stand (für die Heute-Ansicht). */
    @Volatile var last: BudsState? = null

    val PERMS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    fun hasPerms(ctx: Context) = PERMS.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /**
     * Die Kopfhörer senden über Bluetooth Low Energy regelmäßig ein kurzes Signal mit dem Akkustand
     * (Hersteller-Daten, Typ 0x07). Aufbau: [0]=0x07 [1]=Länge [2]=0x01 [3..4]=Modell [5]=Status
     * [6]=Akku links/rechts (je 4 Bit) [7]=Lade-Bits (4 Bit) + Case-Akku (4 Bit). Werte 0..10 → 0..100 %, 15 = unbekannt.
     */
    fun parseApple(d: ByteArray?, name: String = "Kopfhörer", connected: Boolean = false): BudsState? {
        if (d == null || d.size < 8 || d[0] != 0x07.toByte()) return null
        fun pct(n: Int) = when { n in 0..10 -> n * 10; else -> -1 }
        val status = d[5].toInt() and 0xFF
        val flipped = status and 0x20 == 0
        val pods = d[6].toInt() and 0xFF
        val hi = pods shr 4; val lo = pods and 0x0F
        val chg = (d[7].toInt() and 0xFF) shr 4
        val caseN = d[7].toInt() and 0x0F
        val left = pct(if (flipped) hi else lo)
        val right = pct(if (flipped) lo else hi)
        return BudsState(
            name = name, left = left, right = right, case = pct(caseN),
            chargeL = chg and (if (flipped) 0x02 else 0x01) != 0,
            chargeR = chg and (if (flipped) 0x01 else 0x02) != 0,
            chargeCase = chg and 0x04 != 0,
            connected = connected,
        )
    }

    /** Gesamt-Akku, den Android für verbundene Kopfhörer kennt (nicht öffentliche Schnittstelle, daher vorsichtig). */
    fun batteryOf(dev: BluetoothDevice?): Int = try {
        (dev?.javaClass?.getMethod("getBatteryLevel")?.invoke(dev) as? Int)?.takeIf { it in 0..100 } ?: -1
    } catch (_: Throwable) { -1 }

    @SuppressLint("MissingPermission")
    fun nameOf(dev: BluetoothDevice?): String = try { dev?.alias ?: dev?.name } catch (_: SecurityException) { null } ?: "Kopfhörer"

    @SuppressLint("MissingPermission")
    fun isAudio(dev: BluetoothDevice?): Boolean = try {
        dev?.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
    } catch (_: SecurityException) { false }

    fun demo() = BudsState("Meine Kopfhörer", left = 80, right = 70, case = 40, chargeCase = true, connected = true)
}

/** Läuft in der Glas-Bedienungshilfe, damit das Fenster über jeder App erscheinen kann. */
class BudsWatcher(private val svc: EdgeService) {
    private val prefs = svc.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var popup: BudsPopup? = null
    private var connectedDev: BluetoothDevice? = null
    private var lastAdvert = 0L          // letztes Signal der Kopfhörer (für „Case geöffnet“)
    private var lastLidPopup = 0L
    private var scanning = 0             // 0 aus, 1 sparsam, 2 schnell (kurz nach dem Verbinden)
    private val scanner get() = try { svc.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner } catch (_: Exception) { null }

    private val popupOn get() = prefs.getBoolean("buds_popup", true)
    private val lidOn get() = prefs.getBoolean("buds_lid", true)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> if (Buds.isAudio(dev)) onConnected(dev!!)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (dev != null && dev.address == connectedDev?.address) {
                    connectedDev = null; Buds.last = Buds.last?.copy(connected = false)
                }
                ACTION_BATTERY -> if (dev != null && dev.address == connectedDev?.address) {
                    val lvl = i.getIntExtra(EXTRA_BATTERY, -1)
                    if (lvl in 0..100) update { it.copy(single = lvl) }
                }
                Intent.ACTION_SCREEN_ON -> updateScan()
                Intent.ACTION_SCREEN_OFF -> { updateScan(); popup?.dismiss() }
            }
        }
    }

    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == "buds_lid" || k == "buds_popup") main.post { updateScan() }
    }

    private val callback = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) = handle(r)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::handle)
    }

    fun start() {
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_BATTERY); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
        }
        try { svc.registerReceiver(receiver, f) } catch (_: Exception) {}
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        updateScan()
    }

    fun stop() {
        try { svc.unregisterReceiver(receiver) } catch (_: Exception) {}
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        stopScan(); popup?.dismiss()
    }

    private fun onConnected(dev: BluetoothDevice) {
        connectedDev = dev
        val base = BudsState(Buds.nameOf(dev), single = Buds.batteryOf(dev), connected = true)
        Buds.last = base
        if (!popupOn) return
        // kurz schnell suchen, um links/rechts/Case einzeln zu bekommen
        burst()
        main.postDelayed({ show(Buds.last ?: base) }, 900)
    }

    /** Fenster aktualisieren (oder nur den Stand merken). */
    private fun update(f: (BudsState) -> BudsState) {
        val s = f(Buds.last ?: BudsState(Buds.nameOf(connectedDev), connected = connectedDev != null))
        Buds.last = s
        popup?.update(s)
    }

    private fun handle(r: ScanResult) {
        val data = r.scanRecord?.getManufacturerSpecificData(Buds.APPLE_ID) ?: return
        val now = SystemClock.elapsedRealtime()
        val gap = now - lastAdvert
        lastAdvert = now
        val near = r.rssi >= -62
        val connected = connectedDev != null
        val name = if (connected) Buds.nameOf(connectedDev) else (Buds.last?.name ?: "Kopfhörer")
        val parsed = Buds.parseApple(data, name, connected) ?: return
        if (!parsed.hasPods) return
        // Nur Signale ganz in der Nähe übernehmen – sonst könnten fremde Kopfhörer im Raum auftauchen
        if (!near && scanning != 2) return
        val merged = parsed.copy(single = Buds.last?.single ?: -1)
        Buds.last = merged
        main.post {
            if (popup != null) popup?.update(merged)
            else if (lidOn && popupOn && near && gap > 60_000 && now - lastLidPopup > 60_000) {
                lastLidPopup = now; show(merged)  // Case wurde gerade geöffnet
            }
        }
    }

    fun show(s: BudsState) {
        if (popup == null) popup = BudsPopup(svc) { popup = null }.also { it.show(s) } else popup?.update(s)
    }

    // ---------- Suche ----------
    private fun screenOn() = svc.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true

    fun refresh() = updateScan()

    private fun updateScan() {
        if (scanning == 2) return
        if (lidOn && popupOn && screenOn() && Buds.hasPerms(svc)) startScan(1) else stopScan()
    }

    private fun burst() {
        if (!Buds.hasPerms(svc)) return
        stopScan(); startScan(2)
        main.postDelayed({ if (scanning == 2) { stopScan(); updateScan() } }, 25_000)
    }

    @SuppressLint("MissingPermission")
    private fun startScan(mode: Int) {
        if (scanning == mode) return
        stopScan()
        val sc = scanner ?: return
        val filter = ScanFilter.Builder().setManufacturerData(Buds.APPLE_ID, byteArrayOf(0x07), byteArrayOf(0xFF.toByte())).build()
        val settings = ScanSettings.Builder()
            .setScanMode(if (mode == 2) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER)
            .build()
        try { sc.startScan(listOf(filter), settings, callback); scanning = mode } catch (_: Exception) { scanning = 0 }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        if (scanning == 0) return
        try { scanner?.stopScan(callback) } catch (_: Exception) {}
        scanning = 0
    }

    companion object {
        const val ACTION_BATTERY = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY = "android.bluetooth.device.extra.BATTERY_LEVEL"
    }
}

/** Das Fenster selbst: unten eingeblendet, dunkles Glas, schließt sich nach ein paar Sekunden. */
class BudsPopup(private val ctx: Context, private val host: ViewGroup? = null, private val onGone: () -> Unit = {}) {
    constructor(ctx: Context, onGone: () -> Unit) : this(ctx, null, onGone)

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    private var card: BudsCard? = null
    private val autoClose = Runnable { dismiss() }

    fun show(s: BudsState) {
        val r = FrameLayout(ctx)
        val c = BudsCard(ctx, s) { dismiss() }
        r.addView(c, Ui.flp(-1, -2, Gravity.BOTTOM, 10.dp, 0, 10.dp, 14.dp))
        root = r; card = c
        if (host != null) { r.elevation = 60f.dp; host.addView(r, FrameLayout.LayoutParams(-1, -1)) }
        else {
            val lp = WindowManager.LayoutParams(-1, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.BOTTOM
            try { wm.addView(r, lp) } catch (_: Exception) { root = null; onGone(); return }
        }
        c.translationY = 420f.dp
        c.animate().translationY(0f).setDuration(420)
            .setInterpolator(android.view.animation.PathInterpolator(0.2f, 1.1f, 0.3f, 1f)).start()
        try { ctx.getSystemService(android.os.Vibrator::class.java)?.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_TICK)) } catch (_: Exception) {}
        main.postDelayed(autoClose, 7000)
    }

    fun update(s: BudsState) {
        card?.state = s
        main.removeCallbacks(autoClose); main.postDelayed(autoClose, 5000)
    }

    fun dismiss() {
        val r = root ?: return
        root = null
        main.removeCallbacks(autoClose)
        val c = card
        val remove = {
            try { if (host != null) host.removeView(r) else wm.removeView(r) } catch (_: Exception) {}
            onGone()
        }
        if (c != null && c.isAttachedToWindow) c.animate().translationY(c.height + 40f.dp).setDuration(240).withEndAction(remove).start()
        else remove()
    }
}

/** Inhalt des Fensters: Name, Kopfhörer-Bild, Akku-Ringe. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class BudsCard(ctx: Context, initial: BudsState, private val close: () -> Unit) : LinearLayout(ctx) {
    var state = initial; set(v) { field = v; bind() }
    private val title = Ui.text(ctx, "", 19f, weight = 700).apply { gravity = Gravity.CENTER; maxLines = 1 }
    private val sub = Ui.text(ctx, "", 13f, Ui.TEXT2).apply { gravity = Gravity.CENTER }
    private val art = BudsArt(ctx)
    private val rings = Ui.hbox(ctx).apply { gravity = Gravity.CENTER }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 40f.dp; setColor(0xFF1C1C1E.toInt()); setStroke(1.dp, 0x33FFFFFF)
        }
        elevation = 16f.dp
        setPadding(18.dp, 14.dp, 18.dp, 22.dp)
        val top = FrameLayout(ctx)
        top.addView(title, Ui.flp(-1, -2, Gravity.CENTER, 40.dp, 0, 40.dp))
        val x = View(ctx).apply {
            background = Ui.round(15f.dp, 0x33FFFFFF)
            setOnClickListener { close() }
        }
        top.addView(x, Ui.flp(30.dp, 30.dp, Gravity.END or Gravity.CENTER_VERTICAL))
        top.addView(object : View(ctx) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt(); strokeWidth = 2f.dp; strokeCap = Paint.Cap.ROUND }
            override fun onDraw(c: Canvas) { val a = 10f.dp; val b = 20f.dp; c.drawLine(a, a, b, b, p); c.drawLine(b, a, a, b, p) }
        }.apply { isClickable = false }, Ui.flp(30.dp, 30.dp, Gravity.END or Gravity.CENTER_VERTICAL))
        addView(top, Ui.llp(-1, 34.dp))
        addView(sub, Ui.llp(-1, -2, t = 2.dp))
        addView(art, Ui.llp(-1, 120.dp, t = 8.dp, b = 10.dp))
        addView(rings, Ui.llp(-1, -2))
        // nach unten wischen schließt
        var y0 = 0f
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> y0 = e.rawY
                MotionEvent.ACTION_MOVE -> translationY = maxOf(0f, e.rawY - y0)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (translationY > 60.dp) close() else animate().translationY(0f).setDuration(180).start()
            }
            true
        }
        bind()
    }

    private fun bind() {
        val s = state
        title.text = s.name
        sub.text = if (s.connected) "Verbunden" else "Nicht verbunden"
        art.showCase = s.case >= 0
        art.invalidate()
        rings.removeAllViews()
        fun ring(label: String, v: Int, ch: Boolean) =
            rings.addView(Ring(context, label, v, ch), Ui.llp(0, 92.dp, 1f))
        if (s.hasPods) {
            ring("Links", s.left, s.chargeL); ring("Rechts", s.right, s.chargeR); ring("Case", s.case, s.chargeCase)
        } else ring("Akku", s.single, false)
    }

    /** Ring mit Prozentzahl; grün beim Laden, rot unter 20 %. */
    @SuppressLint("ViewConstructor")
    private class Ring(ctx: Context, val label: String, val value: Int, val charging: Boolean) : View(ctx) {
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f.dp; color = 0x33FFFFFF }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f.dp; strokeCap = Paint.Cap.ROUND }
        private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15f.dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        private val lab = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXT2; textSize = 12f.dp; textAlign = Paint.Align.CENTER }
        override fun onDraw(c: Canvas) {
            val r = 25f.dp; val cx = width / 2f; val cy = r + 4f.dp
            c.drawCircle(cx, cy, r, track)
            if (value >= 0) {
                arc.color = when { charging -> 0xFF30D158.toInt(); value <= 20 -> 0xFFFF453A.toInt(); else -> Color.WHITE }
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * value / 100f, false, arc)
            }
            c.drawText(if (value >= 0) "$value" else "–", cx, cy + 5.5f.dp, num)
            if (charging) {
                c.save(); c.translate(cx - 6f.dp, cy + r - 8f.dp)
                c.drawPath(android.graphics.Path().apply {
                    moveTo(7f.dp, 0f); lineTo(1f.dp, 9f.dp); lineTo(5.5f.dp, 9f.dp); lineTo(4.5f.dp, 16f.dp)
                    lineTo(11f.dp, 6f.dp); lineTo(6.5f.dp, 6f.dp); close()
                }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF30D158.toInt() })
                c.restore()
            }
            c.drawText(label, cx, cy + r + 22f.dp, lab)
        }
    }

    /** Eigene, schlichte Zeichnung von zwei Ohrhörern (und dem Case, falls bekannt). */
    private class BudsArt(ctx: Context) : View(ctx) {
        var showCase = true
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22000000 }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f.dp; color = 0x55000000 }

        override fun onDraw(c: Canvas) {
            val h = height.toFloat(); val cx = width / 2f
            fill.shader = LinearGradient(0f, 0f, 0f, h, 0xFFFFFFFF.toInt(), 0xFFD9D9DE.toInt(), Shader.TileMode.CLAMP)
            val budsX = if (showCase) cx - 52f.dp else cx
            bud(c, budsX - 22f.dp, h * 0.18f, false)
            bud(c, budsX + 22f.dp, h * 0.18f, true)
            if (showCase) {
                val w = 78f.dp; val ch = 62f.dp
                val l = cx + 22f.dp; val t = (h - ch) / 2 + 8f.dp
                val rect = RectF(l, t, l + w, t + ch)
                c.drawRoundRect(rect, 22f.dp, 22f.dp, fill)
                c.drawLine(l + 4f.dp, t + ch * 0.32f, l + w - 4f.dp, t + ch * 0.32f, line)
                c.drawCircle(l + w / 2, t + ch * 0.62f, 2.2f.dp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF30D158.toInt() })
            }
        }

        /** Ohrhörer: runder Kopf mit Silikon-Aufsatz und kurzem Stiel. */
        private fun bud(c: Canvas, x: Float, top: Float, mirror: Boolean) {
            c.save()
            if (mirror) c.scale(-1f, 1f, x, 0f)
            val head = 17f.dp
            c.drawCircle(x, top + head, head, fill)
            c.drawCircle(x + head * 0.7f, top + head * 0.9f, head * 0.42f, shade)
            val stem = RectF(x - 6f.dp, top + head, x + 6f.dp, top + head + 50f.dp)
            c.drawRoundRect(stem, 6f.dp, 6f.dp, fill)
            c.drawCircle(x, top + head + 46f.dp, 2f.dp, shade)
            c.restore()
        }
    }
}

