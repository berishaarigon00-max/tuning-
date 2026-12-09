package de.socialduo.core

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Anmeldung bei einer Plattform.
 *
 * - Rückleitung auf http://localhost:PORT/… (TikTok): Anmeldung im normalen Browser (Chrome), die App
 *   lauscht kurz selbst auf diesem Port und nimmt den Code entgegen. Die TikTok-Anmeldeseite bleibt in
 *   eingebetteten Browsern oft weiß, im echten Browser funktioniert sie.
 * - Sonst (Meta, https://localhost/…): eingebauter Browser, die Rückleitung wird abgefangen.
 */
class OAuthActivity : Activity() {
    private lateinit var platform: Platform
    private var state = ""; private var verifier = ""; private var url = ""
    @Volatile private var done = false
    private var server: ServerSocket? = null
    private lateinit var status: TextView
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val net = Net.of(intent.getStringExtra("net") ?: "") ?: return finish()
        val store = Store(this)
        platform = Collector.platformFactory(this, store, net)
        state = Platform.random(16)
        val (u, v) = platform.authUrl(state); url = u; verifier = v
        val redirect = store.account(net).redirectUri
        title = "${net.label} verbinden"
        val port = loopbackPort(redirect)
        if (port != null && startServer(port)) browserMode(net) else webMode(redirect)
    }

    // ---------- Normaler Browser + lokaler Empfänger ----------

    private fun browserMode(net: Net) {
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val accent = theme.obtainStyledAttributes(intArrayOf(android.R.attr.colorAccent)).run { getColor(0, 0xFF0A6CFF.toInt()).also { recycle() } }
        val ui = Ui(this, Palette(dark, accent))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(ui.p.bg); setPadding(48, 48, 48, 48)
        }
        col.addView(ui.text("${net.label} verbinden", 22f, weight = 700).apply { gravity = Gravity.CENTER })
        status = ui.text("Die Anmeldung öffnet sich im Browser.\nMelde dich dort an und tippe auf „Autorisieren“. " +
            "Danach tippst du auf „Zurück zur App“ – oder wechselst einfach hierher zurück.", 15f, ui.p.text2).apply {
            gravity = Gravity.CENTER; setPadding(0, 32, 0, 48)
        }
        col.addView(status)
        col.addView(ui.button("Browser öffnen") { openBrowser() })
        col.addView(TextView(this).apply { height = 24 })
        col.addView(ui.button("Abbrechen", filled = false) { finish() })
        setContentView(col)
        openBrowser()
    }

    private fun openBrowser() {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
        catch (e: Exception) { Toast.makeText(this, "Kein Browser gefunden", Toast.LENGTH_LONG).show() }
    }

    private fun startServer(port: Int): Boolean = try {
        val s = ServerSocket(port, 4, InetAddress.getByName("127.0.0.1")); server = s
        thread(isDaemon = true) {
            while (!done && !s.isClosed) {
                try {
                    s.accept().use { c ->
                        c.soTimeout = 5000
                        val line = c.getInputStream().bufferedReader().readLine() ?: return@use
                        val path = line.split(" ").getOrNull(1) ?: return@use
                        val q = Uri.parse("http://localhost$path")
                        val isCallback = q.getQueryParameter("code") != null || q.getQueryParameter("error") != null
                        val back = "intent://zurueck#Intent;scheme=$packageName;package=$packageName;end"
                        val html = if (isCallback) page("Fertig ✓", "Du kannst jetzt zur App zurück.", back) else page("…", "", back)
                        val bytes = html.toByteArray()
                        c.getOutputStream().apply {
                            write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            write(bytes); flush()
                        }
                        if (isCallback) main.post { handle(q) }
                    }
                } catch (_: Exception) { }
            }
        }
        true
    } catch (e: Exception) { false }

    private fun page(title: String, text: String, back: String) = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>$title</title>
<style>body{font-family:sans-serif;text-align:center;padding:64px 24px;background:#f2f2f7;color:#1c1c1e}
a{display:inline-block;margin-top:24px;padding:16px 28px;background:#0a6cff;color:#fff;border-radius:14px;text-decoration:none;font-size:18px;font-weight:600}</style>
</head><body><h1>$title</h1><p>$text</p><a href="$back">Zurück zur App</a></body></html>"""

    override fun onDestroy() { super.onDestroy(); try { server?.close() } catch (_: Exception) { } }

    // ---------- Eingebauter Browser ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun webMode(redirect: String) {
        val frame = FrameLayout(this)
        val web = WebView(this)
        val bar = ProgressBar(this)
        CookieManager.getInstance().apply { removeAllCookies(null); setAcceptCookie(true); setAcceptThirdPartyCookies(web, true) }
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.userAgentString = web.settings.userAgentString.replace("; wv", "")   // manche Anmeldeseiten mögen keine WebViews
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest) = catch(r.url.toString(), redirect)
            override fun onPageStarted(view: WebView, u: String, favicon: android.graphics.Bitmap?) { if (catch(u, redirect)) view.stopLoading() }
            override fun onPageFinished(view: WebView, u: String) { bar.visibility = android.view.View.GONE }
            override fun onReceivedError(view: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame && !done) Toast.makeText(this@OAuthActivity, "Seite lädt nicht: ${e.description}", Toast.LENGTH_LONG).show()
            }
        }
        frame.addView(web, FrameLayout.LayoutParams(-1, -1))
        frame.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(frame)
        web.loadUrl(url)
    }

    private fun catch(u: String, redirect: String): Boolean {
        if (done || !u.startsWith(redirect.trimEnd('/'))) return false
        handle(Uri.parse(u)); return true
    }

    // ---------- Gemeinsam ----------

    private fun handle(u: Uri) {
        if (done) return
        done = true
        try { server?.close() } catch (_: Exception) { }
        val code = u.getQueryParameter("code")
        val err = u.getQueryParameter("error_description") ?: u.getQueryParameter("error")
        if (code == null || u.getQueryParameter("state").let { it != null && it != state }) {
            Toast.makeText(this, "Anmeldung abgebrochen: ${err ?: "kein Code"}", Toast.LENGTH_LONG).show(); finish(); return
        }
        if (::status.isInitialized) status.text = "Verbinde …"
        thread {
            val msg = try { platform.finishAuth(code, verifier); null } catch (e: Exception) { e.message ?: e.toString() }
            main.post {
                Toast.makeText(this, msg?.let { "Fehler: $it" } ?: "${platform.net.label} verbunden ✓", Toast.LENGTH_LONG).show()
                setResult(if (msg == null) RESULT_OK else RESULT_CANCELED); finish()
            }
        }
    }

    companion object {
        /** Port, wenn die Rückleitung auf diesem Gerät selbst landet (http://localhost:PORT/…), sonst null. */
        fun loopbackPort(redirect: String): Int? {
            val u = try { java.net.URI(redirect) } catch (e: Exception) { return null }
            if (u.scheme != "http" || u.host !in setOf("localhost", "127.0.0.1")) return null
            return if (u.port in 1024..65535) u.port else null
        }
    }
}

/** Ziel des „Zurück zur App“-Knopfs auf der Browser-Seite: holt die App nach vorn und schließt sich sofort. */
class ReturnActivity : Activity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); finish() }
}
