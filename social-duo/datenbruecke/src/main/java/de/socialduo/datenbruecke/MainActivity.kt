package de.socialduo.datenbruecke

import android.content.ContentValues
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.LinearLayout
import de.socialduo.core.*

/** Datenbrücke: holt die Zahlen von Instagram, TikTok und Threads und bringt sie nach Google Sheets / Looker Studio. */
class MainActivity : Shell() {
    override val accent = 0xFF0A6CFF.toInt()
    private var days = 28
    private var postNet: Net? = null
    private var postSort = 0
    private var audNet = Net.INSTAGRAM

    override fun tabs() = listOf(
        Tab("Übersicht", "▦") { overview(it) },
        Tab("Beiträge", "☰") { posts(it) },
        Tab("Zielgruppe", "◔") { audience(it) },
        Tab("Export", "⇪") { export(it) },
        Tab("Konten", "⚙") { accounts(it) })

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Collector.schedule(this, store.long("interval_h", 6).toInt())
        if (b == null && store.connected().isNotEmpty() && System.currentTimeMillis() - store.long("last_run") > 3 * 3_600_000L) fetchNow(quiet = true)
    }

    override fun afterConnect() = fetchNow()
    override fun afterBridge() { if (store.connected().isNotEmpty()) work("Sende an Google Sheets …", { Collector.exportSheets(this) }) { say("$it Zeilen in Google Sheets ✓") } }

    private fun fetchNow(quiet: Boolean = false) = work(if (quiet) null else "Hole Zahlen …", { Collector.run(this) }) { r ->
        render()
        val msg = buildString {
            if (r.ok.isNotEmpty()) append("Aktualisiert: ${r.ok.joinToString { it.label }}")
            if (r.exported) append(" · Google Sheets ✓")
            r.failed.forEach { (n, e) -> append("\n${n.label}: $e") }
        }
        if (!quiet || r.failed.isNotEmpty()) { if (r.failed.isEmpty()) say(msg.ifEmpty { "Keine Konten verbunden" }) else ui.alert("Abholen", msg) }
    }

    /* ---------------- Übersicht ---------------- */
    private fun overview(c: LinearLayout) {
        val conn = store.connected()
        if (conn.isEmpty()) { empty(c); return }
        val periods = listOf(7, 28, 90)
        c.addView(ui.segmented(listOf("7 Tage", "28 Tage", "90 Tage"), periods.indexOf(days)) { days = periods[it]; render() })
        val last = store.long("last_run")
        val head = ui.hbox()
        head.addView(ui.text(if (last > 0) "Stand: ${Fmt.dateTime(last)}" else "Noch nicht abgeholt", 13f, p.text2), ui.llp(0, -2, 1f))
        head.addView(ui.chip("↻ Jetzt abholen", false) { fetchNow() })
        c.addView(head, ui.llp(t = 10.dp))

        // Gesamt über alle Plattformen
        val all = conn.map { Summary.kpis(db, it.net, days) }
        fun total(k: String) = all.mapNotNull { l -> l.firstOrNull { it.key == k } }.let { ks ->
            Kpi(k, ks.firstOrNull()?.label ?: k, ks.mapNotNull { it.now }.takeIf { it.isNotEmpty() }?.sum(), ks.mapNotNull { it.before }.takeIf { it.isNotEmpty() }?.sum()) }
        c.addView(ui.note("Pfeile: Veränderung gegenüber den $days Tagen davor.").apply { setPadding(4.dp, 8.dp, 0, 0) })
        c.addView(ui.header("Alle Plattformen"))
        c.addView(ui.grid(2, listOf(total("followers").copy(label = "Follower gesamt"), total("views").copy(label = "Aufrufe"),
            total("interactions"), total("posts")).map { tile(it) }))

        val fFrom = Platform.day(Platform.dayStart(days - 1)); val fTo = Platform.today()
        c.addView(ui.header("Follower-Verlauf"))
        c.addView(chartCard(LineChart(this, p, conn.map { a -> Series(a.net.label, p.net(a.net), Analysis.series(db, "followers", fFrom, fTo, a.net)) })))
        val viewSeries = conn.filter { it.net != Net.TIKTOK }.map { a -> Series(a.net.label, p.net(a.net), Analysis.series(db, "views", fFrom, fTo, a.net)) }
        if (viewSeries.any { it.points.isNotEmpty() }) {
            c.addView(ui.header("Aufrufe pro Tag"))
            c.addView(chartCard(LineChart(this, p, viewSeries)))
        }
        conn.forEach { a ->
            c.addView(ui.header(a.net.label + (if (a.name.isNotEmpty()) " · ${a.name}" else "")))
            c.addView(ui.grid(2, Summary.kpis(db, a.net, days).map { tile(it) }))
            store.str("error_" + a.net.key).takeIf { it.isNotEmpty() }?.let { c.addView(ui.note("⚠ $it").apply { setTextColor(p.bad) }) }
        }
        val top = db.posts(since = Platform.dayStart(days - 1)).sortedByDescending { it.views ?: it.reach ?: 0 }.take(3)
        if (top.isNotEmpty()) {
            c.addView(ui.header("Top-Beiträge im Zeitraum"))
            c.addView(ui.group(*top.map { postRow(it) }.toTypedArray()))
        }
        if (conn.any { it.net == Net.TIKTOK }) c.addView(ui.note(TikTok.NOTE))
    }

    private fun tile(k: Kpi): View = ui.kpi(k.label, if (k.unit == "%") Fmt.pct(k.now) else Fmt.num(k.now), k.delta, k.up)
    private fun chartCard(v: View) = ui.card().apply { addView(v, ui.llp()) }

    private fun empty(c: LinearLayout) {
        val card = ui.card()
        card.addView(ui.text("Willkommen!", 20f, p.text, 700))
        card.addView(ui.text("Die Datenbrücke holt automatisch die Zahlen deiner Konten (Follower, Reichweite, Aufrufe, Beiträge, Zielgruppe), " +
            "speichert den Verlauf auf dem Handy und schickt alles in eine Google-Tabelle – die Datenquelle für deine Looker-Studio-Berichte. Komplett kostenlos.", 14.5f, p.text2), ui.llp(t = 6.dp))
        card.addView(ui.button("Konto verbinden") { tab = 4; render() }, ui.llp(t = 14.dp))
        c.addView(card, ui.llp(t = 10.dp))
    }

    private fun postRow(s: PostStat): View {
        val nums = listOfNotNull(s.views?.let { "${Fmt.num(it)} Aufrufe" }, s.reach?.let { "${Fmt.num(it)} erreicht" },
            s.likes?.let { "${Fmt.num(it)} ♥" }, s.comments?.let { "${Fmt.num(it)} Komm." }, s.engagement?.let { Fmt.pct(it) + " Eng." })
        return ui.row(s.caption.lineSequence().firstOrNull()?.take(70)?.ifEmpty { null } ?: "(ohne Text)",
            "${s.net.label} · ${s.type} · ${Fmt.dateTime(s.time)}\n${nums.joinToString(" · ")}", dot = p.net(s.net)) { if (s.link.isNotEmpty()) open(s.link) }
    }

    /* ---------------- Beiträge ---------------- */
    private fun posts(c: LinearLayout) {
        val chips = ui.hbox()
        chips.addView(ui.chip("Alle", postNet == null) { postNet = null; render() })
        store.connected().forEach { a -> chips.addView(ui.chip(a.net.label, postNet == a.net, p.net(a.net)) { postNet = a.net; render() }, ui.llp(-2, -2, l = 6.dp)) }
        c.addView(chips)
        c.addView(ui.segmented(listOf("Neueste", "Aufrufe", "Engagement", "Kommentare"), postSort) { postSort = it; render() }, ui.llp(t = 10.dp))
        val list = db.posts(postNet).let { l -> when (postSort) {
            1 -> l.sortedByDescending { it.views ?: it.reach ?: -1 }
            2 -> l.sortedByDescending { it.engagement ?: -1.0 }
            3 -> l.sortedByDescending { it.comments ?: -1 }
            else -> l } }
        if (list.isEmpty()) { c.addView(ui.note("Noch keine Beiträge abgeholt.")); return }
        c.addView(ui.note("${list.size} Beiträge · Antippen öffnet den Beitrag"))
        list.take(120).chunked(20).forEach { part -> c.addView(ui.group(*part.map { postRow(it) }.toTypedArray()), ui.llp(t = 8.dp)) }
    }

    /* ---------------- Zielgruppe ---------------- */
    private fun audience(c: LinearLayout) {
        val nets = store.connected().map { it.net }.filter { it != Net.TIKTOK }
        if (nets.isEmpty()) { c.addView(ui.note("Zielgruppen-Daten liefern Instagram und Threads (TikTok gibt sie nicht heraus).")); return }
        if (audNet !in nets) audNet = nets.first()
        val chips = ui.hbox()
        nets.forEach { n -> chips.addView(ui.chip(n.label, audNet == n, p.net(n)) { audNet = n; render() }, ui.llp(-2, -2, r = 6.dp)) }
        c.addView(chips)
        val rows = db.audience(audNet)
        if (rows.isEmpty()) { c.addView(ui.note("Noch keine Daten. ${audNet.label} zeigt die Zielgruppe erst ab 100 Followern.")); return }
        for (kind in listOf("Geschlecht", "Alter", "Land", "Stadt")) {
            val r = rows.filter { it.kind == kind }
            if (r.isEmpty()) continue
            val total = r.sumOf { it.value }.toDouble().coerceAtLeast(1.0)
            val sorted = if (kind == "Alter") r.sortedBy { it.key } else r.sortedByDescending { it.value }.take(10)
            c.addView(ui.header(kind))
            c.addView(chartCard(BarList(this, p, sorted.map { label(kind, it.key) to it.value * 100.0 / total }, p.net(audNet)) { Fmt.pct(it) }))
        }
        val online = rows.filter { it.kind == "Online" }.sortedBy { it.key }
        if (online.isNotEmpty()) {
            c.addView(ui.header("Wann deine Follower online sind (Ø pro Stunde)"))
            c.addView(chartCard(BarList(this, p, online.map { "${it.key.trimStart('0').ifEmpty { "0" }} Uhr" to it.value.toDouble() }, p.net(audNet))))
            c.addView(ui.note("Laut Instagram-Doku in Pazifik-Zeit (Kalifornien) – für Deutschland ca. 9 Stunden später."))
        }
    }

    private fun label(kind: String, k: String) = if (kind == "Geschlecht") when (k) { "F" -> "Frauen"; "M" -> "Männer"; else -> "Divers/k.A." } else k

    /* ---------------- Export ---------------- */
    private fun export(c: LinearLayout) {
        bridgeSection(c)
        val b = Bridge(this, store)
        if (b.configured) {
            c.addView(ui.header("Google Sheets"))
            val exp = store.long("exported")
            c.addView(ui.group(
                ui.row("Jetzt senden", if (exp > 0) "Zuletzt: ${Fmt.dateTime(exp)}" else "Noch nie gesendet") {
                    work("Sende an Google Sheets …", { Collector.exportSheets(this) }) { say("$it Zeilen übertragen ✓"); render() } },
                ui.row("Automatisch nach jedem Abholen", null, if (store.bool("auto_export", true)) "An" else "Aus") {
                    store.set("auto_export", !store.bool("auto_export", true)); render() },
                ui.row("Tabelle öffnen", "Blätter: Tage · Beiträge · Zielgruppe") { store.str("sheet_url").takeIf { it.isNotEmpty() }?.let { open(it) } ?: say("Erst einmal senden") }))
            c.addView(ui.header("Looker Studio"))
            c.addView(ui.group(
                ui.row("Anleitung: Bericht bauen", "Wie bei Windsor – nur mit deiner Google-Tabelle als Quelle") { lookerPage() },
                ui.row("Bericht direkt anlegen", "Öffnet Looker Studio mit deinen Tabellen als Datenquellen") { lookerCreate() }))
        }
        c.addView(ui.header("Dateien"))
        c.addView(ui.group(
            ui.row("CSV für Excel", "Tage.csv und Beiträge.csv in „Downloads“") { work("Erstelle CSV …", { csv() }) { say("In Downloads gespeichert ✓") } },
            ui.row("PDF-Bericht", "Übersicht der letzten $days Tage, z. B. für Kunden") { work("Erstelle PDF …", { pdf() }) { u -> share(u, "application/pdf") } }))
    }

    private fun lookerPage() = push("Looker Studio") { c ->
        c.addView(ui.note("""So wird deine Google-Tabelle zum Dashboard (einmalig, ca. 10 Minuten, kostenlos):

1. lookerstudio.google.com öffnen und mit demselben Google-Konto anmelden.
2. „Erstellen“ → „Datenquelle“ → „Google Sheets“ → Tabelle „Datenbrücke – Social-Zahlen“ → Blatt „Tage“ → „Verbinden“.
   Prüfen: Feld „Datum“ hat den Typ „Datum (JJJJMMTT)“, Zahlen sind „Zahl“, Summierung „Summe“ (bei Follower „Max.“).
3. Dasselbe noch einmal für das Blatt „Beiträge“ (und optional „Zielgruppe“).
4. „Erstellen“ → „Bericht“ → Datenquelle „Tage“ hinzufügen. Gute Diagramme:
   • Zeitreihe: Dimension Datum, Messwert Follower, Aufschlüsselung Plattform
   • Kurzübersichten: Reichweite, Aufrufe, Interaktionen (mit Vergleich zum Vorzeitraum)
   • Steuerelement „Zeitraum“ und „Drop-down: Plattform“
   • Tabelle aus „Beiträge“: Text, Datum, Aufrufe, Engagement % – sortiert nach Aufrufen
   • Geo-Karte aus „Zielgruppe“ mit Art = Land
5. Teilen → Link kopieren, falls jemand mitlesen soll.

Die App schickt neue Zahlen automatisch alle ${store.long("interval_h", 6)} Stunden. Looker Studio aktualisiert die Daten standardmäßig alle 15 Minuten."""))
        c.addView(ui.button("Looker Studio öffnen") { open("https://lookerstudio.google.com/") }, ui.llp(t = 12.dp))
    }

    private fun lookerCreate() {
        val sheet = store.str("sheet_url")
        val id = Regex("/d/([a-zA-Z0-9_-]+)").find(sheet)?.groupValues?.get(1)
        if (id == null) { say("Erst einmal an Google Sheets senden"); return }
        val q = linkedMapOf<String, Any?>("c.mode" to "edit", "r.reportName" to "Social-Bericht")
        listOf(Collector.DAY_SHEET, Collector.POST_SHEET).forEachIndexed { i, s ->
            val gid = store.str("gid_$s").ifEmpty { return@forEachIndexed }
            q["ds.ds$i.connector"] = "googleSheets"; q["ds.ds$i.spreadsheetId"] = id; q["ds.ds$i.worksheetId"] = gid
            q["ds.ds$i.datasourceName"] = s; q["ds.ds$i.hasHeader"] = "true"
        }
        open(Http.url("https://lookerstudio.google.com/reporting/create", q))
    }

    private fun download(name: String, mime: String, bytes: ByteArray): Uri {
        val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime) }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("Downloads nicht beschreibbar")
        contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        return uri
    }

    private fun csv() {
        fun esc(v: Any?) = v?.toString()?.let { if (it.contains(';') || it.contains('"') || it.contains('\n')) "\"" + it.replace("\"", "\"\"") + "\"" else it } ?: ""
        val stamp = Platform.today()
        val dayRows = db.days(Platform.day(Platform.dayStart(365)), stamp).groupBy { it.day to it.net }.toSortedMap(compareBy({ it.first }, { it.second.ordinal }))
        val sb = StringBuilder("﻿Datum;Plattform;" + Collector.DAY_COLUMNS.joinToString(";") { it.second } + "\n")
        dayRows.forEach { (k, vs) -> val m = vs.associate { it.metric to it.value }
            sb.append(k.first).append(';').append(k.second.label).append(';').append(Collector.DAY_COLUMNS.joinToString(";") { m[it.first]?.let { v -> Fmt.full(v).replace(".", "") } ?: "" }).append('\n') }
        download("Tage_$stamp.csv", "text/csv", sb.toString().toByteArray())
        val pb = StringBuilder("﻿Plattform;Datum;Uhrzeit;Typ;Text;Link;Aufrufe;Reichweite;Likes;Kommentare;Geteilt;Gespeichert;Engagement %\n")
        db.posts().forEach { s -> pb.append(listOf(s.net.label, Platform.day(s.time), Fmt.time(s.time), s.type, s.caption.replace("\n", " "), s.link,
            s.views, s.reach, s.likes, s.comments, s.shares, s.saves, s.engagement?.let { String.format(java.util.Locale.GERMANY, "%.2f", it) }).joinToString(";") { esc(it) }).append('\n') }
        download("Beitraege_$stamp.csv", "text/csv", pb.toString().toByteArray())
    }

    /** Einfacher PDF-Bericht (A4): Kennzahlen je Plattform + Top-Beiträge. */
    private fun pdf(): Uri {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val cv: Canvas = page.canvas
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C1C1E.toInt(); textSize = 22f; isFakeBoldText = true }
        val s = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6C6C70.toInt(); textSize = 11f }
        val b = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C1C1E.toInt(); textSize = 12f }
        var y = 56f
        cv.drawText("Social-Bericht", 40f, y, t); y += 18
        cv.drawText("Letzte $days Tage · erstellt am ${Fmt.date(System.currentTimeMillis())} · Vergleich zum Zeitraum davor", 40f, y, s); y += 30
        store.connected().forEach { a ->
            val pc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette(false, accent).net(a.net) }
            cv.drawRect(40f, y - 12, 46f, y + 2, pc)
            cv.drawText("${a.net.label}  ${a.name}", 52f, y, b.apply { isFakeBoldText = true; textSize = 14f }); y += 20
            b.isFakeBoldText = false; b.textSize = 12f
            Summary.kpis(db, a.net, days).forEach { k ->
                cv.drawText(k.label, 52f, y, b)
                cv.drawText(if (k.unit == "%") Fmt.pct(k.now) else Fmt.full(k.now), 260f, y, b)
                k.delta?.let { cv.drawText(it, 360f, y, s) }
                y += 17
            }
            y += 12
        }
        cv.drawText("Top-Beiträge", 40f, y, b.apply { isFakeBoldText = true; textSize = 14f }); y += 20; b.isFakeBoldText = false; b.textSize = 11f
        db.posts(since = Platform.dayStart(days - 1)).sortedByDescending { it.views ?: it.reach ?: 0 }.take(10).forEach { p0 ->
            if (y > 800) return@forEach
            cv.drawText("${p0.net.label} · ${Fmt.date(p0.time)} · ${p0.type}", 40f, y, s)
            cv.drawText("${Fmt.full(p0.views ?: p0.reach)} Aufrufe · ${Fmt.full(p0.likes)} Likes · ${Fmt.pct(p0.engagement)}", 300f, y, s); y += 14
            cv.drawText(p0.caption.replace("\n", " ").take(90), 40f, y, b); y += 20
        }
        doc.finishPage(page)
        val out = java.io.ByteArrayOutputStream(); doc.writeTo(out); doc.close()
        return download("Social-Bericht_${Platform.today()}.pdf", "application/pdf", out.toByteArray())
    }

    private fun share(u: Uri, mime: String) = try {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Bericht teilen"))
    } catch (_: Exception) { say("In Downloads gespeichert ✓") }

    /* ---------------- Konten ---------------- */
    private fun accounts(c: LinearLayout) {
        accountsSection(c)
        c.addView(ui.header("Automatisch abholen"))
        val hs = listOf(3, 6, 12, 24)
        c.addView(ui.segmented(hs.map { "alle $it Std." }, hs.indexOf(store.long("interval_h", 6).toInt()).coerceAtLeast(0)) {
            store.set("interval_h", hs[it]); Collector.schedule(this, hs[it]); render() })
        c.addView(ui.note("Läuft im Hintergrund, auch wenn die App zu ist (nur mit Internet). Samsung: Einstellungen → Akku → Hintergrundnutzungslimits → Datenbrücke bei „Nie im Standby“ eintragen."))
        val logs = db.logs(12)
        if (logs.isNotEmpty()) {
            c.addView(ui.header("Protokoll"))
            c.addView(ui.group(*logs.map { (t, s) -> ui.row(s, Fmt.dateTime(t)) }.toTypedArray()))
        }
    }
}
