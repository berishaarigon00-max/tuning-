package de.socialduo.core

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Verbindung zum eigenen Google-Apps-Script („Brücke“): kostenlos, läuft im Google-Konto des Nutzers.
 * Schreibt Tabellen für Looker Studio und stellt Medien für Instagram/Threads bereit.
 */
class Bridge(private val ctx: Context, private val store: Store) {
    val configured get() = store.bridgeUrl.startsWith("https://script.google.com/")

    /** Skript-Text mit dem persönlichen Schlüssel, zum Einfügen in script.google.com. */
    fun script(): String = ctx.assets.open("bruecke.gs").bufferedReader().readText().replace("__KEY__", store.bridgeKey)

    private fun call(action: String, body: JSONObject): JSONObject {
        if (!configured) throw ApiError("bridge", "not_configured", "Die Google-Brücke ist noch nicht eingerichtet.", "Unter „Export“ einrichten.")
        val r = Http.postJson(store.bridgeUrl, body.put("action", action).put("key", store.bridgeKey))
        val j = r.json()
        if (r.code >= 400 || !j.optBoolean("ok")) {
            val raw = j.optStr("_raw")
            val hint = when {
                raw.contains("<html", true) -> "Beim Bereitstellen „Zugriff: Jeder“ wählen und die /exec-Adresse kopieren."
                j.optStr("error") == "Falscher Schlüssel" -> "Skript-Text neu aus der App kopieren und erneut bereitstellen."
                else -> ""
            }
            throw ApiError("bridge", "error", "Google-Brücke: " + j.optStr("error").ifEmpty { "HTTP ${r.code}" }, hint)
        }
        return j
    }

    fun ping(): String = call("ping", JSONObject()).optStr("sheet").also { store.set("sheet_url", it) }

    fun rows(sheet: String, header: List<String>, rows: List<List<Any?>>, keys: Int): JSONObject {
        var last = JSONObject()
        rows.chunked(2000).forEach { part ->
            last = call("rows", JSONObject().put("sheet", sheet).put("keys", keys).put("header", JSONArray(header))
                .put("rows", JSONArray(part.map { r -> JSONArray(r.map { it ?: "" }) })))
        }
        last.optStr("sheet").takeIf { it.isNotEmpty() }?.let { store.set("sheet_url", it) }
        if (last.has("gid")) store.set("gid_$sheet", last.optLong("gid").toString())
        return last
    }

    fun upload(f: File, mime: String): Pair<String, String> {
        val j = call("upload", JSONObject().put("name", f.name).put("mime", mime)
            .put("data", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)))
        return j.optStr("url") to j.optStr("id")
    }

    fun delete(id: String) { try { call("delete", JSONObject().put("id", id)) } catch (_: Exception) {} }
}

/** Öffentliche Adresse für eine Datei (Instagram-Bilder und Threads brauchen das). */
object MediaHost {
    const val MAX_BRIDGE = 35L * 1024 * 1024

    fun mime(f: File) = when (f.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "heic" -> "image/heic"
        "mov" -> "video/quicktime"; else -> if (f.extension.lowercase() in listOf("mp4", "m4v")) "video/mp4" else "application/octet-stream"
    }

    /** Liefert (Adresse, Aufräumen). */
    fun publish(ctx: Context, store: Store, f: File): Pair<String, () -> Unit> {
        val b = Bridge(ctx, store)
        if (store.mediaHost == "bridge" && b.configured && f.length() <= MAX_BRIDGE) {
            val (url, id) = b.upload(f, mime(f))
            return url to { b.delete(id) }
        }
        return litterbox(f) to {}
    }

    /** Anonymer Datei-Host, Dateien verschwinden nach 1 Stunde von selbst. */
    fun litterbox(f: File): String {
        val boundary = "----duo" + Platform.random(16)
        val head = StringBuilder()
        fun field(n: String, v: String) = head.append("--$boundary\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n")
        field("reqtype", "fileupload"); field("time", "1h")
        head.append("--$boundary\r\nContent-Disposition: form-data; name=\"fileToUpload\"; filename=\"${f.name}\"\r\nContent-Type: ${mime(f)}\r\n\r\n")
        val tmp = File.createTempFile("up", ".bin", f.parentFile ?: File(System.getProperty("java.io.tmpdir")!!))
        try {
            tmp.outputStream().use { o -> o.write(head.toString().toByteArray()); f.inputStream().use { it.copyTo(o) }; o.write("\r\n--$boundary--\r\n".toByteArray()) }
            val r = Http.send("POST", "https://litterbox.catbox.moe/resources/internals/api.php",
                mapOf("Content-Type" to "multipart/form-data; boundary=$boundary"), file = tmp)
            val url = r.body.trim()
            if (r.code >= 400 || !url.startsWith("https://")) throw ApiError("host", "upload", "Datei-Host nicht erreichbar (${url.take(80)}).",
                "Google-Brücke einrichten (unter „Export“) – das ist zuverlässiger.")
            return url
        } finally { tmp.delete() }
    }
}
