package de.socialzentrale

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * Vordergrund-Dienst: hält die Zentrale am Leben, solange das Handy an ist.
 * Zusätzlich weckt ein Wecker alle ~10 Minuten den Agenten, auch im Energiesparmodus (Doze).
 */
class ZentraleService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val app = application as ZentraleApp
        val doTick = intent?.action == ACTION_TICK
        Thread {
            val wl = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zentrale:tick")
            wl.acquire(15 * 60 * 1000L) // ein Upload kann ein paar Minuten dauern
            try {
                app.ensureStarted()
                if (doTick) app.tick()
            } catch (e: Throwable) {
                Log.e("Zentrale", "Start/Takt fehlgeschlagen", e)
            } finally {
                if (wl.isHeld) wl.release()
            }
        }.start()
        scheduleTick(this)
        return START_STICKY
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, ZentraleApp.CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Social-Zentrale ist aktiv")
            .setContentText("Postet geplante Beiträge automatisch.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_TICK = "de.socialzentrale.TICK"
        private const val EVERY = 10 * 60 * 1000L

        fun start(ctx: Context, action: String? = null) {
            ctx.startForegroundService(Intent(ctx, ZentraleService::class.java).setAction(action))
        }

        fun scheduleTick(ctx: Context) {
            val am = ctx.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(
                ctx, 0, Intent(ctx, TickReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY, pi)
        }
    }
}
