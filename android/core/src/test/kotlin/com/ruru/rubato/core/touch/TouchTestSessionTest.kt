package com.ruru.rubato.core.touch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchTestSessionTest {
    @Test
    fun `一根一根放上去，記下最多根數，全離開才算一輪結束`() {
        val s = TouchTestSession()
        assertFalse(s.finished)
        for (n in listOf(1, 2, 3, 4, 5, 4, 3)) s.onPointerCount(n)
        assertEquals(5, s.max)
        assertEquals(3, s.current)
        assertFalse(s.finished)
        for (n in listOf(2, 1, 0)) s.onPointerCount(n)
        assertTrue(s.finished)
        assertEquals(5, s.max)
    }

    @Test
    fun `再測一次會清掉`() {
        val s = TouchTestSession()
        s.onPointerCount(3)
        s.onPointerCount(0)
        s.reset()
        assertEquals(0, s.max)
        assertFalse(s.finished)
    }

    @Test
    fun `最多算 10 根，沒量到不存`() {
        val s = TouchTestSession()
        s.onPointerCount(12)
        assertEquals(10, s.max)
        assertEquals(10, normalizedTouchMax(12))
        assertEquals(7, normalizedTouchMax(7))
        assertNull(normalizedTouchMax(0))
    }
}
