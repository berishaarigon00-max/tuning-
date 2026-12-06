package de.glas.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudsTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun parsesPodsAndCase() {
        // Status 0x20 gesetzt → nicht vertauscht: unteres Halbbyte = links, oberes = rechts
        val s = Buds.parseApple(bytes(0x07, 0x19, 0x01, 0x0E, 0x20, 0x2B, 0x98, 0x44, 0, 0, 0))!!
        assertEquals(80, s.left); assertEquals(90, s.right); assertEquals(40, s.case)
        assertTrue(s.chargeCase); assertFalse(s.chargeL)
        assertTrue(s.hasPods)
    }

    @Test fun flippedAndUnknownValues() {
        val s = Buds.parseApple(bytes(0x07, 0x19, 0x01, 0x0E, 0x20, 0x0B, 0xF7, 0x1F, 0, 0, 0))!!
        assertEquals(-1, s.left); assertEquals(70, s.right); assertEquals(-1, s.case)
        assertTrue(s.chargeR)
    }

    @Test fun ignoresOtherAdverts() {
        assertNull(Buds.parseApple(bytes(0x02, 0x15, 0, 0, 0, 0, 0, 0)))
        assertNull(Buds.parseApple(bytes(0x07, 0x19)))
        assertNull(Buds.parseApple(null))
    }
}
