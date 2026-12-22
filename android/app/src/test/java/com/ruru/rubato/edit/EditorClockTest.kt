package com.ruru.rubato.edit

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorClockTest {
    @Test
    fun `clock shows tenths of a second`() {
        assertEquals("0:00.0", EditorRenderer.clock(0))
        assertEquals("1:30.5", EditorRenderer.clock(90_550))
    }

    @Test
    fun `lead-in time before the song start gets a minus sign`() {
        assertEquals("-0:01.5", EditorRenderer.clock(-1_500))
        assertEquals("-1:01.0", EditorRenderer.clock(-61_000))
        assertEquals("0:00.0", EditorRenderer.clock(-40))
    }

    @Test
    fun `the timeline shows song time up to the range end`() {
        assertEquals("0:19.0 / 1:11.0", EditorRenderer.position(19_000, 71_000))
        assertEquals("0:42.6 / 1:11.0", EditorRenderer.position(42_650, 71_000))
    }
}
