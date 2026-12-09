package de.socialduo.postplaner

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.socialduo.core.*
import java.util.Calendar

/** Postplaner: planen, automatisch posten, Kalender, Statistik, beste Zeiten, Kommentare. */
class MainActivity : Shell() {
    override val accent = 0xFFFF6B2C.toInt()
    private lateinit var plan: PlanStore
    private var draft = Planned()
    private var statNet: Net? = null
    private var comments: List<Comment>? = null
    private val thumbs = HashMap<String, Bitmap?>()

    override fun tabs() = listOf(
        Tab("Planen", "✎") { compose(it) },
        Tab("Kalender", "▤") { calendar(it) },
        Tab("Statistik", "↗") { stats(it) },
        Tab("Kommentare", "✉") { inbox(it) },
        Tab("Konten", "⚙") { settings(it) })

    override fun onCreate(b: Bundle?) {
        plan = PlanStore(this)
        super.onCreate(b)
        Poster.channel(this); Poster.schedule(this); Collector.schedule(this, 12)
        if (b == null) handleShare(intent)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        if (b == null && store.connected().isNotEmpty() && System.currentTimeMillis() - store.long("last_run") > 6 * 3_600_000L)
            work(null, { Collector.run(this, export = false) }) {}
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handleShare(i) }

    /** Aus der Galerie „Teilen → Postplaner“. */
    private fun handleShare(i: Intent?) {
        val uris = when (i?.action) {
            Intent.ACTION_SEND -> listOfNotNull(@Suppress("DEPRECATION") i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> @Suppress("DEPRECATION") i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList()
            else -> return
        }
        i.getStringExtra(Intent.EXTRA_TEXT)?.let { if (draft.text.isEmpty()) draft.text = it }
        if (uris.isEmpty()) { tab = 0; render(); return }
        work("Übernehme ${uris.size} Datei(en) …", { uris.map { plan.import(it) } }) { draft.media.addAll(it); tab = 0; render() }
    }

    override fun afterConnect() { render(); work(null, { Collector.run(this, export = false) }) { render() } }

    /* ======================= Planen ======================= */
    private fun compose(c: LinearLayout) {
        val conn = store.connected().map { it.net }
        if (conn.isEmpty()) {
            val card = ui.card()
            card.addView(ui.text("Willkommen!", 20f, p.text, 700))
            card.addView(ui.text("Plane Beiträge für Instagram, TikTok und Threads, lass sie automatisch zur besten Zeit posten und sieh, was ankommt – kostenlos. " +
                "Verbinde zuerst deine Konten.", 14.5f, p.text2), ui.llp(t = 6.dp))
            card.addView(ui.button("Konto verbinden") { tab = 4; render() }, ui.llp(t = 14.dp))
            c.addView(card, ui.llp(t = 10.dp)); return
        }
        if (draft.nets.isEmpty()) draft.nets.addAll(conn)
        draft.nets.retainAll(conn.toSet())

        // Medien
        c.addView(ui.header("Fotos & Videos"))
        val strip = ui.hbox()
        draft.media.forEachIndexed { i, m -> strip.addView(thumb(m) { draft.media.removeAt(i); render() }, ui.llp(84.dp, 84.dp, r = 8.dp)) }
        strip.addView(ui.text("+", 34f, p.accent, 300).apply {
            gravity = Gravity.CENTER; background = ui.stroke(14f.dp, p.accent, 2.dp)
            setOnClickListener { pick() }
        }, ui.llp(84.dp, 84.dp))
        c.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
        if (draft.media.size > 1) c.addView(ui.note("Mehrere Dateien = Karussell (Instagram, Threads) bzw. Diashow-Video (TikTok). Antippen entfernt eine Datei."))

        // Plattformen + Format
        c.addView(ui.header("Wo posten?"))
        val chips = ui.hbox()
        conn.forEach { n -> chips.addView(ui.chip((if (n in draft.nets) "✓ " else "") + n.label, n in draft.nets, p.net(n)) {
            if (n in draft.nets) draft.nets.remove(n) else draft.nets.add(n); render() }, ui.llp(-2, -2, r = 6.dp)) }
        c.addView(chips)
        c.addView(ui.segmented(Format.entries.map { it.label }, draft.format.ordinal) { draft.format = Format.entries[it]; render() }, ui.llp(t = 10.dp))

        // Text
        c.addView(ui.header("Text"))
        val counter = ui.text("", 12.5f, p.text2).apply { setPadding(4.dp, 4.dp, 4.dp, 0) }
        val text = ui.input("Was möchtest du sagen? #hashtags", draft.text, multi = true)
        fun updateCounter() {
            val t = text.text.toString(); val tags = Regex("#\\w+").findAll(t).count()
            counter.text = buildString {
                append("${t.length} Zeichen · $tags Hashtags")
                if (Net.THREADS in draft.nets && draft.threadsText.isBlank() && t.length > 500) append(" · Threads: max. 500 – eigenen Text unten eintragen")
                if (Net.INSTAGRAM in draft.nets && tags > 30) append(" · Instagram: max. 30 Hashtags")
                if (t.length > 2200) append(" · Instagram/TikTok: max. 2200")
            }
            counter.setTextColor(if (counter.text.contains("max.")) p.bad else p.text2)
        }
        text.addTextChangedListener(watch { draft.text = it; updateCounter() }); updateCounter()
        c.addView(text); c.addView(counter)
        val groups = plan.hashtagGroups()
        if (groups.isNotEmpty()) {
            val g = ui.hbox()
            groups.forEach { (name, tags) -> g.addView(ui.chip("# $name", false) {
                draft.text = (draft.text.trimEnd() + "\n\n" + tags).trim(); render() }, ui.llp(-2, -2, r = 6.dp)) }
            c.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(g) }, ui.llp(t = 8.dp))
        }
        if (Net.THREADS in draft.nets) {
            c.addView(ui.header("Eigener Text für Threads (optional, max. 500)"))
            c.addView(ui.input("Leer = gleicher Text", draft.threadsText, multi = true).apply { minLines = 2; addTextChangedListener(watch { draft.threadsText = it }) })
        }
        if (Net.INSTAGRAM in draft.nets && draft.format != Format.STORY) {
            c.addView(ui.header("Erster Kommentar (z. B. Hashtags)"))
            c.addView(ui.input("Optional", draft.firstComment, multi = true).apply { minLines = 1; addTextChangedListener(watch { draft.firstComment = it }) })
        }

