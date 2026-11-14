package de.heyclaude

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var statusText: TextView
    private lateinit var heardText: TextView
    private lateinit var toggle: Button
    private val checks = mutableListOf<Check>()

    private class Check(val view: TextView, val button: Button?, val ok: () -> Boolean, val label: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        WakeWordService.createChannels(this)
        setContentView(buildUi())
        requestBasics()
        if (intent.getBooleanExtra(EXTRA_AUTOSTART, false) && hasMic()) WakeWordService.start(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTOSTART, false) && hasMic()) WakeWordService.start(this)
    }

    override fun onResume() {
        super.onResume()
        // Nach App-Update wieder einschalten, wenn vorher aktiv
        if (prefs.enabled && !WakeWordService.running && hasMic()) WakeWordService.start(this)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacksAndMessages(null)
    }

    private fun refresh() {
        val on = WakeWordService.running
        statusText.text = if (on) WakeWordService.status else "Aus"
        statusText.setTextColor(if (on) GREEN else Color.GRAY)
        heardText.text = buildString {
            if (WakeWordService.lastHeard.isNotBlank()) append("Zuletzt gehört: „${WakeWordService.lastHeard}“\n")
            append("Ausgelöst: ${WakeWordService.triggerCount}×")
        }
        toggle.text = if (on) "Ausschalten" else "Einschalten"
        for (c in checks) {
            val ok = c.ok()
            c.view.text = (if (ok) "✓  " else "✗  ") + c.label
            c.view.setTextColor(if (ok) GREEN else ORANGE)
            c.button?.visibility = if (ok) View.GONE else View.VISIBLE
        }
        ui.postDelayed(::refresh, 700)
    }

    // ---------- Berechtigungen ----------
    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun hasNotif() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    private fun hasOverlay() = Settings.canDrawOverlays(this)
    private fun hasBattery() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    private fun hasA11y(): Boolean {
        val me = ComponentName(this, VoiceButtonService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun requestBasics() {
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        val missing = wanted
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    // ---------- Oberfläche ----------
    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }

        root += TextView(this).apply {
            text = "Hey Claude"
            textSize = 28f
            setTypeface(typeface, Typeface.BOLD)
        }
        root += TextView(this).apply {
            text = "Sag „Hey Claude“ – auch bei ausgeschaltetem Bildschirm – und Claude öffnet sich. " +
                "Die Erkennung läuft komplett offline auf dem Handy."
            alpha = 0.75f
            setPadding(0, dp(4), 0, dp(16))
        }

        // Status-Karte
        val card = card()
        statusText = TextView(this).apply { textSize = 18f; setTypeface(typeface, Typeface.BOLD) }
        heardText = TextView(this).apply { alpha = 0.7f; setPadding(0, dp(6), 0, dp(12)) }
        toggle = Button(this).apply {
            setOnClickListener {
                if (WakeWordService.running) {
                    WakeWordService.stop(this@MainActivity)
                } else if (!hasMic()) {
                    requestBasics()
                } else {
                    WakeWordService.start(this@MainActivity)
                }
                ui.postDelayed({ refresh() }, 300)
            }
        }
        card += statusText; card += heardText; card += toggle
        root += card

        // Einrichtung
        root += header("Einrichtung")
        val setup = card()
        addCheck(setup, "Mikrofon", ::hasMic, "Erlauben") { requestBasics() }
        addCheck(setup, "Benachrichtigungen", ::hasNotif, "Erlauben") { requestBasics() }
        addCheck(setup, "Über anderen Apps anzeigen (nötig, damit Claude aus dem Hintergrund startet)",
            ::hasOverlay, "Öffnen") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        addCheck(setup, "Akku nicht einschränken (sonst beendet Samsung die App)", ::hasBattery, "Öffnen") {
            @Suppress("BatteryLife")
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        addCheck(setup, "Claude-App gefunden", { ClaudeLauncher.claudePackage(this) != null }, "Play Store") {
            startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("market://details?id=${ClaudeLauncher.CLAUDE_PACKAGE}")))
        }
        addCheck(setup, "Optional: Sprachmodus automatisch antippen (Bedienungshilfe)", ::hasA11y, "Öffnen") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        root += setup

        // Einstellungen
        root += header("Wie soll Claude starten?")
        val settings = card()
        settings += hint("Probiere die Methoden mit „Testen“ aus und nimm die, bei der Claude direkt im Sprachchat startet.")
        val methods = LaunchMethod.entries.toList()
        val available = ClaudeLauncher.available(this)
        val methodSpinner = spinner(methods.map { m ->
            if (m == LaunchMethod.AUTO || m in available) m.label else "${m.label} – nicht unterstützt"
        }, prefs.launchMethod.ordinal) { prefs.launchMethod = methods[it] }
        settings += methodSpinner
        settings += Button(this).apply {
            text = "Testen: Claude jetzt öffnen"
            setOnClickListener { startActivity(Intent(this@MainActivity, LaunchActivity::class.java)) }
        }

        settings += label("Empfindlichkeit")
        val sens = Sensitivity.entries.toList()
        settings += spinner(sens.map { it.label }, prefs.sensitivity.ordinal) { prefs.sensitivity = sens[it] }

        settings += label("Mikrofon nach dem Auslösen freigeben für")
        val pauses = listOf(5, 10, 15, 30, 60, 120)
        settings += spinner(pauses.map { "$it Sekunden" }, pauses.indexOf(prefs.pauseSeconds).coerceAtLeast(0)) {
            prefs.pauseSeconds = pauses[it]
        }

        settings += label("Beschriftung des Sprachmodus-Knopfs in Claude (für die Bedienungshilfe, durch Komma getrennt)")
        settings += EditText(this).apply {
            setText(prefs.voiceButtonLabels)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { prefs.voiceButtonLabels = s.toString() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        root += settings

        root += hint("Tipp: Sprich „Hey Claude“ englisch aus („Hej Klood“) und mach danach eine kurze Pause. " +
            "Nach einem Neustart des Handys einmal auf die Benachrichtigung tippen, um die Erkennung wieder zu starten.")

        return ScrollView(this).apply { addView(root) }
    }

    private fun addCheck(parent: LinearLayout, label: String, ok: () -> Boolean, action: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val tv = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btn = Button(this).apply { text = action; setOnClickListener { onClick() } }
        row.addView(tv); row.addView(btn)
        parent += row
        checks += Check(tv, btn, ok, label)
    }

    private fun spinner(items: List<String>, selected: Int, onSelect: (Int) -> Unit) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(selected)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onSelect(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.argb(28, 128, 128, 128))
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
    }

    private fun header(t: String) = TextView(this).apply {
        text = t; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(12), 0, dp(8))
    }

    private fun label(t: String) = TextView(this).apply { text = t; alpha = 0.8f; setPadding(0, dp(14), 0, dp(2)) }
    private fun hint(t: String) = TextView(this).apply { text = t; alpha = 0.65f; textSize = 13f; setPadding(0, dp(4), 0, dp(8)) }

    private operator fun LinearLayout.plusAssign(v: View) = addView(v)
    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        const val EXTRA_AUTOSTART = "autostart"
        private val GREEN = Color.rgb(47, 180, 100)
        private val ORANGE = Color.rgb(230, 120, 40)
    }
}
