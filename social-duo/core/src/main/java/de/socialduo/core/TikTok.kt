package de.socialduo.core

import android.content.Context
import org.json.JSONObject
import java.io.File

/** TikTok: Login Kit + Display API (Zahlen) + Content Posting API (Videos, Bilder als Diashow-Video). */
class TikTok(ctx: Context, store: Store) : Platform(ctx, store) {
    override val net = Net.TIKTOK
    private val api = "https://open.tiktokapis.com"
    var sleep: (Long) -> Unit = { Thread.sleep(it) }

    private fun scopes() = listOf("user.info.basic", "user.info.profile", "user.info.stats", "video.list",
        if (store.tiktokMode == "direct") "video.publish" else "video.upload")

    override fun authUrl(state: String): Pair<String, String> {
        val verifier = Platform.random(64)
        return Http.url("https://www.tiktok.com/v2/auth/authorize/", mapOf("client_key" to acc.appId, "scope" to scopes().joinToString(","),
            "response_type" to "code", "redirect_uri" to acc.redirectUri, "state" to state,
            "code_challenge" to Platform.sha256Hex(verifier), "code_challenge_method" to "S256")) to verifier
    }

    private fun tokenRequest(fields: Map<String, String>) {
        val a = acc
        val j = Http.postForm("$api/v2/oauth/token/", mapOf("client_key" to a.appId, "client_secret" to a.appSecret) + fields).json()
        if (!j.has("access_token")) throw ApiError(net.key, j.optStr("error").ifEmpty { "token" }, j.optStr("error_description").ifEmpty { "Anmeldung fehlgeschlagen" },
            "Client Key/Secret und Redirect-URI im TikTok-Entwicklerportal prüfen.")
        val now = System.currentTimeMillis() / 1000
        a.token = j.optStr("access_token"); a.expiresAt = now + j.optLong("expires_in")
        a.refreshToken = j.optStr("refresh_token"); a.refreshExpiresAt = now + j.optLong("refresh_expires_in"); a.tokenSince = now
        a.userId = j.optStr("open_id").ifEmpty { a.userId }
        store.save(a)
    }

    override fun finishAuth(code: String, verifier: String) {
        tokenRequest(mapOf("code" to code, "grant_type" to "authorization_code", "redirect_uri" to acc.redirectUri, "code_verifier" to verifier))
        profile()
    }

    override fun useToken(token: String) { val a = acc; a.token = token.trim(); a.expiresAt = System.currentTimeMillis() / 1000 + 86400; store.save(a); profile() }

    override fun keepFresh() {
        val a = acc
        if (!a.connected || a.expiresAt - System.currentTimeMillis() / 1000 > 600) return
        if (a.refreshToken.isEmpty()) throw ApiError(net.key, "expired", "TikTok-Anmeldung abgelaufen.", "Unter „Konten“ neu verbinden.")
        tokenRequest(mapOf("grant_type" to "refresh_token", "refresh_token" to a.refreshToken))
    }

