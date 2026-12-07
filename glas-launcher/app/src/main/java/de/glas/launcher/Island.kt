package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.sin

/** Eine laufende Aktivität (Live-Aktivität): Anruf, Timer, Navigation, Fortschritt oder Musik. */
data class LiveActivity(
    val kind: String,                 // call | timer | nav | progress | media
    val pkg: String,
    val title: String,
    val text: String = "",
    val chrono: Long = 0L,            // Zeitpunkt (ms) für Stoppuhr/Countdown, 0 = keine
    val countDown: Boolean = false,
    val progress: Float = -1f,
    val art: Bitmap? = null,
    val playing: Boolean = false,
    val controller: MediaController? = null,
    val contentIntent: PendingIntent? = null,
    val actions: List<Notification.Action> = emptyList(),
) {
    val color get() = when (kind) { "call" -> 0xFF30D158.toInt(); "timer" -> 0xFFFF9F0A.toInt(); "nav" -> 0xFF0A84FF.toInt(); "media" -> 0xFFFFFFFF.toInt(); else -> 0xFF64D2FF.toInt() }
    val glyph get() = when (kind) { "call" -> "phone"; "timer" -> "timer"; "nav" -> "location"; "media" -> "play"; else -> "add" }

    fun chronoText(now: Long = System.currentTimeMillis()): String? {
        if (chrono == 0L) return null
        val ms = if (countDown) maxOf(0L, chrono - now) else maxOf(0L, now - chrono)
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    companion object {
        /** Wichtigste laufende Aktivität: Anruf > Timer > Navigation > Musik > Fortschritt. */
        fun detect(ctx: Context, withMedia: Boolean = true): LiveActivity? {
            val list = try { BadgeService.instance?.activeNotifications } catch (_: Exception) { null }?.toList() ?: emptyList()
            val found = list.mapNotNull { from(it, ctx.packageName) }
            fun first(k: String) = found.firstOrNull { it.kind == k }
            return first("call") ?: first("timer") ?: first("nav") ?: (if (withMedia) media(ctx) else null) ?: first("progress")
        }

        fun from(s: StatusBarNotification, own: String): LiveActivity? {
            if (s.packageName == own) return null
            val n = s.notification
            val ex = n.extras
            val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
            if (ex.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null // Musik kommt über die Mediensitzung
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: Apps.list.firstOrNull { it.pkg == s.packageName }?.label ?: ""
            val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
            val down = ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
            val actions = n.actions?.toList()?.take(3) ?: emptyList()
            val kind = when {
                n.category == Notification.CATEGORY_CALL && ongoing -> "call"
                ongoing && (chrono || n.category == Notification.CATEGORY_STOPWATCH || n.category == Notification.CATEGORY_ALARM && chrono) -> "timer"
                ongoing && n.category == Notification.CATEGORY_NAVIGATION -> "nav"
                ongoing && ex.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 && !ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE) -> "progress"
                else -> return null
            }
            val prog = ex.getInt(Notification.EXTRA_PROGRESS_MAX).let { m -> if (m > 0) ex.getInt(Notification.EXTRA_PROGRESS) / m.toFloat() else -1f }
            return LiveActivity(kind, s.packageName, title, text, if (chrono || kind == "call") n.`when` else 0L, down, prog,
                contentIntent = n.contentIntent, actions = actions)
        }

        fun media(ctx: Context): LiveActivity? {
            val ctl = try {
                ctx.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(ctx, BadgeService::class.java))
                    .firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            } catch (_: Exception) { null } ?: return null
            val md = ctl.metadata ?: return null
            return LiveActivity("media", ctl.packageName,
                md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
                md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "",
                art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART),
                playing = true, controller = ctl, contentIntent = ctl.sessionActivity)
        }
    }
}

/**
 * Dynamic Island: schwarze Pille um die Frontkamera, die laufende Aktivitäten zeigt.
 * Antippen öffnet die App, lange drücken klappt sie groß auf (mit Tasten).
 */
class Island(private val svc: EdgeService) {
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val prefs = svc.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var view: IslandView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var cut = Rect()
    private var flash: Flash? = null
    private var screenOn = true
    private val sessions = mutableListOf<MediaController>()

