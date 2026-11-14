package de.heyclaude

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Nach Neustart/Update: Android erlaubt keinen Mikrofon-Dienst direkt beim Hochfahren,
 * daher eine Benachrichtigung, die die Erkennung mit einem Tippen wieder startet.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Prefs(ctx).enabled) WakeWordService.showResumeNotification(ctx)
    }
}

/** Kachel in den Schnelleinstellungen zum Ein-/Ausschalten. */
class ToggleTileService : TileService() {
    override fun onStartListening() = update()

    override fun onClick() {
        if (WakeWordService.running) {
            WakeWordService.stop(this)
        } else {
            // Mikrofon-Dienst darf nur aus einer sichtbaren App starten -> über die App
            val intent = Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_AUTOSTART, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 4, intent, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        }
        update()
    }

    private fun update() {
        qsTile?.apply {
            state = if (WakeWordService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
