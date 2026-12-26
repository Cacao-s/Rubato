package com.ruru.rubato.edit

import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.prototype.DemoChart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrowdedSpotsTest {
    private fun tap(t: Long, x: Double) = TapNote(t = t, x = x, source = NoteSource.MANUAL)
    private fun hold(t: Long, d: Long, x: Double) = HoldNote(t = t, x = x, durationMs = d, source = NoteSource.MANUAL)

    @Test
    fun listsEveryPlaceThatNeedsMoreFingersThanThePhoneSees() {
        val notes = listOf(tap(1_000, .1), tap(1_020, .5), tap(1_030, .9), tap(2_000, .1), tap(2_000, .5), tap(3_000, .1), tap(3_000, .5), tap(3_000, .9))
        assertEquals(listOf(1_000L, 3_000L), CrowdedSpots.times(notes, limit = 2))
    }

    @Test
    fun aHoldStillDownCountsAsAFinger() {
        val notes = listOf(hold(1_000, 1_000, .1), tap(1_500, .5), tap(1_500, .9), tap(2_100, .5), tap(2_100, .9))
        assertEquals(listOf(1_500L), CrowdedSpots.times(notes, limit = 2))
    }

    /** 和 S14 提醒的「最多同時幾個點」是同一個算法：S14 說超過，S8 一定標得出來 */
    @Test
    fun agreesWithTheNumberInTheWarning() {
        val notes = DemoChart.build().playableNotes(DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS)
        val most = ChartStats.maxSimultaneous(notes)
        assertTrue(CrowdedSpots.times(notes, limit = most).isEmpty())
        assertTrue(CrowdedSpots.times(notes, limit = most - 1).isNotEmpty())
    }

    @Test
    fun saysNothingWhenThePhoneWasNeverTested() {
        assertTrue(CrowdedSpots.times(List(10) { tap(0, it / 10.0) }, limit = null).isEmpty())
    }

    @Test
    fun nextGoesRoundToTheFirst() {
        val spots = listOf(1_000L, 3_000L)
        assertEquals(1_000L, CrowdedSpots.next(spots, 0))
        assertEquals(3_000L, CrowdedSpots.next(spots, 1_000))
        assertEquals(1_000L, CrowdedSpots.next(spots, 3_000))
        assertNull(CrowdedSpots.next(emptyList(), 0))
    }
}
