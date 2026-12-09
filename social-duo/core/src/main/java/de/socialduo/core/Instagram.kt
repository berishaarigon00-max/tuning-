package de.socialduo.core

import android.content.Context
import org.json.JSONObject

/**
 * Instagram-Schnittstelle „mit Instagram-Anmeldung“ (kostenlos, ohne Facebook-Seite).
 * Braucht ein Profi-Konto (Creator oder Business).
 */
class Instagram(ctx: Context, store: Store) : MetaGraph(ctx, store) {
    override val net = Net.INSTAGRAM
    override val api = "https://graph.instagram.com/v22.0"

    override fun authBase(state: String) = Http.url("https://www.instagram.com/oauth/authorize", mapOf(
        "enable_fb_login" to "0", "force_authentication" to "1", "client_id" to acc.appId, "redirect_uri" to acc.redirectUri,
        "response_type" to "code", "state" to state, "scope" to SCOPES.joinToString(",")))

    override fun finishAuth(code: String, verifier: String) {
        val a = acc
        val short = check(Http.postForm("https://api.instagram.com/oauth/access_token", mapOf(
            "client_id" to a.appId, "client_secret" to a.appSecret, "grant_type" to "authorization_code",
            "redirect_uri" to a.redirectUri, "code" to code.removeSuffix("#_"))))
        val d = short.optJSONArray("data")?.optJSONObject(0) ?: short
        val long = check(Http.get(Http.url("https://graph.instagram.com/access_token", mapOf(
            "grant_type" to "ig_exchange_token", "client_secret" to a.appSecret, "access_token" to d.optStr("access_token")))))
        saveLongToken(long.optStr("access_token"), long.optLong("expires_in"), d.optStr("user_id"))
        profile()
    }

    override fun useToken(token: String) { saveLongToken(token.trim(), 0, ""); profile() }

    override fun keepFresh() {
        val a = acc
        if (!a.connected) return
        val now = System.currentTimeMillis() / 1000
        if (a.expiresAt - now > 20 * 86400 || now - a.tokenSince < 86400) return   // Instagram: frühestens nach 24 h
        val r = check(Http.get(Http.url("https://graph.instagram.com/refresh_access_token",
            mapOf("grant_type" to "ig_refresh_token", "access_token" to a.token))))
        saveLongToken(r.optStr("access_token"), r.optLong("expires_in"), a.userId)
    }

    private fun profile(): JSONObject {
        val me = get("me", mapOf("fields" to "user_id,username,name,profile_picture_url,followers_count,follows_count,media_count"))
        val a = acc
        a.userId = me.optStr("user_id").ifEmpty { me.optStr("id") }; a.name = "@" + me.optStr("username"); a.avatar = me.optStr("profile_picture_url")
        store.save(a)
        return me
    }

    private val unsupported = mutableSetOf<String>()

    /** Summen für einen Zeitraum; unbekannte Kennzahlen werden einzeln ausprobiert und dann übersprungen. */
    private fun totals(metrics: List<String>, since: Long, until: Long): Map<String, Double> {
        val ms = metrics.filter { it !in unsupported }
        if (ms.isEmpty()) return emptyMap()
        return try {
            val j = get("${acc.userId}/insights", mapOf("metric" to ms.joinToString(","), "period" to "day", "metric_type" to "total_value",
                "since" to since / 1000, "until" to until / 1000))
            j.optJSONArray("data").objects().associate { it.optStr("name") to (it.optJSONObject("total_value")?.optDouble("value", 0.0) ?: 0.0) }
        } catch (e: ApiError) {
            if (ms.size == 1) { if (e.code == "100") unsupported += ms[0]; emptyMap() }
            else ms.flatMap { totals(listOf(it), since, until).entries }.associate { it.key to it.value }
        }
    }

