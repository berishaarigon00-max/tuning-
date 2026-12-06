package de.glas.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Heute-Ansicht links vom Home-Bildschirm: Uhr, Wetter, Akku, Kalender, Vorschläge, eigene Widgets. */
@SuppressLint("ViewConstructor")
class TodayView(private val l: LauncherActivity) : FrameLayout(l) {
    private val scroll = ScrollView(l).apply { isVerticalScrollBarEnabled = false; clipToPadding = false }
    private val col = Ui.vbox(l)
    private val host = AppWidgetHost(l, 1024)
    private val awm = AppWidgetManager.getInstance(l)
    private val prefs = l.getSharedPreferences("today", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var editing = false
    private var pendingId = -1

    private val dateView = Ui.text(l, "", 17f, 0xE6FFFFFF.toInt(), 600)
    private val weatherBox = Ui.vbox(l)
    private val batteryBox = Ui.vbox(l)
    private val calendarBox = Ui.vbox(l)
    private val suggestBox = Ui.hbox(l)
    private val widgetsBox = Ui.vbox(l)
    private val editBtn = Ui.text(l, "Bearbeiten", 15f, weight = 600)

    init {
        scroll.addView(col)
        addView(scroll, Ui.flp(-1, -1))
        // Uhr + Datum
        col.addView(dateView, Ui.llp(-1, -2, l = 22.dp))
        col.addView(TextClock(l).apply {
            format24Hour = "HH:mm"; format12Hour = "h:mm"; textSize = 76f; setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 300, false)
            setShadowLayer(8f, 0f, 1f, 0x44000000)
        }, Ui.llp(-1, -2, l = 18.dp, b = 14.dp))
        // Wetter + Akku nebeneinander
        val row = Ui.hbox(l)
        row.addView(card(weatherBox), Ui.llp(0, 160.dp, 1f, r = 8.dp))
        row.addView(card(batteryBox), Ui.llp(0, 160.dp, 1f, l = 8.dp))
        col.addView(row, Ui.llp(-1, -2, l = 16.dp, r = 16.dp, b = 16.dp))
        col.addView(card(calendarBox), Ui.llp(-1, -2, l = 16.dp, r = 16.dp, b = 16.dp))
        col.addView(card(Ui.vbox(l).apply {
            addView(header("Vorschläge"))
            addView(suggestBox, Ui.llp(-1, 92.dp, t = 6.dp))
        }), Ui.llp(-1, -2, l = 16.dp, r = 16.dp, b = 16.dp))
        col.addView(widgetsBox, Ui.llp(-1, -2))
        val btnRow = Ui.hbox(l).apply { gravity = Gravity.CENTER }
        editBtn.apply { background = Ui.glass(18f.dp, 0x40FFFFFF); setPadding(18.dp, 9.dp, 18.dp, 9.dp)
            setOnClickListener { setEditing(!editing) } }
        val addBtn = Ui.text(l, "+ Widget", 15f, weight = 600).apply { background = Ui.glass(18f.dp, 0x40FFFFFF)
            setPadding(18.dp, 9.dp, 18.dp, 9.dp); setOnClickListener { pickWidget() } }
        btnRow.addView(editBtn); btnRow.addView(addBtn, Ui.llp(-2, -2, l = 12.dp))
        col.addView(btnRow, Ui.llp(-1, -2, t = 4.dp, b = 30.dp))
        loadWidgets()
    }

    fun setInsets(t: Int, b: Int) = scroll.setPadding(0, t + 18.dp, 0, b + 24.dp)

    private fun card(content: View): FrameLayout = FrameLayout(l).apply {
        background = Ui.glass(24f.dp, 0x33FFFFFF, 0x4DFFFFFF)
        setPadding(16.dp, 14.dp, 16.dp, 14.dp)
        addView(content, LayoutParams(-1, -2))
    }

    private fun header(t: String, glyph: String? = null) = Ui.hbox(l).apply {
        if (glyph != null) addView(GlyphView(l, glyph, Ui.TEXT2), Ui.llp(15.dp, 15.dp, r = 6.dp))
        addView(Ui.text(l, t.uppercase(), 12.5f, Ui.TEXT2, 600))
    }

    private fun has(p: String) = l.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun askButton(text: String, perm: String) = Ui.text(l, text, 14f, Ui.BLUE, 600).apply {
        setPadding(0, 10.dp, 0, 0)
        setOnClickListener { l.requestPermissions(arrayOf(perm), 5) }
    }