        // Hinweise je Plattform
        val problems = draft.nets.mapNotNull { n -> Poster.platformFactory(this, store, n).supports(draft.format, draft.draft(n))?.let { "${n.label}: $it" } }
        problems.forEach { c.addView(ui.note("⚠ $it").apply { setTextColor(p.warn) }) }

        // Zeit
        c.addView(ui.header("Wann?"))
        val tv = ui.text(if (draft.time > 0) Fmt.dateTime(draft.time) + " Uhr" else "Zeit wählen", 16f, p.text, 600)
        val timeRow = ui.hbox()
        timeRow.addView(tv.apply { setOnClickListener { pickTime() } }, ui.llp(0, -2, 1f))
        timeRow.addView(ui.chip("★ Beste Zeit", false) { bestTime() })
        c.addView(ui.card().apply { addView(timeRow) })
        val slots = Analysis.topSlots(db.posts(since = Platform.dayStart(120)).filter { it.net in draft.nets })
        if (slots.isNotEmpty()) c.addView(ui.note("Deine besten Zeiten bisher: " + slots.joinToString(" · ") { it.first }))

        val ready = draft.nets.isNotEmpty() && problems.isEmpty()
        val btns = ui.hbox()
        btns.addView(ui.button("Jetzt posten", false) { if (ready) postNow() else say("Bitte Hinweise oben beachten") }, ui.llp(0, -2, 1f))
        btns.addView(ui.button("Planen") {
            when { !ready -> say("Bitte Hinweise oben beachten"); draft.time < System.currentTimeMillis() -> pickTime { savePlanned() }; else -> savePlanned() }
        }, ui.llp(0, -2, 1f, l = 8.dp))
        c.addView(btns, ui.llp(t = 16.dp))
        c.addView(ui.button("Als Entwurf speichern", false, p.text2) { draft.status = "entwurf"; plan.save(draft); draft = Planned(); say("Entwurf gespeichert"); render() }, ui.llp(t = 8.dp))
        if (!Poster.exact(this)) c.addView(ui.note("Tipp: Unter „Konten“ „Pünktlich posten“ erlauben, sonst kann Android bis zu ~10 Minuten später posten."))
    }

    private fun watch(fn: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = fn(s.toString())
    }

    private fun thumb(m: Media, onTap: () -> Unit): View {
        val f = FrameLayout(this).apply { background = ui.round(14f.dp, p.card2); clipToOutline = true; setOnClickListener { onTap() } }
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        f.addView(iv, FrameLayout.LayoutParams(-1, -1))
        if (m.video) f.addView(ui.text("▶", 20f, android.graphics.Color.WHITE).apply { setShadowLayer(6f, 0f, 0f, 0x99000000.toInt()) },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val key = m.file.path
        if (thumbs.containsKey(key)) iv.setImageBitmap(thumbs[key])
        else work(null, { try { if (m.video) ThumbnailUtils.createVideoThumbnail(m.file, Size(240, 240), null) else ThumbnailUtils.createImageThumbnail(m.file, Size(240, 240), null) } catch (_: Exception) { null } }) {
            thumbs[key] = it; iv.setImageBitmap(it) }
        return f
    }

    private fun pick() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
        if (req != REQ_PICK || res != RESULT_OK || data == null) return
        val uris = data.clipData?.let { cd -> (0 until cd.itemCount).map { cd.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        work("Übernehme ${uris.size} Datei(en) …", { uris.map { plan.import(it) } }) { draft.media.addAll(it); render() }
    }

    private fun pickTime(then: (() -> Unit)? = null) {
        val cal = Calendar.getInstance().apply { if (draft.time > System.currentTimeMillis()) timeInMillis = draft.time else add(Calendar.HOUR_OF_DAY, 1) }
        DatePickerDialog(this, { _, y, mo, d ->
            TimePickerDialog(this, { _, h, mi ->
                cal.set(y, mo, d, h, mi, 0); draft.time = cal.timeInMillis; render(); then?.invoke()
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
    }

    /** Nächster freier Termin zur besten bisherigen Zeit (sonst Standard 18 Uhr). */
    private fun bestTime() {
        val posts = db.posts(since = Platform.dayStart(120)).filter { it.net in draft.nets }
        val (avg, n) = Analysis.bestTimes(posts)
        val taken = plan.all().filter { it.status == "geplant" }.map { it.time / 3_600_000 }.toSet()
        var best: Long? = null; var bestScore = -1.0
        val cal = Calendar.getInstance().apply { set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.HOUR_OF_DAY, 1) }
        repeat(7 * 24) {
            val d = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7; val h = cal.get(Calendar.HOUR_OF_DAY)
            val score = if (n[d][h] > 0) avg[d][h] else if (h in listOf(12, 18, 19)) 0.0001 else -1.0
            if (score > bestScore && cal.timeInMillis / 3_600_000 !in taken) { bestScore = score; best = cal.timeInMillis }
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }
        draft.time = best ?: return
        say(if (posts.isEmpty()) "Noch keine eigenen Daten – Vorschlag nach Erfahrungswerten" else "Beste Zeit aus deinen Beiträgen gewählt")
        render()
    }

    private fun savePlanned() {
        draft.status = "geplant"; plan.save(draft); Poster.schedule(this)
        say("Geplant für ${Fmt.dateTime(draft.time)} ✓"); draft = Planned(); render()
    }

    private fun postNow() {
        draft.status = "entwurf"; draft.time = System.currentTimeMillis(); plan.save(draft)
        val id = draft.id; draft = Planned()
        work("Poste …", { Poster.publish(this, id) { msg -> main.post { say(msg) } } }) { r -> tab = 1; render(); result(r) }
    }

    private fun result(r: Planned) {
        val msg = r.nets.joinToString("\n") { n -> val x = r.results[n]; "${n.label}: " + when (x?.state) {
            "fertig" -> "✓ veröffentlicht" + (if (x.note.isNotEmpty()) " – ${x.note}" else ""); else -> "✗ ${x?.error}" } }
        ui.alert(if (r.done) "Veröffentlicht" else "Nicht alles hat geklappt", msg)
    }

    /* ======================= Kalender ======================= */
    private fun calendar(c: LinearLayout) {
        val all = plan.all()
        // Wochenleiste: 14 Tage, Punkte je geplantem Beitrag
        val strip = ui.hbox()
        for (i in 0 until 14) {
            val start = Platform.dayStart(-i); val end = start + 86_400_000
            val items = all.filter { it.time in start until end && it.status != "entwurf" }
            val cal = Calendar.getInstance().apply { timeInMillis = start }
            val cell = ui.vbox().apply {
                gravity = Gravity.CENTER; setPadding(8.dp, 8.dp, 8.dp, 8.dp)
                background = ui.round(12f.dp, if (i == 0) (p.accent and 0x00FFFFFF) or 0x26000000 else p.card)
                addView(ui.text(listOf("So", "Mo", "Di", "Mi", "Do", "Fr", "Sa")[cal.get(Calendar.DAY_OF_WEEK) - 1], 12f, p.text2).apply { gravity = Gravity.CENTER })
                addView(ui.text("${cal.get(Calendar.DAY_OF_MONTH)}", 18f, p.text, 700).apply { gravity = Gravity.CENTER })
                val dots = ui.hbox().apply { gravity = Gravity.CENTER }
                items.flatMap { it.nets }.take(4).forEach { n -> dots.addView(View(this@MainActivity).apply { background = ui.round(3f.dp, p.net(n)) }, ui.llp(6.dp, 6.dp, l = 1.dp, r = 1.dp)) }
                addView(dots, ui.llp(-1, 8.dp, t = 4.dp))
            }
            strip.addView(cell, ui.llp(52.dp, -2, r = 6.dp))
        }
        c.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) })

        val upcoming = all.filter { it.status == "geplant" || it.status == "läuft" }.sortedBy { it.time }
        c.addView(ui.header("Geplant (${upcoming.size})"))
        if (upcoming.isEmpty()) c.addView(ui.note("Nichts geplant. Unter „Planen“ einen Beitrag anlegen."))
        else upcoming.groupBy { Platform.day(it.time) }.forEach { (day, items) ->
            c.addView(ui.text(Fmt.dateTime(items.first().time).substringBeforeLast(" "), 14f, p.text2, 600).apply { setPadding(4.dp, 10.dp, 0, 4.dp) })
            c.addView(ui.group(*items.map { planRow(it) }.toTypedArray()))
        }
        val drafts = all.filter { it.status == "entwurf" && it.results.isEmpty() }
        if (drafts.isNotEmpty()) { c.addView(ui.header("Entwürfe")); c.addView(ui.group(*drafts.map { planRow(it) }.toTypedArray())) }
        val past = all.filter { it.status == "fertig" || it.status == "fehler" }.sortedByDescending { it.time }.take(30)
        if (past.isNotEmpty()) { c.addView(ui.header("Verlauf")); c.addView(ui.group(*past.map { planRow(it) }.toTypedArray())) }
    }

    private fun planRow(x: Planned): View {
        val state = when (x.status) { "geplant" -> "⏰ ${Fmt.time(x.time)}"; "läuft" -> "läuft …"; "fertig" -> "✓"; "fehler" -> "✗ Fehler"; else -> "Entwurf" }
        val col = when (x.status) { "fertig" -> p.good; "fehler" -> p.bad; "geplant" -> p.accent; else -> p.text2 }
        return ui.row(x.text.lineSequence().firstOrNull()?.take(60)?.ifEmpty { null } ?: "(ohne Text)",
            "${x.nets.joinToString(" · ") { it.label }} · ${x.format.label}" + (if (x.media.isNotEmpty()) " · ${x.media.size} Datei(en)" else "") +
                (if (x.status != "geplant" && x.time > 0) "\n${Fmt.dateTime(x.time)}" else ""),
            state, col, dot = x.nets.firstOrNull()?.let { p.net(it) }) { detail(x.id) }
    }

    private fun detail(id: String) = push("Beitrag") { c ->
        val x = plan.get(id) ?: return@push
        c.addView(ui.card().apply {
            addView(ui.text(x.text.ifEmpty { "(ohne Text)" }, 15f))
            if (x.threadsText.isNotBlank()) addView(ui.text("Threads: ${x.threadsText}", 13.5f, p.text2), ui.llp(t = 8.dp))
            if (x.firstComment.isNotBlank()) addView(ui.text("Erster Kommentar: ${x.firstComment}", 13.5f, p.text2), ui.llp(t = 8.dp))
        })
        if (x.media.isNotEmpty()) {
            val strip = ui.hbox(); x.media.forEach { m -> strip.addView(thumb(m) {}, ui.llp(84.dp, 84.dp, r = 8.dp)) }
            c.addView(HorizontalScrollView(this).apply { addView(strip) }, ui.llp(t = 10.dp))
        }
        c.addView(ui.header("Plattformen"))
        c.addView(ui.group(*x.nets.map { n -> val r = x.results[n]
            ui.row(n.label, when (r?.state) { "fertig" -> "Veröffentlicht ${Fmt.dateTime(r.at)}" + (if (r.note.isNotEmpty()) "\n${r.note}" else "")
                "fehler" -> r.error; else -> if (x.status == "geplant") "Geplant für ${Fmt.dateTime(x.time)}" else "Noch nicht gepostet" },
                when (r?.state) { "fertig" -> "✓"; "fehler" -> "✗"; else -> "" }, if (r?.state == "fehler") p.bad else p.good, p.net(n),
                if (r?.link?.isNotEmpty() == true) ({ open(r.link) }) else null) }.toTypedArray()))
        val btns = ui.hbox()
        if (!x.done) btns.addView(ui.button(if (x.status == "fehler") "Erneut versuchen" else "Jetzt posten") {
            work("Poste …", { Poster.publish(this, x.id) { msg -> main.post { say(msg) } } }) { r -> back(); result(r) } }, ui.llp(0, -2, 1f))
        btns.addView(ui.button("Bearbeiten", false) {
            draft = x.copy(id = if (x.results.isEmpty()) x.id else Platform.random(12), status = "entwurf", results = mutableMapOf(), media = x.media.toMutableList(), nets = x.nets.toMutableList())
            if (x.results.isEmpty()) { plan.save(x.also { it.status = "entwurf" }); Poster.schedule(this) }
            tab = 0; back(); render()
        }, ui.llp(0, -2, 1f, l = if (x.done) 0 else 8.dp))
        c.addView(btns, ui.llp(t = 16.dp))
        c.addView(ui.button("Löschen", false, p.bad) {
            ui.alert("Beitrag löschen?", "Bereits veröffentlichte Beiträge bleiben auf den Plattformen.", "Löschen", "Abbrechen") {
                plan.delete(x.id); Poster.schedule(this); back() }
        }, ui.llp(t = 8.dp))
    }

    /* ======================= Statistik ======================= */
    private fun stats(c: LinearLayout) {
        val conn = store.connected()
        if (conn.isEmpty()) { c.addView(ui.note("Erst ein Konto verbinden.")); return }
        val head = ui.hbox()
        val last = store.long("last_run")
        head.addView(ui.text(if (last > 0) "Stand: ${Fmt.dateTime(last)}" else "Noch nicht abgeholt", 13f, p.text2), ui.llp(0, -2, 1f))
        head.addView(ui.chip("↻ Aktualisieren", false) { work("Hole Zahlen …", { Collector.run(this, export = false) }) { r ->
            render(); if (r.failed.isNotEmpty()) ui.alert("Abholen", r.failed.entries.joinToString("\n") { "${it.key.label}: ${it.value}" }) } })
        c.addView(head)
        conn.forEach { a ->
            c.addView(ui.header("${a.net.label} · letzte 28 Tage"))
            c.addView(ui.grid(3, Summary.kpis(db, a.net, 28).filter { it.key in listOf("followers", "views", "engagement") }.map {
                ui.kpi(it.label, if (it.unit == "%") Fmt.pct(it.now) else Fmt.num(it.now), it.delta, it.up, small = true) }, 8.dp))
        }
        val chips = ui.hbox()
        chips.addView(ui.chip("Alle", statNet == null) { statNet = null; render() })
        conn.forEach { a -> chips.addView(ui.chip(a.net.label, statNet == a.net, p.net(a.net)) { statNet = a.net; render() }, ui.llp(-2, -2, l = 6.dp)) }
        c.addView(ui.header("Beste Zeiten zum Posten"))
        c.addView(chips)
        val posts = db.posts(statNet, Platform.dayStart(180))
        val (avg, n) = Analysis.bestTimes(posts)
        c.addView(ui.card().apply { addView(Heatmap(this@MainActivity, p, avg, n, statNet?.let { p.net(it) } ?: p.accent, "%")) }, ui.llp(t = 8.dp))
        val top = Analysis.topSlots(posts, 3)
        c.addView(ui.note(if (top.isEmpty()) "Noch zu wenig Beiträge mit Zahlen – je mehr du postest, desto genauer." else
            "Am besten liefen bisher: " + top.joinToString(" · ") { "${it.first} (${Fmt.pct(it.second)})" } + ". Grundlage: Engagement (Interaktionen je Aufruf) deiner Beiträge der letzten 6 Monate."))

        // Hashtags, die gut laufen
        val tagStats = posts.filter { it.engagement != null }.flatMap { s -> Regex("#[\\p{L}\\d_]+").findAll(s.caption).map { it.value.lowercase() to s.engagement!! }.toList() }
            .groupBy({ it.first }, { it.second }).filterValues { it.size >= 2 }.mapValues { it.value.average() }.entries.sortedByDescending { it.value }.take(10)
        if (tagStats.isNotEmpty()) {
            c.addView(ui.header("Hashtags mit dem besten Engagement"))
            c.addView(ui.card().apply { addView(BarList(this@MainActivity, p, tagStats.map { it.key to it.value }, statNet?.let { p.net(it) } ?: p.accent) { Fmt.pct(it) }) })
            c.addView(ui.note("Nur Hashtags, die du mindestens zweimal benutzt hast."))
        }
        val formats = posts.filter { it.engagement != null }.groupBy { "${it.net.label} · ${it.type}" }.mapValues { it.value.mapNotNull { s -> s.engagement }.average() }
        if (formats.size > 1) {
            c.addView(ui.header("Welches Format funktioniert?"))
            c.addView(ui.card().apply { addView(BarList(this@MainActivity, p, formats.entries.sortedByDescending { it.value }.map { it.key to it.value }, p.accent) { Fmt.pct(it) }) })
        }
        val best = posts.sortedByDescending { it.views ?: it.reach ?: 0 }.take(5)
        if (best.isNotEmpty()) {
            c.addView(ui.header("Top-Beiträge (6 Monate)"))
            c.addView(ui.group(*best.map { s -> ui.row(s.caption.lineSequence().firstOrNull()?.take(60)?.ifEmpty { null } ?: "(ohne Text)",
                "${s.net.label} · ${s.type} · ${Fmt.date(s.time)}", "${Fmt.num(s.views ?: s.reach)} Aufr.", dot = p.net(s.net)) { if (s.link.isNotEmpty()) open(s.link) } }.toTypedArray()))
        }
    }

    /* ======================= Kommentare ======================= */
    private fun inbox(c: LinearLayout) {
        val nets = store.connected().map { it.net }.filter { it != Net.TIKTOK }
        if (nets.isEmpty()) { c.addView(ui.note("Kommentare können Instagram und Threads anzeigen. TikTok erlaubt das über die kostenlose Schnittstelle nicht.")); return }
        val list = comments
        if (list == null) {
            c.addView(ui.note("Lade Kommentare der letzten Beiträge …"))
            work(null, { nets.flatMap { n -> try { Poster.platformFactory(this, store, n).comments() } catch (e: Exception) {
                listOf(Comment(n, "", "", "Fehler", e.message ?: "", System.currentTimeMillis())) } }.sortedByDescending { it.time } }) { comments = it; if (tab == 3) render() }
            return
        }
        val head = ui.hbox()
        head.addView(ui.text("${list.size} Kommentare", 13f, p.text2), ui.llp(0, -2, 1f))
        head.addView(ui.chip("↻ Neu laden", false) { comments = null; render() })
        c.addView(head)
        if (list.isEmpty()) c.addView(ui.note("Keine Kommentare auf den letzten Beiträgen."))
        list.take(80).forEach { cm -> c.addView(commentCard(cm), ui.llp(t = 10.dp)) }
        if (store.connected().any { it.net == Net.TIKTOK }) c.addView(ui.note("TikTok-Kommentare bitte in der TikTok-App beantworten (keine kostenlose Schnittstelle dafür)."))
    }

    private fun commentCard(cm: Comment): View = ui.card().apply {
        val head = ui.hbox()
        head.addView(View(this@MainActivity).apply { background = ui.round(5f.dp, p.net(cm.net)) }, ui.llp(10.dp, 10.dp, r = 8.dp))
        head.addView(ui.text("@${cm.user}", 15f, p.text, 600), ui.llp(0, -2, 1f))
        head.addView(ui.text(Fmt.dateTime(cm.time), 12f, p.text2))
        addView(head)
        addView(ui.text(cm.text, 15f).apply { alpha = if (cm.hidden) 0.5f else 1f }, ui.llp(t = 6.dp))
        if (cm.postCaption.isNotEmpty()) addView(ui.text("zu: " + cm.postCaption.take(60), 12.5f, p.text2), ui.llp(t = 4.dp))
        cm.replies.forEach { r -> addView(ui.text("↳ @${r.user}: ${r.text}", 13.5f, p.text2), ui.llp(t = 4.dp, l = 12.dp)) }
        if (cm.id.isEmpty()) return@apply
        val row = ui.hbox()
        val input: EditText = ui.input("Antworten …").apply { setSingleLine(false); maxLines = 4 }
        row.addView(input, ui.llp(0, -2, 1f))
        row.addView(ui.text("Senden", 15f, p.accent, 600).apply { setPadding(12.dp, 8.dp, 4.dp, 8.dp); setOnClickListener {
            val t = input.text.toString().trim(); if (t.isEmpty()) return@setOnClickListener
            work("Sende Antwort …", { Poster.platformFactory(this@MainActivity, store, cm.net).reply(cm, t) }) { say("Antwort gesendet ✓"); comments = null; render() } } })
        addView(row, ui.llp(t = 8.dp))
        addView(ui.text(if (cm.hidden) "Wieder einblenden" else "Ausblenden", 13f, p.text2).apply { setPadding(0, 8.dp, 0, 0); setOnClickListener {
            work(null, { Poster.platformFactory(this@MainActivity, store, cm.net).hide(cm, !cm.hidden) }) { say("Erledigt"); comments = null; render() } } })
    }

    /* ======================= Konten & Einstellungen ======================= */
    private fun settings(c: LinearLayout) {
        accountsSection(c)
        c.addView(ui.header("Automatisch posten"))
        val am = Poster.exact(this)
        c.addView(ui.group(
            ui.row("Pünktlich posten", if (am) "Erlaubt – Beiträge gehen auf die Minute raus" else "Nicht erlaubt – Android kann bis ~10 Min. später posten",
                if (am) "✓" else "Erlauben", if (am) p.good else p.accent) {
                if (!am) try { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) } catch (_: Exception) {} },
            ui.row("Akku nicht einschränken", "Samsung: Einstellungen → Akku → Hintergrundnutzungslimits → Postplaner bei „Nie im Standby“") {
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (_: Exception) {} }))
        c.addView(ui.note("Das Handy postet selbst – es muss zur geplanten Zeit an und online sein (darf gesperrt sein)."))
        c.addView(ui.header("Hashtag-Gruppen"))
        val groups = plan.hashtagGroups()
        c.addView(ui.group(*(groups.mapIndexed { i, (name, tags) -> ui.row(name, tags.take(80)) {
            ui.alert("„$name“ löschen?", tags, "Löschen", "Abbrechen") { plan.saveHashtagGroups(groups.filterIndexed { j, _ -> j != i }); render() } } } +
            ui.row("+ Neue Gruppe", "Z. B. „Shooting“: #model #fotoshooting #portrait") { hashtagPage() }).toTypedArray()))
        c.addView(ui.header("Bilder bereitstellen"))
        bridgeSection(c)
        val logs = db.logs(10)
        if (logs.isNotEmpty()) { c.addView(ui.header("Protokoll")); c.addView(ui.group(*logs.map { (t, s) -> ui.row(s, Fmt.dateTime(t)) }.toTypedArray())) }
    }

    private fun hashtagPage() = push("Hashtag-Gruppe") { c ->
        val name = ui.input("Name, z. B. Shooting"); val tags = ui.input("#model #fotoshooting …", multi = true)
        c.addView(name); c.addView(tags, ui.llp(t = 8.dp))
        c.addView(ui.button("Speichern") {
            if (name.text.isBlank() || tags.text.isBlank()) return@button
            plan.saveHashtagGroups(plan.hashtagGroups() + (name.text.toString().trim() to tags.text.toString().trim())); back() }, ui.llp(t = 12.dp))
    }

    companion object { const val REQ_PICK = 41 }
}
