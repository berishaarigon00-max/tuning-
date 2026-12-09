package de.socialduo.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Fehler einer Plattform mit verständlichem Hinweis für die Oberfläche. */
class ApiError(val platform: String, val code: String, message: String, val hint: String = "") :
    Exception(if (hint.isNotEmpty()) "$message – $hint" else message)

data class Resp(val code: Int, val body: String, val headers: Map<String, String> = emptyMap()) {
    fun json(): JSONObject = try { JSONObject(body) } catch (_: Exception) { JSONObject().put("_raw", body.take(400)) }
}

/** Kleiner HTTP-Client ohne Fremdbibliotheken. In Tests durch [transport] ersetzbar. */
object Http {
    fun interface Transport {
        fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, file: File?): Resp
    }

    @Volatile var transport: Transport = Transport { m, u, h, b, f -> real(m, u, h, b, f) }

    fun get(url: String, headers: Map<String, String> = emptyMap()) = transport.send("GET", url, headers, null, null)
    fun delete(url: String, headers: Map<String, String> = emptyMap()) = transport.send("DELETE", url, headers, null, null)
    fun postForm(url: String, form: Map<String, String>, headers: Map<String, String> = emptyMap()) =
        transport.send("POST", url, headers + ("Content-Type" to "application/x-www-form-urlencoded"), form(form).toByteArray(), null)
    fun postJson(url: String, json: JSONObject, headers: Map<String, String> = emptyMap()) =
        transport.send("POST", url, headers + ("Content-Type" to "application/json; charset=UTF-8"), json.toString().toByteArray(), null)
    fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray? = null, file: File? = null) =
        transport.send(method, url, headers, body, file)

    fun form(m: Map<String, String>) = m.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    fun url(base: String, q: Map<String, Any?>) =
        base + (if ('?' in base) "&" else "?") + q.filterValues { it != null }.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value.toString()) }

    private fun real(method: String, url: String, headers: Map<String, String>, body: ByteArray?, file: File?): Resp {
        var target = url; var m = method; var data = body; var hops = 0
        while (true) {
            val c = URL(target).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 30_000; c.readTimeout = if (file != null) 600_000 else 90_000
            c.requestMethod = m
            headers.forEach { (k, v) -> if (!(m == "GET" && k == "Content-Type")) c.setRequestProperty(k, v) }
            if (m != "GET" && m != "DELETE" && (data != null || file != null)) {
                c.doOutput = true
                if (file != null) {
                    c.setFixedLengthStreamingMode(file.length())
                    c.outputStream.use { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } }
                } else {
                    c.setFixedLengthStreamingMode(data!!.size)
                    c.outputStream.use { it.write(data) }
                }
            }
            val code = c.responseCode
            val loc = c.getHeaderField("Location")
            if (code in 301..308 && loc != null && hops < 5) {   // z. B. Google-Apps-Script: POST → 302 → GET auf das Ergebnis
                target = URL(URL(target), loc).toString(); hops++
                if (code != 307 && code != 308) { m = "GET"; data = null }
                c.disconnect(); continue
            }
            val stream: InputStream? = if (code >= 400) c.errorStream else c.inputStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            val hs = c.headerFields.filterKeys { it != null }.mapValues { it.value.joinToString(",") }
            c.disconnect()
            return Resp(code, text, hs)
        }
    }
}

/* ---------- JSON-Helfer ---------- */
fun JSONObject.optStr(k: String): String = if (has(k) && !isNull(k)) optString(k) else ""
fun JSONObject.optNum(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
fun jsonOf(vararg p: Pair<String, Any?>): JSONObject = JSONObject().apply { p.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
