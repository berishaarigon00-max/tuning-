package de.socialduo.core

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * Grundgerüst beider Apps: Tab-Leiste unten, Seiten zum Hineinschieben, Hintergrund-Arbeit.
 */
abstract class Shell : Activity() {
    data class Tab(val title: String, val icon: String, val build: (LinearLayout) -> Unit)

    abstract val accent: Int
    abstract fun tabs(): List<Tab>

    lateinit var p: Palette; lateinit var ui: Ui; lateinit var store: Store; lateinit var db: Db
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var bar: LinearLayout
    private lateinit var status: TextView
    var tab = 0
    private val stack = ArrayList<Pair<String, (LinearLayout) -> Unit>>()
    private val pool = Executors.newFixedThreadPool(2)
    val main = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        p = Palette.of(this, accent); ui = Ui(this, p); store = Store(this); db = Db.get(this)
        window.statusBarColor = p.bg; window.navigationBarColor = p.card
        if (!p.dark) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(p.bg) }
        scroll = ScrollView(this).apply { isFillViewport = true }
        content = ui.vbox().apply { setPadding(16.dp, 8.dp, 16.dp, 24.dp) }
        scroll.addView(content, ViewGroup.LayoutParams(-1, -2))
        val frame = FrameLayout(this)
        frame.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        status = ui.text("", 13.5f, Color.WHITE, 500).apply {
            background = ui.round(14f.dp, 0xE6303036.toInt()); setPadding(16.dp, 10.dp, 16.dp, 10.dp); visibility = View.GONE; elevation = 6f.dp
        }
        frame.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 12.dp })
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(View(this).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(-1, 1))
        bar = ui.hbox().apply { setBackgroundColor(p.card); setPadding(0, 6.dp, 0, 6.dp) }
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        tab = b?.getInt("tab") ?: intent.getIntExtra("tab", 0)
        store.syncFromSister()
        render()
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", tab) }

    override fun onResume() { super.onResume(); if (store.syncFromSister()) render() }

    fun render() {
        val ts = tabs()
        bar.removeAllViews()
        ts.forEachIndexed { i, t ->
            val on = i == tab && stack.isEmpty()
            val col = if (i == tab) p.accent else p.text2
            val v = ui.vbox().apply {
                gravity = Gravity.CENTER
                addView(ui.text(t.icon, 19f, col).apply { gravity = Gravity.CENTER })
                addView(ui.text(t.title, 10.5f, col, if (on) 600 else 500).apply { gravity = Gravity.CENTER })
                setOnClickListener { stack.clear(); tab = i; render(); scroll.scrollTo(0, 0) }
            }
            bar.addView(v, LinearLayout.LayoutParams(0, -2, 1f))
        }
        content.removeAllViews()
        if (stack.isNotEmpty()) {
            val (title, build) = stack.last()
            content.addView(ui.text("‹ Zurück", 16f, p.accent, 500).apply { setPadding(0, 8.dp, 0, 0); setOnClickListener { back() } })
            content.addView(ui.title(title))
            build(content)
        } else {
            content.addView(ui.title(ts[tab].title))
            ts[tab].build(content)
        }
    }

    fun push(title: String, build: (LinearLayout) -> Unit) { stack += title to build; render(); scroll.scrollTo(0, 0) }
    fun back() { if (stack.isNotEmpty()) { stack.removeAt(stack.size - 1); render() } }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (stack.isNotEmpty()) back() else @Suppress("DEPRECATION") super.onBackPressed() }

    /** Kurzer Hinweis unten. */
    fun say(msg: String, long: Boolean = false) {
        status.text = msg; status.visibility = View.VISIBLE
        main.removeCallbacksAndMessages("say")
        main.postAtTime({ status.visibility = View.GONE }, "say", android.os.SystemClock.uptimeMillis() + if (long) 6000 else 2800)
    }

    /** Arbeit im Hintergrund, Ergebnis auf dem Hauptthread. */
    fun <T> work(label: String?, task: () -> T, done: (T) -> Unit) {
        if (label != null) { status.text = label; status.visibility = View.VISIBLE; main.removeCallbacksAndMessages("say") }
        pool.execute {
            val r = try { Result.success(task()) } catch (e: Throwable) { Result.failure(e) }
            main.post {
                if (isFinishing || isDestroyed) return@post
                if (label != null) status.visibility = View.GONE
                r.onSuccess(done).onFailure { ui.alert("Hat nicht geklappt", it.message ?: it.toString()) }
            }
        }
    }

    fun copy(text: String, what: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(what, text))
        say("$what kopiert")
    }
    fun open(url: String) = try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) { say("Kein Browser gefunden") }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
        if (req == REQ_AUTH && res == RESULT_OK) { render(); afterConnect() }
    }

    /** Nach dem Verbinden eines Kontos (z. B. gleich Zahlen holen). */
    open fun afterConnect() {}

    /* ------------------------------------------------------------------ */
    /*  Gemeinsame Seiten: Konten und Google-Brücke                        */
    /* ------------------------------------------------------------------ */

    fun accountsSection(c: LinearLayout) {
        Net.entries.forEach { n ->
            val a = store.account(n)
            val card = ui.card()
            val head = ui.hbox()
            head.addView(View(this).apply { background = ui.round(6f.dp, p.net(n)) }, ui.llp(12.dp, 12.dp, r = 10.dp))
            head.addView(ui.text(n.label, 18f, p.text, 700), ui.llp(0, -2, 1f))
            head.addView(ui.text(if (a.connected) "verbunden" else "nicht verbunden", 13f, if (a.connected) p.good else p.text2, 600))
            card.addView(head)
            if (a.connected) {
                card.addView(ui.text(a.name.ifEmpty { "Konto" }, 15f, p.text, 500), ui.llp(t = 6.dp))
                val left = (a.expiresAt - System.currentTimeMillis() / 1000) / 86400
                if (a.expiresAt > 0 && n != Net.TIKTOK) card.addView(ui.text(
                    if (left > 0) "Anmeldung gültig noch $left Tage (verlängert sich automatisch)" else "Anmeldung abgelaufen – neu verbinden",
                    13f, if (left > 3) p.text2 else p.bad))
                store.str("error_" + n.key).takeIf { it.isNotEmpty() }?.let { card.addView(ui.text("Letzter Fehler: $it", 13f, p.bad), ui.llp(t = 4.dp)) }
            } else card.addView(ui.text(BLURB[n] ?: "", 13.5f, p.text2), ui.llp(t = 6.dp))
            val btns = ui.hbox()
            val ready = a.appId.isNotEmpty() && a.appSecret.isNotEmpty()
            btns.addView(ui.button(if (a.connected) "Neu verbinden" else "Verbinden", true, p.net(n)) {
                if (!ready) setupPage(n) else @Suppress("DEPRECATION") startActivityForResult(Intent(this, OAuthActivity::class.java).putExtra("net", n.key), REQ_AUTH)
            }, ui.llp(0, -2, 1f))
            btns.addView(ui.button("Einrichten", false) { setupPage(n) }, ui.llp(0, -2, 1f, l = 8.dp))
            card.addView(btns, ui.llp(t = 12.dp))
            c.addView(card, ui.llp(t = 10.dp))
        }
        c.addView(ui.note("Beide Apps (Datenbrücke und Postplaner) teilen sich die Konten – einmal verbinden reicht."))
    }

    fun setupPage(n: Net) = push("${n.label} einrichten") { c ->
        val a = store.account(n)
        c.addView(ui.note(GUIDE[n] ?: ""))
        val redirect = a.redirectUri
        c.addView(ui.header("Weiterleitungs-Adresse (im Entwicklerportal eintragen)"))
        c.addView(ui.group(ui.row(redirect, "Antippen zum Kopieren") { copy(redirect, "Adresse") }))
        c.addView(ui.header("Zugangsdaten deiner Entwickler-App"))
        val id = ui.input(if (n == Net.TIKTOK) "Client Key" else "${n.label}-App-ID", a.appId)
        val sec = ui.input(if (n == Net.TIKTOK) "Client Secret" else "${n.label}-App-Geheimcode", a.appSecret, secret = true)
        val red = ui.input("Weiterleitungs-Adresse (leer = Standard)", a.redirect)
        c.addView(id, ui.llp(t = 4.dp)); c.addView(sec, ui.llp(t = 8.dp)); c.addView(red, ui.llp(t = 8.dp))
        c.addView(ui.button("Speichern & verbinden") {
            val acc = store.account(n); acc.appId = id.text.toString().trim(); acc.appSecret = sec.text.toString().trim(); acc.redirect = red.text.toString().trim()
            store.save(acc)
            if (acc.appId.isEmpty() || acc.appSecret.isEmpty()) { say("Bitte ID und Geheimcode eintragen"); return@button }
            @Suppress("DEPRECATION") startActivityForResult(Intent(this, OAuthActivity::class.java).putExtra("net", n.key), REQ_AUTH)
            back()
        }, ui.llp(t = 14.dp))
        if (n != Net.TIKTOK) {
            c.addView(ui.header("Abkürzung: Token einfügen"))
            c.addView(ui.note(if (n == Net.INSTAGRAM) "Im Meta-Entwicklerportal bei „API-Einrichtung mit Instagram-Anmeldung“ neben deinem Konto auf „Token generieren“ tippen, kopieren und hier einfügen."
                else "Ein Threads-Token (z. B. aus dem Graph-API-Explorer mit threads.net) hier einfügen."))
            val tok = ui.input("Zugriffstoken", "", secret = true)
            c.addView(tok, ui.llp(t = 4.dp))
            c.addView(ui.button("Token übernehmen", false) {
                val t = tok.text.toString().trim(); if (t.isEmpty()) return@button
                work("Prüfe Token …", { Collector.platformFactory(this, store, n).useToken(t) }) { say("${n.label} verbunden ✓"); back(); afterConnect() }
            }, ui.llp(t = 8.dp))
        }
        if (n == Net.TIKTOK) {
            c.addView(ui.header("Posten auf TikTok"))
            val modes = listOf("direct", "inbox")
            c.addView(ui.segmented(listOf("Direkt veröffentlichen", "Als Entwurf"), modes.indexOf(store.tiktokMode).coerceAtLeast(0)) {
                store.tiktokMode = modes[it]; render() })
            c.addView(ui.note("Solange TikTok deine Entwickler-App nicht geprüft hat, sind direkte Posts nur für dich sichtbar. „Als Entwurf“ legt das Video in deine TikTok-App, dort tippst du auf Posten – das ist dann ganz normal öffentlich."))
        }
        if (a.connected) c.addView(ui.button("Trennen", false, p.bad) {
            ui.alert("${n.label} trennen?", "Die gespeicherten Zahlen bleiben erhalten.", "Trennen", "Abbrechen") {
                val acc = store.account(n); acc.token = ""; acc.refreshToken = ""; acc.name = ""; store.save(acc); back() }
        }, ui.llp(t = 18.dp))
    }

    fun bridgeSection(c: LinearLayout) {
        val b = Bridge(this, store)
        val card = ui.card()
        card.addView(ui.text(if (b.configured) "Google-Brücke eingerichtet ✓" else "Google-Brücke einrichten", 17f, p.text, 700))
        card.addView(ui.text("Ein kleines Google-Skript in deinem eigenen Google-Konto – kostenlos. Es schreibt die Zahlen in eine Google-Tabelle " +
            "(daraus baust du Berichte in Looker Studio) und stellt Bilder kurz bereit, damit Instagram und Threads sie laden können.", 13.5f, p.text2), ui.llp(t = 4.dp))
        card.addView(ui.button(if (b.configured) "Einstellungen" else "Jetzt einrichten (5 Min.)", !b.configured) { bridgePage() }, ui.llp(t = 12.dp))
        c.addView(card, ui.llp(t = 10.dp))
    }

    fun bridgePage() = push("Google-Brücke") { c ->
        val b = Bridge(this, store)
        val steps = listOf(
            "1. Skript kopieren" to "Enthält deinen persönlichen Schlüssel.",
            "2. script.google.com öffnen" to "Mit deinem Google-Konto anmelden → „Neues Projekt“ → den vorhandenen Text löschen, einfügen, speichern (Disketten-Symbol).",
            "3. Bereitstellen" to "Oben rechts „Bereitstellen“ → „Neue Bereitstellung“ → Zahnrad: „Web-App“. Ausführen als: Ich · Zugriff: Jeder → Bereitstellen. " +
                "Google fragt nach Zugriff → Konto wählen → „Erweitert“ → „Zu … wechseln (unsicher)“ → Zulassen. (Das ist dein eigenes Skript.)",
            "4. Adresse einfügen" to "Die Web-App-URL (endet auf /exec) kopieren und unten einfügen.")
        c.addView(ui.group(
            ui.row(steps[0].first, steps[0].second) { copy(b.script(), "Skript") },
            ui.row(steps[1].first, steps[1].second) { open("https://script.google.com/home/projects/create") },
            ui.row(steps[2].first, steps[2].second),
            ui.row(steps[3].first, steps[3].second)))
        val url = ui.input("https://script.google.com/macros/s/…/exec", store.bridgeUrl)
        c.addView(url, ui.llp(t = 12.dp))
        c.addView(ui.button("Speichern & testen") {
            store.bridgeUrl = url.text.toString()
            work("Teste Verbindung …", { Bridge(this, store).ping() }) { sheet -> say("Brücke läuft ✓", true); render(); if (sheet.isNotEmpty()) afterBridge() }
        }, ui.llp(t = 10.dp))
        store.str("sheet_url").takeIf { it.isNotEmpty() }?.let { s ->
            c.addView(ui.header("Deine Tabelle"))
            c.addView(ui.group(ui.row("Google-Tabelle öffnen", "Datenbrücke – Social-Zahlen") { open(s) }))
        }
        c.addView(ui.header("Bilder für Instagram & Threads bereitstellen über"))
        val hosts = listOf("bridge", "litterbox")
        c.addView(ui.segmented(listOf("Google Drive (Brücke)", "Litterbox (anonym)"), hosts.indexOf(store.mediaHost).coerceAtLeast(0)) { store.mediaHost = hosts[it]; render() })
        c.addView(ui.note("Instagram und Threads holen Bilder nur von einer öffentlichen Adresse. Google Drive: Datei liegt kurz in deinem Ordner „Brücke-Medien“ und wird nach dem Posten gelöscht. " +
            "Litterbox: kostenloser Dienst ohne Konto, Datei verschwindet nach 1 Stunde. Instagram-Videos werden immer direkt hochgeladen."))
        c.addView(ui.header("Schlüssel"))
        c.addView(ui.group(ui.row("Neuen Schlüssel erzeugen", "Danach Skript neu kopieren und neu bereitstellen") {
            store.bridgeKey = Platform.random(24); say("Neuer Schlüssel – Skript neu kopieren") }))
    }

    open fun afterBridge() {}

    companion object {
        const val REQ_AUTH = 31
        val BLURB = mapOf(
            Net.INSTAGRAM to "Kostenlos über die offizielle Instagram-Schnittstelle. Braucht ein Profi-Konto (Creator oder Business).",
            Net.TIKTOK to "Kostenlos über TikTok for Developers (Login Kit + Content Posting API).",
            Net.THREADS to "Kostenlos über die offizielle Threads-Schnittstelle von Meta.")
        val GUIDE = mapOf(
            Net.INSTAGRAM to """So bekommst du die kostenlosen Zugangsdaten (einmalig, ca. 10 Minuten):
1. In der Instagram-App: Einstellungen → Kontoart und Tools → zu Profi-Konto wechseln (Creator).
2. developers.facebook.com → „Meine Apps“ → „App erstellen“ → Anwendungsfall „Nachrichten und Inhalte auf Instagram verwalten“.
3. Dort „API-Einrichtung mit Instagram-Anmeldung“ öffnen: Instagram-App-ID und Instagram-App-Geheimcode unten eintragen.
4. Bei „Instagram-Business-Anmeldung einrichten“ die Weiterleitungs-Adresse von unten eintragen.
5. Unter „App-Rollen → Rollen“ dein Instagram-Konto als Instagram-Tester hinzufügen und in Instagram annehmen (Einstellungen → Website-Berechtigungen → Apps und Websites → Einladungen).""",
            Net.THREADS to """So bekommst du die kostenlosen Zugangsdaten:
1. developers.facebook.com → „App erstellen“ → Anwendungsfall „Auf die Threads-API zugreifen“ (kann dieselbe App wie für Instagram sein).
2. Anwendungsfall anpassen → Berechtigungen hinzufügen: threads_basic, threads_content_publish, threads_manage_insights, threads_read_replies, threads_manage_replies.
3. Einstellungen: bei „Weiterleitungs-Callback-URLs“, „Callback-URL zum Deinstallieren“ und „…zum Löschen“ jeweils die Adresse von unten eintragen.
4. App-Rollen → Rollen → Threads-Tester hinzufügen und in Threads annehmen (Einstellungen → Konto → Website-Berechtigungen).
5. Threads-App-ID und Threads-App-Geheimcode unten eintragen.""",
            Net.TIKTOK to """So bekommst du die kostenlosen Zugangsdaten:
1. developers.tiktok.com → „Manage apps“ → „Connect an app“ (falls du schon eine für die Social-Zentrale hast, kannst du sie weiter nutzen).
2. Produkte hinzufügen: „Login Kit“ und „Content Posting API“ (dort „Direct Post“ einschalten).
3. Berechtigungen: user.info.basic, user.info.profile, user.info.stats, video.list, video.upload, video.publish.
4. Bei Login Kit als Plattform „Desktop“ wählen und als Redirect URI die Adresse von unten eintragen (genau so, mit http und :8766).
5. Die Anmeldung öffnet sich später in Chrome. Danach auf „Zurück zur App“ tippen.
6. Im Bereich „Sandbox“ dein TikTok-Konto als Testnutzer hinzufügen. Client Key und Client Secret unten eintragen.""")
    }
}
