package de.socialduo.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import org.json.JSONObject

/** Die drei Plattformen, die beide Apps können. */
enum class Net(val key: String, val label: String, val color: Int) {
    INSTAGRAM("instagram", "Instagram", 0xFFE1306C.toInt()),
    TIKTOK("tiktok", "TikTok", 0xFF00B3B8.toInt()),
    THREADS("threads", "Threads", 0xFF7A7A85.toInt());

    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } }
}

/** Zugang zu einem Konto: Entwickler-App (kostenlos) + Anmelde-Token. */
data class Account(
    val net: Net,
    var appId: String = "", var appSecret: String = "", var redirect: String = "",
    var token: String = "", var expiresAt: Long = 0, var refreshToken: String = "", var refreshExpiresAt: Long = 0,
    var userId: String = "", var name: String = "", var avatar: String = "", var tokenSince: Long = 0,
) {
    val connected get() = token.isNotEmpty()
    val defaultRedirect get() = if (net == Net.TIKTOK) "http://localhost:8766/callback/" else "https://localhost/callback/"
    val redirectUri get() = redirect.ifBlank { defaultRedirect }

    fun toJson(): JSONObject = jsonOf("appId" to appId, "appSecret" to appSecret, "redirect" to redirect, "token" to token,
        "expiresAt" to expiresAt, "refreshToken" to refreshToken, "refreshExpiresAt" to refreshExpiresAt,
        "userId" to userId, "name" to name, "avatar" to avatar, "tokenSince" to tokenSince)

    companion object {
        fun from(net: Net, j: JSONObject?) = Account(net).apply {
            if (j == null) return@apply
            appId = j.optStr("appId"); appSecret = j.optStr("appSecret"); redirect = j.optStr("redirect")
            token = j.optStr("token"); expiresAt = j.optLong("expiresAt"); refreshToken = j.optStr("refreshToken")
            refreshExpiresAt = j.optLong("refreshExpiresAt"); userId = j.optStr("userId"); name = j.optStr("name")
            avatar = j.optStr("avatar"); tokenSince = j.optLong("tokenSince")
        }
    }
}

/** Speicher für Konten und Einstellungen (nur auf dem Handy, in den privaten App-Daten). */
class Store(ctx: Context) {
    private val app = ctx.applicationContext
    private val p = app.getSharedPreferences("social_duo", Context.MODE_PRIVATE)

    fun account(n: Net): Account = Account.from(n, p.getString("acc_" + n.key, null)?.let { JSONObject(it) })
    fun save(a: Account) { p.edit().putString("acc_" + a.net.key, a.toJson().toString()).apply(); changed() }
    fun accounts() = Net.entries.map { account(it) }
    fun connected() = accounts().filter { it.connected }

    fun str(k: String, def: String = "") = p.getString(k, def) ?: def
    fun bool(k: String, def: Boolean = false) = p.getBoolean(k, def)
    fun long(k: String, def: Long = 0) = p.getLong(k, def)
    fun set(k: String, v: Any?) {
        p.edit().apply {
            when (v) { null -> remove(k); is Boolean -> putBoolean(k, v); is Long -> putLong(k, v); is Int -> putLong(k, v.toLong()); else -> putString(k, v.toString()) }
        }.apply()
        if (k in SHARED) changed()
    }

    // Google-Brücke (Apps Script) – Verbindung zu Google Sheets / Looker Studio und kostenloser Bild-Host
    var bridgeUrl: String get() = str("bridge_url"); set(v) = set("bridge_url", v.trim())
    var bridgeKey: String
        get() = str("bridge_key").ifEmpty { java.util.UUID.randomUUID().toString().replace("-", "").take(24).also { set("bridge_key", it) } }
        set(v) = set("bridge_key", v)
    var mediaHost: String get() = str("media_host", "bridge"); set(v) = set("media_host", v)
    var tiktokMode: String get() = str("tiktok_mode", "direct"); set(v) = set("tiktok_mode", v)
    var tiktokPrivacy: String get() = str("tiktok_privacy", "PUBLIC_TO_EVERYONE"); set(v) = set("tiktok_privacy", v)

    /** Alles, was die andere App übernehmen darf. */
    fun exportJson(): JSONObject = JSONObject().apply {
        Net.entries.forEach { put(it.key, account(it).toJson()) }
        SHARED.forEach { k -> p.all[k]?.let { put("set_$k", it) } }
        put("stamp", long("stamp"))
    }

    /** Konten der Schwester-App übernehmen, wenn sie neuer sind. */
    fun importJson(j: JSONObject): Boolean {
        if (j.optLong("stamp") <= long("stamp")) return false
        val e = p.edit()
        Net.entries.forEach { n -> j.optJSONObject(n.key)?.let { e.putString("acc_" + n.key, it.toString()) } }
        SHARED.forEach { k -> if (j.has("set_$k")) e.putString(k, j.optString("set_$k")) }
        e.putLong("stamp", j.optLong("stamp")).apply()
        return true
    }

    private fun changed() = p.edit().putLong("stamp", System.currentTimeMillis()).apply()

    /** Fragt die Schwester-App nach ihren Konten (nur möglich, weil beide gleich signiert sind). */
    fun syncFromSister(): Boolean {
        val other = if (app.packageName.endsWith("postplaner")) "de.socialduo.datenbruecke" else "de.socialduo.postplaner"
        return try {
            app.contentResolver.query(Uri.parse("content://$other.konten"), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) importJson(JSONObject(c.getString(0))) else false
            } ?: false
        } catch (_: Exception) { false }
    }

    companion object {
        val SHARED = listOf("bridge_url", "bridge_key", "media_host", "tiktok_mode", "tiktok_privacy")
    }
}

/** Gibt der Schwester-App die Konten (Berechtigung nur für gleich signierte Apps). */
class AccountShareProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
        MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(Store(context!!).exportJson().toString())) }
    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
