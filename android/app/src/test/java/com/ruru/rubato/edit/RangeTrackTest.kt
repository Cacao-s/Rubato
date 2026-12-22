package com.ruru.rubato.edit

import org.junit.Assert.assertEquals
import org.junit.Test

class RangeTrackTest {
    private val track = RangeTrack(totalWidth = 1000f, inset = 50f)

    @Test
    fun `the timeline starts and ends inside the side margins`() {
        assertEquals(50f, track.xOf(0, 200_000), 0.01f)
        assertEquals(950f, track.xOf(200_000, 200_000), 0.01f)
        assertEquals(500f, track.xOf(100_000, 200_000), 0.01f)
    }

    @Test
    fun `a finger in the margins counts as the start or the end`() {
        assertEquals(0L, track.msAt(0f, 200_000))
        assertEquals(0L, track.msAt(49f, 200_000))
        assertEquals(200_000L, track.msAt(1000f, 200_000))
        assertEquals(200_000L, track.msAt(960f, 200_000))
    }

    @Test
    fun `a finger on the timeline snaps to whole seconds`() {
        assertEquals(100_000L, track.msAt(500f, 200_000))
        assertEquals(1_000L, track.msAt(54.6f, 200_000))
        assertEquals(track.msAt(track.xOf(37_000, 200_000), 200_000), 37_000L)
    }

    @Test
    fun `a narrow control keeps a usable timeline`() {
        val narrow = RangeTrack(totalWidth = 60f, inset = 50f)
        assertEquals(30f, narrow.left, 0.01f)
        assertEquals(1f, narrow.width, 0.01f)
    }
}
