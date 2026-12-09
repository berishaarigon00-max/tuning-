package de.socialduo.core

import android.content.Context
import org.json.JSONObject

/** Threads-Schnittstelle von Meta (kostenlos). Posten von Text, Bildern, Videos und Karussells. */
class Threads(ctx: Context, store: Store) : MetaGraph(ctx, store) {
    override val net = Net.THREADS
    override val api = "https://graph.threads.net/v1.0"

    override fun authBase(state: String) = Http.url("https://threads.net/oauth/authorize", mapOf(
        "client_id" to acc.appId, "redirect_uri" to acc.redirectUri, "response_type" to "code", "state" to state,
        "scope" to SCOPES.joinToString(",")))

    override fun finishAuth(code: String, verifier: String) {
        val a = acc
        val short = check(Http.postForm("https://graph.threads.net/oauth/access_token", mapOf(
            "client_id" to a.appId, "client_secret" to a.appSecret, "grant_type" to "authorization_code",
            "redirect_uri" to a.redirectUri, "code" to code.removeSuffix("#_"))))
        val long = check(Http.get(Http.url("https://graph.threads.net/access_token", mapOf(
            "grant_type" to "th_exchange_token", "client_secret" to a.appSecret, "access_token" to short.optStr("access_token")))))
        saveLongToken(long.optStr("access_token"), long.optLong("expires_in"), short.optStr("user_id"))
        profile()
    }

    override fun useToken(token: String) { saveLongToken(token.trim(), 0, ""); profile() }

    override fun keepFresh() {
        val a = acc
        if (!a.connected) return
        val now = System.currentTimeMillis() / 1000
        if (a.expiresAt - now > 20 * 86400 || now - a.tokenSince < 86400) return
        val r = check(Http.get(Http.url("https://graph.threads.net/refresh_access_token",
            mapOf("grant_type" to "th_refresh_token", "access_token" to a.token))))
        saveLongToken(r.optStr("access_token"), r.optLong("expires_in"), a.userId)
    }

    private fun profile() {
        val me = get("me", mapOf("fields" to "id,username,name,threads_profile_picture_url"))
        val a = acc
        a.userId = me.optStr("id"); a.name = "@" + me.optStr("username"); a.avatar = me.optStr("threads_profile_picture_url")
        store.save(a)
    }

    private fun value(o: JSONObject): Double =
        o.optJSONObject("total_value")?.optDouble("value", 0.0) ?: o.optJSONArray("values").objects().sumOf { it.optDouble("value", 0.0) }

    override fun fetch(backDays: Int): Fetch {
        keepFresh(); profile()
        val id = acc.userId
        val days = mutableListOf<DayValue>()
        val notes = mutableListOf<String>()
        try {
            get("$id/threads_insights", mapOf("metric" to "followers_count")).optJSONArray("data").objects().firstOrNull()?.let {
                days += DayValue(Platform.today(), net, "followers", value(it))
            }
        } catch (e: ApiError) { notes += "Follower: ${e.message}" }
        val minSince = 1_712_991_600L  // frühestes Datum, das Threads herausgibt
        for (ago in backDays downTo 0) {
            val from = Platform.dayStart(ago); val to = if (ago == 0) System.currentTimeMillis() else Platform.dayStart(ago - 1)
            if (from / 1000 < minSince) continue
            try {
                get("$id/threads_insights", mapOf("metric" to "views,likes,replies,reposts,quotes,clicks",
                    "since" to from / 1000, "until" to to / 1000)).optJSONArray("data").objects().forEach {
                    val name = when (val n = it.optStr("name")) { "replies" -> "comments"; "reposts" -> "shares"; "clicks" -> "link_taps"; else -> n }
                    days += DayValue(Platform.day(from), net, name, value(it))
                }
            } catch (_: ApiError) {}
        }
        // Interaktionen gesamt pro Tag
        days.filter { it.metric in listOf("likes", "comments", "shares", "quotes") }.groupBy { it.day }
            .forEach { (d, vs) -> days += DayValue(d, net, "interactions", vs.sumOf { it.value }) }

        val posts = mutableListOf<PostStat>()
        val list = get("$id/threads", mapOf("fields" to "id,text,media_type,permalink,timestamp,thumbnail_url,media_url", "limit" to 50))
        list.optJSONArray("data").objects().forEachIndexed { i, m ->
            val vals = mutableMapOf<String, Long>()
            if (i < 40) try {
                get("${m.optStr("id")}/insights", mapOf("metric" to "views,likes,replies,reposts,quotes,shares"))
                    .optJSONArray("data").objects().forEach { vals[it.optStr("name")] = value(it).toLong() }
            } catch (_: ApiError) {}
            val type = when (m.optStr("media_type")) { "IMAGE" -> "Bild"; "VIDEO" -> "Video"; "CAROUSEL_ALBUM" -> "Karussell"; else -> "Text" }
            posts += PostStat(net, m.optStr("id"), Platform.parseTime(m.optStr("timestamp")), type, m.optStr("text"), m.optStr("permalink"),
                m.optStr("thumbnail_url").ifEmpty { m.optStr("media_url") }, vals["views"], null, vals["likes"], vals["replies"],
                (vals["reposts"] ?: 0) + (vals["quotes"] ?: 0) + (vals["shares"] ?: 0), null)
        }

        val aud = mutableListOf<AudienceRow>()
        for ((b, kind) in listOf("age" to "Alter", "gender" to "Geschlecht", "country" to "Land", "city" to "Stadt")) {
            try {
                get("$id/threads_insights", mapOf("metric" to "follower_demographics", "breakdown" to b)).optJSONArray("data").objects().firstOrNull()
                    ?.optJSONObject("total_value")?.optJSONArray("breakdowns").objects().firstOrNull()?.optJSONArray("results").objects()
                    ?.forEach { r -> aud += AudienceRow(net, kind, r.optJSONArray("dimension_values").strings().joinToString(" "), r.optLong("value")) }
            } catch (_: ApiError) { if (b == "age") notes += "Zielgruppe zeigt Threads erst ab 100 Followern." }
        }
        return Fetch(days, posts, aud, notes)
    }

