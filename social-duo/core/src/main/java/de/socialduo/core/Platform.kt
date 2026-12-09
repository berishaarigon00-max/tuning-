package de.socialduo.core

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Was eine Plattform beim Abholen liefert. */
data class Fetch(val days: List<DayValue>, val posts: List<PostStat>, val audience: List<AudienceRow>, val notes: List<String> = emptyList())

/** Format eines geplanten Beitrags. FEED mit mehreren Bildern = Karussell. */
enum class Format(val label: String) { FEED("Beitrag"), REEL("Reel / Video"), STORY("Story"), TEXT("Nur Text") }

data class Media(val file: File, val video: Boolean)
data class Draft(val text: String, val media: List<Media>, val format: Format, val firstComment: String = "")
data class Published(val id: String, val link: String, val note: String = "")
data class Comment(val net: Net, val id: String, val mediaId: String, val user: String, val text: String, val time: Long,
                   val replies: List<Comment> = emptyList(), val postCaption: String = "", val hidden: Boolean = false)

/** Gemeinsame Schnittstelle der drei Plattformen. */
abstract class Platform(val ctx: Context, val store: Store) {
    abstract val net: Net
    val acc: Account get() = store.account(net)

    /** Adresse der Anmeldeseite + PKCE-Prüfwert. */
    abstract fun authUrl(state: String): Pair<String, String>
    /** Code aus der Rückleitung gegen ein (langlebiges) Token tauschen und Profil laden. */
    abstract fun finishAuth(code: String, verifier: String)
    /** Ein von Hand eingefügtes Token übernehmen (z. B. aus dem Meta-Entwicklerportal). */
    abstract fun useToken(token: String)
    /** Token verlängern, bevor es abläuft. */
    abstract fun keepFresh()
    abstract fun fetch(backDays: Int): Fetch
    abstract fun publish(d: Draft, progress: (String) -> Unit): Published
    open fun supports(f: Format, d: Draft? = null): String? = null      // null = geht, sonst Grund
    open fun comments(posts: Int = 8): List<Comment> = emptyList()
    open fun reply(c: Comment, text: String) { throw ApiError(net.key, "unsupported", "${net.label} erlaubt hier keine Antworten über die Schnittstelle.") }
    open fun hide(c: Comment, hide: Boolean) { throw ApiError(net.key, "unsupported", "Ausblenden geht bei ${net.label} nicht.") }

    protected fun need(): Account {
        val a = acc
        if (!a.connected) throw ApiError(net.key, "not_connected", "${net.label} ist nicht verbunden.", "Unter „Konten“ verbinden.")
        return a
    }

    companion object {
        fun of(ctx: Context, store: Store, n: Net): Platform = when (n) {
            Net.INSTAGRAM -> Instagram(ctx, store)
            Net.THREADS -> Threads(ctx, store)
            Net.TIKTOK -> TikTok(ctx, store)
        }

        private val dayFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY) }
        fun day(t: Long): String = dayFmt.get()!!.format(Date(t))
        fun today() = day(System.currentTimeMillis())
        fun dayStart(daysAgo: Int): Long = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -daysAgo); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** Zeitstempel wie „2024-05-01T10:00:00+0000“ → Millisekunden. */
        fun parseTime(s: String): Long = try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)?.time ?: 0
        } catch (_: Exception) { 0 }

        fun random(n: Int = 32): String { val b = ByteArray(n); SecureRandom().nextBytes(b); return b.joinToString("") { "%02x".format(it) }.take(n) }
        fun sha256Hex(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** Gemeinsames für die beiden Meta-Schnittstellen (Instagram & Threads). */
abstract class MetaGraph(ctx: Context, store: Store) : Platform(ctx, store) {
    abstract val api: String
    var sleep: (Long) -> Unit = { Thread.sleep(it) }

    protected fun check(r: Resp): JSONObject {
        val j = r.json()
        val e = j.optJSONObject("error")
        if (r.code >= 400 || e != null) {
            val msg = e?.optStr("error_user_msg")?.ifEmpty { null } ?: e?.optStr("message")?.ifEmpty { null } ?: "HTTP ${r.code}"
            val code = e?.optInt("code") ?: r.code
            val hint = when (code) {
                190 -> "Anmeldung abgelaufen – unter „Konten“ neu verbinden."
                10, 200 -> "Berechtigung fehlt – beim Verbinden alle Häkchen setzen."
                4, 17, 32, 613 -> "Zu viele Anfragen – in einer Stunde klappt es wieder."
                9004, 2207052 -> "Die Datei konnte nicht von der öffentlichen Adresse geladen werden – Medien-Host prüfen."
                else -> ""
            }
            throw ApiError(net.key, code.toString(), msg, hint)
        }
        return j
    }

    fun get(path: String, q: Map<String, Any?> = emptyMap()): JSONObject =
        check(Http.get(Http.url(if (path.startsWith("http")) path else "$api/$path", q + ("access_token" to need().token))))
    fun post(path: String, form: Map<String, String>): JSONObject =
        check(Http.postForm("$api/$path", form + ("access_token" to need().token)))

    /** Container verarbeiten lassen und abwarten. */
    protected fun waitReady(id: String, field: String, progress: (String) -> Unit, maxSeconds: Int = 900) {
        var waited = 0
        while (true) {
            val st = get(id, mapOf("fields" to field))
            val code = st.optStr(field)
            if (code == "FINISHED" || code == "PUBLISHED") return
            if (code == "ERROR" || code == "EXPIRED")
                throw ApiError(net.key, "processing", "${net.label} konnte die Datei nicht verarbeiten (${st.optStr("error_message").ifEmpty { code }}).",
                    "Bilder als JPG 4:5 bis 1,91:1, Videos als MP4 (H.264) 3 s – 15 min.")
            if (waited >= maxSeconds) throw ApiError(net.key, "timeout", "${net.label} verarbeitet noch – später erneut versuchen.")
            progress("${net.label} verarbeitet … ${waited}s")
            sleep(4000); waited += 4
        }
    }

    protected fun saveLongToken(token: String, expiresIn: Long, userId: String) {
        val a = acc
        a.token = token; a.expiresAt = System.currentTimeMillis() / 1000 + (if (expiresIn > 0) expiresIn else 60L * 86400)
        a.tokenSince = System.currentTimeMillis() / 1000
        if (userId.isNotEmpty()) a.userId = userId
        store.save(a)
    }

    override fun authUrl(state: String): Pair<String, String> = authBase(state) to ""
    protected abstract fun authBase(state: String): String
}