    override fun fetch(backDays: Int): Fetch {
        keepFresh()
        val me = profile()
        val id = acc.userId
        val today = Platform.today()
        val days = mutableListOf(
            DayValue(today, net, "followers", me.optDouble("followers_count", 0.0)),
            DayValue(today, net, "following", me.optDouble("follows_count", 0.0)),
            DayValue(today, net, "posts_total", me.optDouble("media_count", 0.0)))
        val notes = mutableListOf<String>()
        // Tageswerte: je Tag eine Abfrage (Instagram liefert die meisten Werte nur als Summe)
        for (ago in backDays downTo 0) {
            val from = Platform.dayStart(ago); val to = if (ago == 0) System.currentTimeMillis() else Platform.dayStart(ago - 1)
            val t = totals(DAY_METRICS, from, to)
            t.forEach { (k, v) -> days += DayValue(Platform.day(from), net, METRIC_NAMES[k] ?: k, v) }
        }
        // neue Follower pro Tag (ab 100 Followern)
        try {
            val j = get("$id/insights", mapOf("metric" to "follower_count", "period" to "day",
                "since" to Platform.dayStart(minOf(backDays, 29)) / 1000, "until" to System.currentTimeMillis() / 1000))
            j.optJSONArray("data").objects().firstOrNull()?.optJSONArray("values").objects().forEach { v ->
                val end = Platform.parseTime(v.optStr("end_time"))
                days += DayValue(Platform.day(end - 86_400_000L), net, "new_followers", v.optDouble("value", 0.0))
            }
        } catch (_: ApiError) { notes += "Neue Follower pro Tag gibt Instagram erst ab 100 Followern heraus." }

        // Beiträge
        val posts = mutableListOf<PostStat>()
        var next: String? = "$api/$id/media"
        var first = true
        while (next != null && posts.size < 100) {
            val j = if (first) get(next, mapOf("fields" to MEDIA_FIELDS, "limit" to 50)) else check(Http.get(next))
            first = false
            j.optJSONArray("data").objects().forEach { m -> posts += post(m, insightsFor = posts.size < 50) }
            next = j.optJSONObject("paging")?.optStr("next")?.ifEmpty { null }
        }

        // Zielgruppe
        val aud = mutableListOf<AudienceRow>()
        for ((b, kind) in listOf("age" to "Alter", "gender" to "Geschlecht", "country" to "Land", "city" to "Stadt")) {
            try {
                val j = get("$id/insights", mapOf("metric" to "follower_demographics", "period" to "lifetime", "metric_type" to "total_value", "breakdown" to b))
                j.optJSONArray("data").objects().firstOrNull()?.optJSONObject("total_value")?.optJSONArray("breakdowns").objects().firstOrNull()
                    ?.optJSONArray("results").objects().forEach { r ->
                        aud += AudienceRow(net, kind, r.optJSONArray("dimension_values").strings().joinToString(" "), r.optLong("value"))
                    }
            } catch (_: ApiError) { if (b == "age") notes += "Zielgruppe zeigt Instagram erst ab 100 Followern." }
        }
        try {
            val j = get("$id/insights", mapOf("metric" to "online_followers", "period" to "lifetime"))
            j.optJSONArray("data").objects().firstOrNull()?.optJSONArray("values").objects().lastOrNull()?.optJSONObject("value")?.let { v ->
                v.keys().forEach { h -> aud += AudienceRow(net, "Online", h.padStart(2, '0'), v.optLong(h)) }
            }
        } catch (_: ApiError) {}
        return Fetch(days, posts, aud, notes)
    }

    private fun post(m: JSONObject, insightsFor: Boolean): PostStat {
        val type = when (m.optStr("media_product_type")) { "REELS" -> "Reel"; "STORY" -> "Story"; else ->
            when (m.optStr("media_type")) { "CAROUSEL_ALBUM" -> "Karussell"; "VIDEO" -> "Video"; else -> "Bild" } }
        var views: Long? = null; var reach: Long? = null; var saves: Long? = null; var shares: Long? = null
        if (insightsFor) try {
            val j = get("${m.optStr("id")}/insights", mapOf("metric" to "views,reach,saved,shares"))
            j.optJSONArray("data").objects().forEach {
                val v = it.optJSONArray("values").objects().firstOrNull()?.optLong("value") ?: it.optJSONObject("total_value")?.optLong("value")
                when (it.optStr("name")) { "views" -> views = v; "reach" -> reach = v; "saved" -> saves = v; "shares" -> shares = v }
            }
        } catch (_: ApiError) {}
        return PostStat(net, m.optStr("id"), Platform.parseTime(m.optStr("timestamp")), type, m.optStr("caption"), m.optStr("permalink"),
            m.optStr("thumbnail_url").ifEmpty { m.optStr("media_url") }, views, reach,
            m.optNum("like_count")?.toLong(), m.optNum("comments_count")?.toLong(), shares, saves)
    }

    override fun supports(f: Format, d: Draft?): String? = when {
        f == Format.TEXT -> "Instagram braucht ein Bild oder Video."
        d != null && d.media.isEmpty() -> "Instagram braucht ein Bild oder Video."
        d != null && d.media.size > 10 -> "Höchstens 10 Dateien pro Karussell."
        f == Format.REEL && d != null && d.media.none { it.video } -> null   // Bild wird als normaler Beitrag gepostet
        else -> null
    }