    override fun supports(f: Format, d: Draft?): String? = when {
        d != null && d.text.length > 500 -> "Threads erlaubt höchstens 500 Zeichen (jetzt ${d.text.length})."
        d != null && d.media.size > 20 -> "Höchstens 20 Dateien pro Karussell."
        d != null && d.media.isEmpty() && d.text.isBlank() -> "Text oder Datei nötig."
        else -> null
    }

    override fun publish(d: Draft, progress: (String) -> Unit): Published {
        supports(d.format, d)?.let { throw ApiError(net.key, "format", it) }
        val id = need().userId
        val cleanup = mutableListOf<() -> Unit>()
        try {
            val media = if (d.format == Format.TEXT) emptyList() else d.media
            val container = when {
                media.isEmpty() -> post("$id/threads", mapOf("media_type" to "TEXT", "text" to d.text)).optStr("id")
                media.size == 1 -> item(media[0], mapOf("text" to d.text), progress, cleanup)
                else -> {
                    val kids = media.mapIndexed { i, m -> progress("Threads: Datei ${i + 1}/${media.size} …"); item(m, mapOf("is_carousel_item" to "true"), progress, cleanup) }
                    kids.forEach { waitReady(it, "status", progress) }
                    post("$id/threads", mapOf("media_type" to "CAROUSEL", "children" to kids.joinToString(","), "text" to d.text)).optStr("id")
                }
            }
            waitReady(container, "status", progress)
            progress("Threads: veröffentlichen …")
            val mid = post("$id/threads_publish", mapOf("creation_id" to container)).optStr("id")
            val link = try { get(mid, mapOf("fields" to "permalink")).optStr("permalink") } catch (_: ApiError) { "" }
            var note = ""
            if (d.firstComment.isNotBlank()) try { replyTo(mid, d.firstComment) } catch (e: ApiError) { note = "Antwort ging nicht: ${e.message}" }
            return Published(mid, link, note)
        } finally { cleanup.forEach { try { it() } catch (_: Exception) {} } }
    }

    private fun item(m: Media, extra: Map<String, String>, progress: (String) -> Unit, cleanup: MutableList<() -> Unit>): String {
        progress(if (m.video) "Video bereitstellen …" else "Bild bereitstellen …")
        val (url, done) = MediaHost.publish(ctx, store, m.file)
        cleanup += done
        return post("${acc.userId}/threads", extra + (if (m.video) mapOf("media_type" to "VIDEO", "video_url" to url)
            else mapOf("media_type" to "IMAGE", "image_url" to url))).optStr("id")
    }

    private fun replyTo(mediaId: String, text: String) {
        val c = post("${acc.userId}/threads", mapOf("media_type" to "TEXT", "text" to text, "reply_to_id" to mediaId)).optStr("id")
        waitReady(c, "status", {})
        post("${acc.userId}/threads_publish", mapOf("creation_id" to c))
    }

    override fun comments(posts: Int): List<Comment> {
        val id = need().userId
        val media = get("$id/threads", mapOf("fields" to "id,text", "limit" to posts)).optJSONArray("data").objects()
        return media.flatMap { m ->
            try {
                get("${m.optStr("id")}/replies", mapOf("fields" to "id,text,username,timestamp,hide_status")).optJSONArray("data").objects()
                    .filter { it.optStr("username").isNotEmpty() && "@" + it.optStr("username") != acc.name }
                    .map { c -> Comment(net, c.optStr("id"), m.optStr("id"), c.optStr("username"), c.optStr("text"),
                        Platform.parseTime(c.optStr("timestamp")), postCaption = m.optStr("text"), hidden = c.optStr("hide_status") == "HIDDEN") }
            } catch (_: ApiError) { emptyList() }
        }.sortedByDescending { it.time }
    }

    override fun reply(c: Comment, text: String) = replyTo(c.id, text)
    override fun hide(c: Comment, hide: Boolean) { post("${c.id}/manage_reply", mapOf("hide" to hide.toString())) }

    companion object {
        val SCOPES = listOf("threads_basic", "threads_content_publish", "threads_manage_insights", "threads_read_replies", "threads_manage_replies")
    }
}
