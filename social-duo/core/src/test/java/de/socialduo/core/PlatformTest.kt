package de.socialduo.core

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Nachgebaute Antworten der Plattformen; prüft, was die Apps senden und wie sie Antworten lesen. */
class FakeNet : Http.Transport {
    data class Call(val method: String, val url: String, val headers: Map<String, String>, val body: String, val file: File?)
    val calls = mutableListOf<Call>()
    val routes = mutableListOf<Pair<(Call) -> Boolean, (Call) -> Resp>>()
    fun on(method: String, part: String, r: (Call) -> Resp) { routes += ({ c: Call -> c.method == method && part in c.url }) to r }
    fun json(method: String, part: String, body: String) = on(method, part) { Resp(200, body) }
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, file: File?): Resp {
        val c = Call(method, url, headers, body?.toString(Charsets.UTF_8) ?: "", file); calls += c
        return routes.lastOrNull { it.first(c) }?.second?.invoke(c) ?: Resp(404, """{"error":{"message":"kein Testpfad für $method $url","code":1}}""")
    }
    fun form(c: Call) = c.body.split("&").filter { it.contains("=") }.associate { java.net.URLDecoder.decode(it.substringBefore("="), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter("="), "UTF-8") }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformTest {
    private lateinit var ctx: Context
    private lateinit var store: Store
    private val net = FakeNet()

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("social_duo", Context.MODE_PRIVATE).edit().clear().commit()
        store = Store(ctx); Http.transport = net
    }

    private fun connect(n: Net, id: String = "17841") = store.save(store.account(n).apply { token = "TOK"; userId = id; appId = "app"; appSecret = "sec"; expiresAt = System.currentTimeMillis() / 1000 + 50 * 86400 })

    @Test fun instagramFetchReadsProfileDaysPostsAndAudience() {
        connect(Net.INSTAGRAM)
        net.json("GET", "graph.instagram.com/v22.0/me?", """{"user_id":"17841","username":"lena.model","followers_count":12345,"follows_count":300,"media_count":88}""")
        net.on("GET", "/17841/insights?metric=reach") { Resp(200, """{"data":[{"name":"reach","total_value":{"value":1000}},{"name":"views","total_value":{"value":5000}},{"name":"total_interactions","total_value":{"value":250}}]}""") }
        net.json("GET", "metric=follower_count", """{"data":[{"name":"follower_count","values":[{"value":12,"end_time":"2026-12-08T08:00:00+0000"}]}]}""")
        net.json("GET", "/17841/media?", """{"data":[{"id":"m1","caption":"Neues Shooting #model","media_type":"IMAGE","media_product_type":"FEED","timestamp":"2026-12-05T18:00:00+0000","permalink":"https://instagram.com/p/1","like_count":120,"comments_count":8}]}""")
        net.json("GET", "/m1/insights", """{"data":[{"name":"views","values":[{"value":2400}]},{"name":"reach","values":[{"value":1900}]},{"name":"saved","values":[{"value":15}]},{"name":"shares","values":[{"value":4}]}]}""")
        net.json("GET", "breakdown=age", """{"data":[{"total_value":{"breakdowns":[{"results":[{"dimension_values":["18-24"],"value":4000},{"dimension_values":["25-34"],"value":6000}]}]}}]}""")
        val f = Instagram(ctx, store).fetch(1)
        assertEquals("@lena.model", store.account(Net.INSTAGRAM).name)
        assertEquals(12345.0, f.days.first { it.metric == "followers" }.value, 0.1)
        assertTrue(f.days.any { it.metric == "views" && it.value == 5000.0 })
        assertTrue(f.days.any { it.metric == "interactions" && it.value == 250.0 })   // Name umbenannt für die Tabelle
        assertTrue(f.days.any { it.metric == "new_followers" && it.day == "2026-12-07" })
        val p = f.posts.single()
        assertEquals(2400L, p.views); assertEquals(147L, p.interactions); assertEquals("Bild", p.type)
        assertEquals(6.125, p.engagement!!, 0.01)
        assertTrue(f.audience.any { it.kind == "Alter" && it.key == "25-34" && it.value == 6000L })
        assertTrue(net.calls.all { "access_token=TOK" in it.url })
    }

    @Test fun instagramImagePostUsesBridgeUrlAndCleansUp() {
        connect(Net.INSTAGRAM)
        store.bridgeUrl = "https://script.google.com/macros/s/x/exec"; store.mediaHost = "bridge"
        val img = File(ctx.cacheDir, "a.jpg").apply { writeBytes(ByteArray(100)) }
        net.on("POST", "script.google.com") { c ->
            val j = JSONObject(c.body)
            assertEquals(store.bridgeKey, j.getString("key"))
            when (j.getString("action")) { "upload" -> Resp(200, """{"ok":true,"url":"https://lh3.googleusercontent.com/d/F1=w2160","id":"F1"}"""); else -> Resp(200, """{"ok":true}""") }
        }
        net.on("POST", "/17841/media") { c -> assertEquals("https://lh3.googleusercontent.com/d/F1=w2160", net.form(c)["image_url"]); Resp(200, """{"id":"C1"}""") }
        net.on("POST", "/17841/media_publish") { Resp(200, """{"id":"P9"}""") }
        net.json("GET", "/C1?", """{"status_code":"FINISHED"}""")
        net.json("GET", "/P9?", """{"permalink":"https://instagram.com/p/P9"}""")
        net.on("POST", "/P9/comments") { Resp(200, """{"id":"k"}""") }
        val r = Instagram(ctx, store).apply { sleep = {} }.publish(Draft("Hallo #model", listOf(Media(img, false)), Format.FEED, "#mehr #tags")) {}
        assertEquals("https://instagram.com/p/P9", r.link)
        assertTrue("Datei wird danach gelöscht", net.calls.any { it.body.contains("\"delete\"") && it.body.contains("F1") })
        assertTrue("erster Kommentar", net.calls.any { "/P9/comments" in it.url && "mehr" in it.body })
    }

    @Test fun instagramReelUploadsFileDirectly() {
        connect(Net.INSTAGRAM)
        val vid = File(ctx.cacheDir, "v.mp4").apply { writeBytes(ByteArray(2048)) }
        net.on("POST", "/17841/media") { c -> val f = net.form(c); assertEquals("REELS", f["media_type"]); assertEquals("resumable", f["upload_type"])
            Resp(200, """{"id":"C2","uri":"https://rupload.facebook.com/ig-api-upload/v22.0/C2"}""") }
        net.on("POST", "rupload.facebook.com") { c -> assertEquals("OAuth TOK", c.headers["Authorization"]); assertEquals("2048", c.headers["file_size"]); Resp(200, """{"success":true}""") }
        net.json("GET", "/C2?", """{"status_code":"FINISHED"}""")
        net.on("POST", "/17841/media_publish") { Resp(200, """{"id":"P2"}""") }
        net.json("GET", "/P2?", """{"permalink":"x"}""")
        Instagram(ctx, store).apply { sleep = {} }.publish(Draft("Reel", listOf(Media(vid, true)), Format.REEL)) {}
        assertTrue(net.calls.any { it.file == vid })
    }

    @Test fun threadsTextPostAndLimit() {
        connect(Net.THREADS, "T1")
        net.on("POST", "/T1/threads") { c -> assertEquals("TEXT", net.form(c)["media_type"]); Resp(200, """{"id":"TC"}""") }
        net.on("POST", "/T1/threads_publish") { Resp(200, """{"id":"TP"}""") }
        net.json("GET", "/TC?", """{"status":"FINISHED"}""")
        net.json("GET", "/TP?", """{"permalink":"https://threads.net/t/TP"}""")
        val t = Threads(ctx, store).apply { sleep = {} }
        assertEquals("https://threads.net/t/TP", t.publish(Draft("Kurz und knapp", emptyList(), Format.TEXT)) {}.link)
        assertTrue(t.supports(Format.TEXT, Draft("x".repeat(501), emptyList(), Format.TEXT))!!.contains("500"))
    }

    @Test fun tiktokChunkPlan() {
        val mb = 1024L * 1024
        assertEquals(3 * mb to 1, TikTok.planChunks(3 * mb))
        val (c, n) = TikTok.planChunks(95 * mb)
        assertEquals(10 * mb, c); assertEquals(9, n)
        assertTrue(95 * mb - c * (n - 1) <= 128 * mb)
    }

    @Test fun tiktokFetchStoresFollowersAndVideos() {
        connect(Net.TIKTOK, "open1")
        net.json("GET", "/v2/user/info/", """{"data":{"user":{"open_id":"open1","username":"lena","follower_count":5000,"following_count":10,"likes_count":90000,"video_count":40}},"error":{"code":"ok"}}""")
        net.json("POST", "/v2/video/list/", """{"data":{"videos":[{"id":"v1","video_description":"Behind the scenes","create_time":1764957600,"view_count":30000,"like_count":2500,"comment_count":40,"share_count":30}],"has_more":false},"error":{"code":"ok"}}""")
        val f = TikTok(ctx, store).fetch(3)
        assertEquals(5000.0, f.days.first { it.metric == "followers" }.value, 0.1)
        assertEquals(30000L, f.posts.single().views)
        assertEquals("@lena", store.account(Net.TIKTOK).name)
    }

    @Test fun metaErrorsBecomeHints() {
        connect(Net.INSTAGRAM)
        net.on("GET", "/me?") { Resp(400, """{"error":{"message":"Error validating access token","code":190}}""") }
        val e = runCatching { Instagram(ctx, store).fetch(0) }.exceptionOrNull() as ApiError
        assertTrue(e.message!!.contains("neu verbinden"))
    }

    @Test fun bridgeRowsAreSentWithKeysAndHeader() {
        store.bridgeUrl = "https://script.google.com/macros/s/x/exec"
        var body = JSONObject()
        net.on("POST", "script.google.com") { c -> body = JSONObject(c.body); Resp(200, """{"ok":true,"sheet":"https://docs.google.com/spreadsheets/d/ABC/edit","gid":42}""") }
        Bridge(ctx, store).rows("Tage", listOf("Datum", "Plattform", "Follower"), listOf(listOf("2026-12-01", "Instagram", 100.0)), 2)
        assertEquals("rows", body.getString("action")); assertEquals(2, body.getInt("keys"))
        assertEquals("Follower", body.getJSONArray("header").getString(2))
        assertEquals("42", store.str("gid_Tage"))
        assertTrue(Bridge(ctx, store).script().contains("const KEY = '${store.bridgeKey}'"))
    }

    @Test fun accountsShareOnlyWhenNewer() {
        connect(Net.THREADS, "T5")
        val exported = store.exportJson()
        ctx.getSharedPreferences("social_duo", Context.MODE_PRIVATE).edit().clear().commit()
        val fresh = Store(ctx)
        assertTrue(fresh.importJson(exported)); assertEquals("T5", fresh.account(Net.THREADS).userId)
        assertTrue("gleiche Version nicht erneut", !fresh.importJson(exported))
    }

    @Test fun bestTimesPicksStrongestSlot() {
        fun at(dow: Int, h: Int) = java.util.Calendar.getInstance().apply { set(java.util.Calendar.DAY_OF_WEEK, dow); set(java.util.Calendar.HOUR_OF_DAY, h) }.timeInMillis
        val ps = listOf(
            PostStat(Net.INSTAGRAM, "1", at(java.util.Calendar.TUESDAY, 18), "Bild", "", "", "", views = 1000, likes = 100),
            PostStat(Net.INSTAGRAM, "2", at(java.util.Calendar.SATURDAY, 9), "Bild", "", "", "", views = 1000, likes = 20))
        assertEquals("Di 18 Uhr", Analysis.topSlots(ps, 1).single().first)
    }
}