    override fun publish(d: Draft, progress: (String) -> Unit): Published {
        supports(d.format, d)?.let { throw ApiError(net.key, "format", it) }
        val id = need().userId
        val caption = d.text.take(2200)
        val story = d.format == Format.STORY
        val cleanup = mutableListOf<() -> Unit>()
        try {
            val container: String = when {
                story -> single(d.media.first(), mapOf("media_type" to "STORIES"), progress, cleanup)
                d.media.size > 1 -> {
                    val kids = d.media.mapIndexed { i, m ->
                        progress("Instagram: Datei ${i + 1}/${d.media.size} …")
                        single(m, mapOf("is_carousel_item" to "true"), progress, cleanup, wait = true)
                    }
                    post("$id/media", mapOf("media_type" to "CAROUSEL", "children" to kids.joinToString(","), "caption" to caption)).optStr("id")
                }
                else -> single(d.media.first(), mapOf("caption" to caption), progress, cleanup)
            }
            waitReady(container, "status_code", progress)
            progress("Instagram: veröffentlichen …")
            val mid = post("$id/media_publish", mapOf("creation_id" to container)).optStr("id")
            val link = try { get(mid, mapOf("fields" to "permalink")).optStr("permalink") } catch (_: ApiError) { "" }
            var note = ""
            if (d.firstComment.isNotBlank() && !story) try { post("$mid/comments", mapOf("message" to d.firstComment)) }
                catch (e: ApiError) { note = "Erster Kommentar ging nicht: ${e.message}" }
            return Published(mid, link, note)
        } finally { cleanup.forEach { try { it() } catch (_: Exception) {} } }
    }

    /** Ein Container: Videos direkt hochladen (kein Host nötig), Bilder über eine öffentliche Adresse. */
    private fun single(m: Media, extra: Map<String, String>, progress: (String) -> Unit, cleanup: MutableList<() -> Unit>, wait: Boolean = false): String {
        val id = acc.userId
        val cid: String
        if (m.video) {
            val type = extra["media_type"] ?: if (extra.containsKey("is_carousel_item")) "VIDEO" else "REELS"
            val c = post("$id/media", extra + mapOf("media_type" to type, "upload_type" to "resumable") +
                (if (type == "REELS") mapOf("share_to_feed" to "true") else emptyMap()))
            cid = c.optStr("id")
            val uri = c.optStr("uri").ifEmpty { "https://rupload.facebook.com/ig-api-upload/v22.0/$cid" }
            progress("Instagram: Video hochladen …")
            val r = Http.send("POST", uri, mapOf("Authorization" to "OAuth ${acc.token}", "offset" to "0",
                "file_size" to m.file.length().toString(), "Content-Type" to "application/octet-stream"), file = m.file)
            check(r)
        } else {
            progress("Bild bereitstellen …")
            val (url, done) = MediaHost.publish(ctx, store, m.file)
            cleanup += done
            cid = post("$id/media", extra + ("image_url" to url)).optStr("id")
        }
        if (wait) waitReady(cid, "status_code", progress)
        return cid
    }

    override fun comments(posts: Int): List<Comment> {
        val id = need().userId
        val media = get("$id/media", mapOf("fields" to "id,caption", "limit" to posts)).optJSONArray("data").objects()
        return media.flatMap { m ->
            try {
                get("${m.optStr("id")}/comments", mapOf("fields" to "id,text,username,timestamp,hidden,replies{id,text,username,timestamp}", "limit" to 50))
                    .optJSONArray("data").objects().map { c ->
                        Comment(net, c.optStr("id"), m.optStr("id"), c.optStr("username"), c.optStr("text"), Platform.parseTime(c.optStr("timestamp")),
                            c.optJSONObject("replies")?.optJSONArray("data").objects().map { r ->
                                Comment(net, r.optStr("id"), m.optStr("id"), r.optStr("username"), r.optStr("text"), Platform.parseTime(r.optStr("timestamp"))) },
                            m.optStr("caption"), c.optBoolean("hidden"))
                    }
            } catch (_: ApiError) { emptyList() }
        }.sortedByDescending { it.time }
    }

    override fun reply(c: Comment, text: String) { post("${c.id}/replies", mapOf("message" to text)) }
    override fun hide(c: Comment, hide: Boolean) { post(c.id, mapOf("hide" to hide.toString())) }

    companion object {
        val SCOPES = listOf("instagram_business_basic", "instagram_business_content_publish",
            "instagram_business_manage_comments", "instagram_business_manage_insights")
        const val MEDIA_FIELDS = "id,caption,media_type,media_product_type,timestamp,permalink,thumbnail_url,media_url,like_count,comments_count"
        val DAY_METRICS = listOf("reach", "views", "accounts_engaged", "total_interactions", "likes", "comments", "shares", "saves", "profile_links_taps")
        val METRIC_NAMES = mapOf("accounts_engaged" to "engaged", "total_interactions" to "interactions", "profile_links_taps" to "link_taps")
    }
}
