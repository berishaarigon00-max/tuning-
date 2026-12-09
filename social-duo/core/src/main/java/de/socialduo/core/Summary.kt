package de.socialduo.core

/** Kennzahlen eines Kontos für einen Zeitraum, mit Vergleich zum Zeitraum davor. */
data class Kpi(val key: String, val label: String, val now: Double?, val before: Double?, val unit: String = "") {
    val delta: String? get() = if (now != null && before != null) Fmt.delta(now, before) else null
    val up: Boolean? get() = if (now != null && before != null && before != 0.0 && kotlin.math.abs(now - before) / kotlin.math.abs(before) >= 0.005) now > before else null
}

object Summary {
    fun kpis(db: Db, net: Net, days: Int): List<Kpi> {
        val to = Platform.today()
        val from = Platform.day(Platform.dayStart(days - 1))
        val prevTo = Platform.day(Platform.dayStart(days))
        val prevFrom = Platform.day(Platform.dayStart(2 * days - 1))
        fun s(m: String, a: String, b: String) = db.days(a, b, net).filter { it.metric == m }.takeIf { it.isNotEmpty() }?.sumOf { it.value }
        val posts = db.posts(net, Platform.dayStart(days - 1))
        val prevPosts = db.posts(net, Platform.dayStart(2 * days - 1)).filter { it.time < Platform.dayStart(days - 1) }
        val out = mutableListOf(Kpi("followers", "Follower", Analysis.last(db, "followers", net, to), Analysis.last(db, "followers", net, prevTo)))
        if (net == Net.TIKTOK) {
            out += Kpi("views", "Aufrufe neuer Videos", posts.sumOf { it.views ?: 0 }.toDouble(), prevPosts.sumOf { it.views ?: 0 }.toDouble())
            out += Kpi("interactions", "Interaktionen", posts.sumOf { it.interactions }.toDouble(), prevPosts.sumOf { it.interactions }.toDouble())
        } else {
            if (net == Net.INSTAGRAM) out += Kpi("reach", "Reichweite", s("reach", from, to), s("reach", prevFrom, prevTo))
            out += Kpi("views", "Aufrufe", s("views", from, to), s("views", prevFrom, prevTo))
            out += Kpi("interactions", "Interaktionen", s("interactions", from, to), s("interactions", prevFrom, prevTo))
        }
        out += Kpi("posts", "Beiträge", posts.size.toDouble(), prevPosts.size.toDouble())
        val er = posts.mapNotNull { it.engagement }; val per = prevPosts.mapNotNull { it.engagement }
        out += Kpi("engagement", "Engagement", er.takeIf { it.isNotEmpty() }?.average(), per.takeIf { it.isNotEmpty() }?.average(), "%")
        return out
    }
}
