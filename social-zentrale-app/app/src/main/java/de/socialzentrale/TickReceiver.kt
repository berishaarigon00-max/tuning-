package de.socialzentrale

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log

/** Wecker: Agent anstoßen (geplante Beiträge posten, Statistik holen). */
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        try {
            ZentraleService.start(ctx, ZentraleService.ACTION_TICK)
        } catch (e: Exception) {
            // Android erlaubt den Dienst gerade nicht (Akku-Optimierung aktiv) – Takt trotzdem ausführen.
            Log.w("Zentrale", "Dienst nicht startbar, Takt direkt", e)
            ZentraleService.scheduleTick(ctx)
            val app = ctx.applicationContext as ZentraleApp
            val wl = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zentrale:tick")
            wl.acquire(15 * 60 * 1000L)
            Thread {
                try { app.tick() } catch (t: Throwable) { Log.e("Zentrale", "Takt fehlgeschlagen", t) }
                finally { if (wl.isHeld) wl.release() }
            }.start()
        }
    }
}
