package de.glas.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.VelocityTracker
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.Toast
import kotlin.math.abs

/** Mitteilungsfeld: große Uhr, Musik, Mitteilungen pro App gestapelt, wischen zum Entfernen, direkt antworten. */
open class NotificationCenterActivity : Activity() {
    /** true = Sperrbildschirm-Variante (LockScreenActivity). */
    protected open val lockMode = false
    private lateinit var frame: FrameLayout
    private var lockGlyph: GlyphView? = null
    private lateinit var dateView: TextClock
    private lateinit var clockView: TextClock
    private var lockBg: ImageView? = null
    private var nextEvent = "wake"
    private lateinit var scroll: ScrollView
    private lateinit var col: LinearLayout
    private lateinit var listBox: LinearLayout
    private val expanded = HashSet<String>()
    private var stackOpen = false
    private var animateOpen = false
    private val iconCache = HashMap<String, Bitmap?>()
    private val listener: () -> Unit = { if (!replying) render() }
    private var replying = false
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (lockMode) {
            setShowWhenLocked(true)
            window.setDecorFitsSystemWindows(false)
        } else Glass.blurWindow(this, 0.35f)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // Aufbau: fester Kopf (Uhr) + darunter NUR die Mitteilungen scrollbar
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; isFillViewport = true; tag = "lockscroll"
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(28.dp); overScrollMode = View.OVER_SCROLL_NEVER
        }
        val listWrap = Ui.vbox(this).apply { gravity = if (lockMode) Gravity.BOTTOM else Gravity.TOP; isClickable = true }
        scroll.addView(listWrap, FrameLayout.LayoutParams(-1, -1))
        col = Ui.vbox(this).apply { isClickable = true }
        frame = object : FrameLayout(this) {
            private var y0 = 0f; private var inList = false; private var dragging = false
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        y0 = e.rawY; dragging = false
                        val r = android.graphics.Rect(); scroll.getGlobalVisibleRect(r); inList = r.contains(e.rawX.toInt(), e.rawY.toInt())
                    }
                    MotionEvent.ACTION_MOVE -> if (!replying && y0 - e.rawY > 18.dp && (!inList || !scroll.canScrollVertically(1))) { dragging = true; return true }
                }
                return false
            }
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (!dragging) return super.onTouchEvent(e)
                val d = (y0 - e.rawY).coerceAtLeast(0f)
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> { col.translationY = -d * 0.6f; col.alpha = 1f - (d / height).coerceIn(0f, 0.6f) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (d > 110.dp && e.actionMasked == MotionEvent.ACTION_UP) close()
                        col.animate().translationY(0f).alpha(1f).setDuration(220).start(); dragging = false
                    }
                }
                return true
            }
        }
        if (lockMode) {
            lockBg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            frame.addView(lockBg, FrameLayout.LayoutParams(-1, -1))
            frame.addView(View(this).apply { setBackgroundColor(0x33000000) }, FrameLayout.LayoutParams(-1, -1))
            // Lang drücken → Sperrbildschirm anpassen (vorher entsperren, wie beim Original)
            val longPress = View.OnLongClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                unlockThen { startActivity(Intent(this, LockGalleryActivity::class.java)) }; true
            }
            val tap = View.OnClickListener {
                if (stackOpen) { stackOpen = false; render() }
                else if (LockStyles.active(this).shuffle == "tap") { nextEvent = "tap"; applyLockStyle() }
            }
            col.setOnLongClickListener(longPress); listWrap.setOnLongClickListener(longPress)
            col.setOnClickListener(tap); listWrap.setOnClickListener(tap)
        } else {
            col.setOnClickListener { finish() }
            listWrap.setOnClickListener { if (stackOpen) { stackOpen = false; render() } else finish() }
        }
        frame.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        frame.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            val ime = ins.isVisible(WindowInsets.Type.ime())
            col.setPadding(14.dp, b.top + (if (lockMode) 18.dp else 36.dp), 14.dp, b.bottom + (if (lockMode && !ime) 120.dp else 20.dp)); ins
        }
        if (lockMode) {
            lockGlyph = GlyphView(this, "lockclosed", Color.WHITE)
            col.addView(lockGlyph, Ui.llp(-1, 22.dp, b = 10.dp))
        }

        // Uhr & Datum (bleiben stehen)
        dateView = TextClock(this).apply {
            format24Hour = "EEEE, d. MMMM"; format12Hour = "EEEE, d. MMMM"
            textSize = 19f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
        }
        col.addView(dateView, Ui.llp(-1, -2))
        clockView = TextClock(this).apply {
            format24Hour = "H:mm"; format12Hour = "h:mm"
            textSize = if (lockMode) 112f else 92f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; includeFontPadding = false
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false)
            letterSpacing = -0.02f
        }
        col.addView(clockView, Ui.llp(-1, -2, b = 14.dp))
        if (lockMode) col.addView(LockExtras.widgets(this), Ui.llp(-1, -2, b = 14.dp))
        listBox = Ui.vbox(this)
        listWrap.addView(listBox, Ui.llp(-1, -2, t = 8.dp, b = 8.dp))
        col.addView(scroll, Ui.llp(-1, 0, 1f))
        if (lockMode) LockExtras.bottomBar(this, frame, col) { close() }

        col.alpha = 0f; col.translationY = (-80).dp.toFloat()
        col.animate().alpha(1f).translationY(0f).setDuration(320)
            .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.9f, 0.3f, 1f)).start()
    }

    /** Gewählten Sperrbildschirm (Hintergrund, Uhr-Schrift, Farbe) anwenden. */
    private fun applyLockStyle() {
        val bg = lockBg ?: return
        val cfg = LockStyles.active(this)
        when (cfg.type) {
            LockStyles.COLOR -> { bg.setImageDrawable(null); bg.background = LockStyles.gradient(cfg.colors) }
            LockStyles.GLAS -> { bg.background = null; bg.setImageBitmap(Walls.full(this, cfg.colors)) }
            LockStyles.PHOTO, LockStyles.SHUFFLE -> {
                bg.background = null
                bg.setImageBitmap(LockStyles.currentImage(this, cfg, nextEvent)?.let { LockStyles.decode(it, resources.displayMetrics.heightPixels) })
            }
            else -> { bg.setImageDrawable(null); bg.background = null }
        }
        nextEvent = "show"
        LockStyles.styleClock(clockView, dateView, cfg)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); if (lockMode) { nextEvent = "wake"; stackOpen = false; expanded.clear(); scroll.scrollTo(0, 0) } }

    override fun onResume() {
        super.onResume(); BadgeService.listeners += listener; render()
        if (lockMode) applyLockStyle()
        lockGlyph?.set(if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) "lockclosed" else "lockopen", Color.WHITE)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (!lockMode) super.onBackPressed() }

    /** Schließen; auf dem Sperrbildschirm erst entsperren (PIN/Fingerabdruck von Android). */
    protected fun close() { if (lockMode) unlockThen { finish() } else finish() }

    protected fun unlockThen(action: () -> Unit) {
        val km = getSystemService(android.app.KeyguardManager::class.java)
        if (!lockMode || !km.isKeyguardLocked) { action(); return }
        km.requestDismissKeyguard(this, object : android.app.KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { action() }
        })
    }
    override fun onPause() { BadgeService.listeners -= listener; super.onPause() }
    override fun finish() {
        super.finish()
        if (lockMode) { @Suppress("DEPRECATION") overridePendingTransition(0, R.anim.slide_up_out); return }
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        else @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
    }

    // ---------- Aufbau ----------
    private fun render() {
        listBox.removeAllViews()
        mediaCard()?.let { listBox.addView(it, Ui.llp(-1, -2, b = 12.dp)) }
        LiveActivity.detect(this, withMedia = false)?.let { listBox.addView(liveCard(it), Ui.llp(-1, -2, b = 12.dp)) }
        val svc = BadgeService.instance
        if (svc == null && lockMode) return
        if (svc == null) {
            listBox.addView(infoCard("Mitteilungen anzeigen",
                "Erlaube Glas den Mitteilungszugriff, damit deine Mitteilungen hier erscheinen.", "Erlauben") {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra("page", "setup")); finish()
            }, Ui.llp(-1, -2))
            return
        }
        val all = svc.visible()
        if (all.isEmpty()) {
            if (lockMode) return
            listBox.addView(Ui.text(this, "Keine älteren Mitteilungen", 15f, Ui.TEXT2, 500).apply { gravity = Gravity.CENTER },
                Ui.llp(-1, -2, t = 40.dp))
            return
        }
        // Darstellung wie beim Original: Stapel (Standard), Liste oder nur Anzahl
        val layout = getSharedPreferences("launcher", MODE_PRIVATE).getString("notif_layout", "stack") ?: "stack"
        val collapsed = !stackOpen && all.size > 1 && layout != "list"
        if (!lockMode && !collapsed) {
            val head = Ui.hbox(this).apply { setPadding(6.dp, 0, 0, 0) }
            head.addView(Ui.text(this, "Mitteilungszentrale", 20f, weight = 700), Ui.llp(0, -2, 1f))
            head.addView(pill("Alle löschen") { confirmClearAll(svc, all) })
            listBox.addView(head, Ui.llp(-1, -2, b = 10.dp))
        }
        if (collapsed) {
            if (layout == "count") {
                val n = all.size
                listBox.addView(pill("$n Mitteilung${if (n == 1) "" else "en"}") { openStack() }.apply { gravity = Gravity.CENTER },
                    Ui.llp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            } else {
                // EIN Stapel für alle Mitteilungen; oben die neueste
                listBox.addView(card(all[0], listOf(all[0]), all.size) { openStack() }, Ui.llp(-1, -2))
            }
            return
        }
        if (stackOpen && layout != "list") {
            val h = Ui.hbox(this).apply { gravity = Gravity.END }
            h.addView(pill("Weniger anzeigen") { stackOpen = false; expanded.clear(); render() })
            listBox.addView(h, Ui.llp(-1, -2, b = 8.dp))
        }

        val groups = LinkedHashMap<String, MutableList<StatusBarNotification>>()
        for (s in all) groups.getOrPut(s.packageName) { mutableListOf() } += s
        for ((pkg, items) in groups) {
            if (items.size == 1 || pkg in expanded) {
                if (items.size > 1) {
                    val h = Ui.hbox(this).apply { setPadding(8.dp, 6.dp, 0, 6.dp) }
                    h.addView(Ui.text(this, appName(pkg), 18f, weight = 700), Ui.llp(0, -2, 1f))
                    h.addView(pill("Weniger") { expanded -= pkg; render() })
                    h.addView(circleX { svc.dismiss(items.map { it.key }) }, Ui.llp(30.dp, 30.dp, l = 8.dp))
                    listBox.addView(h, Ui.llp(-1, -2))
                }
                items.forEach { listBox.addView(card(it, listOf(it), 0), Ui.llp(-1, -2, b = 8.dp)) }
            } else {
                listBox.addView(card(items[0], items, items.size) { expanded += pkg; render() }, Ui.llp(-1, -2, b = 8.dp))
            }
        }
        if (animateOpen) {
            animateOpen = false
            for (i in 0 until listBox.childCount) listBox.getChildAt(i).apply {
                alpha = 0f; translationY = 40f.dp
                animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(260)
                    .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.9f, 0.3f, 1f)).start()
            }
        }
    }

    private fun openStack() { stackOpen = true; animateOpen = true; render() }

    private fun confirmClearAll(svc: BadgeService, all: List<StatusBarNotification>) {
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Alle Mitteilungen löschen?")
            .setPositiveButton("Löschen") { _, _ ->
                listBox.animate().alpha(0f).translationX(listBox.width.toFloat()).setDuration(220).withEndAction {
                    svc.dismiss(all.map { it.key }); listBox.alpha = 1f; listBox.translationX = 0f
                }.start()
            }.setNegativeButton("Abbrechen", null).show()
    }

    private fun pill(t: String, click: () -> Unit) = Ui.text(this, t, 13f, weight = 600).apply {
        setPadding(14.dp, 7.dp, 14.dp, 7.dp); background = Ui.glass(999f, 0x40FFFFFF, 0x50FFFFFF)
        setOnClickListener { click() }; Ui.pressable(this)
    }

    private fun circleX(click: () -> Unit) = FrameLayout(this).apply {
        background = Ui.glassCircle(0x40FFFFFF)
        addView(GlyphView(this@NotificationCenterActivity, "close", Color.WHITE), FrameLayout.LayoutParams(13.dp, 13.dp, Gravity.CENTER))
        setOnClickListener { click() }; Ui.pressable(this)
    }

    private fun appName(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    private fun appIcon(pkg: String): Bitmap? = iconCache.getOrPut(pkg) {
        Apps.list.firstOrNull { it.pkg == pkg }?.icon
            ?: try { IconFactory.render(packageManager.getApplicationIcon(pkg), 96) } catch (e: Exception) { null }
    }

    private fun ago(t: Long): String {
        val d = System.currentTimeMillis() - t
        return when {
            d < 60_000 -> "jetzt"
            d < 3_600_000 -> "vor ${d / 60_000} Min."
            DateUtils.isToday(t) -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_TIME)
            else -> DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString()
        }
    }

    private fun textOf(n: Notification): CharSequence? {
        val e = n.extras
        e.getParcelableArray(Notification.EXTRA_MESSAGES)?.let { arr ->
            val msgs = Notification.MessagingStyle.Message.getMessagesFromBundleArray(arr)
            if (msgs.isNotEmpty()) return msgs.takeLast(3).joinToString("\n") { m ->
                val who = m.senderPerson?.name
                if (who != null && e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) "$who: ${m.text}" else m.text.toString()
            }
        }
        return e.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")
            ?: e.getCharSequence(Notification.EXTRA_TEXT)
    }

    /** Glas-Karte; bei stack > 1 mit angedeuteten Karten dahinter. */
    @SuppressLint("ClickableViewAccessibility")
    private fun card(s: StatusBarNotification, group: List<StatusBarNotification>, stack: Int, onStackTap: (() -> Unit)? = null): View {
        val n = s.notification
        val outer = FrameLayout(this)
        val behind = minOf(stack - 1, 2)
        for (i in behind downTo 1) {
            // nur ein schmaler Streifen schaut unter der Karte hervor
            outer.addView(View(this).apply { background = Ui.glass(12f.dp, 0x24FFFFFF + (0x0C000000 * (behind - i)), 0x40FFFFFF) },
                Ui.flp(-1, 14.dp, Gravity.BOTTOM, l = (12 * i).dp, r = (12 * i).dp, b = ((behind - i) * 8).dp))
        }
        val c = Ui.vbox(this).apply { background = Ui.glass(22f.dp, 0x48FFFFFF, 0x60FFFFFF); setPadding(14.dp, 12.dp, 14.dp, 13.dp) }
        val row = Ui.hbox(this).apply { gravity = Gravity.TOP }
        val icon = ImageView(this).apply { setImageBitmap(appIcon(s.packageName)) }
        row.addView(icon, Ui.llp(38.dp, 38.dp, t = 2.dp))
        val texts = Ui.vbox(this)
        val top = Ui.hbox(this)
        val title = n.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: n.extras.getCharSequence(Notification.EXTRA_TITLE) ?: appName(s.packageName)
        top.addView(Ui.text(this, title, 15f, weight = 600).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.llp(0, -2, 1f))
        top.addView(Ui.text(this, ago(s.postTime), 13f, Ui.TEXT2), Ui.llp(-2, -2, l = 8.dp))
        texts.addView(top)
        textOf(n)?.let { texts.addView(Ui.text(this, it, 15f, 0xEEFFFFFF.toInt()).apply { maxLines = if (stack > 1) 2 else 5
            ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(2f.dp, 1f) }, Ui.llp(-1, -2, t = 3.dp)) }
        if (stack > 1) texts.addView(Ui.text(this, "${stack - 1} weitere Mitteilung${if (stack > 2) "en" else ""}", 13f, Ui.TEXT2), Ui.llp(-2, -2, t = 4.dp))
        row.addView(texts, Ui.llp(0, -2, 1f, l = 11.dp))
        c.addView(row)

        // Aktionen (Antworten, Als gelesen markieren …)
        val actions = n.actions?.filter { it.title != null }.orEmpty()
        if (stack <= 1 && actions.isNotEmpty()) {
            val bar = Ui.hbox(this)
            val reply = Ui.hbox(this).apply { visibility = View.GONE }
            actions.take(3).forEach { a ->
                bar.addView(pill(a.title.toString()) {
                    val ri = a.remoteInputs?.filter { it.allowFreeFormInput }.orEmpty()
                    if (ri.isNotEmpty()) openReply(reply, a, ri) else { send(a.actionIntent, null); render() }
                }, Ui.llp(-2, -2, r = 8.dp))
            }
            c.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(bar) }, Ui.llp(-1, -2, l = 49.dp, t = 10.dp))
            c.addView(reply, Ui.llp(-1, -2, t = 10.dp))
        }
        outer.addView(c, Ui.flp(-1, -2, b = (behind * 8).dp))

        // Antippen öffnet bzw. klappt auf, seitlich wischen entfernt
        var dx = 0f; var x0 = 0f; var y0 = 0f; var swiping = false; var vt: VelocityTracker? = null
        c.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; swiping = false; vt = VelocityTracker.obtain(); vt?.addMovement(e)
                    v.animate().scaleX(0.98f).scaleY(0.98f).setDuration(90).start() }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    dx = e.rawX - x0
                    if (!swiping && abs(dx) > 14.dp && abs(dx) > abs(e.rawY - y0)) { swiping = true; scroll.requestDisallowInterceptTouchEvent(true) }
                    if (swiping) { outer.translationX = dx; outer.alpha = 1f - minOf(1f, abs(dx) / outer.width) * 0.6f }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    vt?.computeCurrentVelocity(1000); val vx = vt?.xVelocity ?: 0f; vt?.recycle(); vt = null
                    if (swiping) {
                        if (abs(dx) > outer.width * 0.35f || abs(vx) > 1400.dp / 1.5f && vx * dx > 0) {
                            val dir = if (dx > 0) 1 else -1
                            outer.animate().translationX(dir * outer.width * 1.2f).alpha(0f).setDuration(180).withEndAction {
                                BadgeService.instance?.dismiss(group.map { it.key })
                            }.start()
                        } else outer.animate().translationX(0f).alpha(1f).setDuration(200).start()
                    } else if (e.actionMasked == MotionEvent.ACTION_UP && abs(e.rawY - y0) < 12.dp) {
                        v.performClick()
                    }
                }
            }
            true
        }
        c.setOnClickListener { if (stack > 1 && onStackTap != null) onStackTap() else open(s) }
        c.setOnLongClickListener { true }
        return outer
    }

    private fun open(s: StatusBarNotification) = unlockThen {
        val pi = s.notification.contentIntent
        if (pi == null) { Apps.list.firstOrNull { it.pkg == s.packageName }?.let { Apps.launch(it.key, null) } }
        else send(pi, null)
        if (s.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) BadgeService.instance?.dismiss(listOf(s.key))
        finish()
    }

    private fun send(pi: PendingIntent?, fill: Intent?) { if (pi != null) launch(this, pi, fill) }

    private fun openReply(box: LinearLayout, a: Notification.Action, inputs: List<RemoteInput>) {
        replying = true
        box.removeAllViews(); box.visibility = View.VISIBLE
        val et = EditText(this).apply {
            hint = inputs[0].label ?: "Antworten …"; setHintTextColor(Ui.TEXT2); setTextColor(Color.WHITE); textSize = 15f
            background = Ui.glass(999f, 0x30000000, 0x40FFFFFF); setPadding(16.dp, 10.dp, 16.dp, 10.dp)
            imeOptions = EditorInfo.IME_ACTION_SEND; isSingleLine = true
        }
        val sendBtn = FrameLayout(this).apply {
            background = Ui.round(18f.dp, Ui.BLUE)
            addView(GlyphView(this@NotificationCenterActivity, "send", Color.WHITE), FrameLayout.LayoutParams(18.dp, 18.dp, Gravity.CENTER))
        }
        fun doSend() {
            val text = et.text.toString().trim(); if (text.isEmpty()) return
            val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
            val fill = Intent()
            RemoteInput.addResultsToIntent(a.remoteInputs, fill, results)
            send(a.actionIntent, fill)
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(et.windowToken, 0)
            Toast.makeText(this, "Gesendet", Toast.LENGTH_SHORT).show()
            replying = false; box.postDelayed({ render() }, 600)
        }
        sendBtn.setOnClickListener { doSend() }
        et.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { doSend(); true } else false }
        box.addView(et, Ui.llp(0, -2, 1f))
        box.addView(sendBtn, Ui.llp(36.dp, 36.dp, l = 8.dp))
        et.requestFocus()
        et.post { getSystemService(InputMethodManager::class.java).showSoftInput(et, 0) }
    }

    private fun infoCard(title: String, text: String, button: String, click: () -> Unit): View {
        val c = Ui.vbox(this).apply { background = Ui.glass(22f.dp, 0x48FFFFFF, 0x60FFFFFF); setPadding(18.dp, 16.dp, 18.dp, 16.dp) }
        c.addView(Ui.text(this, title, 16f, weight = 600))
        c.addView(Ui.text(this, text, 14f, Ui.TEXT2), Ui.llp(-1, -2, t = 4.dp, b = 12.dp))
        c.addView(pill(button, click))
        return c
    }

    /** Live-Aktivität (Anruf, Timer, Navigation, Download) als großes Feld – wie auf dem Original-Sperrbildschirm. */
    private fun liveCard(a: LiveActivity): View {
        val c = Ui.hbox(this).apply { background = Ui.glass(26f.dp, 0x48FFFFFF, 0x60FFFFFF); setPadding(16.dp, 14.dp, 16.dp, 14.dp) }
        c.addView(FrameLayout(this).apply {
            background = Ui.round(22f.dp, a.color and 0x00FFFFFF or 0x40000000)
            addView(GlyphView(this@NotificationCenterActivity, a.glyph, a.color), FrameLayout.LayoutParams(24.dp, 24.dp, Gravity.CENTER))
        }, Ui.llp(44.dp, 44.dp))
        val t = Ui.vbox(this)
        t.addView(Ui.text(this, a.title, 16f, weight = 600).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        if (a.text.isNotEmpty()) t.addView(Ui.text(this, a.text, 14f, Ui.TEXT2).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.llp(-2, -2, t = 3.dp))
        if (a.progress >= 0f) t.addView(android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = (a.progress * 1000).toInt(); progressTintList = android.content.res.ColorStateList.valueOf(a.color)
        }, Ui.llp(-1, 6.dp, t = 8.dp))
        c.addView(t, Ui.llp(0, -2, 1f, l = 12.dp))
        a.chronoText()?.let { first ->
            val tv = Ui.text(this, first, 26f, a.color, 600)
            val tick = object : Runnable { override fun run() { tv.text = a.chronoText(); if (tv.isAttachedToWindow) tv.postDelayed(this, 1000) } }
            tv.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { v.post(tick) }
                override fun onViewDetachedFromWindow(v: View) { v.removeCallbacks(tick) }
            })
            c.addView(tv, Ui.llp(-2, -2, l = 10.dp))
        }
        c.setOnClickListener { a.contentIntent?.let { pi -> unlockThen { send(pi, null) } } }
        return c
    }

    private fun mediaCard(): View? {
        val ctl = try {
            getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(this, BadgeService::class.java)).firstOrNull()
        } catch (e: SecurityException) { null } ?: return null
        val md = ctl.metadata ?: return null
        val c = Ui.vbox(this).apply { background = Ui.glass(26f.dp, 0x48FFFFFF, 0x60FFFFFF); setPadding(16.dp, 16.dp, 16.dp, 10.dp) }
        val top = Ui.hbox(this)
        val art = ImageView(this).apply {
            clipToOutline = true; background = Ui.round(10f.dp, 0x40FFFFFF); scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART))
        }
        top.addView(art, Ui.llp(56.dp, 56.dp))
        val t = Ui.vbox(this)
        t.addView(Ui.text(this, md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Unbekannt", 16f, weight = 600).apply { maxLines = 1 })
        t.addView(Ui.text(this, md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: appName(ctl.packageName), 14f, Ui.TEXT2).apply { maxLines = 1 }, Ui.llp(-2, -2, t = 2.dp))
        top.addView(t, Ui.llp(0, -2, 1f, l = 12.dp))
        c.addView(top)
        val row = Ui.hbox(this).apply { gravity = Gravity.CENTER }
        val playing = ctl.playbackState?.state == PlaybackState.STATE_PLAYING
        fun btn(g: String, click: () -> Unit) = row.addView(FrameLayout(this).apply {
            addView(GlyphView(this@NotificationCenterActivity, g, Color.WHITE), FrameLayout.LayoutParams(26.dp, 26.dp, Gravity.CENTER))
            setOnClickListener { click(); postDelayed({ render() }, 350) }; Ui.pressable(this)
        }, Ui.llp(0, 48.dp, 1f))
        btn("prev") { ctl.transportControls.skipToPrevious() }
        btn(if (playing) "pause" else "play") { if (playing) ctl.transportControls.pause() else ctl.transportControls.play() }
        btn("next") { ctl.transportControls.skipToNext() }
        c.addView(row, Ui.llp(-1, -2, t = 6.dp))
        c.setOnClickListener { ctl.sessionActivity?.let { pi -> unlockThen { launch(this, pi); finish() } } }
        return c
    }

    companion object {
        /** PendingIntent starten – ab Android 14 mit ausdrücklicher Erlaubnis, eine Activity zu öffnen. */
        fun launch(ctx: Context, pi: PendingIntent, fill: Intent? = null) {
            try {
                val opts = ActivityOptions.makeBasic()
                if (android.os.Build.VERSION.SDK_INT >= 34)
                    opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(ctx, 0, fill, null, null, null, opts.toBundle())
            } catch (e: Exception) {
                Toast.makeText(ctx, "Konnte nicht geöffnet werden", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
