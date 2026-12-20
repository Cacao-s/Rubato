package com.ruru.rubato.core.chart

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartStatsTest {
    private fun tap(t: Long, x: Double = 0.5) = TapNote(t, x, NoteSource.MANUAL)

    @Test
    fun emptyAndSingle() {
        assertEquals(0, ChartStats.maxSimultaneous(emptyList()))
        assertEquals(1, ChartStats.maxSimultaneous(listOf(tap(1000))))
    }

    @Test
    fun pressesWithin30MsOfTheGroupStartAreOneGroup() {
        assertEquals(2, ChartStats.maxSimultaneous(listOf(tap(1000, 0.2), tap(1000, 0.8))))
        assertEquals(2, ChartStats.maxSimultaneous(listOf(tap(1000), tap(1030))))
        assertEquals(1, ChartStats.maxSimultaneous(listOf(tap(1000), tap(1031))))
        // 組從第一個按下算起，不會一路串下去：0、20 一組，45 另一組
        assertEquals(2, ChartStats.maxSimultaneous(listOf(tap(0), tap(20), tap(45))))
    }

    @Test
    fun heldHoldsCount() {
        val hold = HoldNote(0, 0.2, 1000, NoteSource.MANUAL)
        assertEquals(2, ChartStats.maxSimultaneous(listOf(hold, tap(500))))
        assertEquals(2, ChartStats.maxSimultaneous(listOf(hold, tap(1000))))
        assertEquals(1, ChartStats.maxSimultaneous(listOf(hold, tap(1001))))
    }

    @Test
    fun linesInProgressCount() {
        val line = LineNote(0, 0.2, listOf(LinePoint(300, 0.3), LinePoint(600, 0.4)), NoteSource.MANUAL)
        assertEquals(2, ChartStats.maxSimultaneous(listOf(line, tap(600))))
        assertEquals(1, ChartStats.maxSimultaneous(listOf(line, tap(601))))
    }

    @Test
    fun holdsAndPressesAddUp() {
        val notes = listOf(
            HoldNote(0, 0.1, 2000, NoteSource.MANUAL),
            HoldNote(100, 0.3, 2000, NoteSource.MANUAL),
            tap(1000, 0.5),
            tap(1010, 0.7),
            tap(1020, 0.9),
        )
        assertEquals(5, ChartStats.maxSimultaneous(notes))
    }

    @Test
    fun countsEachKind() {
        val notes = listOf(
            tap(0),
            tap(10),
            HoldNote(20, 0.5, 100, NoteSource.MANUAL),
            LineNote(30, 0.5, listOf(LinePoint(40, 0.5), LinePoint(50, 0.5)), NoteSource.MANUAL),
        )
        assertEquals(NoteCounts(tap = 2, hold = 1, line = 1), ChartStats.counts(notes))
        assertEquals(6, notes.unitCount())
    }
}
