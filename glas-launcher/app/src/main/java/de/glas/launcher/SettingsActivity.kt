package de.glas.launcher

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast

/** Einrichtung & Einstellungen: Standard-Launcher, alle Berechtigungen, Raster, Hintergrund. */
class SettingsActivity : Activity() {
    private lateinit var list: LinearLayout
    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        val scroll = ScrollView(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        list = Ui.vbox(this)
        scroll.addView(list)
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            list.setPadding(0, b.top + 12.dp, 0, b.bottom + 30.dp); ins
        }
    }

    override fun onResume() { super.onResume(); build() }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun build() {
        list.removeAllViews()
        val welcome = intent.getBooleanExtra("welcome", false)
        list.addView(Ui.text(this, if (welcome) "Willkommen bei Glas" else "Glas anpassen", 32f, weight = 700), Ui.llp(-1, -2, l = 20.dp, b = 6.dp))
        list.addView(Ui.text(this, if (welcome) "Ein paar Schritte, dann ist alles bereit. Jeder Punkt lässt sich später hier ändern."
            else "Einstellungen für deinen Home-Bildschirm.", 15f, Ui.TEXT2), Ui.llp(-1, -2, l = 20.dp, r = 20.dp, b = 10.dp))

        section("Einrichten")
        val g1 = group()
        val isHome = isDefaultHome()
        row(g1, "Als Standard-Launcher festlegen", if (isHome) "Erledigt – Home-Taste öffnet Glas" else "Damit die Home-Taste zu Glas führt", isHome) { requestHome() }
        val nl = notificationAccess()
        row(g1, "Benachrichtigungszugriff", "Rote Zähler an Apps + Musiksteuerung", nl) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        row(g1, "Systemeinstellungen ändern", "Helligkeit & Rotationssperre im Kontrollzentrum", Settings.System.canWrite(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) }
        row(g1, "„Nicht stören“ steuern", "Fokus-Taste im Kontrollzentrum",
            getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        row(g1, "Kalender", "Termine in der Heute-Ansicht", has(Manifest.permission.READ_CALENDAR)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1) }
        row(g1, "Standort (ungefähr)", "Wetter in der Heute-Ansicht", has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 2) }
        row(g1, "Kontakte", "Kontakte in der Suche finden", has(Manifest.permission.READ_CONTACTS)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 3) }
        row(g1, "Bluetooth-Status", "Bluetooth-Taste im Kontrollzentrum", has(Manifest.permission.BLUETOOTH_CONNECT)) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 4) }

        section("Home-Bildschirm")
        val g2 = group()
        val cols = prefs.getInt("cols", 4)
        row(g2, "Raster", if (cols == 4) "4 × 6 (größere Symbole)" else "5 × 6 (mehr Apps)", null) {
            prefs.edit().putInt("cols", if (cols == 4) 5 else 4).apply(); build() }
        switch(g2, "Zähler an App-Symbolen", "badges", true)
        switch(g2, "Neue Apps auf den Home-Bildschirm", "new_apps_home", true)
        row(g2, "Hintergrundbild ändern", null, null) {
            try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Hintergrund")) }
            catch (e: Exception) { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) } }
        row(g2, "Anordnung zurücksetzen", "Alle Seiten neu aufbauen", null) {
            android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Home-Bildschirm zurücksetzen?").setMessage("Ordner und deine Anordnung gehen verloren.")
                .setPositiveButton("Zurücksetzen") { _, _ ->
                    prefs.edit().remove("layout").apply()
                    Toast.makeText(this, "Wird beim nächsten Öffnen neu aufgebaut.", Toast.LENGTH_SHORT).show()
                    finishAffinity(); startActivity(Intent(this, LauncherActivity::class.java)) }
                .setNegativeButton("Abbrechen", null).show()
        }

        section("Bedienung")
        val g3 = group()
        listOf(
            "Nach unten wischen (Mitte)" to "Suche",
            "Oben rechts nach unten wischen" to "Kontrollzentrum",
            "Oben links nach unten wischen" to "Mitteilungen",
            "Nach rechts wischen" to "Heute-Ansicht mit Widgets",
            "Ganz nach links wischen" to "App-Mediathek",
            "Symbol lang drücken" to "Schnellaktionen / Bearbeiten",
            "Symbol auf Symbol ziehen" to "Ordner erstellen",
        ).forEach { (a, b) -> row(g3, a, b, null, chevron = false) {} }

        if (welcome) {
            val done = Ui.text(this, "Los geht's", 17f, weight = 600).apply {
                gravity = Gravity.CENTER; background = Ui.round(14f.dp, Ui.BLUE); setOnClickListener { finish() } }
            list.addView(done, Ui.llp(-1, 52.dp, l = 20.dp, r = 20.dp, t = 24.dp))
        }
        list.addView(Ui.text(this, "Glas 1.0 · eigenständiger Launcher, nicht mit Apple verbunden", 12f, 0x66FFFFFF).apply {
            gravity = Gravity.CENTER }, Ui.llp(-1, -2, t = 24.dp))
    }

    private fun section(t: String) = list.addView(Ui.text(this, t.uppercase(), 13f, Ui.TEXT2, 500), Ui.llp(-1, -2, l = 34.dp, t = 22.dp, b = 6.dp))

    private fun group() = Ui.vbox(this).apply { background = Ui.round(14f.dp, 0xFF1C1C1E.toInt()) }
        .also { list.addView(it, Ui.llp(-1, -2, l = 16.dp, r = 16.dp)) }

    private fun row(g: LinearLayout, title: String, sub: String?, ok: Boolean?, chevron: Boolean = true, click: () -> Unit) {
        if (g.childCount > 0) g.addView(View(this).apply { setBackgroundColor(0xFF38383A.toInt()) }, Ui.llp(-1, 1, l = 16.dp))
        val r = Ui.hbox(this).apply { setPadding(16.dp, 12.dp, 14.dp, 12.dp); minimumHeight = 50.dp; setOnClickListener { click() } }
        val t = Ui.vbox(this)
        t.addView(Ui.text(this, title, 16.5f))
        if (sub != null) t.addView(Ui.text(this, sub, 13f, Ui.TEXT2), Ui.llp(-2, -2, t = 3.dp))
        r.addView(t, Ui.llp(0, -2, 1f))
        when (ok) {
            true -> r.addView(Ui.text(this, "✓", 18f, 0xFF30D158.toInt(), 700))
            false -> r.addView(Ui.text(this, "Erlauben", 15f, Ui.BLUE, 600))
            null -> if (chevron) r.addView(GlyphView(this, "chev", 0xFF8E8E93.toInt()), Ui.llp(16.dp, 16.dp))
        }
        g.addView(r)
    }

    private fun switch(g: LinearLayout, title: String, key: String, def: Boolean) {
        if (g.childCount > 0) g.addView(View(this).apply { setBackgroundColor(0xFF38383A.toInt()) }, Ui.llp(-1, 1, l = 16.dp))
        val r = Ui.hbox(this).apply { setPadding(16.dp, 6.dp, 14.dp, 6.dp); minimumHeight = 50.dp }
        r.addView(Ui.text(this, title, 16.5f), Ui.llp(0, -2, 1f))
        r.addView(Switch(this).apply { isChecked = prefs.getBoolean(key, def)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean(key, v).apply() } })
        g.addView(r)
    }

    private fun isDefaultHome(): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
    }

    private fun requestHome() {
        val rm = getSystemService(RoleManager::class.java)
        if (rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
            try { startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 9); return } catch (_: Exception) {}
        }
        startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
    }

    private fun notificationAccess(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    }
}
