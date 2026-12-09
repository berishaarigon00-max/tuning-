package de.socialduo.core

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import kotlin.concurrent.thread

/** Anmeldung im eingebauten Browser; die Rückleitung (z. B. https://localhost/callback/?code=…) wird abgefangen. */
class OAuthActivity : Activity() {
    private lateinit var platform: Platform
    private var state = ""; private var verifier = ""; private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val net = Net.of(intent.getStringExtra("net") ?: "") ?: return finish()
        val store = Store(this)
        platform = Collector.platformFactory(this, store, net)
        state = Platform.random(16)
        val (url, v) = platform.authUrl(state); verifier = v
        val redirect = store.account(net).redirectUri
        val frame = FrameLayout(this)
        val web = WebView(this)
        val bar = ProgressBar(this)
        CookieManager.getInstance().removeAllCookies(null)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.userAgentString = web.settings.userAgentString.replace("; wv", "")   // manche Anmeldeseiten mögen keine WebViews
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest) = catch(r.url.toString(), redirect)
            override fun onPageStarted(view: WebView, u: String, favicon: android.graphics.Bitmap?) { if (catch(u, redirect)) view.stopLoading() }
            override fun onPageFinished(view: WebView, u: String) { bar.visibility = android.view.View.GONE }
        }
        frame.addView(web, FrameLayout.LayoutParams(-1, -1))
        frame.addView(bar, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        setContentView(frame)
        title = "${net.label} verbinden"
        web.loadUrl(url)
    }

    private fun catch(url: String, redirect: String): Boolean {
        if (done || !url.startsWith(redirect.trimEnd('/'))) return false
        done = true
        val u = Uri.parse(url)
        val code = u.getQueryParameter("code")
        val err = u.getQueryParameter("error_description") ?: u.getQueryParameter("error")
        if (code == null || u.getQueryParameter("state").let { it != null && it != state }) {
            Toast.makeText(this, "Anmeldung abgebrochen: ${err ?: "kein Code"}", Toast.LENGTH_LONG).show(); finish(); return true
        }
        thread {
            val msg = try { platform.finishAuth(code, verifier); null } catch (e: Exception) { e.message ?: e.toString() }
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(this, msg?.let { "Fehler: $it" } ?: "${platform.net.label} verbunden ✓", Toast.LENGTH_LONG).show()
                setResult(if (msg == null) RESULT_OK else RESULT_CANCELED); finish()
            }
        }
        return true
    }
}