    data class Flash(val glyph: String, val text: String, val color: Int, val until: Long)

    private val enabled get() = prefs.getBoolean("island", true)

    private val listener: () -> Unit = { refresh() }
    private val mediaCb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { refresh() }
        override fun onMetadataChanged(metadata: MediaMetadata?) { refresh() }
    }
    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> watch(list ?: emptyList()) }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; refresh() }
                Intent.ACTION_SCREEN_ON -> { screenOn = true; refresh() }
                Intent.ACTION_POWER_CONNECTED -> {
                    val pct = svc.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    show(Flash("bolt", "$pct %", 0xFF30D158.toInt(), 0))
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> when (i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)) {
                    AudioManager.RINGER_MODE_SILENT -> show(Flash("bellslash", "Lautlos", 0xFFFF453A.toInt(), 0))
                    AudioManager.RINGER_MODE_VIBRATE -> show(Flash("bellslash", "Vibrieren", 0xFFFF9F0A.toInt(), 0))
                    AudioManager.RINGER_MODE_NORMAL -> show(Flash("bell", "Klingeln", Color.WHITE, 0))
                }
            }
        }
    }
    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k == "island" || k == "island_idle") refresh() }

    fun start() {
        BadgeService.listeners += listener
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        }
        try { svc.registerReceiver(receiver, f) } catch (_: Exception) {}
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        attachMedia()
        refresh()
    }

    fun stop() {
        BadgeService.listeners -= listener
        try { svc.unregisterReceiver(receiver) } catch (_: Exception) {}
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        try { svc.getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessionListener) } catch (_: Exception) {}
        watch(emptyList())
        remove()
    }

    private fun attachMedia() {
        try {
            val msm = svc.getSystemService(MediaSessionManager::class.java)
            val comp = ComponentName(svc, BadgeService::class.java)
            msm.addOnActiveSessionsChangedListener(sessionListener, comp, main)
            watch(msm.getActiveSessions(comp))
        } catch (_: SecurityException) { main.postDelayed({ attachMedia() }, 30_000) } // Mitteilungszugriff fehlt noch
    }

    private fun watch(list: List<MediaController>) {
        sessions.forEach { it.unregisterCallback(mediaCb) }; sessions.clear()
        list.forEach { it.registerCallback(mediaCb, main); sessions += it }
        refresh()
    }

    fun show(f: Flash) {
        flash = f.copy(until = System.currentTimeMillis() + 2600)
        refresh()
        main.postDelayed({ refresh() }, 2700)
    }

    fun refresh() { main.post { update() } }

    private fun landscape() = wm.defaultDisplay.rotation.let { it == Surface.ROTATION_90 || it == Surface.ROTATION_270 }

    private fun update() = try { doUpdate(); prefs.edit().remove("island_err").apply() } catch (e: Throwable) {
        prefs.edit().putString("island_err", e.javaClass.simpleName + ": " + e.message).apply(); remove()
    }

    private fun doUpdate() {
        val f = flash?.takeIf { it.until > System.currentTimeMillis() }
        if (f == null) flash = null
        val act = if (enabled && screenOn) LiveActivity.detect(svc) else null
        val idle = enabled && screenOn && prefs.getBoolean("island_idle", true)
        if (!enabled || !screenOn || landscape() || (act == null && f == null && !idle)) { remove(); return }
        ensure()
        view?.set(act, f)
    }

    private fun ensure() {
        if (view != null) return
        cut = cutout()
        val v = IslandView(svc, cut.width(), cut.height(), { resize(it) }) { pi -> pi?.let { NotificationCenterActivity.launch(svc, it) } }
        val p = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        wm.addView(v, p); view = v; lp = p
    }

    /** Fenster genau so groß wie die Pille, damit Berührungen daneben normal durchgehen. */
    private fun resize(r: Rect) {
        val p = lp ?: return; val v = view ?: return
        val sw = svc.resources.displayMetrics.widthPixels
        val cx = if (cut.isEmpty) sw / 2 else cut.centerX()
        p.width = r.width(); p.height = r.height()
        p.x = (cx - r.width() / 2).coerceIn(0, maxOf(0, sw - r.width()))
        p.y = maxOf(0, (if (cut.isEmpty) 10.dp else cut.top) - 5.dp)
        try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
    }

    private fun remove() {
        val v = view ?: return
        view = null; lp = null
        v.stop()
        try { wm.removeView(v) } catch (_: Exception) {}
    }

    private fun cutout(): Rect = try {
        wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects
            ?.filter { it.top < 120.dp }?.minByOrNull { abs(it.centerX() - svc.resources.displayMetrics.widthPixels / 2) } ?: Rect()
    } catch (_: Exception) { Rect() }
}

