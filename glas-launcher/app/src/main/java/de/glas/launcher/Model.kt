package de.glas.launcher

import org.json.JSONArray
import org.json.JSONObject

sealed class Item { abstract val id: String }
class AppItem(val key: String) : Item() { override val id get() = key }
class FolderItem(override val id: String, var name: String, val apps: MutableList<String>) : Item()

/** Anordnung des Home-Bildschirms: Seiten mit Apps/Ordnern + Dock. */
class HomeLayout(
    val pages: MutableList<MutableList<Item>> = mutableListOf(mutableListOf()),
    val dock: MutableList<Item> = mutableListOf(),
    val known: MutableSet<String> = mutableSetOf(),   // Apps, die schon einmal einsortiert wurden
) {
    fun allItems() = pages.flatten() + dock

    fun onHome(key: String) = allItems().any { it is AppItem && it.key == key || it is FolderItem && key in it.apps }

    fun containerOf(item: Item): MutableList<Item>? =
        if (dock.any { it === item }) dock else pages.firstOrNull { p -> p.any { it === item } }

    /** Seite auffüllen: Überlauf rutscht auf die nächste Seite (wie beim iPhone). */
    fun cascade(cap: Int, from: Int = 0) {
        var p = from
        while (p < pages.size) {
            while (pages[p].size > cap) {
                if (p + 1 == pages.size) pages.add(mutableListOf())
                pages[p + 1].add(0, pages[p].removeAt(pages[p].size - 1))
            }
            p++
        }
    }

    fun clean(cap: Int, keepTrailingEmpty: Boolean = false) {
        for (list in pages + listOf(dock)) {
            list.removeAll { it is FolderItem && it.apps.isEmpty() }
        }
        cascade(cap)
        val trailing = keepTrailingEmpty && pages.isNotEmpty() && pages.last().isEmpty()
        pages.removeAll { it.isEmpty() }
        if (pages.isEmpty() || trailing) pages.add(mutableListOf())
    }

    /** Mit den installierten Apps abgleichen: Gelöschte raus, neue hinten anhängen. */
    fun sync(installed: Set<String>, cap: Int, addNew: Boolean) {
        for (list in pages + listOf(dock)) {
            list.removeAll { it is AppItem && it.key !in installed }
            list.filterIsInstance<FolderItem>().forEach { f -> f.apps.retainAll(installed) }
        }
        val fresh = installed.filter { it !in known }
        if (addNew) for (k in fresh) {
            if (onHome(k)) continue
            if (pages.last().size >= cap) pages.add(mutableListOf())
            pages.last().add(AppItem(k))
        }
        known.addAll(fresh)
        clean(cap)
    }

    /**
     * Alphabetisch sortieren. [all] = Apps und Ordner auf allen Home-Seiten neu der Reihe nach verteilen
     * (Dock bleibt, wie es ist); Ordnerinhalte werden immer mitsortiert.
     */
    fun sortAlphabetically(label: (String) -> String, cap: Int, all: Boolean) {
        val col = java.text.Collator.getInstance(java.util.Locale.GERMANY).apply { strength = java.text.Collator.PRIMARY }
        fun name(i: Item) = when (i) { is AppItem -> label(i.key); is FolderItem -> i.name }
        (pages.flatten() + dock).filterIsInstance<FolderItem>().forEach { f -> f.apps.sortWith { a, b -> col.compare(label(a), label(b)) } }
        if (!all) return
        val items = pages.flatten().sortedWith { a, b -> col.compare(name(a), name(b)) }
        pages.clear()
        items.chunked(maxOf(1, cap)).forEach { pages.add(it.toMutableList()) }
        if (pages.isEmpty()) pages.add(mutableListOf())
    }

    fun toJson(): String {
        fun item(i: Item) = when (i) {
            is AppItem -> JSONObject().put("app", i.key)
            is FolderItem -> JSONObject().put("folder", i.id).put("name", i.name).put("apps", JSONArray(i.apps))
        }
        return JSONObject()
            .put("pages", JSONArray(pages.map { p -> JSONArray(p.map(::item)) }))
            .put("dock", JSONArray(dock.map(::item)))
            .put("known", JSONArray(known.toList()))
            .toString()
    }

    companion object {
        fun fromJson(s: String): HomeLayout? = try {
            val o = JSONObject(s)
            fun item(j: JSONObject): Item = if (j.has("app")) AppItem(j.getString("app")) else {
                val a = j.getJSONArray("apps")
                FolderItem(j.getString("folder"), j.optString("name", "Ordner"), MutableList(a.length()) { a.getString(it) })
            }
            fun list(a: JSONArray) = MutableList(a.length()) { item(a.getJSONObject(it)) }
            val pa = o.getJSONArray("pages")
            val kn = o.optJSONArray("known") ?: JSONArray()
            HomeLayout(MutableList(pa.length()) { list(pa.getJSONArray(it)) }, list(o.getJSONArray("dock")),
                MutableList(kn.length()) { kn.getString(it) }.toMutableSet())
        } catch (e: Exception) { null }
    }
}
