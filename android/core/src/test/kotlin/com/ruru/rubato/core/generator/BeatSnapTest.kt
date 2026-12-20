package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.Timing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** D-49：吸到偵測到的拍點，兩拍之間等分 */
class BeatSnapTest {
    /** 速度會變：前兩拍 500 ms，後一拍 600 ms */
    private val beats = listOf(0L, 500L, 1_000L, 1_600L)

    @Test
    fun snapsToQuarterBeatsBetweenDetectedBeats() {
        assertEquals(125L, BeatSnap.snap(130, beats))
        assertEquals(500L, BeatSnap.snap(560, beats))
        // 第三拍是 600 ms：1/4 拍是 150 ms
        assertEquals(1_150L, BeatSnap.snap(1_190, beats))
        assertEquals(1_450L, BeatSnap.snap(1_420, beats))
    }

    @Test
    fun otherDivisions() {
        assertEquals(250L, BeatSnap.snap(300, beats, division = 2))
        assertEquals(167L, BeatSnap.snap(170, beats, division = 3))
        assertEquals(500L, BeatSnap.snap(700, beats, division = 1))
        assertThrows(IllegalArgumentException::class.java) { BeatSnap.snap(700, beats, division = 0) }
    }

    @Test
    fun extrapolatesOutsideTheGrid() {
        assertEquals(-125L, BeatSnap.snap(-130, beats))
        // 最後一拍之後照最後的拍長 600 ms
        assertEquals(1_750L, BeatSnap.snap(1_760, beats))
        assertEquals(1_234L, BeatSnap.snap(1_234, listOf(1_000L)))
    }

    @Test
    fun timingExtension() {
        val timing = Timing(bpm = 120.0, variable = true, beats = beats, bars = listOf(0))
        assertEquals(375L, timing.snap(390))
        assertEquals(500L, timing.snap(390, division = 2))
    }
}
