package de.socialduo.core

import android.content.Context
import kotlin.math.sin

/** Beispieldaten – nur für Tests und Bildschirmfotos (wird in der App nie automatisch benutzt). */
object Demo {
    fun seed(ctx: Context) {
        val store = Store(ctx); val db = Db.get(ctx)
        listOf(Net.INSTAGRAM to "@lena.model", Net.TIKTOK to "@lena", Net.THREADS to "@lena.model").forEach { (n, name) ->
            store.save(store.account(n).apply { token = "demo"; this.name = name; appId = "1"; appSecret = "2"; userId = "u"; expiresAt = System.currentTimeMillis() / 1000 + 52 * 86400 })
        }
        store.bridgeUrl = "https://script.google.com/macros/s/demo/exec"
        store.set("sheet_url", "https://docs.google.com/spreadsheets/d/demo/edit")
        store.set("last_run", System.currentTimeMillis() - 40 * 60_000); store.set("exported", System.currentTimeMillis() - 40 * 60_000)
        val days = mutableListOf<DayValue>()
        val base = mapOf(Net.INSTAGRAM to 12_400.0, Net.TIKTOK to 5_100.0, Net.THREADS to 1_850.0)
        for (ago in 90 downTo 0) {
            val d = Platform.day(Platform.dayStart(ago)); val t = (90 - ago).toDouble()
            base.forEach { (n, b) ->
                val growth = when (n) { Net.INSTAGRAM -> 14.0; Net.TIKTOK -> 22.0; Net.THREADS -> 4.0 }
                days += DayValue(d, n, "followers", b + growth * t + 40 * sin(t / 6))
                if (n != Net.TIKTOK) {
                    val v = (if (n == Net.INSTAGRAM) 5200.0 else 900.0) * (1 + 0.35 * sin(t / 3.5) + 0.004 * t)
                    days += DayValue(d, n, "views", v); days += DayValue(d, n, "interactions", v * 0.055)
                    if (n == Net.INSTAGRAM) { days += DayValue(d, n, "reach", v * 0.62); days += DayValue(d, n, "new_followers", 14.0 + 6 * sin(t)) }
                }
            }
        }
        db.putDays(days)
        val caps = listOf("Neues Shooting im Studio ✨ #model #fotoshooting #portrait", "Behind the scenes vom Dreh #bts #model", "Golden Hour am See #goldenhour #portrait",
            "Outfit des Tages #ootd #fashion", "Q&A: eure Fragen zum Modeln #model #fragen", "Polaroids vom Casting #casting #model", "Sonntag ☕ #sunday #ootd")
        val posts = mutableListOf<PostStat>()
        for (i in 0 until 42) {
            val n = Net.entries[i % 3]; val t = Platform.dayStart(i * 2) + (listOf(9, 12, 18, 19, 20, 7, 21)[(i * 3) % 7]) * 3_600_000L
            val views = (if (n == Net.TIKTOK) 18_000 else if (n == Net.INSTAGRAM) 6_500 else 1_200) * (1.0 + (i * 37 % 11) / 6.0)
            val h = listOf(9, 12, 18, 19, 20, 7, 21)[(i * 3) % 7]
            val eng = if (h in 18..19) 0.085 else if (h == 12) 0.06 else 0.04
            posts += PostStat(n, "p$i", t, if (n == Net.INSTAGRAM) listOf("Reel", "Bild", "Karussell")[i % 3] else if (n == Net.TIKTOK) "Video" else "Text",
                caps[i % caps.size], "https://example.com/$i", "", views.toLong(), if (n == Net.INSTAGRAM) (views * 0.7).toLong() else null,
                (views * eng * 0.85).toLong(), (views * eng * 0.08).toLong(), (views * eng * 0.05).toLong(), if (n == Net.INSTAGRAM) (views * eng * 0.06).toLong() else null)
        }
        db.putPosts(posts)
        db.putAudience(Net.INSTAGRAM, listOf("F" to 6200L, "M" to 5400L, "U" to 300L).map { AudienceRow(Net.INSTAGRAM, "Geschlecht", it.first, it.second) } +
            listOf("13-17" to 400L, "18-24" to 4100L, "25-34" to 5200L, "35-44" to 1600L, "45-54" to 500L).map { AudienceRow(Net.INSTAGRAM, "Alter", it.first, it.second) } +
            listOf("Deutschland" to 7800L, "Österreich" to 1200L, "Schweiz" to 900L, "Italien" to 400L, "USA" to 350L).map { AudienceRow(Net.INSTAGRAM, "Land", it.first, it.second) } +
            listOf("Berlin" to 1500L, "Hamburg" to 900L, "München" to 850L, "Wien" to 600L, "Köln" to 500L).map { AudienceRow(Net.INSTAGRAM, "Stadt", it.first, it.second) })
        db.log("Instagram: 42 Beiträge, 270 Tageswerte geholt"); db.log("Google Sheets: 273 Tageszeilen, 42 Beiträge übertragen")
    }
}
