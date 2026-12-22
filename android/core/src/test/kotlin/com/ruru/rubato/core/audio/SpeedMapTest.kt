package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedMapTest {
    private val rate = 44_100

    @Test
    fun `empty map is a straight line from the start at the playback speed`() {
        val map = SpeedMap(startSourceFrame = 44_100L * 10, speed = 0.5, sampleRate = rate)
        assertEquals(10_000_000L, map.sourceUsAt(0))
        assertEquals(10_500_000L, map.sourceUsAt(1_000_000))
        assertEquals(11_000_000L, map.sourceUsAt(2_000_000))
    }

    @Test
    fun `entries are interpolated and the source position can lag behind the line`() {
        val map = SpeedMap(0, 0.5, rate)
        map.record(8_820, 3_000.0)
        map.record(17_640, 7_000.0)
        assertEquals(3_000.0, map.sourceFrameAt(8_820.0), 1e-9)
        assertEquals(5_000.0, map.sourceFrameAt(13_230.0), 1e-9)
        assertEquals(1_500.0, map.sourceFrameAt(4_410.0), 1e-9)
        assertEquals(7_000.0 + 1_000.0 * 0.5, map.sourceFrameAt(18_640.0), 1e-9)
    }

    @Test
    fun `source time follows the table when the output clock reports output time`() {
        val map = SpeedMap(startSourceFrame = 441_000, speed = 0.75, sampleRate = rate)
        for (i in 1..10) map.record(i * 4_410L, i * 3_307.5)
        assertEquals(10_000_000L + 750_000L, map.sourceUsAt(1_000_000))
        assertEquals(10_000_000L + 375_000L, map.sourceUsAt(500_000))
    }

    @Test
    fun `non increasing output frames are ignored`() {
        val map = SpeedMap(0, 0.5, rate)
        map.record(1_000, 500.0)
        map.record(1_000, 999.0)
        map.record(900, 999.0)
        assertEquals(500.0, map.sourceFrameAt(1_000.0), 1e-9)
    }

    @Test
    fun `many entries grow the table and keep the lookup right`() {
        val map = SpeedMap(0, 0.5, rate)
        for (i in 1..5_000) map.record(i * 100L, i * 50.0)
        assertEquals(125_000.0, map.sourceFrameAt(250_000.0), 1e-9)
        assertEquals(12_550.0, map.sourceFrameAt(25_100.0), 1e-9)
    }

    @Test
    fun `negative output time before the segment is still on the line`() {
        val map = SpeedMap(44_100, 0.5, rate)
        assertEquals(1_000_000L - 250_000L, map.sourceUsAt(-500_000))
    }
}
