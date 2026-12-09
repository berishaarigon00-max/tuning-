package de.socialduo.postplaner

import android.content.Context
import android.net.Uri
import de.socialduo.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Ergebnis pro Plattform. */
data class NetResult(var state: String = "offen", var link: String = "", var note: String = "", var error: String = "", var at: Long = 0) {
    fun json() = jsonOf("state" to state, "link" to link, "note" to note, "error" to error, "at" to at)
    companion object { fun from(j: JSONObject?) = NetResult(j?.optStr("state")?.ifEmpty { "offen" } ?: "offen", j?.optStr("link") ?: "", j?.optStr("note") ?: "", j?.optStr("error") ?: "", j?.optLong("at") ?: 0) }
}

/** Ein geplanter Beitrag. status: entwurf | geplant | läuft | fertig | fehler */
data class Planned(
    val id: String = Platform.random(12), var time: Long = 0, var nets: MutableList<Net> = mutableListOf(),
    var format: Format = Format.FEED, var text: String = "", var threadsText: String = "", var firstComment: String = "",
    var media: MutableList<Media> = mutableListOf(), var status: String = "entwurf", val results: MutableMap<Net, NetResult> = mutableMapOf(),
) {
    fun textFor(n: Net) = if (n == Net.THREADS && threadsText.isNotBlank()) threadsText else text
    fun draft(n: Net) = Draft(textFor(n), media, format, if (n == Net.INSTAGRAM || n == Net.THREADS) firstComment else "")
    val done get() = nets.all { results[it]?.state == "fertig" }

    fun json(): JSONObject = jsonOf("id" to id, "time" to time, "nets" to JSONArray(nets.map { it.key }), "format" to format.name, "text" to text,
        "threadsText" to threadsText, "firstComment" to firstComment, "status" to status,
        "media" to JSONArray(media.map { jsonOf("path" to it.file.absolutePath, "video" to it.video) }),
        "results" to JSONObject().apply { results.forEach { (n, r) -> put(n.key, r.json()) } })

    companion object {
        fun from(j: JSONObject) = Planned(j.optStr("id"), j.optLong("time"), j.optJSONArray("nets").strings().mapNotNull { Net.of(it) }.toMutableList(),
            runCatching { Format.valueOf(j.optStr("format")) }.getOrDefault(Format.FEED), j.optStr("text"), j.optStr("threadsText"), j.optStr("firstComment"),
            j.optJSONArray("media").objects().map { Media(File(it.optStr("path")), it.optBoolean("video")) }.toMutableList(), j.optStr("status"),
            Net.entries.associateWith { NetResult.from(j.optJSONObject("results")?.optJSONObject(it.key)) }.filterKeys { k -> j.optJSONObject("results")?.has(k.key) == true }.toMutableMap())
    }
}

/** Alle geplanten Beiträge als JSON-Datei in den privaten App-Daten. */
class PlanStore(ctx: Context) {
    private val app = ctx.applicationContext
    private val file = File(app.filesDir, "plan.json")
    val mediaDir = File(app.filesDir, "media").apply { mkdirs() }

    @Synchronized fun all(): List<Planned> = try { JSONArray(file.readText()).objects().map { Planned.from(it) } } catch (_: Exception) { emptyList() }
    @Synchronized fun save(p: Planned) { val l = all().filter { it.id != p.id } + p; write(l) }
    @Synchronized fun delete(id: String) {
        val l = all(); l.firstOrNull { it.id == id }?.media?.forEach { it.file.delete() }
        write(l.filter { it.id != id })
    }
    fun get(id: String) = all().firstOrNull { it.id == id }
    private fun write(l: List<Planned>) { val tmp = File(file.path + ".tmp"); tmp.writeText(JSONArray(l.sortedBy { it.time }.map { it.json() }).toString()); tmp.renameTo(file) }

    fun due(now: Long = System.currentTimeMillis()) = all().filter { it.status == "geplant" && it.time <= now + 30_000 }
    fun next() = all().filter { it.status == "geplant" }.minByOrNull { it.time }

    /** Datei aus der Galerie in den App-Ordner kopieren (bleibt, bis der Beitrag gelöscht wird). */
    fun import(uri: Uri): Media {
        val cr = app.contentResolver
        val mime = cr.getType(uri) ?: ""
        val video = mime.startsWith("video")
        val ext = when { mime.contains("png") -> "png"; mime.contains("webp") -> "webp"; mime.contains("quicktime") -> "mov"; video -> "mp4"; else -> "jpg" }
        val f = File(mediaDir, "${System.currentTimeMillis()}_${Platform.random(6)}.$ext")
        cr.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        return Media(f, video)
    }

    /** Hashtag-Gruppen: Name → Tags. */
    fun hashtagGroups(): List<Pair<String, String>> = try {
        JSONArray(File(app.filesDir, "hashtags.json").readText()).objects().map { it.optStr("name") to it.optStr("tags") }
    } catch (_: Exception) { emptyList() }
    fun saveHashtagGroups(l: List<Pair<String, String>>) =
        File(app.filesDir, "hashtags.json").writeText(JSONArray(l.map { jsonOf("name" to it.first, "tags" to it.second) }).toString())
}
