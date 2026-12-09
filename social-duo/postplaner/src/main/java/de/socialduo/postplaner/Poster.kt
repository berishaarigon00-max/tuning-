package de.socialduo.postplaner

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import de.socialduo.core.*
import kotlin.concurrent.thread

/** Postet fällige Beiträge. Wird vom Wecker, von „Jetzt posten“ und nach dem Neustart angestoßen. */
object Poster {
    var platformFactory: (Context, Store, Net) -> Platform = { c, s, n -> Platform.of(c, s, n) }
    private val lock = Any()

    /** Einen Beitrag auf allen gewählten Plattformen posten (schon erledigte werden übersprungen). */
    fun publish(ctx: Context, id: String, progress: (String) -> Unit = {}): Planned = synchronized(lock) {
        val ps = PlanStore(ctx); val store = Store(ctx); store.syncFromSister()
        val p = ps.get(id) ?: error("Beitrag nicht gefunden")
        p.status = "läuft"; ps.save(p)
        for (n in p.nets) {
            val r = p.results.getOrPut(n) { NetResult() }
            if (r.state == "fertig") continue
            try {
                val out = platformFactory(ctx, store, n).publish(p.draft(n)) { progress("${n.label}: $it") }
                r.state = "fertig"; r.link = out.link; r.note = out.note; r.error = ""; r.at = System.currentTimeMillis()
                Db.get(ctx).log("${n.label}: gepostet ${out.link}")
            } catch (e: Exception) {
                r.state = "fehler"; r.error = e.message ?: e.toString(); r.at = System.currentTimeMillis()
                Db.get(ctx).log("${n.label}: Posten fehlgeschlagen – ${r.error}")
            }
            ps.save(p)
        }
        p.status = if (p.done) "fertig" else "fehler"
        if (p.time == 0L) p.time = System.currentTimeMillis()
        ps.save(p)
        notify(ctx, p)
        return p
    }

    fun runDue(ctx: Context) { PlanStore(ctx).due().forEach { publish(ctx, it.id) }; schedule(ctx) }

    /** Wecker auf den nächsten geplanten Beitrag stellen (genau, falls erlaubt). */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val next = PlanStore(ctx).next()
        if (next == null) { am.cancel(pi); return }
        val at = maxOf(next.time, System.currentTimeMillis() + 5_000)
        if (exact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun exact(ctx: Context) = android.os.Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    const val CHANNEL = "posts"
    fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Posten", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel("work", "Läuft gerade", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notify(ctx: Context, p: Planned) {
        channel(ctx)
        val ok = p.nets.filter { p.results[it]?.state == "fertig" }; val bad = p.nets - ok.toSet()
        val text = buildString {
            if (ok.isNotEmpty()) append("Gepostet auf ${ok.joinToString { it.label }}")
            bad.forEach { append("\n${it.label}: ${p.results[it]?.error}") }
        }
        val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java).putExtra("tab", 1), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(if (bad.isEmpty()) "Beitrag veröffentlicht ✓" else "Posten teilweise fehlgeschlagen")
            .setContentText(text.lineSequence().first()).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(p.id.hashCode(), n) } catch (_: SecurityException) {}
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try { c.startForegroundService(Intent(c, PostService::class.java)) } catch (_: Exception) {
            val pr = goAsync(); thread { try { Poster.runDue(c) } finally { pr.finish() } }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Poster.schedule(c); Collector.schedule(c, 12) }
}

/** Vordergrund-Dienst, damit Android das Hochladen großer Videos nicht abbricht. */
class PostService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        Poster.channel(this)
        val n = Notification.Builder(this, "work").setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("Postplaner postet …").build()
        if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, n)
        thread {
            try { Poster.runDue(this) } catch (_: Exception) {}
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(id)
        }
        return START_NOT_STICKY
    }
}
