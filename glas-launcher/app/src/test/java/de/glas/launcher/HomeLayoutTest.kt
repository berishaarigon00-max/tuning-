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
}
