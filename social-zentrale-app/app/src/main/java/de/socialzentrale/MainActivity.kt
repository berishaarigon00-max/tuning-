package de.socialzentrale

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.print.PrintManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Zeigt die Oberfläche der Zentrale (läuft im selben Handy auf localhost:8766). */
class MainActivity : Activity() {

    private lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var ready = false
    private val pendingShares = mutableListOf<Uri>()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)
        web.setBackgroundColor(0xff0f1115.toInt())
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            textZoom = 100
        }
        web.addJavascriptInterface(Bridge(), "Android")
        web.webViewClient = Client()
        web.webChromeClient = Chrome()
        web.setDownloadListener { url, _, disposition, mime, _ -> download(url, disposition, mime) }
        web.loadDataWithBaseURL(null, LOADING, "text/html", "utf-8", null)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        ZentraleService.start(this)
        collectShares(intent)
        waitForServer()
        askBatteryOnce()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        collectShares(intent)
        if (intent.data?.scheme == "socialzentrale" && ready) web.loadUrl("${ZentraleApp.BASE}/#verbindungen")
        else if (ready) uploadShares()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else moveTaskToBack(true) // App läuft im Hintergrund weiter
    }

    private fun waitForServer() {
        Thread {
            val t0 = System.currentTimeMillis()
            while (!ZentraleApp.serverUp()) {
                if (System.currentTimeMillis() - t0 > 90_000) {
                    runOnUiThread { web.loadDataWithBaseURL(null, FAILED, "text/html", "utf-8", null) }
                    return@Thread
                }
                Thread.sleep(250)
            }
            runOnUiThread {
                ready = true
                web.loadUrl(ZentraleApp.BASE + "/")
                uploadShares()
            }
        }.start()
    }

    private fun askBatteryOnce() {
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName) || prefs.getBoolean("asked_battery", false)) return
        prefs.edit().putBoolean("asked_battery", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Automatisch posten")
            .setMessage("Damit die Zentrale auch bei ausgeschaltetem Bildschirm zur geplanten Zeit postet, " +
                "erlaube im nächsten Fenster, dass die App im Hintergrund laufen darf (Akku-Optimierung aus).")
            .setPositiveButton("Weiter") { _, _ ->
                @SuppressLint("BatteryLife")
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                try { startActivity(i) } catch (e: Exception) { toast("Bitte in den Einstellungen: Apps → Social-Zentrale → Akku → Nicht eingeschränkt") }
            }
            .setNegativeButton("Später", null)
            .show()
    }

    // ---------- Bilder/Videos, die aus der Galerie an die App geteilt wurden ----------
    private fun collectShares(i: Intent?) {
        when (i?.action) {
            Intent.ACTION_SEND -> uriExtra(i)?.let { pendingShares += it }
            Intent.ACTION_SEND_MULTIPLE -> uriListExtra(i)?.let { pendingShares += it }
        }
        i?.action = null
    }

    @Suppress("DEPRECATION")
    private fun uriExtra(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun uriListExtra(i: Intent): List<Uri>? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)

    private fun uploadShares() {
        if (pendingShares.isEmpty()) return
        val uris = pendingShares.toList()
        pendingShares.clear()
        toast("Wird übernommen…")
        Thread {
            var ok = 0
            val errors = mutableListOf<String>()
            for (u in uris) {
                try { upload(u); ok++ } catch (e: Exception) { errors += e.message ?: "Fehler" }
            }
            runOnUiThread {
                toast(if (errors.isEmpty()) "$ok Datei(en) in der Warteschlange ✓" else errors.joinToString("\n"))
                web.loadUrl("${ZentraleApp.BASE}/#planen")
            }
        }.start()
    }

    private fun upload(uri: Uri) {
        val mime = contentResolver.getType(uri) ?: ""
        var name = displayName(uri) ?: "datei"
        var bytesSource: () -> java.io.InputStream = { contentResolver.openInputStream(uri)!! }
        val ext = name.substringAfterLast('.', "").lowercase()
        val okExt = setOf("jpg", "jpeg", "png", "webp", "mp4", "mov", "webm")
        if (ext !in okExt) {
            if (mime.startsWith("image/")) { // z. B. HEIC von der Kamera → JPEG
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, _, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
                val tmp = File(cacheDir, "share/upload.jpg").apply { parentFile?.mkdirs() }
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                name = name.substringBeforeLast('.') + ".jpg"
                bytesSource = { tmp.inputStream() }
            } else {
                val guess = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "mp4"
                name = "$name.$guess"
            }
        }
        val q = "name=" + URLEncoder.encode(name, "UTF-8")
        val c = URL("${ZentraleApp.BASE}/api/upload?$q").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("X-Zentrale", "1")
        c.setRequestProperty("Content-Type", "application/octet-stream")
        val size = bytesSource().use { it.skip(Long.MAX_VALUE) }
        c.setFixedLengthStreamingMode(size)
        bytesSource().use { input -> c.outputStream.use { input.copyTo(it, 1 shl 20) } }
        if (c.responseCode != 200) {
            val msg = c.errorStream?.bufferedReader()?.readText() ?: ""
            throw Exception("$name: " + (Regex("\"error\"\\s*:\\s*\"([^\"]*)\"").find(msg)?.groupValues?.get(1) ?: "Fehler ${c.responseCode}"))
        }
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    // ---------- CSV-Export speichern ----------
    private fun download(url: String, disposition: String?, mime: String?) {
        Thread {
            try {
                val name = URLUtil.guessFileName(url, disposition, mime)
                val c = URL(url).openConnection() as HttpURLConnection
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime ?: "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val target = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
                c.inputStream.use { input -> contentResolver.openOutputStream(target)!!.use { input.copyTo(it) } }
                runOnUiThread { toast("Gespeichert unter Downloads: $name") }
            } catch (e: Exception) {
                runOnUiThread { toast("Speichern fehlgeschlagen: ${e.message}") }
            }
        }.start()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun isLocal(uri: Uri) = uri.scheme == "http" && (uri.host == "localhost" || uri.host == "127.0.0.1")

    private fun openExternal(uri: Uri) {
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (e: Exception) { toast("Kein Browser gefunden.") }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
            val u = req.url
            if (isLocal(u)) {
                // Anmeldung bei TikTok/Meta/Google im richtigen Browser (Google verbietet eingebettete Fenster)
                if (u.path?.startsWith("/connect/") == true) { openExternal(u); return true }
                return false
            }
            openExternal(u)
            return true
        }

        override fun onPageFinished(view: WebView, url: String) {
            // „Als PDF speichern“ im Bericht → Android-Druckdialog
            view.evaluateJavascript("window.print=function(){Android.print()}", null)
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = cb
            val i = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/jpeg", "image/png", "image/webp", "video/mp4", "video/quicktime", "video/webm"))
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
            }
            return try { startActivityForResult(i, PICK); true } catch (e: Exception) { fileCallback = null; false }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK) return
        val out = mutableListOf<Uri>()
        if (resultCode == RESULT_OK && data != null) {
            data.clipData?.let { cd -> for (k in 0 until cd.itemCount) out += cd.getItemAt(k).uri }
            if (out.isEmpty()) data.data?.let { out += it }
        }
        fileCallback?.onReceiveValue(if (out.isEmpty()) null else out.toTypedArray())
        fileCallback = null
    }

    /** Wird aus der Oberfläche (index.html) als window.Android aufgerufen. */
    private inner class Bridge {
        private val clip get() = getSystemService(ClipboardManager::class.java)

        @JavascriptInterface
        fun copy(text: String) = runOnUiThread { clip.setPrimaryClip(ClipData.newPlainText("Text", text)) }

        @JavascriptInterface
        fun clipboard(): String = clip.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: ""

        @JavascriptInterface
        fun print() = runOnUiThread {
            getSystemService(PrintManager::class.java)
                .print("Social-Zentrale Bericht", web.createPrintDocumentAdapter("Bericht"), null)
        }

        /** Bild (bzw. Standbild aus dem Video) + fertige Anfrage an die Claude-App schicken. */
        @JavascriptInterface
        fun askClaude(file: String, kind: String, prompt: String) {
            Thread {
                try {
                    val media = File((application as ZentraleApp).zentraleDir, "videos/" + File(file).name)
                    val img = if (kind == "image") media else frameOf(media)
                    val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", img)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = if (kind == "image") (contentResolver.getType(uri) ?: "image/jpeg") else "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TEXT, prompt)
                        clipData = ClipData.newRawUri("", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runOnUiThread {
                        clip.setPrimaryClip(ClipData.newPlainText("Anfrage", prompt)) // falls die App den Text nicht übernimmt
                        val claude = packageManager.getLaunchIntentForPackage(CLAUDE_PKG) != null
                        if (claude) send.setPackage(CLAUDE_PKG)
                        try {
                            startActivity(if (claude) send else Intent.createChooser(send, "Mit Claude teilen"))
                        } catch (e: Exception) {
                            startActivity(Intent.createChooser(send.setPackage(null), "Mit Claude teilen"))
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { toast("Teilen fehlgeschlagen: ${e.message}") }
                }
            }.start()
        }
    }

    private fun frameOf(video: File): File {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(video.absolutePath)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val bmp = r.getFrameAtTime(dur * 1000 / 3, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: error("Kein Standbild gefunden")
            val out = File(cacheDir, "share/standbild.jpg").apply { parentFile?.mkdirs() }
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            return out
        } finally {
            r.release()
        }
    }

    companion object {
        private const val PICK = 7
        private const val CLAUDE_PKG = "com.anthropic.claude"
        private const val STYLE = "<meta name=viewport content='width=device-width'><body style='background:#0f1115;color:#eee;" +
            "font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:90vh;text-align:center'>"
        private const val LOADING = "$STYLE<div><h2>Social-Zentrale</h2><p>wird gestartet…</p></div>"
        private const val FAILED = "$STYLE<div><h2>Start fehlgeschlagen</h2><p>Bitte die App komplett schließen und neu öffnen.</p></div>"
    }
}
