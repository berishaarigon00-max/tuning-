package de.socialduo.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.util.Calendar
import java.util.concurrent.Executors

/** Holt die Zahlen aller verbundenen Konten, speichert sie und schickt sie (falls eingerichtet) nach Google Sheets. */
object Collector {
    private val lock = Any()
    var platformFactory: (Context, Store, Net) -> Platform = { c, s, n -> Platform.of(c, s, n) }

    data class Result(val ok: List<Net>, val failed: Map<Net, String>, val exported: Boolean, val notes: List<String>)

    fun run(ctx: Context, export: Boolean = true): Result = synchronized(lock) {
        val store = Store(ctx); store.syncFromSister()
        val db = Db.get(ctx)
        val ok = mutableListOf<Net>(); val failed = mutableMapOf<Net, String>(); val notes = mutableListOf<String>()
        for (a in store.connected()) {
            try {
                val first = store.long("fetched_" + a.net.key) == 0L
                val f = platformFactory(ctx, store, a.net).fetch(if (first) 28 else 3)
                db.putDays(f.days); db.putPosts(f.posts); db.putAudience(a.net, f.audience)
                store.set("fetched_" + a.net.key, System.currentTimeMillis()); store.set("error_" + a.net.key, null)
                ok += a.net; notes += f.notes
                db.log("${a.net.label}: ${f.posts.size} Beiträge, ${f.days.size} Tageswerte geholt")
            } catch (e: Exception) {
                failed[a.net] = e.message ?: e.javaClass.simpleName
                store.set("error_" + a.net.key, failed[a.net])
                db.log("${a.net.label}: Fehler – ${failed[a.net]}")
            }
        }
        var exported = false
        if (export && Bridge(ctx, store).configured && store.bool("auto_export", true) && ok.isNotEmpty()) {
            try { exportSheets(ctx); exported = true } catch (e: Exception) { db.log("Google Sheets: Fehler – ${e.message}"); notes += "Google Sheets: ${e.message}" }
        }
        store.set("last_run", System.currentTimeMillis())
        Result(ok, failed, exported, notes.distinct())
    }

    const val DAY_SHEET = "Tage"
    const val POST_SHEET = "Beiträge"
    const val AUDIENCE_SHEET = "Zielgruppe"
    val DAY_COLUMNS = listOf("followers" to "Follower", "new_followers" to "Neue Follower", "reach" to "Reichweite", "views" to "Aufrufe",
        "interactions" to "Interaktionen", "likes" to "Likes", "comments" to "Kommentare", "shares" to "Geteilt", "saves" to "Gespeichert",
        "link_taps" to "Link-Klicks", "engaged" to "Interagierende Konten", "following" to "Folgt", "posts_total" to "Beiträge gesamt")

    /** Tabellen wie bei Windsor: eine Zeile pro Tag und Plattform, eine pro Beitrag, Zielgruppe. */
    fun exportSheets(ctx: Context, days: Int = 120): Int {
        val store = Store(ctx); val db = Db.get(ctx); val bridge = Bridge(ctx, store)
        val from = Platform.day(Platform.dayStart(days)); val to = Platform.today()
        val names = store.accounts().associate { it.net to it.name }
        val dayRows = db.days(from, to).groupBy { it.day to it.net }.toSortedMap(compareBy({ it.first }, { it.second.ordinal })).map { (k, vs) ->
            val m = vs.associate { it.metric to it.value }
            listOf<Any?>(k.first, k.second.label, names[k.second] ?: "") + DAY_COLUMNS.map { (key, _) -> m[key] }
        }
        bridge.rows(DAY_SHEET, listOf("Datum", "Plattform", "Konto") + DAY_COLUMNS.map { it.second }, dayRows, 2)
        val wd = listOf("So", "Mo", "Di", "Mi", "Do", "Fr", "Sa")
        val postRows = db.posts(since = Platform.dayStart(365)).map { p ->
            val c = Calendar.getInstance().apply { timeInMillis = p.time }
            listOf<Any?>(p.net.label, p.id, Platform.day(p.time), Fmt.time(p.time), wd[c.get(Calendar.DAY_OF_WEEK) - 1], p.type,
                p.caption.replace("\n", " ").take(300), p.link, p.views, p.reach, p.likes, p.comments, p.shares, p.saves, p.interactions,
                p.engagement?.let { Math.round(it * 100) / 100.0 })
        }
        bridge.rows(POST_SHEET, listOf("Plattform", "ID", "Datum", "Uhrzeit", "Wochentag", "Typ", "Text", "Link", "Aufrufe", "Reichweite",
            "Likes", "Kommentare", "Geteilt", "Gespeichert", "Interaktionen", "Engagement %"), postRows, 2)
        val aud = db.audience().filter { it.kind != "Online" }.map { listOf<Any?>(it.net.label, it.kind, it.key, it.value, to) }
        if (aud.isNotEmpty()) bridge.rows(AUDIENCE_SHEET, listOf("Plattform", "Art", "Wert", "Anzahl", "Stand"), aud, 3)
        store.set("exported", System.currentTimeMillis())
        db.log("Google Sheets: ${dayRows.size} Tageszeilen, ${postRows.size} Beiträge übertragen")
        return dayRows.size + postRows.size
    }