    fun refresh() {
        dateView.text = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY).format(Date())
        refreshBattery(); refreshCalendar(); refreshSuggestions(); refreshWeather()
    }

    // ---------- Akku ----------
    private fun refreshBattery() {
        val i = l.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
        val charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        batteryBox.removeAllViews()
        batteryBox.addView(header("Akku", "battery"))
        val phoneColor = if (level <= 20 && !charging) Ui.RED else 0xFF30D158.toInt()
        // verbundene Kopfhörer gleich daneben (wie das Batterien-Widget beim Original)
        val buds = Buds.last?.takeIf { it.connected }
        val budsPct = buds?.let { b -> listOf(b.left, b.right).filter { it >= 0 }.minOrNull() ?: b.single }?.takeIf { it >= 0 }
        if (buds == null || budsPct == null) {
            batteryBox.addView(Ring(l, level / 100f, phoneColor, "$level %"), Ui.llp(84.dp, 84.dp, t = 10.dp))
            batteryBox.addView(Ui.text(l, if (charging) "Wird geladen" else "Telefon", 13f, Ui.TEXT2), Ui.llp(-2, -2, t = 6.dp))
        } else {
            val row = Ui.hbox(l).apply { gravity = Gravity.CENTER }
            fun cell(v: Int, color: Int, label: String) = row.addView(Ui.vbox(l).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(Ring(l, v / 100f, color, "$v"), Ui.llp(60.dp, 60.dp))
                addView(Ui.text(l, label, 12f, Ui.TEXT2).apply { maxLines = 1 }, Ui.llp(-2, -2, t = 6.dp))
            }, Ui.llp(0, -2, 1f))
            cell(level, phoneColor, "Telefon")
            cell(budsPct, if (budsPct <= 20) Ui.RED else 0xFF30D158.toInt(), "Kopfhörer")
            batteryBox.addView(row, Ui.llp(-1, -2, t = 14.dp))
        }
    }

    private class Ring(ctx: Context, val v: Float, val color: Int, val label: String) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 7f.dp }
        private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 17f.dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        override fun onDraw(c: Canvas) {
            val r = RectF(5f.dp, 5f.dp, width - 5f.dp, height - 5f.dp)
            p.color = 0x33FFFFFF; c.drawArc(r, 0f, 360f, false, p)
            p.color = color; c.drawArc(r, -90f, 360f * v, false, p)
            c.drawText(label, width / 2f, height / 2f + 6f.dp, t)
        }
    }

    // ---------- Kalender ----------
    private fun refreshCalendar() {
        calendarBox.removeAllViews()
        calendarBox.addView(header("Kalender", "calendar"))
        if (!has(Manifest.permission.READ_CALENDAR)) {
            calendarBox.addView(askButton("Termine anzeigen – Zugriff erlauben", Manifest.permission.READ_CALENDAR)); return
        }
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now); ContentUris.appendId(it, now + 3 * 86_400_000L) }.build()
        val events = mutableListOf<Triple<String, Long, Int>>()
        val allDay = mutableSetOf<Int>()
        try {
            l.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.DISPLAY_COLOR, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.END),
                null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                while (c.moveToNext() && events.size < 4) {
                    if (c.getLong(4) < now) continue
                    if (c.getInt(3) == 1) allDay += events.size
                    events += Triple(c.getString(0) ?: "Termin", c.getLong(1), c.getInt(2))
                }
            }
        } catch (_: Exception) {}
        if (events.isEmpty()) {
            calendarBox.addView(Ui.text(l, "Keine Termine in den nächsten Tagen", 15f, Ui.TEXT2), Ui.llp(-2, -2, t = 10.dp)); return
        }
        val day = SimpleDateFormat("EEE", Locale.GERMANY); val time = SimpleDateFormat("HH:mm", Locale.GERMANY)
        events.forEachIndexed { i, (title, begin, color) ->
            val row = Ui.hbox(l)
            row.addView(View(l).apply { background = Ui.round(2f.dp, color or 0xFF000000.toInt()) }, Ui.llp(4.dp, 34.dp, r = 10.dp))
            val texts = Ui.vbox(l)
            texts.addView(Ui.text(l, title, 15.5f, weight = 600).apply { maxLines = 1 })
            val sameDay = android.text.format.DateUtils.isToday(begin)
            val whenTxt = (if (sameDay) "Heute" else day.format(Date(begin))) + if (i in allDay) " · ganztägig" else " · " + time.format(Date(begin))
            texts.addView(Ui.text(l, whenTxt, 13f, Ui.TEXT2), Ui.llp(-2, -2, t = 3.dp))
            row.addView(texts)
            row.setOnClickListener {
                try { l.startActivity(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
                    .also { b -> ContentUris.appendId(b, begin) }.build())) } catch (_: Exception) {}
            }
            calendarBox.addView(row, Ui.llp(-1, -2, t = 10.dp))
        }
    }

    // ---------- Vorschläge ----------
    private fun refreshSuggestions() {
        suggestBox.removeAllViews()
        Apps.suggestions(4).forEach { a ->
            suggestBox.addView(IconView(l, AppItem(a.key), IconView.Place.LIBRARY).apply { sizeOverride = 56.dp }, Ui.llp(0, -1, 1f))
        }
    }

    // ---------- Wetter (Open-Meteo, kostenlos, ohne Schlüssel) ----------
    private fun refreshWeather() {
        weatherBox.removeAllViews()
        weatherBox.addView(header("Wetter"))
        if (!has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            weatherBox.addView(askButton("Standort erlauben", Manifest.permission.ACCESS_COARSE_LOCATION)); return
        }
        showWeather()
        if (System.currentTimeMillis() - prefs.getLong("w_at", 0) < 30 * 60_000L) return
        locate { loc ->
            Thread {
                try {
                    val u = "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,weather_code" +
                        "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1"
                    val c = URL(String.format(Locale.US, u, loc.latitude, loc.longitude)).openConnection() as HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 8000
                    val j = JSONObject(c.inputStream.bufferedReader().readText())
                    val cur = j.getJSONObject("current"); val d = j.getJSONObject("daily")
                    val city = try {
                        @Suppress("DEPRECATION")
                        Geocoder(l, Locale.GERMANY).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.locality
                    } catch (_: Exception) { null }
                    prefs.edit().putLong("w_at", System.currentTimeMillis())
                        .putFloat("w_t", cur.getDouble("temperature_2m").toFloat()).putInt("w_c", cur.getInt("weather_code"))
                        .putFloat("w_max", d.getJSONArray("temperature_2m_max").getDouble(0).toFloat())
                        .putFloat("w_min", d.getJSONArray("temperature_2m_min").getDouble(0).toFloat())
                        .putString("w_city", city ?: prefs.getString("w_city", "Mein Standort")).apply()
                    main.post { refreshWeatherView() }
                } catch (_: Exception) {}
            }.start()
        }
    }

    private fun refreshWeatherView() { weatherBox.removeAllViews(); weatherBox.addView(header("Wetter")); showWeather() }

    private fun showWeather() {
        if (!prefs.contains("w_t")) { weatherBox.addView(Ui.text(l, "Wird geladen…", 15f, Ui.TEXT2), Ui.llp(-2, -2, t = 10.dp)); return }
        val (glyph, txt) = weatherText(prefs.getInt("w_c", 0))
        weatherBox.addView(Ui.text(l, prefs.getString("w_city", "") ?: "", 15f, weight = 600).apply { maxLines = 1 }, Ui.llp(-2, -2, t = 6.dp))
        weatherBox.addView(Ui.text(l, "${prefs.getFloat("w_t", 0f).roundToInt()}°", 44f, weight = 300))
        weatherBox.addView(GlyphView(l, glyph, Color.WHITE), Ui.llp(22.dp, 22.dp))
        weatherBox.addView(Ui.text(l, txt, 13f, weight = 600), Ui.llp(-2, -2, t = 2.dp))
        weatherBox.addView(Ui.text(l, "H: ${prefs.getFloat("w_max", 0f).roundToInt()}°  T: ${prefs.getFloat("w_min", 0f).roundToInt()}°", 13f, Ui.TEXT2))
    }

    private fun weatherText(code: Int) = when (code) {
        0 -> "sun" to "Klar"
        1, 2 -> "partly" to "Leicht bewölkt"
        3 -> "cloud" to "Bewölkt"
        45, 48 -> "fog" to "Nebel"
        in 51..57 -> "rain" to "Nieselregen"
        in 61..67, in 80..82 -> "rain" to "Regen"
        in 71..77, 85, 86 -> "snow" to "Schnee"
        in 95..99 -> "storm" to "Gewitter"
        else -> "cloud" to "Wolkig"
    }

    @SuppressLint("MissingPermission")
    private fun locate(done: (Location) -> Unit) {
        val lm = l.getSystemService(LocationManager::class.java)
        val last = lm.getProviders(true).mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }
            .maxByOrNull { it.time }
        if (last != null) { done(last); return }
        try { lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, l.mainExecutor) { it?.let(done) } } catch (_: Exception) {}
    }

    // ---------- Android-Widgets ----------
    fun startWidgets() = try { host.startListening() } catch (_: Exception) {}
    fun stopWidgets() = try { host.stopListening() } catch (_: Exception) {}

    private fun ids() = prefs.getString("widgets", "")!!.split(",").mapNotNull { it.toIntOrNull() }
    private fun saveIds(list: List<Int>) = prefs.edit().putString("widgets", list.joinToString(",")).apply()

    private fun loadWidgets() {
        widgetsBox.removeAllViews()
        for (id in ids()) {
            val info = awm.getAppWidgetInfo(id) ?: continue
            val hv = host.createView(l.applicationContext, id, info)
            val dens = resources.displayMetrics.density
            val w = resources.displayMetrics.widthPixels - 32.dp
            val h = maxOf(info.minHeight, 110.dp).coerceAtMost(420.dp)
            try { hv.updateAppWidgetSize(Bundle(), listOf(SizeF(w / dens, h / dens))) } catch (_: Exception) {}
            val frame = FrameLayout(l).apply { background = Ui.glass(24f.dp, 0x26FFFFFF, 0x40FFFFFF); clipToOutline = true }
            frame.addView(hv, LayoutParams(-1, h))
            if (editing) {
                val minus = FrameLayout(l).apply { background = Ui.round(13f.dp, 0xE6505055.toInt())
                    addView(GlyphView(l, "minus", Color.WHITE), LayoutParams(16.dp, 16.dp, Gravity.CENTER))
                    setOnClickListener { host.deleteAppWidgetId(id); saveIds(ids() - id); loadWidgets() } }
                frame.addView(minus, Ui.flp(26.dp, 26.dp, l = 8.dp, t = 8.dp))
            }
            widgetsBox.addView(frame, Ui.llp(-1, h, l = 16.dp, r = 16.dp, b = 16.dp))
        }
    }

    fun setEditing(on: Boolean) { editing = on; editBtn.text = if (on) "Fertig" else "Bearbeiten"; loadWidgets() }

    fun pickWidget() {
        val pm = l.packageManager
        val providers = awm.installedProviders.sortedWith(compareBy({ it.loadLabel(pm).toString().lowercase() }))
        val list = Ui.vbox(l).apply { setPadding(8.dp, 8.dp, 8.dp, 8.dp) }
        val dlg = AlertDialog.Builder(l, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Widget hinzufügen").setNegativeButton("Abbrechen", null).create()
        val byApp = providers.groupBy { it.provider.packageName }
        for ((pkg, ps) in byApp.entries.sortedBy { e -> appLabel(e.key).lowercase() }) {
            list.addView(Ui.text(l, appLabel(pkg), 13f, Ui.TEXT2, 600), Ui.llp(-1, -2, l = 8.dp, t = 12.dp, b = 4.dp))
            for (p in ps) {
                val row = Ui.hbox(l).apply { setPadding(8.dp, 6.dp, 8.dp, 6.dp) }
                row.addView(ImageView(l).apply { setImageDrawable(p.loadIcon(l, resources.displayMetrics.densityDpi)) }, Ui.llp(36.dp, 36.dp, r = 12.dp))
                val t = Ui.vbox(l)
                t.addView(Ui.text(l, p.loadLabel(pm), 16f))
                t.addView(Ui.text(l, "${p.targetCellWidth.takeIf { it > 0 } ?: "–"} × ${p.targetCellHeight.takeIf { it > 0 } ?: "–"}", 12f, Ui.TEXT2))
                row.addView(t)
                row.setOnClickListener { dlg.dismiss(); bind(p) }
                list.addView(row, Ui.llp(-1, -2))
            }
        }
        dlg.setView(ScrollView(l).apply { addView(list) })
        dlg.show()
    }

    private fun appLabel(pkg: String) = try {
        l.packageManager.getApplicationLabel(l.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun bind(p: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pendingId = id
        if (awm.bindAppWidgetIdIfAllowed(id, p.profile, p.provider, null)) configure(id)
        else l.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, p.profile), REQ_BIND)
    }

    private fun configure(id: Int) {
        val info = awm.getAppWidgetInfo(id)
        if (info?.configure != null) {
            try { host.startAppWidgetConfigureActivityForResult(l, id, 0, REQ_CONFIG, null); return } catch (_: Exception) {}
        }
        add(id)
    }

    private fun add(id: Int) { saveIds(ids() + id); loadWidgets(); l.pager.snapTo(0) }

    fun onResult(req: Int, res: Int, data: Intent?) {
        when (req) {
            REQ_BIND -> if (res == android.app.Activity.RESULT_OK) configure(pendingId) else host.deleteAppWidgetId(pendingId)
            REQ_CONFIG -> if (res == android.app.Activity.RESULT_OK) add(pendingId) else host.deleteAppWidgetId(pendingId)
        }
    }

    companion object {
        const val REQ_BIND = 101
        const val REQ_CONFIG = 102
    }
}
