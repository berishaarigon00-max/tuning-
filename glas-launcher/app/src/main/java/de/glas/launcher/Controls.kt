package de.glas.launcher

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast

/** Alle Steuerelemente, die man ins Kontrollzentrum legen kann. */
class Control(
    val id: String, val name: String, val glyph: String, val onColor: Int,
    val isOn: (Activity) -> Boolean = { false },
    val run: (Activity) -> Unit,
)

object Controls {
    var torchOn = false
    var torchId: String? = null

    val DEFAULT = listOf("rotate", "mute", "flashlight", "timer", "calc", "camera", "screenshot", "dark", "saver", "location", "lock", "volume")

    private fun open(a: Activity, i: Intent) {
        try { a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); a.finish() }
        catch (e: Exception) { Toast.makeText(a, "Auf diesem Gerät nicht verfügbar", Toast.LENGTH_SHORT).show() }
    }

    private fun pkg(a: Activity, vararg pkgs: String, fallback: Intent? = null) {
        val i = pkgs.firstNotNullOfOrNull { a.packageManager.getLaunchIntentForPackage(it) } ?: fallback
        if (i != null) open(a, i) else Toast.makeText(a, "App nicht gefunden", Toast.LENGTH_SHORT).show()
    }

    fun askWrite(a: Activity) {
        Toast.makeText(a, "Bitte „Systemeinstellungen ändern“ für Glas erlauben", Toast.LENGTH_LONG).show()
        a.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${a.packageName}")))
    }

    fun needEdge(a: Activity, action: (EdgeService) -> Unit) {
        val s = EdgeService.instance
        if (s == null) {
            Toast.makeText(a, "Dafür in Glas-Einstellungen → Bedienungshilfen die Glas-Bedienungshilfe einschalten", Toast.LENGTH_LONG).show()
            a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        a.finish()
        android.os.Handler(a.mainLooper).postDelayed({ action(s) }, 350) // erst Kontrollzentrum schließen
    }

    fun findTorch(ctx: Context) {
        if (torchId != null) return
        try {
            val cam = ctx.getSystemService(CameraManager::class.java)
            torchId = cam.cameraIdList.firstOrNull { cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        } catch (_: Exception) {}
    }

    val ALL: List<Control> = listOf(
        Control("rotate", "Ausrichtungssperre", "rotate", 0xFFFFFFFF.toInt(),
            { Settings.System.getInt(it.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0 }) { a ->
            if (!Settings.System.canWrite(a)) return@Control askWrite(a)
            val locked = Settings.System.getInt(a.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0
            Settings.System.putInt(a.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (locked) 1 else 0)
        },
        Control("mute", "Stumm", "bellslash", 0xFFFF453A.toInt(),
            { it.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL }) { a ->
            val am = a.getSystemService(AudioManager::class.java)
            try {
                am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
            } catch (e: SecurityException) {
                Toast.makeText(a, "Bitte „Nicht stören“-Zugriff für Glas erlauben", Toast.LENGTH_LONG).show()
                a.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
        },
        Control("flashlight", "Taschenlampe", "flashlight", 0xFFFFFFFF.toInt(), { torchOn }) { a ->
            findTorch(a)
            val id = torchId ?: return@Control Toast.makeText(a, "Keine Taschenlampe gefunden", Toast.LENGTH_SHORT).show()
            try { a.getSystemService(CameraManager::class.java).setTorchMode(id, !torchOn) } catch (_: Exception) {}
        },
        Control("timer", "Timer", "timer", 0, run = { open(it, Intent(AlarmClock.ACTION_SET_TIMER)) }),
        Control("alarm", "Wecker", "alarm", 0, run = { open(it, Intent(AlarmClock.ACTION_SHOW_ALARMS)) }),
        Control("stopwatch", "Stoppuhr", "timer", 0, run = { pkg(it, "com.sec.android.app.clockpackage", "com.google.android.deskclock", fallback = Intent(AlarmClock.ACTION_SHOW_ALARMS)) }),
        Control("calc", "Rechner", "calc", 0, run = { a ->
            val i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            if (i.resolveActivity(a.packageManager) != null) open(a, i) else pkg(a, "com.sec.android.app.popupcalculator", "com.google.android.calculator")
        }),
        Control("camera", "Kamera", "camera", 0, run = { open(it, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }),
        Control("screenshot", "Bildschirmfoto", "screenshot", 0, run = { a -> needEdge(a) { it.screenshot() } }),
        Control("lock", "Sperren", "lockclosed", 0, run = { a -> needEdge(a) { it.lock() } }),
        Control("dark", "Dunkelmodus", "contrast", 0xFFFFFFFF.toInt(),
            { (it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES },
            { open(it, Intent(Settings.ACTION_DISPLAY_SETTINGS)) }),
        Control("saver", "Stromsparmodus", "battery", 0xFFFFD60A.toInt(),
            { it.getSystemService(PowerManager::class.java).isPowerSaveMode },
            { open(it, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) }),
        Control("location", "Standort", "location", 0xFF0A84FF.toInt(),
            { it.getSystemService(LocationManager::class.java).isLocationEnabled },
            { open(it, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }),
        Control("nfc", "NFC", "nfc", 0xFF0A84FF.toInt(), { NfcAdapter.getDefaultAdapter(it)?.isEnabled == true },
            { open(it, Intent(Settings.Panel.ACTION_NFC)) }),
        Control("hotspot", "Hotspot", "hotspot", 0xFF30D158.toInt(), run = { open(it, Intent(Settings.ACTION_WIRELESS_SETTINGS)) }),
        Control("volume", "Ton & Lautstärke", "speaker", 0, run = { open(it, Intent(Settings.Panel.ACTION_VOLUME)) }),
        Control("notes", "Notizen", "pencil", 0, run = { pkg(it, "com.samsung.android.app.notes", "com.google.android.keep") }),
        Control("recorder", "Sprachmemos", "mic", 0, run = { pkg(it, "com.sec.android.app.voicenote", "com.google.android.apps.recorder") }),
        Control("photos", "Fotos", "photo", 0, run = { a ->
            val i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY); open(a, i) }),
        Control("dnd", "Nicht stören", "moon", 0xFF5E5CE6.toInt(),
            { it.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL }) { a ->
            val nm = a.getSystemService(NotificationManager::class.java)
            if (!nm.isNotificationPolicyAccessGranted) {
                Toast.makeText(a, "Bitte „Nicht stören“-Zugriff für Glas erlauben", Toast.LENGTH_LONG).show()
                a.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            } else nm.setInterruptionFilter(
                if (nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) NotificationManager.INTERRUPTION_FILTER_ALL
                else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        },
        Control("settings", "Einstellungen", "gear", 0, run = { open(it, Intent(it, SettingsActivity::class.java)) }),
        Control("wallet", "Wallet", "card", 0, run = { pkg(it, "com.samsung.android.spay", "com.google.android.apps.walletnfcrel") }),
        Control("qr", "Code-Scanner", "qr", 0, run = { pkg(it, "com.google.ar.lens", fallback = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }),
    )

    fun byId(id: String) = ALL.firstOrNull { it.id == id }

    fun selected(ctx: Context): MutableList<String> {
        val s = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).getString("cc_controls", null)
        return (s?.split(",")?.filter { byId(it) != null } ?: DEFAULT).toMutableList()
    }

    fun save(ctx: Context, ids: List<String>) =
        ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putString("cc_controls", ids.joinToString(",")).apply()
}