    private fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        keepFresh()
        val h = mapOf("Authorization" to "Bearer ${need().token}")
        val r = if (method == "GET") Http.get("$api$path", h) else Http.postJson("$api$path", body ?: JSONObject(), h)
        val j = r.json()
        val err = j.optJSONObject("error")
        val code = err?.optStr("code") ?: ""
        if (r.code >= 400 || (code.isNotEmpty() && code != "ok")) throw ApiError(net.key, code.ifEmpty { "http_${r.code}" },
            err?.optStr("message")?.ifEmpty { null } ?: "HTTP ${r.code}", HINTS[code] ?: "")
        return j.optJSONObject("data") ?: JSONObject()
    }

    private fun profile(): JSONObject {
        val u = call("GET", "/v2/user/info/?fields=open_id,display_name,avatar_url,username,follower_count,following_count,likes_count,video_count")
            .optJSONObject("user") ?: JSONObject()
        val a = acc
        a.name = u.optStr("username").let { if (it.isNotEmpty()) "@$it" else u.optStr("display_name") }; a.avatar = u.optStr("avatar_url")
        a.userId = u.optStr("open_id").ifEmpty { a.userId }
        store.save(a)
        return u
    }

    override fun fetch(backDays: Int): Fetch {
        val u = profile()
        val t = Platform.today()
        val days = mutableListOf(
            DayValue(t, net, "followers", u.optDouble("follower_count", 0.0)), DayValue(t, net, "following", u.optDouble("following_count", 0.0)),
            DayValue(t, net, "likes_total", u.optDouble("likes_count", 0.0)), DayValue(t, net, "posts_total", u.optDouble("video_count", 0.0)))
        val posts = mutableListOf<PostStat>()
        var cursor: Long? = null
        repeat(5) {
            val d = call("POST", "/v2/video/list/?fields=id,title,video_description,create_time,share_url,cover_image_url,view_count,like_count,comment_count,share_count,duration",
                JSONObject().put("max_count", 20).apply { cursor?.let { put("cursor", it) } })
            d.optJSONArray("videos").objects().forEach { v ->
                posts += PostStat(net, v.optStr("id"), v.optLong("create_time") * 1000, "Video", v.optStr("video_description").ifEmpty { v.optStr("title") },
                    v.optStr("share_url"), v.optStr("cover_image_url"), v.optNum("view_count")?.toLong(), null,
                    v.optNum("like_count")?.toLong(), v.optNum("comment_count")?.toLong(), v.optNum("share_count")?.toLong(), null)
            }
            if (!d.optBoolean("has_more")) return Fetch(days, posts, emptyList(), listOf(NOTE))
            cursor = d.optLong("cursor")
        }
        return Fetch(days, posts, emptyList(), listOf(NOTE))
    }

    override fun supports(f: Format, d: Draft?): String? = when {
        f == Format.TEXT || (d != null && d.media.isEmpty()) -> "TikTok braucht ein Video oder Bild."
        else -> null
    }

    override fun publish(d: Draft, progress: (String) -> Unit): Published {
        supports(d.format, d)?.let { throw ApiError(net.key, "format", it) }
        var temp: File? = null
        val file = d.media.firstOrNull { it.video }?.file ?: run {
            progress("TikTok: Diashow-Video aus ${d.media.size} Bild(ern) erstellen …")
            File(ctx.cacheDir, "tiktok_${System.currentTimeMillis()}.mp4").also { ImageVideo.make(d.media.map { it.file }, it, if (d.media.size == 1) 6 else 3); temp = it }
        }
        try {
            val direct = store.tiktokMode == "direct"
            val size = file.length()
            val (chunk, count) = planChunks(size)
            val source = JSONObject().put("source", "FILE_UPLOAD").put("video_size", size).put("chunk_size", chunk).put("total_chunk_count", count)
            val data = if (direct) {
                val info = call("POST", "/v2/post/publish/creator_info/query/", JSONObject())
                val opts = info.optJSONArray("privacy_level_options").strings()
                val privacy = store.tiktokPrivacy.takeIf { it in opts || opts.isEmpty() } ?: opts.firstOrNull() ?: "SELF_ONLY"
                call("POST", "/v2/post/publish/video/init/", JSONObject()
                    .put("post_info", JSONObject().put("title", d.text.take(2200)).put("privacy_level", privacy).put("video_cover_timestamp_ms", 1000))
                    .put("source_info", source))
            } else call("POST", "/v2/post/publish/inbox/video/init/", JSONObject().put("source_info", source))
            val pid = data.optStr("publish_id"); val url = data.optStr("upload_url")
            if (pid.isEmpty() || url.isEmpty()) throw ApiError(net.key, "bad_response", "TikTok hat keine Upload-Adresse geliefert.")
            file.inputStream().use { inp ->
                for (i in 0 until count) {
                    val start = i.toLong() * chunk
                    val end = if (i == count - 1) size - 1 else start + chunk - 1
                    val part = ByteArray((end - start + 1).toInt()); var read = 0
                    while (read < part.size) { val n = inp.read(part, read, part.size - read); if (n < 0) break; read += n }
                    progress("TikTok: hochladen ${i + 1}/$count …")
                    val r = Http.send("PUT", url, mapOf("Content-Type" to "video/mp4", "Content-Range" to "bytes $start-$end/$size"), part)
                    if (r.code !in listOf(200, 201, 206)) throw ApiError(net.key, "upload", "Upload-Teil ${i + 1}/$count: HTTP ${r.code}")
                }
            }
            var waited = 0
            while (true) {
                val st = call("POST", "/v2/post/publish/status/fetch/", JSONObject().put("publish_id", pid))
                when (st.optStr("status")) {
                    "PUBLISH_COMPLETE", "SEND_TO_USER_INBOX" -> break
                    "FAILED" -> throw ApiError(net.key, st.optStr("fail_reason"), "TikTok meldet: fehlgeschlagen (${st.optStr("fail_reason")})")
                }
                if (waited > 600) throw ApiError(net.key, "timeout", "TikTok verarbeitet noch – später im Profil prüfen.")
                progress("TikTok verarbeitet … ${waited}s"); sleep(5000); waited += 5
            }
            return Published(pid, "", when {
                !direct -> "Liegt als Entwurf in deiner TikTok-App – dort Text prüfen und posten."
                else -> "Solange deine TikTok-Entwickler-App nicht geprüft ist, sind Posts nur für dich sichtbar."
            })
        } finally { temp?.delete() }
    }

    companion object {
        const val NOTE = "TikTok gibt keine Tageswerte und keine Zielgruppe heraus – Verlauf entsteht durch tägliches Abholen."
        val HINTS = mapOf(
            "access_token_invalid" to "Neu verbinden.", "scope_not_authorized" to "Neu verbinden und alle Häkchen setzen.",
            "spam_risk_too_many_posts" to "TikTok erlaubt nur wenige Posts pro Tag – später erneut.",
            "unaudited_client_can_only_post_to_private_accounts" to "Ungeprüfte Entwickler-App: Konto auf privat stellen oder „Entwurf“ wählen.",
            "rate_limit_exceeded" to "Zu viele Anfragen – kurz warten.")
        private const val MB = 1024L * 1024

        /** (Teilgröße, Anzahl): 5–64 MB pro Teil, letzter Teil bis 128 MB, höchstens 1000 Teile. */
        fun planChunks(size: Long, wish: Long = 10 * MB): Pair<Long, Int> {
            var chunk = wish.coerceIn(5 * MB, 64 * MB)
            if (size <= chunk) return size to 1
            var count = (size / chunk).toInt()
            while (count > 1000 || size - chunk * (count - 1) > 128 * MB) { chunk = minOf(64 * MB, chunk * 2); count = (size / chunk).toInt() }
            return chunk to count
        }
    }
}
