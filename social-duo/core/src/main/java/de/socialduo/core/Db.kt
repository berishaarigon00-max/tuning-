package de.socialduo.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Ein Tageswert eines Kontos, z. B. Reichweite am 03.12. */
data class DayValue(val day: String, val net: Net, val metric: String, val value: Double)

/** Ein Beitrag mit seinen Zahlen. */
data class PostStat(
    val net: Net, val id: String, val time: Long, val type: String, val caption: String, val link: String, val thumb: String,
    val views: Long? = null, val reach: Long? = null, val likes: Long? = null, val comments: Long? = null,
    val shares: Long? = null, val saves: Long? = null,
) {
    val interactions get() = listOfNotNull(likes, comments, shares, saves).sum()
    /** Interaktionen je Aufruf (oder je Reichweite) in Prozent. */
    val engagement: Double? get() = (views ?: reach)?.takeIf { it > 0 }?.let { interactions * 100.0 / it }
}

/** Zielgruppe: Art (Alter, Geschlecht, Land, Stadt) → Wert → Anzahl. */
data class AudienceRow(val net: Net, val kind: String, val key: String, val value: Long)

class Db(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "daten.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE day(day TEXT, net TEXT, metric TEXT, value REAL, PRIMARY KEY(day, net, metric))")
        db.execSQL("""CREATE TABLE post(net TEXT, id TEXT, time INTEGER, type TEXT, caption TEXT, link TEXT, thumb TEXT,
            views INTEGER, reach INTEGER, likes INTEGER, comments INTEGER, shares INTEGER, saves INTEGER, PRIMARY KEY(net, id))""")
        db.execSQL("CREATE TABLE audience(net TEXT, kind TEXT, key TEXT, value INTEGER, PRIMARY KEY(net, kind, key))")
        db.execSQL("CREATE TABLE log(time INTEGER, text TEXT)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    fun putDays(vs: List<DayValue>) = writableDatabase.run {
        beginTransaction()
        try {
            vs.forEach { v -> insertWithOnConflict("day", null, ContentValues().apply {
                put("day", v.day); put("net", v.net.key); put("metric", v.metric); put("value", v.value) }, SQLiteDatabase.CONFLICT_REPLACE) }
            setTransactionSuccessful()
        } finally { endTransaction() }
    }

    fun putPosts(ps: List<PostStat>) = writableDatabase.run {
        beginTransaction()
        try {
            ps.forEach { p -> insertWithOnConflict("post", null, ContentValues().apply {
                put("net", p.net.key); put("id", p.id); put("time", p.time); put("type", p.type); put("caption", p.caption)
                put("link", p.link); put("thumb", p.thumb); put("views", p.views); put("reach", p.reach); put("likes", p.likes)
                put("comments", p.comments); put("shares", p.shares); put("saves", p.saves) }, SQLiteDatabase.CONFLICT_REPLACE) }
            setTransactionSuccessful()
        } finally { endTransaction() }
    }

    fun putAudience(net: Net, rows: List<AudienceRow>) = writableDatabase.run {
        if (rows.isEmpty()) return@run
        beginTransaction()
        try {
            delete("audience", "net=?", arrayOf(net.key))
            rows.forEach { r -> insert("audience", null, ContentValues().apply {
                put("net", r.net.key); put("kind", r.kind); put("key", r.key); put("value", r.value) }) }
            setTransactionSuccessful()
        } finally { endTransaction() }
    }

    fun days(from: String, to: String, net: Net? = null): List<DayValue> {
        val sel = "day>=? AND day<=?" + (if (net != null) " AND net=?" else "")
        val args = listOfNotNull(from, to, net?.key).toTypedArray()
        return readableDatabase.query("day", null, sel, args, null, null, "day").use { c ->
            buildList { while (c.moveToNext()) Net.of(c.getString(1))?.let { add(DayValue(c.getString(0), it, c.getString(2), c.getDouble(3))) } }
        }
    }

    fun posts(net: Net? = null, since: Long = 0): List<PostStat> =
        readableDatabase.query("post", null, "time>=?" + (if (net != null) " AND net=?" else ""),
            listOfNotNull(since.toString(), net?.key).toTypedArray(), null, null, "time DESC").use { c ->
            fun n(i: Int) = if (c.isNull(i)) null else c.getLong(i)
            buildList { while (c.moveToNext()) Net.of(c.getString(0))?.let {
                add(PostStat(it, c.getString(1), c.getLong(2), c.getString(3) ?: "", c.getString(4) ?: "", c.getString(5) ?: "",
                    c.getString(6) ?: "", n(7), n(8), n(9), n(10), n(11), n(12))) } }
        }

    fun audience(net: Net? = null): List<AudienceRow> =
        readableDatabase.query("audience", null, if (net != null) "net=?" else null, net?.let { arrayOf(it.key) }, null, null, "value DESC").use { c ->
            buildList { while (c.moveToNext()) Net.of(c.getString(0))?.let { add(AudienceRow(it, c.getString(1), c.getString(2), c.getLong(3))) } }
        }

    fun log(text: String) = writableDatabase.run {
        insert("log", null, ContentValues().apply { put("time", System.currentTimeMillis()); put("text", text) })
        execSQL("DELETE FROM log WHERE time < ?", arrayOf(System.currentTimeMillis() - 14L * 86_400_000))
    }
    fun logs(limit: Int = 50): List<Pair<Long, String>> = readableDatabase.query("log", null, null, null, null, null, "time DESC", "$limit").use { c ->
        buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) }
    }

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context) = inst ?: synchronized(this) { inst ?: Db(ctx).also { inst = it } }
    }
}
