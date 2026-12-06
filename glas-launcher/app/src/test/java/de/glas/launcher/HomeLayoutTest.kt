package de.glas.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    private fun apps(vararg k: String) = k.map { AppItem(it) as Item }.toMutableList()
    private fun keys(p: List<Item>) = p.map { it.id }

    @Test fun overflowMovesToNextPage() {
        val l = HomeLayout(mutableListOf(apps("a", "b", "c", "d", "e")))
        l.cascade(cap = 4)
        assertEquals(listOf("a", "b", "c", "d"), keys(l.pages[0]))
        assertEquals(listOf("e"), keys(l.pages[1]))
    }

    @Test fun syncRemovesUninstalledAndAddsNewAtEnd() {
        val f = FolderItem("f1", "Spiele", mutableListOf("x", "gone"))
        val l = HomeLayout(mutableListOf(apps("a", "gone"), mutableListOf<Item>(f)), apps("d"), mutableSetOf("a", "gone", "x", "d"))
        l.sync(setOf("a", "x", "d", "new"), cap = 4, addNew = true)
        assertEquals(listOf("a"), keys(l.pages[0]))
        assertEquals(listOf("x"), f.apps)
        assertEquals("new", l.pages.last().last().id)
        assertTrue("new" in l.known)
        // einmal bekannte App wird nach „Vom Home-Bildschirm entfernen“ nicht wieder eingefügt
        l.pages.last().removeAll { it.id == "new" }
        l.sync(setOf("a", "x", "d", "new"), cap = 4, addNew = true)
        assertFalse(l.onHome("new"))
    }

    @Test fun cleanDropsEmptyPagesAndFolders() {
        val l = HomeLayout(mutableListOf(apps("a"), mutableListOf(), mutableListOf<Item>(FolderItem("f", "O", mutableListOf()))))
        l.clean(cap = 4)
        assertEquals(1, l.pages.size)
        l.pages.add(mutableListOf())
        l.clean(cap = 4, keepTrailingEmpty = true)
        assertEquals(2, l.pages.size)
    }

    @Test fun jsonRoundTrip() {
        val l = HomeLayout(mutableListOf(mutableListOf(AppItem("a"), FolderItem("f", "Arbeit", mutableListOf("b", "c")))),
            apps("d"), mutableSetOf("a", "b", "c", "d"))
        val r = HomeLayout.fromJson(l.toJson())!!
        assertEquals(l.toJson(), r.toJson())
        assertEquals("Arbeit", (r.pages[0][1] as FolderItem).name)
        assertTrue(r.onHome("c"))
    }

    @Test fun sortAlphabeticallyAcrossPagesKeepsDock() {
        val f = FolderItem("f", "Medien", mutableListOf("zz", "aa"))
        val names = mapOf("c" to "Ärzte", "a" to "zoom", "b" to "Bank", "d" to "Dock-App", "zz" to "Zug", "aa" to "Audio")
        val l = HomeLayout(mutableListOf(apps("a", "c"), mutableListOf(AppItem("b"), f)), apps("d"))
        l.sortAlphabetically({ names[it] ?: it }, cap = 3, all = true)
        assertEquals(listOf("c", "b", "f"), keys(l.pages[0]))   // Ärzte, Bank, Medien
        assertEquals(listOf("a"), keys(l.pages[1]))             // zoom
        assertEquals(listOf("aa", "zz"), f.apps)
        assertEquals(listOf("d"), keys(l.dock))
    }

    @Test fun sortOnlyFoldersKeepsPositions() {
        val f = FolderItem("f", "X", mutableListOf("b", "a"))
        val l = HomeLayout(mutableListOf(mutableListOf(AppItem("z"), f)))
        l.sortAlphabetically({ it }, cap = 4, all = false)
        assertEquals(listOf("z", "f"), keys(l.pages[0]))
        assertEquals(listOf("a", "b"), f.apps)
    }
}