    /** Alle 6 Stunden automatisch (nur mit Internet). */
    fun schedule(ctx: Context, hours: Int = 6) {
        val js = ctx.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(JOB_ID)?.intervalMillis == hours * 3_600_000L) return
        js.schedule(JobInfo.Builder(JOB_ID, ComponentName(ctx, SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setPeriodic(hours * 3_600_000L, 30 * 60_000L).build())
    }
    const val JOB_ID = 4711
}

class SyncJob : JobService() {
    private val pool = Executors.newSingleThreadExecutor()
    override fun onStartJob(p: JobParameters): Boolean {
        pool.execute { try { Collector.run(this) } catch (_: Exception) {} finally { jobFinished(p, false) } }
        return true
    }
    override fun onStopJob(p: JobParameters) = true
}

/** Auswertungen über die gespeicherten Daten. */
object Analysis {
    /** Summe einer Tageskennzahl je Plattform in einem Zeitraum. */
    fun sum(db: Db, metric: String, from: String, to: String, net: Net? = null) =
        db.days(from, to, net).filter { it.metric == metric }.sumOf { it.value }

    /** Letzter bekannter Wert (z. B. Follower) am oder vor einem Tag. */
    fun last(db: Db, metric: String, net: Net, until: String): Double? =
        db.days("2000-01-01", until, net).filter { it.metric == metric }.maxByOrNull { it.day }?.value

    fun series(db: Db, metric: String, from: String, to: String, net: Net) =
        db.days(from, to, net).filter { it.metric == metric }.map { it.day to it.value }

    /** Wochentag (Mo=0) × Stunde → Ø Engagement in % und Anzahl Beiträge. */
    fun bestTimes(posts: List<PostStat>): Pair<Array<DoubleArray>, Array<IntArray>> {
        val sum = Array(7) { DoubleArray(24) }; val n = Array(7) { IntArray(24) }
        posts.forEach { p ->
            val e = p.engagement ?: return@forEach
            val c = Calendar.getInstance().apply { timeInMillis = p.time }
            val d = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7; val h = c.get(Calendar.HOUR_OF_DAY)
            sum[d][h] += e; n[d][h]++
        }
        for (d in 0..6) for (h in 0..23) if (n[d][h] > 0) sum[d][h] /= n[d][h]
        return sum to n
    }

    /** Die besten [k] Zeitfenster (mind. 1 Beitrag), als Text „Di 18 Uhr“. */
    fun topSlots(posts: List<PostStat>, k: Int = 3): List<Pair<String, Double>> {
        val (avg, n) = bestTimes(posts)
        val days = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
        return (0..6).flatMap { d -> (0..23).filter { n[d][it] > 0 }.map { h -> "${days[d]} $h Uhr" to avg[d][h] } }.sortedByDescending { it.second }.take(k)
    }
}