/** Zeichnet die Insel selbst: klein (links Symbol, rechts Info) oder groß aufgeklappt. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class IslandView(
    ctx: Context, camW: Int, camH: Int,
    private val onSize: (Rect) -> Unit,
    private val open: (PendingIntent?) -> Unit,
) : View(ctx) {
    private val h0 = maxOf(camH + 10.dp, 34.dp)
    private val idleW = maxOf(camW + 70.dp, 110.dp)
    private var act: LiveActivity? = null
    private var flash: Island.Flash? = null
    private var expanded = false
    private var curW = idleW.toFloat(); private var curH = h0.toFloat()
    private var tW = curW; private var tH = curH
    private val buttons = mutableListOf<Pair<RectF, () -> Unit>>()
    private val handler2 = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { invalidate(); if (isAttachedToWindow) handler2.postDelayed(this, if (act?.kind == "media") 110 else 1000) }
    }
    private val collapse = Runnable { if (expanded) { expanded = false; layoutTarget() } }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF98989F.toInt() }

    private var sized = false

    fun set(a: LiveActivity?, f: Island.Flash?) {
        val kindChanged = !sized || a?.kind != act?.kind || (f == null) != (flash == null)
        sized = true
        act = a; flash = f
        if (a == null) expanded = false
        if (kindChanged) layoutTarget() else invalidate()
        handler2.removeCallbacks(tick); handler2.post(tick)
    }

    fun stop() { handler2.removeCallbacksAndMessages(null) }

    private fun layoutTarget() {
        val sw = resources.displayMetrics.widthPixels
        when {
            expanded -> { tW = (sw - 20.dp).toFloat(); tH = (if (act?.kind == "media" || act?.actions?.isNotEmpty() == true) 168.dp else 104.dp).toFloat() }
            flash != null -> { tW = 240.dp.toFloat(); tH = h0.toFloat() }
            act != null -> { tW = 250.dp.toFloat(); tH = h0.toFloat() }
            else -> { tW = idleW.toFloat(); tH = h0.toFloat() }
        }
        val fromW = curW; val fromH = curH
        val maxW = maxOf(fromW, tW).toInt(); val maxH = maxOf(fromH, tH).toInt()
        onSize(Rect(0, 0, maxW, maxH))
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380
            interpolator = android.view.animation.PathInterpolator(0.25f, 1.25f, 0.4f, 1f) // leicht federnd
            addUpdateListener { va -> val t = va.animatedValue as Float; curW = fromW + (tW - fromW) * t; curH = fromH + (tH - fromH) * t; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(an: android.animation.Animator) { onSize(Rect(0, 0, tW.toInt(), tH.toInt())) }
            })
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val left = (width - curW) / 2; val r = RectF(left, 0f, left + curW, curH)
        val rad = if (curH > h0 * 1.4f) 42f.dp else curH / 2
        c.drawRoundRect(r, rad, rad, fill)
        buttons.clear()
        if (curH > h0 * 1.4f && expanded) drawExpanded(c, r) else drawCompact(c, r)
    }

    private fun drawCompact(c: Canvas, r: RectF) {
        if (curW < tW * 0.7f && tW > curW) return // während des Aufziehens noch nichts zeigen
        val cy = r.centerY(); val iconR = curH * 0.34f
        val lx = r.left + curH * 0.5f
        val f = flash
        if (f != null) {
            glyph(c, f.glyph, lx, cy, iconR * 1.9f, f.color)
            tp.textSize = 14f.dp; tp.isFakeBoldText = true; tp.color = f.color; tp.textAlign = Paint.Align.RIGHT
            c.drawText(f.text, r.right - curH * 0.45f, cy + 5f.dp, tp); tp.textAlign = Paint.Align.LEFT; tp.color = Color.WHITE
            return
        }
        val a = act ?: return
        // links: Cover bzw. Symbol
        if (a.art != null) art(c, a.art, lx, cy, iconR) else glyph(c, a.glyph, lx, cy, iconR * 1.9f, a.color)
        // rechts: Zeit, Fortschritt oder Musik-Balken
        val rx = r.right - curH * 0.45f
        val t = a.chronoText()
        when {
            t != null -> { tp.textSize = 14f.dp; tp.isFakeBoldText = true; tp.color = a.color; tp.textAlign = Paint.Align.RIGHT
                c.drawText(t, rx, cy + 5f.dp, tp); tp.textAlign = Paint.Align.LEFT; tp.color = Color.WHITE }
            a.kind == "media" -> bars(c, rx - 18f.dp, cy, 18f.dp, 14f.dp)
            a.progress >= 0f -> ring(c, rx - 9f.dp, cy, 9f.dp, a.progress, a.color)
            else -> { sub.textSize = 12f.dp; sub.textAlign = Paint.Align.RIGHT
                c.drawText(TextUtils.ellipsize(a.title, sub, 110f.dp, TextUtils.TruncateAt.END).toString(), rx, cy + 4f.dp, sub); sub.textAlign = Paint.Align.LEFT }
        }
    }

    private fun drawExpanded(c: Canvas, r: RectF) {
        val a = act ?: return
        val pad = 20f.dp
        val icon = 52f.dp
        val ix = r.left + pad; val iy = r.top + pad
        if (a.art != null) art(c, a.art, ix + icon / 2, iy + icon / 2, icon / 2, square = true)
        else { c.drawCircle(ix + icon / 2, iy + icon / 2, icon / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = a.color and 0x00FFFFFF or 0x33000000 })
            glyph(c, a.glyph, ix + icon / 2, iy + icon / 2, icon * 0.55f, a.color) }
        val tx = ix + icon + 14f.dp
        val chrono = a.chronoText()
        val textW = r.right - pad - tx - (if (chrono != null) 90f.dp else 0f)
        tp.textSize = 16f.dp; tp.isFakeBoldText = true
        c.drawText(TextUtils.ellipsize(a.title, tp, textW, TextUtils.TruncateAt.END).toString(), tx, iy + 22f.dp, tp)
        sub.textSize = 14f.dp
        c.drawText(TextUtils.ellipsize(a.text, sub, textW, TextUtils.TruncateAt.END).toString(), tx, iy + 44f.dp, sub)
        if (chrono != null) { tp.textSize = 26f.dp; tp.color = a.color; tp.textAlign = Paint.Align.RIGHT
            c.drawText(chrono, r.right - pad, iy + 36f.dp, tp); tp.textAlign = Paint.Align.LEFT; tp.color = Color.WHITE }
        if (a.progress >= 0f) {
            val by = iy + icon + 14f.dp
            c.drawRoundRect(RectF(ix, by, r.right - pad, by + 5f.dp), 3f.dp, 3f.dp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF })
            c.drawRoundRect(RectF(ix, by, ix + (r.right - pad - ix) * a.progress, by + 5f.dp), 3f.dp, 3f.dp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = a.color })
        }
        val rowY = r.bottom - 44f.dp
        if (a.kind == "media") {
            val ctl = a.controller ?: return
            val cx = r.centerX(); val gap = 74f.dp
            listOf(Triple("prev", cx - gap) { ctl.transportControls.skipToPrevious() },
                Triple(if (a.playing) "pause" else "play", cx) { if (a.playing) ctl.transportControls.pause() else ctl.transportControls.play() },
                Triple("next", cx + gap) { ctl.transportControls.skipToNext() }).forEach { (g, x, fn) ->
                glyph(c, g, x, rowY, 34f.dp, Color.WHITE)
                buttons += RectF(x - 28f.dp, rowY - 26f.dp, x + 28f.dp, rowY + 26f.dp) to fn
            }
        } else if (a.actions.isNotEmpty()) {
            val n = a.actions.size; val gap = 10f.dp
            val bw = (r.width() - 2 * pad - gap * (n - 1)) / n
            a.actions.forEachIndexed { i, ac ->
                val bx = r.left + pad + i * (bw + gap)
                val br = RectF(bx, rowY - 20f.dp, bx + bw, rowY + 20f.dp)
                val red = ac.title?.toString()?.lowercase()?.let { "auflegen" in it || "beenden" in it || "ablehnen" in it || "end" in it || "stop" in it } == true
                c.drawRoundRect(br, 20f.dp, 20f.dp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (red) 0xFFFF453A.toInt() else 0x33FFFFFF })
                tp.textSize = 14f.dp; tp.isFakeBoldText = true; tp.textAlign = Paint.Align.CENTER
                c.drawText(TextUtils.ellipsize(ac.title ?: "", tp, bw - 16f.dp, TextUtils.TruncateAt.END).toString(), br.centerX(), br.centerY() + 5f.dp, tp)
                tp.textAlign = Paint.Align.LEFT
                buttons += br to { try { ac.actionIntent?.let { NotificationCenterActivity.launch(context, it) } } catch (_: Exception) {} }
            }
        }
    }

    private fun glyph(c: Canvas, g: String, x: Float, y: Float, size: Float, color: Int) {
        c.save(); c.translate(x - size / 2, y - size / 2); Glyphs.draw(g, c, size, color); c.restore()
    }

    private fun art(c: Canvas, b: Bitmap, x: Float, y: Float, r: Float, square: Boolean = false) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                val s = 2 * r / minOf(b.width, b.height)
                setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(x - b.width * s / 2, y - b.height * s / 2) })
            }
        }
        if (square) c.drawRoundRect(RectF(x - r, y - r, x + r, y + r), 12f.dp, 12f.dp, p) else c.drawCircle(x, y, r, p)
    }

    /** Musik-Balken, die sich bewegen. */
    private fun bars(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF9F0A.toInt(); strokeCap = Paint.Cap.ROUND; strokeWidth = 2.6f.dp }
        val t = System.currentTimeMillis() / 140.0
        for (i in 0 until 5) {
            val bh = h * (0.3f + 0.7f * abs(sin(t + i * 1.3)).toFloat())
            val bx = x + i * w / 4
            c.drawLine(bx, y - bh / 2, bx, y + bh / 2, p)
        }
    }

    private fun ring(c: Canvas, x: Float, y: Float, r: Float, v: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f.dp; this.color = 0x40FFFFFF }
        c.drawCircle(x, y, r, p); p.color = color; p.strokeCap = Paint.Cap.ROUND
        c.drawArc(RectF(x - r, y - r, x + r, y + r), -90f, 360f * v.coerceIn(0f, 1f), false, p)
    }

    // ---------- Berührungen ----------
    private var downAt = 0L; private var y0 = 0f; private var longDone = false
    private val longPress = Runnable { if (act != null && !expanded) { longDone = true; expanded = true; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); layoutTarget(); postCollapse() } }

    private fun postCollapse() { handler2.removeCallbacks(collapse); handler2.postDelayed(collapse, 7000) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downAt = System.currentTimeMillis(); y0 = e.y; longDone = false; handler2.postDelayed(longPress, 420) }
            MotionEvent.ACTION_MOVE -> if (abs(e.y - y0) > 16.dp) handler2.removeCallbacks(longPress)
            MotionEvent.ACTION_UP -> {
                handler2.removeCallbacks(longPress)
                if (longDone) return true
                if (expanded && y0 - e.y > 30.dp) { expanded = false; layoutTarget(); return true } // nach oben wischen = zu
                val hit = buttons.firstOrNull { it.first.contains(e.x, e.y) }
                if (hit != null) { hit.second(); postCollapse(); invalidate(); return true }
                val a = act
                if (a != null) { open(a.contentIntent); if (expanded) { expanded = false; layoutTarget() } }
            }
            MotionEvent.ACTION_CANCEL -> handler2.removeCallbacks(longPress)
        }
        return true
    }

}
